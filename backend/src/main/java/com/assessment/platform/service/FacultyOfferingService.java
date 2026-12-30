package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminOfferingAndGroupJdbcRepository;
import com.assessment.platform.repository.FacultyCourseJdbcRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Orchestrates all Faculty Control Plane & Scoped Draft Edit workflows strictly
 * through {@link ActorDbContextExecutor} (i.e. {@code assessment_faculty} pool with
 * transaction-scoped HMAC identity binding and authoritative PostgreSQL RLS).
 */
@Service
public class FacultyOfferingService {

    private final ObjectProvider<ActorDbContextExecutor> actorDbContextExecutorProvider;
    private final FacultyCourseJdbcRepository repository;
    private final AuditService auditService;
    private JdbcTemplate adminJdbcTemplate;

    public FacultyOfferingService(
            ObjectProvider<ActorDbContextExecutor> actorDbContextExecutorProvider,
            FacultyCourseJdbcRepository repository,
            AuditService auditService) {
        this.actorDbContextExecutorProvider = actorDbContextExecutorProvider;
        this.repository = repository;
        this.auditService = auditService;
    }

    @Autowired(required = false)
    public void setAdminJdbcTemplate(@Qualifier("jdbcTemplate") JdbcTemplate adminJdbcTemplate) {
        this.adminJdbcTemplate = adminJdbcTemplate;
    }

    private ActorDbContextExecutor requireExecutor() {
        ActorDbContextExecutor executor = actorDbContextExecutorProvider.getIfAvailable();
        if (executor == null) {
            throw new IllegalStateException("Faculty database pool is not enabled in current profile.");
        }
        return executor;
    }

    public List<CourseStudioDtos.CourseSummaryResponse> listVisibleCourses(
            PlatformUserDetails principal, HttpSession session) {
        return requireExecutor().inFacultyReadTx(principal, session, repository::listVisibleCourses);
    }

    public List<CourseStudioDtos.CourseVersionResponse> listVisibleVersions(
            PlatformUserDetails principal, HttpSession session, UUID courseId) {
        return requireExecutor().inFacultyReadTx(principal, session,
                jdbc -> repository.listVisibleVersions(jdbc, courseId));
    }

    public CourseStudioDtos.CourseVersionPreviewResponse getVersionPreview(
            PlatformUserDetails principal, HttpSession session, UUID versionId) {
        CourseStudioDtos.CourseVersionPreviewResponse preview = requireExecutor().inFacultyReadTx(
                principal, session, jdbc -> repository.loadVersionPreview(jdbc, versionId));
        if (preview == null) {
            throw new ResourceNotFoundException("Published or permitted course version not found.");
        }
        return preview;
    }

    public List<CourseStudioDtos.EditPermissionResponse> listMyEditPermissions(
            PlatformUserDetails principal, HttpSession session) {
        return requireExecutor().inFacultyReadTx(principal, session, repository::listMyEditPermissions);
    }

    public CourseStudioDtos.CourseVersionResponse updatePermittedDraftVersion(
            PlatformUserDetails principal,
            HttpSession session,
            UUID versionId,
            CourseStudioDtos.UpdateCourseVersionRequest request,
            String ipAddress) {
        CourseStudioDtos.CourseVersionResponse updated = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            int count = repository.updateDraftVersionMetadata(jdbc, versionId, request.title(), request.description());
            if (count == 0) {
                throw new AccessDeniedException(
                        "Cannot edit version: permission missing/expired/revoked or version is not DRAFT.");
            }
            return repository.findVisibleVersion(jdbc, versionId)
                    .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.COURSE_VERSION_UPDATED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("role", "FACULTY"),
                ipAddress);
        return updated;
    }

    public CourseStudioDtos.ChapterResponse createPermittedDraftChapter(
            PlatformUserDetails principal,
            HttpSession session,
            UUID versionId,
            CourseStudioDtos.CreateChapterRequest request,
            String ipAddress) {
        UUID lineageId = request.lineageId() != null ? request.lineageId() : UUID.randomUUID();
        CourseStudioDtos.ChapterResponse created = requireExecutor().inFacultyWriteTx(principal, session,
                jdbc -> repository.insertDraftChapter(
                        jdbc, versionId, lineageId, request.chapterOrder(), request.title(), request.summary()));

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                created.id().toString(),
                Map.of("operation", "FACULTY_CREATE", "courseVersionId", versionId.toString()),
                ipAddress);
        return created;
    }

    public CourseStudioDtos.ChapterResponse updatePermittedDraftChapter(
            PlatformUserDetails principal,
            HttpSession session,
            UUID chapterId,
            CourseStudioDtos.UpdateChapterRequest request,
            String ipAddress) {
        CourseStudioDtos.ChapterResponse updated = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            int count = repository.updateDraftChapter(jdbc, chapterId, request.title(), request.summary());
            if (count == 0) {
                throw new AccessDeniedException(
                        "Cannot edit chapter: permission missing/expired/revoked or version is not DRAFT.");
            }
            return repository.findChapter(jdbc, chapterId)
                    .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of("operation", "FACULTY_UPDATE"),
                ipAddress);
        return updated;
    }

    public void deletePermittedDraftChapter(
            PlatformUserDetails principal, HttpSession session, UUID chapterId, String ipAddress) {
        requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            int count = repository.deleteDraftChapter(jdbc, chapterId);
            if (count == 0) {
                throw new AccessDeniedException(
                        "Cannot delete chapter: permission missing/expired/revoked or version is not DRAFT.");
            }
            return null;
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "CHAPTER",
                chapterId.toString(),
                Map.of("operation", "FACULTY_DELETE"),
                ipAddress);
    }

    public List<CourseStudioDtos.ChapterResponse> reorderPermittedDraftChapters(
            PlatformUserDetails principal,
            HttpSession session,
            UUID versionId,
            CourseStudioDtos.ReorderRequest request,
            String ipAddress) {
        List<CourseStudioDtos.ChapterResponse> result = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            CourseStudioDtos.CourseVersionResponse version = repository.findVisibleVersion(jdbc, versionId)
                    .orElseThrow(() -> new AccessDeniedException(
                            "Cannot reorder chapters without active DRAFT edit permission."));
            StudioValidationSupport.requireDraftVersion(version);
            List<UUID> existingIds = repository.listChapters(jdbc, versionId).stream()
                    .map(CourseStudioDtos.ChapterResponse::id)
                    .toList();
            StudioValidationSupport.validateReorderIds(existingIds, request.orderedIds(), "chapter");
            int touched = repository.reorderDraftChapters(jdbc, versionId, request.orderedIds());
            if (touched == 0) {
                throw new AccessDeniedException("Cannot reorder chapters without active DRAFT edit permission.");
            }
            return repository.listChapters(jdbc, versionId);
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "COURSE_VERSION",
                versionId.toString(),
                Map.of("operation", "FACULTY_REORDER_CHAPTERS"),
                ipAddress);
        return result;
    }

    public CourseStudioDtos.LessonResponse createPermittedDraftLesson(
            PlatformUserDetails principal,
            HttpSession session,
            UUID chapterId,
            CourseStudioDtos.CreateLessonRequest request,
            String ipAddress) {
        CourseStudioDtos.LessonResponse created = requireExecutor().inFacultyWriteTx(principal, session,
                jdbc -> repository.insertDraftLesson(
                        jdbc, chapterId, request.lessonOrder(), request.title(), request.contentMarkdown()));
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "LESSON",
                created.id().toString(),
                Map.of("operation", "FACULTY_CREATE", "chapterId", chapterId.toString()),
                ipAddress);
        return created;
    }

    public CourseStudioDtos.LessonResponse updatePermittedDraftLesson(
            PlatformUserDetails principal,
            HttpSession session,
            UUID lessonId,
            CourseStudioDtos.UpdateLessonRequest request,
            String ipAddress) {
        CourseStudioDtos.LessonResponse updated = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            int count = repository.updateDraftLesson(jdbc, lessonId, request.title(), request.contentMarkdown());
            if (count == 0) {
                throw new AccessDeniedException("Cannot edit lesson without active DRAFT edit permission.");
            }
            return repository.findLesson(jdbc, lessonId)
                    .orElseThrow(() -> new ResourceNotFoundException("Lesson not found."));
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "LESSON",
                lessonId.toString(),
                Map.of("operation", "FACULTY_UPDATE"),
                ipAddress);
        return updated;
    }

    public void deletePermittedDraftLesson(
            PlatformUserDetails principal, HttpSession session, UUID lessonId, String ipAddress) {
        requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            int count = repository.deleteDraftLesson(jdbc, lessonId);
            if (count == 0) {
                throw new AccessDeniedException("Cannot delete lesson without active DRAFT edit permission.");
            }
            return null;
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "LESSON",
                lessonId.toString(),
                Map.of("operation", "FACULTY_DELETE"),
                ipAddress);
    }

    public CourseStudioDtos.MaterialResponse createPermittedDraftMaterial(
            PlatformUserDetails principal,
            HttpSession session,
            UUID lessonId,
            CourseStudioDtos.CreateMaterialRequest request,
            String ipAddress) {
        StudioValidationSupport.validateMaterial(request.materialType(), request.contentUrl(), request.contentText());
        CourseStudioDtos.MaterialResponse created = requireExecutor().inFacultyWriteTx(principal, session,
                jdbc -> repository.insertDraftMaterial(
                        jdbc, lessonId, request.materialOrder(), request.materialType(),
                        request.title(), request.contentUrl(), request.contentText()));
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CURRICULUM_UPDATED,
                "LEARNING_MATERIAL",
                created.id().toString(),
                Map.of("operation", "FACULTY_CREATE"),
                ipAddress);
        return created;
    }

    public CourseStudioDtos.AssessmentResponse createPermittedDraftAssessment(
            PlatformUserDetails principal,
            HttpSession session,
            UUID chapterId,
            CourseStudioDtos.CreateAssessmentRequest request,
            String ipAddress) {
        String type = request.assessmentType();
        if (!"QUIZ".equals(type) && !"CODING".equals(type)) {
            throw new InvalidOperationException("Assessment type must be QUIZ or CODING.");
        }
        if ("CODING".equals(type) && request.codingProblem() == null) {
            throw new InvalidOperationException("CODING assessment requires codingProblem metadata.");
        }
        if ("QUIZ".equals(type) && request.codingProblem() != null) {
            throw new InvalidOperationException("QUIZ assessment cannot attach a codingProblem.");
        }

        CourseStudioDtos.AssessmentResponse created = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            CourseStudioDtos.ChapterResponse chapter = repository.findChapter(jdbc, chapterId)
                    .orElseThrow(() -> new AccessDeniedException("Chapter not found or outside Faculty edit scope."));
            return repository.insertDraftAssessment(
                    jdbc,
                    chapter.courseVersionId(),
                    chapterId,
                    type,
                    request.title(),
                    request.instructionsMarkdown(),
                    request.passingScorePercent(),
                    request.isRequired() == null || request.isRequired(),
                    request.isActive() == null || request.isActive(),
                    request.codingProblem(),
                    principal.getUserId());
        });
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT",
                created.id().toString(),
                Map.of("operation", "FACULTY_CREATE", "assessmentType", type),
                ipAddress);
        return created;
    }

    public CourseStudioDtos.QuestionResponse createPermittedDraftQuestion(
            PlatformUserDetails principal,
            HttpSession session,
            UUID assessmentId,
            CourseStudioDtos.CreateQuestionRequest request,
            String ipAddress) {
        StudioValidationSupport.validateQuestionPayload(request.questionType(), request.options());
        CourseStudioDtos.QuestionResponse created = requireExecutor().inFacultyWriteTx(principal, session,
                jdbc -> repository.insertDraftQuestion(jdbc, assessmentId, request));
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT_QUESTION",
                created.id().toString(),
                Map.of("operation", "FACULTY_CREATE"),
                ipAddress);
        return created;
    }

    public CourseStudioDtos.CodingTestCaseResponse createPermittedDraftTestCase(
            PlatformUserDetails principal,
            HttpSession session,
            UUID problemId,
            CourseStudioDtos.UpsertCodingTestCaseRequest request,
            String ipAddress) {
        CourseStudioDtos.CodingTestCaseResponse created = requireExecutor().inFacultyWriteTx(principal, session,
                jdbc -> repository.insertDraftTestCase(jdbc, problemId, request));
        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.ASSESSMENT_UPDATED,
                "CODING_TEST_CASE",
                created.id().toString(),
                Map.of("operation", "FACULTY_CREATE"),
                ipAddress);
        return created;
    }

    public List<ControlPlaneDtos.OfferingResponse> listAuthorizedOfferings(
            PlatformUserDetails principal, HttpSession session) {
        return requireExecutor().inFacultyReadTx(principal, session, repository::listAuthorizedOfferings);
    }

    public ControlPlaneDtos.OfferingResponse getAuthorizedOffering(
            PlatformUserDetails principal, HttpSession session, UUID offeringId) {
        return requireExecutor().inFacultyReadTx(principal, session,
                jdbc -> repository.findAuthorizedOffering(jdbc, offeringId))
                .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
    }

    public ControlPlaneDtos.OfferingResponse createOffering(
            PlatformUserDetails principal,
            HttpSession session,
            ControlPlaneDtos.FacultyCreateOfferingRequest request) {
        // security_internal.fn_create_faculty_offering writes FACULTY_OFFERING_CREATED audit inside DB TX
        return requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            UUID offeringId = repository.callFnCreateFacultyOffering(
                    jdbc, request.courseVersionId(), request.title(), request.academicTerm());
            return repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new IllegalStateException("Created offering could not be loaded under RLS."));
        });
    }

    public List<ControlPlaneDtos.OfferingVersionHistoryResponse> listOfferingVersions(
            PlatformUserDetails principal, HttpSession session, UUID offeringId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.listOfferingVersions(jdbc, offeringId);
        });
    }

    public ControlPlaneDtos.OfferingVersionHistoryResponse upgradeOfferingVersion(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            ControlPlaneDtos.UpgradeOfferingVersionRequest request) {
        // V4 security_internal.fn_upgrade_faculty_offering enforces assignment, PUBLISHED target, sequence, and audit
        return requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            UUID newCovId = repository.callFnUpgradeFacultyOffering(jdbc, offeringId, request.targetCourseVersionId());
            return repository.listOfferingVersions(jdbc, offeringId).stream()
                    .filter(v -> v.id().equals(newCovId))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Upgraded offering version missing."));
        });
    }

    public List<ControlPlaneDtos.StudentGroupResponse> listActiveGroups(
            PlatformUserDetails principal, HttpSession session) {
        return requireExecutor().inFacultyReadTx(principal, session, repository::listActiveGroupsForSelection);
    }

    public List<ControlPlaneDtos.OfferingGroupMappingResponse> listOfferingGroupMappings(
            PlatformUserDetails principal, HttpSession session, UUID offeringId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.listOfferingGroupMappings(jdbc, offeringId);
        });
    }

    public List<ControlPlaneDtos.StudentGroupMemberResponse> listMappedGroupMembers(
            PlatformUserDetails principal, HttpSession session, UUID offeringId, UUID groupId) {
        List<ControlPlaneDtos.StudentGroupMemberResponse> rows = requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            boolean mapped = repository.listOfferingGroupMappings(jdbc, offeringId).stream()
                    .anyMatch(m -> m.groupId().equals(groupId) && "ACTIVE".equals(m.status()));
            if (!mapped) {
                throw new AccessDeniedException("Group is not actively mapped to this authorized offering.");
            }
            return repository.listMappedGroupMembers(jdbc, groupId);
        });
        return enrichGroupMembersWithRegistrationNumbers(rows);
    }

    public ControlPlaneDtos.OfferingGroupMappingResponse mapGroupToOffering(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            ControlPlaneDtos.MapGroupToOfferingRequest request,
            String ipAddress) {
        ControlPlaneDtos.OfferingGroupMappingResponse mapping = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            ControlPlaneDtos.OfferingResponse offering = repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            if (!"ACTIVE".equals(offering.status())) {
                throw new InvalidOperationException("Groups can only be mapped to ACTIVE offerings.");
            }
            return repository.mapGroupToOfferingAndSync(
                    jdbc, offeringId, offering.courseId(), request.groupId(), principal.getUserId());
        });

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.OFFERING_GROUP_MAPPED,
                "COURSE_OFFERING_GROUP_MAPPING",
                mapping.id().toString(),
                Map.of("offeringId", offeringId.toString(), "groupId", request.groupId().toString(), "role", "FACULTY"),
                ipAddress);
        return mapping;
    }

    public void unmapGroupFromOffering(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID groupId,
            String ipAddress) {
        requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            int updated = repository.unmapGroupFromOfferingAndSync(jdbc, offeringId, groupId);
            if (updated == 0) {
                throw new ResourceNotFoundException("Active group mapping not found on this offering.");
            }
            return null;
        });

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.OFFERING_GROUP_UNMAPPED,
                "COURSE_OFFERING",
                offeringId.toString(),
                Map.of("groupId", groupId.toString(), "role", "FACULTY"),
                ipAddress);
    }

    public List<ControlPlaneDtos.EnrollmentResponse> listEnrollments(
            PlatformUserDetails principal, HttpSession session, UUID offeringId) {
        List<ControlPlaneDtos.EnrollmentResponse> rows = requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.listEnrollments(jdbc, offeringId);
        });
        return enrichWithRegistrationNumbers(rows);
    }

    public ControlPlaneDtos.EnrollmentResponse enrollStudentDirect(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            ControlPlaneDtos.DirectEnrollRequest request,
            String ipAddress) {
        UUID resolvedStudentId = resolveStudentUserId(request.studentUserId(), request.registrationNumber());
        ControlPlaneDtos.EnrollmentResponse enrolled = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            ControlPlaneDtos.OfferingResponse offering = repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            if (!"ACTIVE".equals(offering.status())) {
                throw new InvalidOperationException("Cannot enroll students into an archived offering.");
            }
            return repository.upsertEnrollmentWithSource(
                    jdbc, offeringId, offering.courseId(), resolvedStudentId,
                    "DIRECT", null, principal.getUserId());
        });

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.ENROLLMENT_CREATED,
                "COURSE_OFFERING_ENROLLMENT",
                enrolled.id().toString(),
                Map.of("offeringId", offeringId.toString(), "studentUserId", resolvedStudentId.toString(), "role", "FACULTY"),
                ipAddress);
        return enrichWithRegistrationNumbers(List.of(enrolled)).get(0);
    }

    public ControlPlaneDtos.EnrollmentResponse dropEnrollment(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            UUID enrollmentId,
            ControlPlaneDtos.DropEnrollmentRequest request,
            String ipAddress) {
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "FACULTY_DROPPED"
                : request.reason();
        ControlPlaneDtos.EnrollmentResponse dropped = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.dropEnrollment(jdbc, offeringId, enrollmentId, reason)
                    .orElseThrow(() -> new ResourceNotFoundException("Active enrollment not found on offering."));
        });

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.ENROLLMENT_DROPPED,
                "COURSE_OFFERING_ENROLLMENT",
                enrollmentId.toString(),
                Map.of("offeringId", offeringId.toString(), "role", "FACULTY"),
                ipAddress);
        return dropped;
    }

    public ControlPlaneDtos.EnrollmentTransferResponse transferJointOfferingStudent(
            PlatformUserDetails principal,
            HttpSession session,
            ControlPlaneDtos.TransferEnrollmentRequest request,
            String ipAddress) {
        if (request.fromOfferingId().equals(request.toOfferingId())) {
            throw new InvalidOperationException("Source and destination offerings must differ.");
        }
        UUID resolvedStudentId = resolveStudentUserId(request.studentUserId(), request.registrationNumber());
        ControlPlaneDtos.EnrollmentTransferResponse transfer = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            ControlPlaneDtos.OfferingResponse fromOff = repository.findAuthorizedOffering(jdbc, request.fromOfferingId())
                    .orElseThrow(() -> new AccessDeniedException("Source offering not found or not assigned to caller."));
            ControlPlaneDtos.OfferingResponse toOff = repository.findAuthorizedOffering(jdbc, request.toOfferingId())
                    .orElseThrow(() -> new AccessDeniedException("Destination offering not found or not assigned to caller."));
            if (!fromOff.courseId().equals(toOff.courseId())) {
                throw new InvalidOperationException("Transfers must target an offering of the same master course.");
            }
            if (!"ACTIVE".equals(toOff.status())) {
                throw new InvalidOperationException("Destination offering must be ACTIVE.");
            }
            ControlPlaneDtos.EnrollmentTransferResponse created = repository.initiateJointTransfer(
                    jdbc, resolvedStudentId, request.fromOfferingId(), request.toOfferingId(),
                    fromOff.courseId(), principal.getUserId(), request.reason());
            if (created == null) {
                throw new ResourceNotFoundException("Active source enrollment not found.");
            }
            return created;
        });

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.ENROLLMENT_TRANSFERRED,
                "COURSE_OFFERING_TRANSFER",
                transfer.id().toString(),
                Map.of("fromOfferingId", request.fromOfferingId().toString(), "toOfferingId", request.toOfferingId().toString(), "role", "FACULTY"),
                ipAddress);
        return transfer;
    }

    private UUID resolveStudentUserId(UUID studentUserId, String registrationNumber) {
        if (registrationNumber != null && !registrationNumber.isBlank()) {
            if (adminJdbcTemplate == null) {
                throw new IllegalStateException("Student registration lookup datasource is not configured.");
            }
            return AdminOfferingAndGroupJdbcRepository.resolveActiveStudentIdByRegistrationNumber(
                    adminJdbcTemplate, registrationNumber);
        }
        if (studentUserId != null) {
            return studentUserId;
        }
        throw new InvalidOperationException("Student registration number is required.");
    }

    private List<ControlPlaneDtos.EnrollmentResponse> enrichWithRegistrationNumbers(
            List<ControlPlaneDtos.EnrollmentResponse> rows) {
        if (rows.isEmpty() || adminJdbcTemplate == null) {
            return rows;
        }
        Map<UUID, String> regMap = AdminOfferingAndGroupJdbcRepository.findRegistrationNumbersByUserIds(
                adminJdbcTemplate,
                rows.stream().map(ControlPlaneDtos.EnrollmentResponse::studentUserId).toList());
        return rows.stream()
                .map(r -> r.withStudentRegistrationNumber(regMap.get(r.studentUserId())))
                .toList();
    }

    public List<ControlPlaneDtos.DeadlineResponse> listDeadlines(
            PlatformUserDetails principal, HttpSession session, UUID offeringId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.listDeadlines(jdbc, offeringId);
        });
    }

    public ControlPlaneDtos.DeadlineResponse upsertDeadline(
            PlatformUserDetails principal,
            HttpSession session,
            UUID offeringId,
            ControlPlaneDtos.UpsertDeadlineRequest request,
            String ipAddress) {
        ControlPlaneDtos.DeadlineResponse saved = requireExecutor().inFacultyWriteTx(principal, session, jdbc -> {
            ControlPlaneDtos.OfferingResponse offering = repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            CourseStudioDtos.ChapterResponse chapter = repository.findChapter(jdbc, request.chapterId())
                    .orElseThrow(() -> new ResourceNotFoundException("Chapter not found."));
            if (!offering.currentCourseVersionId().equals(chapter.courseVersionId())) {
                throw new InvalidOperationException("Chapter does not belong to the offering's active course version.");
            }
            return repository.upsertDeadline(
                    jdbc, offeringId, offering.currentOfferingVersionId(),
                    offering.currentCourseVersionId(), chapter.id(),
                    request.dueAt(), request.blockAfterDeadline(),
                    principal.getUserId(), request.changeReason());
        });

        auditService.recordEvent(
                principal.getUserId(),
                AuditAction.CHAPTER_DEADLINE_UPSERTED,
                "CHAPTER_DEADLINE",
                saved.id().toString(),
                Map.of("offeringId", offeringId.toString(), "chapterId", request.chapterId().toString(), "role", "FACULTY"),
                ipAddress);
        return saved;
    }

    public List<ControlPlaneDtos.DeadlineHistoryResponse> listDeadlineHistory(
            PlatformUserDetails principal, HttpSession session, UUID offeringId, UUID chapterId) {
        return requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.listDeadlineHistory(jdbc, offeringId, chapterId);
        });
    }

    public ControlPlaneDtos.OfferingProgressResponse getOfferingProgress(
            PlatformUserDetails principal, HttpSession session, UUID offeringId) {
        ControlPlaneDtos.OfferingProgressResponse progress = requireExecutor().inFacultyReadTx(principal, session, jdbc -> {
            ControlPlaneDtos.OfferingResponse offering = repository.findAuthorizedOffering(jdbc, offeringId)
                    .orElseThrow(() -> new AccessDeniedException("Offering not found or not assigned to caller."));
            return repository.loadOfferingProgress(jdbc, offering);
        });
        if (adminJdbcTemplate == null) {
            return progress;
        }
        java.util.Set<UUID> studentIds = new java.util.HashSet<>();
        progress.enrollments().forEach(e -> studentIds.add(e.studentUserId()));
        progress.quizAttempts().forEach(a -> studentIds.add(a.studentUserId()));
        progress.codingSubmissions().forEach(s -> studentIds.add(s.studentUserId()));
        Map<UUID, String> regMap = AdminOfferingAndGroupJdbcRepository.findRegistrationNumbersByUserIds(
                adminJdbcTemplate, studentIds);
        return new ControlPlaneDtos.OfferingProgressResponse(
                progress.offering(),
                progress.enrollments().stream()
                        .map(e -> e.withStudentRegistrationNumber(regMap.get(e.studentUserId())))
                        .toList(),
                progress.unlocks(),
                progress.quizAttempts().stream()
                        .map(a -> a.withStudentRegistrationNumber(regMap.get(a.studentUserId())))
                        .toList(),
                progress.codingSubmissions().stream()
                        .map(s -> s.withStudentRegistrationNumber(regMap.get(s.studentUserId())))
                        .toList());
    }

    private List<ControlPlaneDtos.StudentGroupMemberResponse> enrichGroupMembersWithRegistrationNumbers(
            List<ControlPlaneDtos.StudentGroupMemberResponse> rows) {
        if (rows.isEmpty() || adminJdbcTemplate == null) {
            return rows;
        }
        Map<UUID, String> regMap = AdminOfferingAndGroupJdbcRepository.findRegistrationNumbersByUserIds(
                adminJdbcTemplate,
                rows.stream().map(ControlPlaneDtos.StudentGroupMemberResponse::studentUserId).toList());
        return rows.stream()
                .map(r -> r.withStudentRegistrationNumber(regMap.get(r.studentUserId())))
                .toList();
    }
}
