# LearnForge — Stage A Database Readiness & Stage B Execution Runbook

**Status:** Stage A-5 Readiness Closure (`CONDITIONAL PASS` — awaiting Docker Desktop PG 16 availability for final `pgcrypto` full-function/negative-role & `globals.sql` restore verification prior to Stage B execution)  
**Repository:** `D:\CollegePlatform\learnforge-platform`  
**Target Endpoint:** `127.0.0.1:5433` (`assessment_platform`, PostgreSQL `16.15`) — **NOT YET MODIFIED**  
**Canonical Architecture Reference:** [PHASE3_3A_CANONICAL_SCHEMA_SPECIFICATION.md](file:///D:/CollegePlatform/learnforge-platform/docs/PHASE3_3A_CANONICAL_SCHEMA_SPECIFICATION.md)

---

## 1. Final Canonical Ownership & Privilege Matrix (PostgreSQL 16.15)

| Identity / Object | Role Flags / Owner | Owns | Privileges & Strict Boundaries |
| :--- | :--- | :--- | :--- |
| **`postgres` (`oid = 10`)** | `NOLOGIN SUPERUSER CREATEDB CREATEROLE INHERIT REPLICATION BYPASSRLS` | System catalogs (`pg_catalog`, `information_schema`, `pg_toast`), `plpgsql`, template DBs (`postgres`, `template0`, `template1`) | Dormant bootstrap slot. Zero application/migration logins (`NOLOGIN`). |
| **`assessment_dba`** | `LOGIN SUPERUSER CREATEDB CREATEROLE NOINHERIT` *(SCRAM out-of-band)* | Database **`assessment_platform`** (`pg_database_owner`), `pgcrypto` extension & extension C-functions in `security_internal` | Executes Stage B DBA steps, `pg_dump -Fc` / `pg_dumpall --globals-only`, and Approach A post-`V3` `ALTER FUNCTION ... OWNER TO assessment_proc_owner`. Never placed in app/Flyway YAML. |
| **`assessment_migrator`** | `LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS` | Schema **`security_internal`** (pre-created by DBA), `signing_keys`, `used_identity_nonces`, `flyway_schema_history`, all `public` tables/views/sequences/triggers (`V1`, `V2`, `V3`) | Holds `USAGE, CREATE ON SCHEMA public`. Zero DB `CREATE`, zero `ALTER DATABASE`, cannot drop `public`. `V3` validates `security_internal` via `pg_namespace` rather than calling `CREATE SCHEMA [IF NOT EXISTS]`. |
| **`assessment_proc_owner`** | `NOLOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS` | **Only** approved `V3` `SECURITY DEFINER` routines in `security_internal` | Owns `0` schemas/tables/views/sequences; holds `USAGE` on `public` & `security_internal`, narrow `public` table privileges, `SELECT` on `signing_keys`, `SELECT, INSERT` + RLS-guarded expired `DELETE` on `used_identity_nonces`, and `EXECUTE` on `security_internal.hmac(bytea, bytea, text)`. |
| **`assessment_app`** | `LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS` | None (`0` objects) | Phase 1 minimum ACL (`USAGE` on `public`; `users`/`auth_tokens`/`account_locks` `SELECT,INSERT,UPDATE`; `audit_logs` `SELECT,INSERT`; `spring_session*` `SELECT,INSERT,UPDATE,DELETE`; `flyway_schema_history` `SELECT`). Phase 3 adds control-plane `USING (TRUE)` tables + `USAGE ON SCHEMA security_internal` + `EXECUTE` on `fn_purge_expired_identity_nonces`. |
| **`assessment_worker`** | `LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS` | None (`0` objects) | Strictly `V2` column grants + `audit_logs` `INSERT`. Zero privileges on `V1` (`users`/`auth_tokens`/etc.), `V3`, or `security_internal`. |
| **`assessment_student` & `assessment_faculty`** | `LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS` | None (`0` objects) | Role-scoped `FORCE RLS` pools + `USAGE` on `public` & `security_internal` + `EXECUTE` on role-specific `V3` routines. Zero `CREATE` on `public`/DB; zero direct access to hidden tests or `security_internal` tables. |
| **Schema `public`** | Owner: `pg_database_owner` (`assessment_dba` in `assessment_platform`) | Contains `V1`/`V2`/`V3` tables, views, triggers, `flyway_schema_history` | `REVOKE CREATE ON SCHEMA public FROM PUBLIC`; `GRANT USAGE, CREATE TO assessment_migrator`; `GRANT USAGE` to `assessment_proc_owner`, `assessment_app`, `assessment_worker`, `assessment_student`, `assessment_faculty`. |

---

## 2. `pgcrypto` Installation Sequence into `security_internal`

Executed strictly by **`assessment_dba`** over host TCP `127.0.0.1:5433` — **do NOT use `CREATE EXTENSION IF NOT EXISTS`**, and **do NOT grant/revoke temporary `CREATE` on `security_internal` to `assessment_dba`** (because `assessment_dba` is `SUPERUSER`, PostgreSQL 16 natively bypasses `nspacl` without mutating or materializing `security_internal.nspacl`; if a non-superuser extension installer were ever used instead of `assessment_dba`, temporary `GRANT USAGE, CREATE` -> `REVOKE` would be required and would leave a materialized `nspacl`).

1. **Verify Schema Ownership & Extension Absence (Hard Stop on Any Mismatch):**
   ```sql
   SELECT n.nspname, r.rolname AS schema_owner
   FROM pg_namespace n JOIN pg_roles r ON r.oid = n.nspowner
   WHERE n.nspname = 'security_internal';
   -- MUST return 1 row with schema_owner = 'assessment_migrator'

   SELECT e.extname, r.rolname AS extowner, n.nspname AS extschema
   FROM pg_extension e
   JOIN pg_roles r ON r.oid = e.extowner
   JOIN pg_namespace n ON n.oid = e.extnamespace
   WHERE e.extname = 'pgcrypto';
   -- MUST return 0 rows. If present in any schema, HARD STOP: inspect pg_depend & pg_proc before acting.
   ```
2. **Confirm No Temporary Schema Grant Needed (`assessment_dba` is `SUPERUSER`):**
   - `assessment_dba` installs directly without `GRANT CREATE ON SCHEMA security_internal TO assessment_dba`, avoiding unnecessary modification of `security_internal.nspacl`.
3. **Install Extension into Target Schema:**
   ```sql
   CREATE EXTENSION pgcrypto WITH SCHEMA security_internal;
   ```
4. **Verify Extension Ownership & Individual Function Ownership (All Overloads):**
   ```sql
   SELECT e.extname, r.rolname AS extowner, n.nspname AS schema
   FROM pg_extension e
   JOIN pg_roles r ON r.oid = e.extowner
   JOIN pg_namespace n ON n.oid = e.extnamespace
   WHERE e.extname = 'pgcrypto';
   -- Expect: extowner = 'assessment_dba', schema = 'security_internal'

   SELECT p.oid::regprocedure::text AS signature, r.rolname AS proc_owner
   FROM pg_proc p
   JOIN pg_namespace n ON n.oid = p.pronamespace
   JOIN pg_roles r ON r.oid = p.proowner
   WHERE n.nspname = 'security_internal'
   ORDER BY 1;
   -- Expect: every pgcrypto function owned by 'assessment_dba'
   ```
5. **Lock Down All Extension Functions & Grant Scoped HMAC Access:**
   *(Mandatory because `pgcrypto` functions default to `PUBLIC` `EXECUTE`, and non-superuser `assessment_migrator` fails `REVOKE` with `permission denied for function hmac`.)*
   ```sql
   REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM PUBLIC;
   GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner;
   ```
6. **Verify Final Function ACLs Across All `security_internal` Functions:**
   ```sql
   SELECT count(*) AS fn_total,
          count(*) FILTER (WHERE has_function_privilege('public', p.oid, 'EXECUTE')) AS pub_exec,
          count(*) FILTER (WHERE has_function_privilege('assessment_app', p.oid, 'EXECUTE')) AS app_exec,
          count(*) FILTER (WHERE has_function_privilege('assessment_student', p.oid, 'EXECUTE')) AS stu_exec,
          count(*) FILTER (WHERE has_function_privilege('assessment_faculty', p.oid, 'EXECUTE')) AS fac_exec,
          count(*) FILTER (WHERE has_function_privilege('assessment_worker', p.oid, 'EXECUTE')) AS wrk_exec,
          count(*) FILTER (WHERE has_function_privilege('assessment_migrator', p.oid, 'EXECUTE')) AS mig_exec,
          count(*) FILTER (WHERE has_function_privilege('assessment_proc_owner', p.oid, 'EXECUTE')) AS proc_exec
   FROM pg_proc p
   JOIN pg_namespace n ON n.oid = p.pronamespace
   WHERE n.nspname = 'security_internal';
   -- Expect: pub_exec=0, app_exec=0, stu_exec=0, fac_exec=0, wrk_exec=0, mig_exec=0, proc_exec=1 (hmac(bytea,bytea,text) only)
   ```
7. **Verify Runtime Roles (and `assessment_migrator`) Cannot Create/Replace/Drop Extension Objects:**
   - Runtime roles (`assessment_app`, `assessment_student`, `assessment_faculty`, `assessment_worker`, `assessment_proc_owner`) lack `CREATE` on `security_internal`, ownership of `pgcrypto` functions, and extension ownership -> `CREATE OR REPLACE FUNCTION security_internal.hmac(...)`, `CREATE FUNCTION security_internal.*`, and `DROP EXTENSION pgcrypto` fail (`SQLSTATE 42501`).
   - `assessment_migrator` owns schema `security_internal` (`CREATE`), **but does not own `pgcrypto` or its `assessment_dba`-owned C-functions** -> `CREATE OR REPLACE FUNCTION security_internal.hmac(...)` and `DROP EXTENSION pgcrypto` fail (`must be owner of function hmac` / `must be owner of extension pgcrypto`). *(Note: Pending final Stage A-5 isolated container confirmation once Docker Engine runs.)*

---

## 3. Maintenance-Window Gate & Backup/Recovery Procedure

### Operational vs. Database-Enforced Controls
- **Operational Controls (Host / Orchestration Layer):** Stopping Spring Boot (`assessment-platform`) and `execution-worker` processes/containers, keeping clients stopped through Stage B Checkpoints 1–13, identifying operator sessions explicitly via `PGAPPNAME=stage_b_operator` (or JDBC `ApplicationName=stage_b_operator`), and verifying zero unexpected host clients.
- **Database-Enforced Controls:**
  - `pg_stat_activity` inspection & `pg_terminate_backend` of non-operator sessions.
  - **Pre-Stage-B Superuser Constraint (`oid = 10` `assessment_app`):** In PostgreSQL 16, `REVOKE CONNECT ON DATABASE` and `ALTER ROLE ... CONNECTION LIMIT 0` **do NOT block `SUPERUSER` accounts**, and `ALTER DATABASE ... SET default_transaction_read_only = on` is both missed by existing open sessions and bypassable by any role (`SET default_transaction_read_only = off`, `USERSET`). Therefore, CP1 relies strictly on **stopping Spring Boot & `execution-worker` operationally + verifying `0` non-operator connections in `pg_stat_activity`** before running `pg_dump`.
  - **Post-Stage-B Non-Superuser Lockout (CP18 & Routine Backups):** Once `assessment_app` and `assessment_worker` are `NOSUPERUSER`, enforce `REVOKE CONNECT ON DATABASE assessment_platform FROM PUBLIC; ALTER ROLE assessment_app CONNECTION LIMIT 0; ALTER ROLE assessment_worker CONNECTION LIMIT 0;` (`SQLSTATE 53300` enforced by PostgreSQL).

### Exact Maintenance-Window Backup & Verification Sequence (Pre-Stage-B CP1–CP2)
1. **Stop Spring Boot services** (`assessment-platform`).
2. **Stop `execution-worker` processes/containers.**
3. **Identify operator session separately & inspect active sessions:**
   Connect with `ApplicationName=stage_b_operator` (excluded by `pid <> pg_backend_pid()`):
   ```sql
   SELECT pid, usename, client_addr, application_name, state, backend_start
   FROM pg_stat_activity
   WHERE datname = 'assessment_platform'
     AND pid <> pg_backend_pid();
   ```
   Terminate any unexpected non-operator sessions via `SELECT pg_terminate_backend(pid) ...` and re-verify `0` rows returned.
4. **Prevent reconnection during maintenance window:** Confirm Spring Boot and `execution-worker` service managers/compose units remain stopped before and during dump/transition. Do **not** rely on `default_transaction_read_only`, `REVOKE CONNECT`, or `CONNECTION LIMIT` to constrain the existing OID-10 superuser.
5. **Capture database dump (`assessment_platform`):**
   ```powershell
   pg_dump -h 127.0.0.1 -p 5433 -U assessment_app -d assessment_platform -Fc -f <backup_dir>\assessment_platform_pre_stage_b.dump
   ```
6. **Capture cluster-global role metadata:**
   ```powershell
   pg_dumpall -h 127.0.0.1 -p 5433 -U assessment_app --globals-only -f <backup_dir>\assessment_platform_globals.sql
   ```
   Record SHA-256 checksums for both artifacts.
7. **Restore both into a disposable PostgreSQL 16 container & verify baseline:**
   - Start disposable `postgres:16-alpine` on an ephemeral localhost port (`-p 127.0.0.1::5432`).
   - Apply role metadata (handling pre-existing bootstrap role cleanly) and create target DB; run `pg_restore --exit-on-error -d assessment_platform ...`.
   - Verify `public.flyway_schema_history` shows `version = '1'`, `checksum = 2061598006`, `success = true`, and verify baseline row counts (`users`, `auth_tokens`, `account_locks`, `audit_logs`, `spring_session`, `spring_session_attributes`).

### Exact Rollback Boundary & Clean-Cluster Restore Conditions
- **Pre-V2 In-Place Rollback Boundary (Only when zero `V2` DDL, zero `pgcrypto` dependents, and zero data writes occurred):**
  1. Stop apps/workers; confirm `0` non-DBA sessions (`pg_stat_activity`) and `0` objects owned by replacement `assessment_app`.
  2. If `pgcrypto`/`security_internal` were created (pre-V3): `REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM assessment_proc_owner; DROP EXTENSION pgcrypto; REVOKE ALL ON SCHEMA security_internal FROM ...; DROP SCHEMA security_internal;`.
  3. Transfer `V1` table ownership and database `assessment_platform` ownership **`TO postgres` (OID 10) BEFORE dropping replacement `assessment_app`** (`ALTER TABLE public.<t> OWNER TO postgres; ALTER DATABASE assessment_platform OWNER TO postgres;`).
  4. Restore `public` `nspacl` under **`SET ROLE postgres`** (`REVOKE ALL ON SCHEMA public FROM PUBLIC, pg_database_owner; SET ROLE postgres; GRANT CREATE, USAGE ON SCHEMA public TO pg_database_owner; GRANT USAGE ON SCHEMA public TO PUBLIC; RESET ROLE;`) so grantor matches `pg_database_owner` without retaining `assessment_dba` dependencies.
  5. Confirm `pg_shdepend` count `= 0` across all Stage B roles (never use `DROP OWNED BY` or `CASCADE`), `DROP ROLE` replacement `assessment_app` and canonical roles, then `ALTER ROLE postgres RENAME TO assessment_app; ALTER ROLE assessment_app LOGIN;` and verify host TCP SCRAM authentication with the original password.
- **Mandatory Clean-Cluster Restore Conditions:** Restore the verified CP1 backup (`globals.sql` + `.dump`) into a fresh PostgreSQL `16` cluster/volume whenever:
  1. Any `V2` DDL or data migration has already committed and full revert to Phase 1 `V1`-only state is needed.
  2. Exact catalog `relacl = NULL` byte-for-byte parity is required (explicit `GRANT`/`REVOKE` in place materializes `relacl` to `{assessment_app=arwdDxt/assessment_app}`).
  3. Unexpected `pgcrypto` or schema dependencies (`pg_depend` / `pg_shdepend`) block clean non-cascading removal.

---

## 4. Reconciled Flyway, V3 Offering-Scoped Indexes & Transfer Concurrency Contracts

- **Flyway Separation:** Move `V1__phase1_foundation.sql` (`2061598006`) byte-for-byte into `db/migration/common/` and `V2__phase2_m2_execution_schema.sql` (`434902988`) byte-for-byte into `db/migration/postgresql/`. Configure `application.yml` / `application-prod.yml` / PG ITs to `classpath:db/migration/common,classpath:db/migration/postgresql` and `application-test.yml` (H2) to `classpath:db/migration/common`.
- **V3 `coding_submissions` Indexes (`V2` Untouched):** Add nullable `(offering_id, offering_version_id, enrollment_id, assessment_id)` with paired-nullability `CHECK`, drop both `V2` global indexes in `V3`, and create 4 split partial unique indexes avoiding PostgreSQL's `NULLS DISTINCT` trap:
  - `uq_coding_submissions_inflight_offering` on `(student_user_id, offering_id, enrollment_id, problem_id) WHERE offering_id IS NOT NULL AND status IN ('QUEUED', 'COMPILING', 'RUNNING')`
  - `uq_coding_submissions_inflight_legacy` on `(student_user_id, problem_id) WHERE offering_id IS NULL AND status IN ('QUEUED', 'COMPILING', 'RUNNING')`
  - `uq_coding_submissions_idempotency_offering` on `(student_user_id, offering_id, enrollment_id, problem_id, idempotency_key) WHERE offering_id IS NOT NULL AND idempotency_key IS NOT NULL`
  - `uq_coding_submissions_idempotency_legacy` on `(student_user_id, problem_id, idempotency_key) WHERE offering_id IS NULL AND idempotency_key IS NOT NULL`
- **Global Lock Order (`[1] -> [2] -> [3] -> [4]`):** `course_offering_enrollments (FOR UPDATE)` -> `execution_jobs (ORDER BY id FOR UPDATE)` -> `coding_submissions` -> `coding_test_case_results` / `audit_logs`. Enqueue and Transfer serialize on `[1]`; Transfer and Worker (`JdbcExecutionJobRepository`) share `[2] -> [3]` order; Transfer cancels `PENDING` jobs atomically and sets `cancel_requested = TRUE` ONLY on `LEASED` jobs without prematurely marking `LEASED` as `CANCELLED` before worker `finalizeActiveCancellation` / sweeper acknowledgement.

---

## 5. Final Implementation-Readiness Checklist

### Group A — Safe to Execute After Explicit Authorization (Pre-Mutation & Preparation)
- [ ] Start Docker Desktop in maintenance window and run the pending Stage A-5 disposable PG `16.15` verification checks (`pgcrypto` all-function `pg_proc` ownership/ACL sweep, negative `CREATE OR REPLACE`/`DROP EXTENSION` checks across runtime roles & `assessment_migrator`, and fresh-cluster `globals.sql` + `pg_restore` end-to-end test).
- [ ] Execute Stage B CP1–CP2: stop Spring Boot & `execution-worker`, verify `pg_stat_activity` zero client sessions, capture `pg_dump -Fc` + `pg_dumpall --globals-only`, and verify isolated throwaway PG 16 restore (`version='1'`, `checksum=2061598006`).
- [ ] Prepare Flyway migration folder split (`common/V1` + `postgresql/V2` byte-for-byte) and `application*.yml` / Testcontainers role-bootstrap updates.

### Group B — Requires Separate Explicit Authorization (Live Database & Schema Mutations)
- [ ] Provision `assessment_dba` and execute host TCP SCRAM verification on independent second connection (CP3).
- [ ] Execute OID-10 `assessment_app -> postgres (NOLOGIN)` rename and create non-superuser `assessment_app` + canonical roles (`assessment_migrator`, `assessment_worker`, `assessment_proc_owner`, `assessment_student`, `assessment_faculty`) (CP4–CP6).
- [ ] Transfer database ownership to `assessment_dba`, `V1` table ownership to `assessment_migrator`, lock `public` schema `CREATE`, and create `security_internal` owned by `assessment_migrator` (CP7–CP9).
- [ ] Verify preconditions and install `pgcrypto` into `security_internal` with strict `PUBLIC` lockdown (CP10).
- [ ] Grant Phase 1 least-privilege `V1` ACLs to `assessment_app` and apply `V2__phase2_m2_execution_schema.sql` as `assessment_migrator` on `127.0.0.1:5433` (CP11–CP15).
- [ ] Author and apply any `V3` migration (Stage 3.3A-2) and post-`V3` Approach A `ALTER FUNCTION ... OWNER TO assessment_proc_owner`.

### Group C — Not Yet Authorized
- [ ] Application backend Course Studio / Offering / Assessment integration beyond Phase 1.
- [ ] Frontend/backend integration (Stage 3.3B–3.3D).
- [ ] `execution-worker` implementation changes or Stage 5.6 changes.
