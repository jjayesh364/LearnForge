-- =============================================================================
-- Phase 2 Milestone 2 — Coding Execution Schema & Least-Privilege Worker RBAC
-- Executed strictly as assessment_migrator via isolated Flyway CLI invocation.
-- Preserves all Phase 1 tables, ownership, and ACLs cleanly.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'assessment_migrator') THEN
        RAISE EXCEPTION 'Precondition failed: role assessment_migrator must be provisioned out-of-band before V2 migration';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'assessment_worker') THEN
        RAISE EXCEPTION 'Precondition failed: role assessment_worker must be provisioned out-of-band before V2 migration';
    END IF;
END
$$;

-- 1. CODING PROBLEMS
CREATE TABLE coding_problems (
    id UUID PRIMARY KEY,
    chapter_id UUID,
    title VARCHAR(200) NOT NULL,
    prompt_markdown TEXT NOT NULL,
    starter_code TEXT,
    passing_score_percent INT NOT NULL,
    time_limit_ms INT NOT NULL DEFAULT 2000,
    memory_limit_mb INT NOT NULL DEFAULT 256,
    created_by_user_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT fk_coding_problems_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_coding_problems_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0),
    CONSTRAINT chk_coding_problems_passing_score CHECK (passing_score_percent BETWEEN 1 AND 100),
    CONSTRAINT chk_coding_problems_time_limit CHECK (time_limit_ms BETWEEN 500 AND 2000),
    CONSTRAINT chk_coding_problems_memory_limit CHECK (memory_limit_mb BETWEEN 128 AND 512)
);

CREATE INDEX idx_coding_problems_chapter ON coding_problems (chapter_id);

-- 2. CODING TEST CASES (expected_output never exposed to sandbox containers or student hidden DTOs)
CREATE TABLE coding_test_cases (
    id UUID PRIMARY KEY,
    problem_id UUID NOT NULL,
    case_order INT NOT NULL,
    is_public BOOLEAN NOT NULL,
    input_data TEXT NOT NULL,
    expected_output TEXT NOT NULL,
    weight INT NOT NULL DEFAULT 1,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT fk_coding_test_cases_problem FOREIGN KEY (problem_id) REFERENCES coding_problems (id) ON DELETE CASCADE,
    CONSTRAINT uq_coding_test_cases_order UNIQUE (problem_id, case_order),
    CONSTRAINT chk_coding_test_cases_order_positive CHECK (case_order >= 1),
    CONSTRAINT chk_coding_test_cases_weight CHECK (weight BETWEEN 1 AND 1000),
    CONSTRAINT chk_coding_test_cases_input_size CHECK (OCTET_LENGTH(input_data) <= 65536),
    CONSTRAINT chk_coding_test_cases_expected_size CHECK (OCTET_LENGTH(expected_output) <= 65536)
);

CREATE INDEX idx_coding_test_cases_problem_pub_order ON coding_test_cases (problem_id, is_public, case_order);

-- 3. CODING SUBMISSIONS
CREATE TABLE coding_submissions (
    id UUID PRIMARY KEY,
    problem_id UUID NOT NULL,
    student_user_id UUID NOT NULL,
    idempotency_key VARCHAR(100),
    file_name VARCHAR(64) NOT NULL DEFAULT 'Main.java',
    source_code TEXT NOT NULL,
    status VARCHAR(30) NOT NULL,
    compiler_output TEXT,
    passed_count INT NOT NULL DEFAULT 0,
    total_count INT NOT NULL DEFAULT 0,
    earned_weight INT NOT NULL DEFAULT 0,
    total_weight INT NOT NULL DEFAULT 0,
    score_percent INT NOT NULL DEFAULT 0,
    passed BOOLEAN NOT NULL DEFAULT FALSE,
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_coding_submissions_problem FOREIGN KEY (problem_id) REFERENCES coding_problems (id),
    CONSTRAINT fk_coding_submissions_student FOREIGN KEY (student_user_id) REFERENCES users (id),
    CONSTRAINT chk_coding_submissions_file_name CHECK (file_name = 'Main.java'),
    CONSTRAINT chk_coding_submissions_source_size CHECK (OCTET_LENGTH(source_code) <= 65536),
    CONSTRAINT chk_coding_submissions_compiler_size CHECK (compiler_output IS NULL OR OCTET_LENGTH(compiler_output) <= 16384),
    CONSTRAINT chk_coding_submissions_status CHECK (status IN (
        'QUEUED', 'COMPILING', 'RUNNING', 'PASSED', 'FAILED',
        'COMPILATION_ERROR', 'TIME_LIMIT_EXCEEDED', 'MEMORY_LIMIT_EXCEEDED',
        'RUNTIME_ERROR', 'CANCELLED', 'SYSTEM_ERROR'
    )),
    CONSTRAINT chk_coding_submissions_score_percent CHECK (score_percent BETWEEN 0 AND 100),
    CONSTRAINT chk_coding_submissions_weights CHECK (earned_weight >= 0 AND total_weight >= 0 AND earned_weight <= total_weight)
);

CREATE UNIQUE INDEX uq_coding_submissions_inflight_student_problem
    ON coding_submissions (student_user_id, problem_id)
    WHERE status IN ('QUEUED', 'COMPILING', 'RUNNING');

CREATE UNIQUE INDEX uq_coding_submissions_idempotency
    ON coding_submissions (student_user_id, problem_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX idx_coding_submissions_student_problem_time
    ON coding_submissions (student_user_id, problem_id, submitted_at DESC);

-- 4. EXECUTION JOBS (SKIP LOCKED queue + monotonic fencing_token lease control)
CREATE TABLE execution_jobs (
    id UUID PRIMARY KEY,
    submission_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 2,
    fencing_token BIGINT NOT NULL DEFAULT 0,
    cancel_requested BOOLEAN NOT NULL DEFAULT FALSE,
    worker_id VARCHAR(100),
    job_started_at TIMESTAMP WITH TIME ZONE,
    locked_until TIMESTAMP WITH TIME ZONE,
    last_error_code VARCHAR(60),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT uq_execution_jobs_submission UNIQUE (submission_id),
    CONSTRAINT fk_execution_jobs_submission FOREIGN KEY (submission_id) REFERENCES coding_submissions (id) ON DELETE CASCADE,
    CONSTRAINT chk_execution_jobs_status CHECK (status IN ('PENDING', 'LEASED', 'COMPLETED', 'DEAD_LETTER', 'CANCELLED')),
    CONSTRAINT chk_execution_jobs_attempts CHECK (attempt_count >= 0 AND max_attempts >= 1),
    CONSTRAINT chk_execution_jobs_fencing_token CHECK (fencing_token >= 0)
);

CREATE INDEX idx_execution_jobs_pending_leased
    ON execution_jobs (status, created_at)
    WHERE status IN ('PENDING', 'LEASED');

CREATE INDEX idx_execution_jobs_leased_expiry
    ON execution_jobs (locked_until)
    WHERE status = 'LEASED';

-- 5. CODING TEST CASE RESULTS (combined diagnostic excerpt strictly <= 16,384 bytes)
CREATE TABLE coding_test_case_results (
    id UUID PRIMARY KEY,
    submission_id UUID NOT NULL,
    test_case_id UUID NOT NULL,
    case_order INT NOT NULL,
    is_public BOOLEAN NOT NULL,
    weight INT NOT NULL,
    outcome VARCHAR(30) NOT NULL,
    passed BOOLEAN NOT NULL,
    execution_time_ms INT,
    exit_code INT,
    memory_classification_reason VARCHAR(40) NOT NULL DEFAULT 'NONE',
    diagnostic_excerpt_truncated BOOLEAN NOT NULL DEFAULT FALSE,
    raw_output_limit_exceeded BOOLEAN NOT NULL DEFAULT FALSE,
    comparison_data_incomplete BOOLEAN NOT NULL DEFAULT FALSE,
    actual_output_excerpt VARCHAR(16384),
    error_excerpt VARCHAR(16384),

    CONSTRAINT fk_coding_test_case_results_submission FOREIGN KEY (submission_id) REFERENCES coding_submissions (id) ON DELETE CASCADE,
    CONSTRAINT fk_coding_test_case_results_case FOREIGN KEY (test_case_id) REFERENCES coding_test_cases (id),
    CONSTRAINT uq_coding_test_case_results_sub_case UNIQUE (submission_id, test_case_id),
    CONSTRAINT chk_coding_test_case_results_weight CHECK (weight BETWEEN 1 AND 1000),
    CONSTRAINT chk_coding_test_case_results_outcome CHECK (outcome IN (
        'PASSED', 'WRONG_ANSWER', 'TIME_LIMIT_EXCEEDED',
        'MEMORY_LIMIT_EXCEEDED', 'RUNTIME_ERROR', 'SKIPPED'
    )),
    CONSTRAINT chk_coding_test_case_results_combined_excerpt CHECK (
        COALESCE(OCTET_LENGTH(actual_output_excerpt), 0) + COALESCE(OCTET_LENGTH(error_excerpt), 0) <= 16384
    )
);

CREATE INDEX idx_coding_test_case_results_sub_order
    ON coding_test_case_results (submission_id, case_order);

-- =============================================================================
-- Scoped V2 Permissions Only (Zero Phase 1 ACL modifications)
-- =============================================================================
REVOKE ALL ON TABLE
    coding_problems,
    coding_test_cases,
    coding_submissions,
    execution_jobs,
    coding_test_case_results
FROM PUBLIC;

ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA public
    REVOKE ALL ON TABLES FROM PUBLIC, assessment_worker;
ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA public
    REVOKE ALL ON SEQUENCES FROM PUBLIC, assessment_worker;

GRANT SELECT (id, chapter_id, passing_score_percent, time_limit_ms, memory_limit_mb)
    ON coding_problems TO assessment_worker;

GRANT SELECT (id, problem_id, case_order, is_public, input_data, expected_output, weight)
    ON coding_test_cases TO assessment_worker;

GRANT SELECT (id, problem_id, student_user_id, file_name, source_code, status, completed_at)
    ON coding_submissions TO assessment_worker;

GRANT UPDATE (status, compiler_output, passed_count, total_count, earned_weight, total_weight,
              score_percent, passed, started_at, completed_at)
    ON coding_submissions TO assessment_worker;

GRANT SELECT ON execution_jobs TO assessment_worker;

GRANT UPDATE (status, attempt_count, fencing_token, worker_id, job_started_at,
              locked_until, last_error_code, updated_at)
    ON execution_jobs TO assessment_worker;

GRANT SELECT, INSERT, DELETE ON coding_test_case_results TO assessment_worker;
