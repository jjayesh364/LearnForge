package com.assessment.platform.repository;

import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class JdbcRowMappers {

    private JdbcRowMappers() {
    }

    public static Instant toInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    public static UUID getUuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    public static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    public static CourseStudioDtos.CourseSummaryResponse mapCourseSummary(ResultSet rs) throws SQLException {
        Integer latestVer = (Integer) rs.getObject("latest_version_number");
        return new CourseStudioDtos.CourseSummaryResponse(
                getUuid(rs, "id"),
                rs.getString("code"),
                rs.getString("title"),
                rs.getString("description"),
                getUuid(rs, "owner_admin_user_id"),
                rs.getString("creation_source"),
                rs.getString("status"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"),
                rs.getLong("version_count"),
                latestVer,
                rs.getString("latest_version_status"));
    }

    public static CourseStudioDtos.CourseVersionResponse mapCourseVersion(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.CourseVersionResponse(
                getUuid(rs, "id"),
                getUuid(rs, "course_id"),
                rs.getInt("version_number"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("creation_source"),
                rs.getString("review_status"),
                rs.getString("status"),
                getUuid(rs, "created_by_user_id"),
                getUuid(rs, "published_by_admin_user_id"),
                toInstant(rs, "published_at"),
                getUuid(rs, "archived_by_admin_user_id"),
                toInstant(rs, "archived_at"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static CourseStudioDtos.ChapterResponse mapChapter(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.ChapterResponse(
                getUuid(rs, "id"),
                getUuid(rs, "course_version_id"),
                getUuid(rs, "lineage_id"),
                rs.getInt("chapter_order"),
                rs.getString("title"),
                rs.getString("summary"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static CourseStudioDtos.LessonResponse mapLesson(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.LessonResponse(
                getUuid(rs, "id"),
                getUuid(rs, "chapter_id"),
                rs.getInt("lesson_order"),
                rs.getString("title"),
                rs.getString("content_markdown"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static CourseStudioDtos.MaterialResponse mapMaterial(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.MaterialResponse(
                getUuid(rs, "id"),
                getUuid(rs, "lesson_id"),
                rs.getInt("material_order"),
                rs.getString("material_type"),
                rs.getString("title"),
                rs.getString("content_url"),
                rs.getString("content_text"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static CourseStudioDtos.CodingTestCaseResponse mapCodingTestCase(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.CodingTestCaseResponse(
                getUuid(rs, "id"),
                getUuid(rs, "problem_id"),
                rs.getInt("case_order"),
                rs.getBoolean("is_public"),
                rs.getString("input_data"),
                rs.getString("expected_output"),
                rs.getInt("weight"),
                toInstant(rs, "created_at"));
    }

    public static CourseStudioDtos.CodingProblemResponse mapCodingProblem(
            ResultSet rs,
            List<CourseStudioDtos.CodingTestCaseResponse> testCases) throws SQLException {
        return new CourseStudioDtos.CodingProblemResponse(
                getUuid(rs, "id"),
                getUuid(rs, "chapter_id"),
                rs.getString("title"),
                rs.getString("prompt_markdown"),
                rs.getString("starter_code"),
                rs.getInt("passing_score_percent"),
                rs.getInt("time_limit_ms"),
                rs.getInt("memory_limit_mb"),
                getUuid(rs, "created_by_user_id"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"),
                testCases);
    }

    public static CourseStudioDtos.QuestionOptionResponse mapQuestionOption(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.QuestionOptionResponse(
                getUuid(rs, "id"),
                getUuid(rs, "question_id"),
                rs.getInt("option_order"),
                rs.getString("option_text"),
                rs.getBoolean("is_correct"),
                rs.getBoolean("is_active"),
                toInstant(rs, "created_at"));
    }

    public static CourseStudioDtos.QuestionResponse mapQuestion(
            ResultSet rs,
            List<CourseStudioDtos.QuestionOptionResponse> options) throws SQLException {
        return new CourseStudioDtos.QuestionResponse(
                getUuid(rs, "id"),
                getUuid(rs, "assessment_id"),
                rs.getInt("question_order"),
                rs.getString("question_type"),
                rs.getString("prompt_markdown"),
                rs.getBigDecimal("points"),
                rs.getString("explanation_markdown"),
                rs.getBoolean("is_active"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"),
                options);
    }

    public static CourseStudioDtos.AssessmentResponse mapAssessment(
            ResultSet rs,
            CourseStudioDtos.CodingProblemResponse codingProblem,
            List<CourseStudioDtos.QuestionResponse> questions) throws SQLException {
        return new CourseStudioDtos.AssessmentResponse(
                getUuid(rs, "id"),
                getUuid(rs, "course_version_id"),
                getUuid(rs, "chapter_id"),
                rs.getString("assessment_type"),
                rs.getString("title"),
                rs.getString("instructions_markdown"),
                rs.getInt("passing_score_percent"),
                rs.getBoolean("is_required"),
                rs.getBoolean("is_active"),
                getUuid(rs, "coding_problem_id"),
                codingProblem,
                questions,
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static CourseStudioDtos.EditPermissionResponse mapEditPermission(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.EditPermissionResponse(
                getUuid(rs, "id"),
                getUuid(rs, "course_id"),
                getUuid(rs, "course_version_id"),
                getUuid(rs, "faculty_user_id"),
                getUuid(rs, "granted_by_admin_user_id"),
                rs.getString("status"),
                toInstant(rs, "granted_at"),
                toInstant(rs, "expires_at"),
                toInstant(rs, "revoked_at"),
                getUuid(rs, "revoked_by_admin_user_id"),
                rs.getString("notes"));
    }

    public static CourseStudioDtos.AiProposalResponse mapAiProposal(ResultSet rs) throws SQLException {
        return new CourseStudioDtos.AiProposalResponse(
                getUuid(rs, "id"),
                getUuid(rs, "job_id"),
                rs.getString("proposal_type"),
                rs.getInt("proposal_order"),
                rs.getString("proposed_payload_text"),
                rs.getString("edited_payload_text"),
                rs.getString("source_trace"),
                rs.getString("review_status"),
                getUuid(rs, "applied_entity_id"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static CourseStudioDtos.AiProposalReviewHistoryResponse mapAiProposalReviewHistory(
            ResultSet rs) throws SQLException {
        return new CourseStudioDtos.AiProposalReviewHistoryResponse(
                getUuid(rs, "id"),
                getUuid(rs, "proposal_id"),
                rs.getString("previous_status"),
                rs.getString("new_status"),
                getUuid(rs, "reviewer_user_id"),
                rs.getString("reviewer_role"),
                rs.getString("review_notes"),
                toInstant(rs, "reviewed_at"));
    }

    public static CourseStudioDtos.AiJobResponse mapAiJob(
            ResultSet rs,
            List<CourseStudioDtos.AiProposalResponse> proposals) throws SQLException {
        return new CourseStudioDtos.AiJobResponse(
                getUuid(rs, "id"),
                getUuid(rs, "target_course_version_id"),
                getUuid(rs, "requested_by_user_id"),
                rs.getString("provider_name"),
                rs.getString("source_type"),
                rs.getString("sanitized_filename"),
                rs.getString("source_title"),
                rs.getString("source_text"),
                rs.getString("source_file_sha256"),
                rs.getString("status"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"),
                proposals);
    }

    public static ControlPlaneDtos.OfferingResponse mapOffering(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.OfferingResponse(
                getUuid(rs, "id"),
                getUuid(rs, "course_id"),
                rs.getString("course_code"),
                rs.getString("course_title"),
                getUuid(rs, "current_offering_version_id"),
                getUuid(rs, "current_course_version_id"),
                (Integer) rs.getObject("current_version_number"),
                rs.getString("title"),
                rs.getString("academic_term"),
                getUuid(rs, "created_by_user_id"),
                rs.getString("created_by_role"),
                rs.getString("status"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static ControlPlaneDtos.OfferingVersionHistoryResponse mapOfferingVersion(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.OfferingVersionHistoryResponse(
                getUuid(rs, "id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "course_id"),
                getUuid(rs, "course_version_id"),
                rs.getInt("version_number"),
                rs.getString("version_title"),
                rs.getInt("assignment_sequence"),
                rs.getString("status"),
                getUuid(rs, "assigned_by_user_id"),
                toInstant(rs, "assigned_at"),
                toInstant(rs, "superseded_at"));
    }

    public static ControlPlaneDtos.OfferingFacultyAssignmentResponse mapOfferingFaculty(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.OfferingFacultyAssignmentResponse(
                getUuid(rs, "id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "faculty_user_id"),
                rs.getString("assignment_role"),
                rs.getString("assignment_source"),
                rs.getString("status"),
                getUuid(rs, "assigned_by_user_id"),
                toInstant(rs, "created_at"),
                toInstant(rs, "removed_at"));
    }

    public static ControlPlaneDtos.StudentGroupResponse mapGroup(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.StudentGroupResponse(
                getUuid(rs, "id"),
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("academic_term"),
                rs.getString("status"),
                getUuid(rs, "created_by_user_id"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"),
                rs.getLong("active_member_count"));
    }

    public static ControlPlaneDtos.StudentGroupMemberResponse mapGroupMember(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.StudentGroupMemberResponse(
                getUuid(rs, "id"),
                getUuid(rs, "group_id"),
                getUuid(rs, "student_user_id"),
                rs.getString("status"),
                getUuid(rs, "added_by_user_id"),
                toInstant(rs, "added_at"),
                toInstant(rs, "removed_at"));
    }

    public static ControlPlaneDtos.OfferingGroupMappingResponse mapGroupMapping(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.OfferingGroupMappingResponse(
                getUuid(rs, "id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "group_id"),
                rs.getString("group_code"),
                rs.getString("group_name"),
                rs.getString("status"),
                getUuid(rs, "mapped_by_user_id"),
                toInstant(rs, "mapped_at"),
                toInstant(rs, "unmapped_at"));
    }

    public static ControlPlaneDtos.EnrollmentResponse mapEnrollment(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.EnrollmentResponse(
                getUuid(rs, "id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "course_id"),
                getUuid(rs, "student_user_id"),
                rs.getString("status"),
                toInstant(rs, "enrolled_at"),
                toInstant(rs, "ended_at"),
                rs.getString("ended_reason"),
                rs.getBoolean("has_direct_source"),
                rs.getLong("active_group_source_count"));
    }

    public static ControlPlaneDtos.EnrollmentTransferResponse mapTransfer(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.EnrollmentTransferResponse(
                getUuid(rs, "id"),
                getUuid(rs, "course_id"),
                getUuid(rs, "student_user_id"),
                getUuid(rs, "from_offering_id"),
                getUuid(rs, "to_offering_id"),
                getUuid(rs, "from_enrollment_id"),
                getUuid(rs, "to_enrollment_id"),
                getUuid(rs, "initiated_by_user_id"),
                rs.getString("reason"),
                toInstant(rs, "created_at"));
    }

    public static ControlPlaneDtos.DeadlineResponse mapDeadline(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.DeadlineResponse(
                getUuid(rs, "id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "offering_version_id"),
                getUuid(rs, "course_version_id"),
                getUuid(rs, "chapter_id"),
                rs.getInt("chapter_order"),
                rs.getString("chapter_title"),
                toInstant(rs, "due_at"),
                rs.getBoolean("block_after_deadline"),
                getUuid(rs, "updated_by_user_id"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    public static ControlPlaneDtos.DeadlineHistoryResponse mapDeadlineHistory(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.DeadlineHistoryResponse(
                getUuid(rs, "id"),
                getUuid(rs, "chapter_deadline_id"),
                toInstant(rs, "previous_due_at"),
                toInstant(rs, "new_due_at"),
                (Boolean) rs.getObject("previous_block_after_deadline"),
                rs.getBoolean("new_block_after_deadline"),
                rs.getString("change_reason"),
                getUuid(rs, "changed_by_user_id"),
                toInstant(rs, "changed_at"));
    }

    public static ControlPlaneDtos.AttemptAdjustmentResponse mapAttemptAdjustment(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.AttemptAdjustmentResponse(
                getUuid(rs, "id"),
                getUuid(rs, "attempt_id"),
                rs.getInt("previous_score_percent"),
                rs.getInt("new_score_percent"),
                rs.getBoolean("previous_passed"),
                rs.getBoolean("new_passed"),
                rs.getString("adjustment_reason"),
                getUuid(rs, "adjusted_by_admin_user_id"),
                toInstant(rs, "adjusted_at"));
    }

    public static ControlPlaneDtos.StudentUnlockProgressResponse mapUnlock(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.StudentUnlockProgressResponse(
                getUuid(rs, "id"),
                getUuid(rs, "enrollment_id"),
                getUuid(rs, "student_user_id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "offering_version_id"),
                getUuid(rs, "course_version_id"),
                getUuid(rs, "chapter_id"),
                getUuid(rs, "chapter_lineage_id"),
                rs.getString("unlock_reason"),
                toInstant(rs, "unlocked_at"));
    }

    public static ControlPlaneDtos.AttemptMonitoringResponse mapAttemptMonitoring(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.AttemptMonitoringResponse(
                getUuid(rs, "id"),
                getUuid(rs, "assessment_id"),
                getUuid(rs, "chapter_id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "offering_version_id"),
                getUuid(rs, "enrollment_id"),
                getUuid(rs, "student_user_id"),
                rs.getString("status"),
                rs.getBigDecimal("raw_score"),
                rs.getBigDecimal("max_score"),
                rs.getInt("score_percent"),
                rs.getBoolean("passed"),
                (Integer) rs.getObject("adjusted_score_percent"),
                (Boolean) rs.getObject("adjusted_passed"),
                toInstant(rs, "started_at"),
                toInstant(rs, "submitted_at"));
    }

    public static ControlPlaneDtos.CodingSubmissionMonitoringResponse mapCodingMonitoring(ResultSet rs) throws SQLException {
        return new ControlPlaneDtos.CodingSubmissionMonitoringResponse(
                getUuid(rs, "id"),
                getUuid(rs, "problem_id"),
                getUuid(rs, "assessment_id"),
                getUuid(rs, "student_user_id"),
                getUuid(rs, "offering_id"),
                getUuid(rs, "offering_version_id"),
                getUuid(rs, "enrollment_id"),
                rs.getString("file_name"),
                rs.getString("status"),
                rs.getInt("passed_count"),
                rs.getInt("total_count"),
                rs.getInt("score_percent"),
                rs.getBoolean("passed"),
                toInstant(rs, "submitted_at"),
                toInstant(rs, "started_at"),
                toInstant(rs, "completed_at"));
    }
}
