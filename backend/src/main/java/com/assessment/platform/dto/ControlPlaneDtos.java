package com.assessment.platform.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ControlPlaneDtos {

    private ControlPlaneDtos() {
    }

    public record CreateOfferingRequest(
            @NotNull UUID courseVersionId,
            @NotBlank @Size(max = 255) String title,
            @NotBlank @Size(max = 100) String academicTerm,
            UUID facultyUserId) {
        public CreateOfferingRequest {
            title = title != null ? title.trim() : null;
            academicTerm = academicTerm != null ? academicTerm.trim() : null;
        }
    }

    public record FacultyCreateOfferingRequest(
            @NotNull UUID courseVersionId,
            @NotBlank @Size(max = 255) String title,
            @NotBlank @Size(max = 100) String academicTerm) {
        public FacultyCreateOfferingRequest {
            title = title != null ? title.trim() : null;
            academicTerm = academicTerm != null ? academicTerm.trim() : null;
        }
    }

    public record UpdateOfferingRequest(
            @NotBlank @Size(max = 255) String title,
            @NotBlank @Size(max = 100) String academicTerm,
            @NotBlank @Size(max = 20) String status) {
        public UpdateOfferingRequest {
            title = title != null ? title.trim() : null;
            academicTerm = academicTerm != null ? academicTerm.trim() : null;
            status = status != null ? status.trim().toUpperCase() : null;
        }
    }

    public record UpgradeOfferingVersionRequest(
            @NotNull UUID targetCourseVersionId) {
    }

    public record AssignOfferingFacultyRequest(
            @NotNull UUID facultyUserId,
            @Size(max = 30) String assignmentRole) {
        public AssignOfferingFacultyRequest {
            assignmentRole = assignmentRole != null && !assignmentRole.isBlank()
                    ? assignmentRole.trim().toUpperCase()
                    : "PRIMARY_INSTRUCTOR";
        }
    }

    public record OfferingVersionHistoryResponse(
            UUID id,
            UUID offeringId,
            UUID courseId,
            UUID courseVersionId,
            int versionNumber,
            String versionTitle,
            int assignmentSequence,
            String status,
            UUID assignedByUserId,
            Instant assignedAt,
            Instant supersededAt) {
    }

    public record OfferingFacultyAssignmentResponse(
            UUID id,
            UUID offeringId,
            UUID facultyUserId,
            String assignmentRole,
            String assignmentSource,
            String status,
            UUID assignedByUserId,
            Instant createdAt,
            Instant removedAt,
            String facultyIdentifier,
            String facultyName) {
        public OfferingFacultyAssignmentResponse(
                UUID id,
                UUID offeringId,
                UUID facultyUserId,
                String assignmentRole,
                String assignmentSource,
                String status,
                UUID assignedByUserId,
                Instant createdAt,
                Instant removedAt) {
            this(id, offeringId, facultyUserId, assignmentRole, assignmentSource, status,
                    assignedByUserId, createdAt, removedAt, null, null);
        }

        public OfferingFacultyAssignmentResponse withFacultyInfo(String facultyIdentifier, String facultyName) {
            return new OfferingFacultyAssignmentResponse(
                    id, offeringId, facultyUserId, assignmentRole, assignmentSource, status,
                    assignedByUserId, createdAt, removedAt, facultyIdentifier, facultyName);
        }
    }

    public record OfferingResponse(
            UUID id,
            UUID courseId,
            String courseCode,
            String courseTitle,
            UUID currentOfferingVersionId,
            UUID currentCourseVersionId,
            Integer currentVersionNumber,
            String title,
            String academicTerm,
            UUID createdByUserId,
            String createdByRole,
            String status,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record CreateStudentGroupRequest(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 255) String name,
            @Size(max = 100) String academicTerm) {
        public CreateStudentGroupRequest {
            code = code != null ? code.trim() : null;
            name = name != null ? name.trim() : null;
            academicTerm = academicTerm != null && !academicTerm.isBlank() ? academicTerm.trim() : null;
        }
    }

    public record UpdateStudentGroupRequest(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 100) String academicTerm,
            @NotBlank @Size(max = 20) String status) {
        public UpdateStudentGroupRequest {
            name = name != null ? name.trim() : null;
            academicTerm = academicTerm != null && !academicTerm.isBlank() ? academicTerm.trim() : null;
            status = status != null ? status.trim().toUpperCase() : null;
        }
    }

    public record StudentGroupResponse(
            UUID id,
            String code,
            String name,
            String academicTerm,
            String status,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt,
            long activeMemberCount) {
    }

    public record GroupMemberRequest(
            @NotNull UUID studentUserId) {
    }

    public record StudentGroupMemberResponse(
            UUID id,
            UUID groupId,
            UUID studentUserId,
            String status,
            UUID addedByUserId,
            Instant addedAt,
            Instant removedAt,
            String studentRegistrationNumber) {
        public StudentGroupMemberResponse(
                UUID id,
                UUID groupId,
                UUID studentUserId,
                String status,
                UUID addedByUserId,
                Instant addedAt,
                Instant removedAt) {
            this(id, groupId, studentUserId, status, addedByUserId, addedAt, removedAt, null);
        }

        public StudentGroupMemberResponse withStudentRegistrationNumber(String registrationNumber) {
            return new StudentGroupMemberResponse(
                    id, groupId, studentUserId, status, addedByUserId, addedAt, removedAt, registrationNumber);
        }
    }

    public record MapGroupToOfferingRequest(
            @NotNull UUID groupId) {
    }

    public record OfferingGroupMappingResponse(
            UUID id,
            UUID offeringId,
            UUID groupId,
            String groupCode,
            String groupName,
            String status,
            UUID mappedByUserId,
            Instant mappedAt,
            Instant unmappedAt) {
    }

    public record DirectEnrollRequest(
            UUID studentUserId,
            @Size(max = 64) String registrationNumber) {
        public DirectEnrollRequest(UUID studentUserId) {
            this(studentUserId, null);
        }
    }

    public record DropEnrollmentRequest(
            @Size(max = 255) String reason) {
    }

    public record EnrollmentResponse(
            UUID id,
            UUID offeringId,
            UUID courseId,
            UUID studentUserId,
            String status,
            Instant enrolledAt,
            Instant endedAt,
            String endedReason,
            boolean hasDirectSource,
            long activeGroupSourceCount,
            String studentRegistrationNumber) {
        public EnrollmentResponse(
                UUID id,
                UUID offeringId,
                UUID courseId,
                UUID studentUserId,
                String status,
                Instant enrolledAt,
                Instant endedAt,
                String endedReason,
                boolean hasDirectSource,
                long activeGroupSourceCount) {
            this(id, offeringId, courseId, studentUserId, status, enrolledAt, endedAt, endedReason,
                    hasDirectSource, activeGroupSourceCount, null);
        }

        public EnrollmentResponse withStudentRegistrationNumber(String registrationNumber) {
            return new EnrollmentResponse(
                    id, offeringId, courseId, studentUserId, status, enrolledAt, endedAt, endedReason,
                    hasDirectSource, activeGroupSourceCount, registrationNumber);
        }
    }

    public record TransferEnrollmentRequest(
            UUID studentUserId,
            @Size(max = 64) String registrationNumber,
            @NotNull UUID fromOfferingId,
            @NotNull UUID toOfferingId,
            @Size(max = 500) String reason) {
        public TransferEnrollmentRequest(
                UUID studentUserId,
                UUID fromOfferingId,
                UUID toOfferingId,
                String reason) {
            this(studentUserId, null, fromOfferingId, toOfferingId, reason);
        }
    }

    public record EnrollmentTransferResponse(
            UUID id,
            UUID courseId,
            UUID studentUserId,
            UUID fromOfferingId,
            UUID toOfferingId,
            UUID fromEnrollmentId,
            UUID toEnrollmentId,
            UUID initiatedByUserId,
            String reason,
            Instant createdAt) {
    }

    public record UpsertDeadlineRequest(
            @NotNull UUID chapterId,
            @NotNull Instant dueAt,
            @NotNull Boolean blockAfterDeadline,
            @Size(max = 500) String changeReason) {
    }

    public record DeadlineHistoryResponse(
            UUID id,
            UUID chapterDeadlineId,
            Instant previousDueAt,
            Instant newDueAt,
            Boolean previousBlockAfterDeadline,
            boolean newBlockAfterDeadline,
            String changeReason,
            UUID changedByUserId,
            Instant changedAt) {
    }

    public record DeadlineResponse(
            UUID id,
            UUID offeringId,
            UUID offeringVersionId,
            UUID courseVersionId,
            UUID chapterId,
            int chapterOrder,
            String chapterTitle,
            Instant dueAt,
            boolean blockAfterDeadline,
            UUID updatedByUserId,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record AttemptAdjustmentRequest(
            @NotNull @Min(0) @Max(100) Integer newScorePercent,
            @NotNull Boolean newPassed,
            @NotBlank @Size(max = 500) String adjustmentReason) {
        public AttemptAdjustmentRequest {
            adjustmentReason = adjustmentReason != null ? adjustmentReason.trim() : null;
        }
    }

    public record AttemptAdjustmentResponse(
            UUID id,
            UUID attemptId,
            int previousScorePercent,
            int newScorePercent,
            boolean previousPassed,
            boolean newPassed,
            String adjustmentReason,
            UUID adjustedByAdminUserId,
            Instant adjustedAt) {
    }

    public record AdminAttemptLookupResponse(
            UUID id,
            String studentRegistrationNumber,
            String studentName,
            String courseCode,
            String offeringTitle,
            String chapterTitle,
            String assessmentTitle,
            int scorePercent,
            boolean passed,
            Instant submittedAt) {
    }

    public record StudentUnlockProgressResponse(
            UUID id,
            UUID enrollmentId,
            UUID studentUserId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID courseVersionId,
            UUID chapterId,
            UUID chapterLineageId,
            String unlockReason,
            Instant unlockedAt) {
    }

    public record AttemptMonitoringResponse(
            UUID id,
            UUID assessmentId,
            UUID chapterId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            UUID studentUserId,
            String status,
            BigDecimal rawScore,
            BigDecimal maxScore,
            int scorePercent,
            boolean passed,
            Integer adjustedScorePercent,
            Boolean adjustedPassed,
            Instant startedAt,
            Instant submittedAt,
            String studentRegistrationNumber) {
        public AttemptMonitoringResponse(
                UUID id,
                UUID assessmentId,
                UUID chapterId,
                UUID offeringId,
                UUID offeringVersionId,
                UUID enrollmentId,
                UUID studentUserId,
                String status,
                BigDecimal rawScore,
                BigDecimal maxScore,
                int scorePercent,
                boolean passed,
                Integer adjustedScorePercent,
                Boolean adjustedPassed,
                Instant startedAt,
                Instant submittedAt) {
            this(id, assessmentId, chapterId, offeringId, offeringVersionId, enrollmentId, studentUserId,
                    status, rawScore, maxScore, scorePercent, passed, adjustedScorePercent, adjustedPassed,
                    startedAt, submittedAt, null);
        }

        public AttemptMonitoringResponse withStudentRegistrationNumber(String registrationNumber) {
            return new AttemptMonitoringResponse(
                    id, assessmentId, chapterId, offeringId, offeringVersionId, enrollmentId, studentUserId,
                    status, rawScore, maxScore, scorePercent, passed, adjustedScorePercent, adjustedPassed,
                    startedAt, submittedAt, registrationNumber);
        }
    }

    public record CodingSubmissionMonitoringResponse(
            UUID id,
            UUID problemId,
            UUID assessmentId,
            UUID studentUserId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            String fileName,
            String status,
            int passedCount,
            int totalCount,
            int scorePercent,
            boolean passed,
            Instant submittedAt,
            Instant startedAt,
            Instant completedAt,
            String studentRegistrationNumber) {
        public CodingSubmissionMonitoringResponse(
                UUID id,
                UUID problemId,
                UUID assessmentId,
                UUID studentUserId,
                UUID offeringId,
                UUID offeringVersionId,
                UUID enrollmentId,
                String fileName,
                String status,
                int passedCount,
                int totalCount,
                int scorePercent,
                boolean passed,
                Instant submittedAt,
                Instant startedAt,
                Instant completedAt) {
            this(id, problemId, assessmentId, studentUserId, offeringId, offeringVersionId, enrollmentId,
                    fileName, status, passedCount, totalCount, scorePercent, passed,
                    submittedAt, startedAt, completedAt, null);
        }

        public CodingSubmissionMonitoringResponse withStudentRegistrationNumber(String registrationNumber) {
            return new CodingSubmissionMonitoringResponse(
                    id, problemId, assessmentId, studentUserId, offeringId, offeringVersionId, enrollmentId,
                    fileName, status, passedCount, totalCount, scorePercent, passed,
                    submittedAt, startedAt, completedAt, registrationNumber);
        }
    }

    public record OfferingProgressResponse(
            OfferingResponse offering,
            List<EnrollmentResponse> enrollments,
            List<StudentUnlockProgressResponse> unlocks,
            List<AttemptMonitoringResponse> quizAttempts,
            List<CodingSubmissionMonitoringResponse> codingSubmissions) {
    }
}
