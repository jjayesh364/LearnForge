package com.assessment.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.ai.AiProposalDtos;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.ai.AiProviderException;
import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.controller.AdminAiCourseStudioController;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AdminCourseVersionService;
import com.assessment.platform.service.AdminReviewStudioService;
import com.assessment.platform.service.AiCourseGenerationService;
import com.assessment.platform.service.CodingAssessmentRepairService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;

class CodingAssessmentRepairStudioTests {

    private static final String VALID_STARTER = """
            public class Main {
                public static void main(String[] args) {
                    Helper h = new Helper(1);
                    System.out.println(h.value());
                }
            }
            class Helper {
                private final int v;
                Helper(int v) { this.v = v; }
                int value() { return 0; }
            }
            """;

    private static final String VALID_REF = """
            public class Main {
                public static void main(String[] args) {
                    Helper h = new Helper(1);
                    System.out.println(h.value());
                }
            }
            class Helper {
                private final int v;
                Helper(int v) { this.v = v; }
                int value() { return v; }
            }
            """;

    private static final String FIXED_REF = """
            public class Main {
                public static void main(String[] args) {
                    Helper h = new Helper(2);
                    System.out.println(h.value());
                }
            }
            class Helper {
                private final int v;
                Helper(int v) { this.v = v; }
                int value() { return v; }
            }
            """;

    private AiCourseStudioJdbcRepository studio;
    private CodingAssessmentRepairJdbcRepository repairs;
    private AiProvider ai;
    private AdminReviewStudioService review;
    private AuditService audit;
    private CodingAssessmentRepairService service;

    private UUID problemId;
    private UUID versionId;
    private UUID adminId;
    private Instant baseUpdatedAt;

    @BeforeEach
    void setUp() {
        studio = mock(AiCourseStudioJdbcRepository.class);
        repairs = mock(CodingAssessmentRepairJdbcRepository.class);
        ai = mock(AiProvider.class);
        review = mock(AdminReviewStudioService.class);
        audit = mock(AuditService.class);
        service = new CodingAssessmentRepairService(studio, repairs, ai, review, audit);

        problemId = UUID.randomUUID();
        versionId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        baseUpdatedAt = Instant.parse("2026-12-22T10:00:00Z");

        when(studio.findValidationSnapshot(problemId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", VALID_STARTER, VALID_REF,
                        "UNVALIDATED", null, null, null, null, null, 1L, 1L)));
        when(studio.findReviewCodingProblem(problemId)).thenReturn(Optional.of(sampleProblemDto()));
        when(studio.findVersionIdForCodingProblem(problemId)).thenReturn(Optional.of(versionId));
    }

    @Test
    void adminControllerClassIsStrictlyAdminOnly() {
        PreAuthorize preAuth = AdminAiCourseStudioController.class.getAnnotation(PreAuthorize.class);
        RequestMapping mapping = AdminAiCourseStudioController.class.getAnnotation(RequestMapping.class);
        assertNotNull(preAuth);
        assertEquals("hasRole('ADMIN')", preAuth.value());
        assertNotNull(mapping);
        assertEquals("/api/v1/admin", mapping.value()[0]);
    }

    @Test
    void aiRepairGenerateCreatesProposalWithoutMutatingActiveProblemAndRespectsScope() {
        when(repairs.hasPendingProposal(problemId)).thenReturn(false);
        when(ai.generateCodingRepair(any())).thenReturn(new AiProposalDtos.RichCodingAssessmentPayload(
                "Tampered Title",
                "Tampered Prompt",
                "Tampered Input",
                "Tampered Output",
                "Tampered Constraints",
                "HARD",
                VALID_STARTER,
                FIXED_REF,
                90,
                1500,
                512,
                List.of(new AiProposalDtos.CodingTestCasePayload("9", "9", 10)),
                List.of(new AiProposalDtos.CodingTestCasePayload("8", "8", 10))));
        when(repairs.findProposal(any())).thenAnswer(inv -> Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                inv.getArgument(0), problemId, "REFERENCE_SOLUTION", "AI", "PENDING", baseUpdatedAt,
                sampleSaveRequest(FIXED_REF), List.of("referenceSolution"), adminId, baseUpdatedAt, null, null)));

        AiCourseStudioDtos.CodingRepairProposalDto created = service.generate(
                problemId,
                new AiCourseStudioDtos.CreateCodingRepairProposalRequest("REFERENCE_SOLUTION", "Fix return value"),
                adminId,
                "127.0.0.1");

        assertEquals("PENDING", created.status());
        assertEquals("AI", created.source());
        verify(review, never()).saveFullCodingProblem(any(), any(), any(), any());
        verify(repairs, never()).insertRevision(any(), any(), any(), any(), any(), any(), any());
        verify(repairs, never()).makeActive(any(), any());

        ArgumentCaptor<AiCourseStudioDtos.SaveFullCodingProblemRequest> captor =
                ArgumentCaptor.forClass(AiCourseStudioDtos.SaveFullCodingProblemRequest.class);
        ArgumentCaptor<List<String>> changedCaptor = ArgumentCaptor.forClass(List.class);
        verify(repairs).insertProposal(any(), eq(problemId), eq(baseUpdatedAt), any(), any(), eq("REFERENCE_SOLUTION"), eq("AI"),
                captor.capture(), changedCaptor.capture(), eq(adminId));

        AiCourseStudioDtos.SaveFullCodingProblemRequest stored = captor.getValue();
        assertEquals("Original Title", stored.title(), "REFERENCE_SOLUTION scope must preserve title");
        assertEquals("Original prompt", stored.promptMarkdown(), "REFERENCE_SOLUTION scope must preserve prompt");
        assertEquals(FIXED_REF, stored.referenceSolutionCode(), "REFERENCE_SOLUTION scope must update reference code");
        assertEquals(List.of("referenceSolution"), changedCaptor.getValue());
        verify(audit).recordEvent(eq(adminId), eq(AuditAction.CODING_REPAIR_PROPOSAL_CREATED), anyString(), anyString(), any(), eq("127.0.0.1"));
    }

    @Test
    void generateRejectsNonDraftCourseVersionAndDuplicatePendingProposal() {
        when(studio.findValidationSnapshot(problemId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                        problemId, versionId, "PUBLISHED", VALID_STARTER, VALID_REF,
                        "VALID", null, null, null, null, null, 1L, 1L)));
        assertThrows(InvalidOperationException.class, () -> service.generate(
                problemId,
                new AiCourseStudioDtos.CreateCodingRepairProposalRequest("ENTIRE_ASSESSMENT", null),
                adminId,
                "127.0.0.1"));

        when(studio.findValidationSnapshot(problemId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", VALID_STARTER, VALID_REF,
                        "UNVALIDATED", null, null, null, null, null, 1L, 1L)));
        when(repairs.hasPendingProposal(problemId)).thenReturn(true);
        assertThrows(ResourceConflictException.class, () -> service.generate(
                problemId,
                new AiCourseStudioDtos.CreateCodingRepairProposalRequest("ENTIRE_ASSESSMENT", null),
                adminId,
                "127.0.0.1"));
    }

    @Test
    void generateRejectsInvalidJavaOrEmptyAiOutputWithoutPersisting() {
        when(repairs.hasPendingProposal(problemId)).thenReturn(false);
        when(ai.generateCodingRepair(any())).thenReturn(null);
        assertThrows(InvalidOperationException.class, () -> service.generate(
                problemId,
                new AiCourseStudioDtos.CreateCodingRepairProposalRequest("ENTIRE_ASSESSMENT", null),
                adminId,
                "127.0.0.1"));

        when(ai.generateCodingRepair(any())).thenReturn(new AiProposalDtos.RichCodingAssessmentPayload(
                "Title", "Prompt", "Input", "Output", "Constraints", "MEDIUM",
                "public class Main { broken syntax", FIXED_REF, 70, 2000, 256,
                List.of(new AiProposalDtos.CodingTestCasePayload("1", "1", 10)),
                List.of(new AiProposalDtos.CodingTestCasePayload("2", "2", 10))));
        assertThrows(AiProviderException.class, () -> service.generate(
                problemId,
                new AiCourseStudioDtos.CreateCodingRepairProposalRequest("STARTER_CODE", null),
                adminId,
                "127.0.0.1"));
        verify(repairs, never()).insertProposal(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void manualRepairTracksAllChangedFieldsAndRejectsMissingTestCasesOrBlankProse() {
        when(repairs.hasPendingProposal(problemId)).thenReturn(false);
        AiCourseStudioDtos.SaveFullCodingProblemRequest fullEdit = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Updated Title",
                "Updated prompt",
                "Updated input",
                "Updated output",
                "Updated constraints",
                "HARD",
                VALID_STARTER,
                FIXED_REF,
                80,
                1500,
                512,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "1", 1)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "2", "2", 2)));
        when(repairs.findProposal(any())).thenAnswer(inv -> Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                inv.getArgument(0), problemId, "ENTIRE_ASSESSMENT", "MANUAL", "PENDING", baseUpdatedAt,
                fullEdit, List.of(), adminId, baseUpdatedAt, null, null)));

        service.manual(problemId,
                new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("ENTIRE_ASSESSMENT", fullEdit),
                adminId, "127.0.0.1");

        ArgumentCaptor<List<String>> changedCaptor = ArgumentCaptor.forClass(List.class);
        verify(repairs).insertProposal(any(), eq(problemId), eq(baseUpdatedAt), any(), any(), eq("ENTIRE_ASSESSMENT"), eq("MANUAL"),
                eq(fullEdit), changedCaptor.capture(), eq(adminId));
        List<String> changed = changedCaptor.getValue();
        assertTrue(changed.contains("title"));
        assertTrue(changed.contains("problemStatement"));
        assertTrue(changed.contains("inputFormat"));
        assertTrue(changed.contains("outputFormat"));
        assertTrue(changed.contains("constraintsText"));
        assertTrue(changed.contains("difficulty"));
        assertTrue(changed.contains("passingScorePercent"));
        assertTrue(changed.contains("timeLimitMs"));
        assertTrue(changed.contains("memoryLimitMb"));
        assertTrue(changed.contains("referenceSolution"));
        assertFalse(changed.contains("starterCode"));

        AiCourseStudioDtos.SaveFullCodingProblemRequest noHidden = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "T", "P", "I", "O", "C", "MEDIUM", VALID_STARTER, VALID_REF, 70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "1", 1)), List.of());
        assertThrows(InvalidOperationException.class, () -> service.manual(problemId,
                new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("ENTIRE_ASSESSMENT", noHidden),
                adminId, "127.0.0.1"));

        AiCourseStudioDtos.SaveFullCodingProblemRequest blankInput = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "T", "P", "   ", "O", "C", "MEDIUM", VALID_STARTER, VALID_REF, 70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "1", 1)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "2", "2", 1)));
        assertThrows(InvalidOperationException.class, () -> service.manual(problemId,
                new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("ENTIRE_ASSESSMENT", blankInput),
                adminId, "127.0.0.1"));
    }

    @Test
    void acceptEnforcesPendingAndOptimisticLockAndCreatesUnvalidatedRevision() {
        UUID proposalId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        AiCourseStudioDtos.SaveFullCodingProblemRequest proposed = sampleSaveRequest(FIXED_REF);
        when(repairs.findProposal(proposalId)).thenReturn(Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                proposalId, problemId, "REFERENCE_SOLUTION", "AI", "PENDING", baseUpdatedAt,
                proposed, List.of("referenceSolution"), adminId, baseUpdatedAt, null, null)));
        when(repairs.insertRevision(eq(problemId), eq(versionId), eq("AI"), eq(List.of("referenceSolution")),
                eq("UNVALIDATED"), eq(adminId), eq(proposed)))
                .thenReturn(new AiCourseStudioDtos.CodingAssessmentRevisionDto(
                        revId, problemId, 1, "AI", List.of("referenceSolution"), "UNVALIDATED", "PENDING",
                        adminId, baseUpdatedAt, proposed));

        // Stale expectedUpdatedAt -> 409 conflict
        assertThrows(ResourceConflictException.class, () -> service.accept(
                proposalId, baseUpdatedAt.plusSeconds(5), adminId, "127.0.0.1"));
        verify(review, never()).saveFullCodingProblem(any(), any(), any(), any());

        // Valid accept -> applies problem, creates UNVALIDATED revision, switches active pointer, resolves proposal
        service.accept(proposalId, baseUpdatedAt, adminId, "127.0.0.1");
        verify(repairs).assertCurrent(problemId, baseUpdatedAt);
        verify(review).saveFullCodingProblem(problemId, proposed, adminId, "127.0.0.1");
        verify(repairs).insertRevision(problemId, versionId, "AI", List.of("referenceSolution"), "UNVALIDATED", adminId, proposed);
        verify(repairs).makeActive(problemId, revId);
        verify(repairs).resolveProposal(proposalId, "ACCEPTED", adminId);

        // Already accepted -> 409 conflict on repeat accept or reject
        when(repairs.findProposal(proposalId)).thenReturn(Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                proposalId, problemId, "REFERENCE_SOLUTION", "AI", "ACCEPTED", baseUpdatedAt,
                proposed, List.of("referenceSolution"), adminId, baseUpdatedAt, adminId, baseUpdatedAt)));
        assertThrows(ResourceConflictException.class, () -> service.accept(proposalId, baseUpdatedAt, adminId, "127.0.0.1"));
        assertThrows(ResourceConflictException.class, () -> service.reject(proposalId, adminId, "127.0.0.1"));
    }

    @Test
    void rebaseRejectsStaleProposalAndCreatesFreshPendingProposalWithoutMutatingBaseTimestamp() {
        UUID staleId = UUID.randomUUID();
        UUID freshId = UUID.randomUUID();
        Instant latestUpdatedAt = baseUpdatedAt.plusSeconds(45);
        List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> updatedHidden = List.of(
                new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "Object Oriented Programming\nCSC2104 Streams", "Characters: 43\nWords: 5", 50));
        AiCourseStudioDtos.SaveFullCodingProblemRequest staleProposed = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Original Title", "Original prompt", "One integer", "One integer", "1 <= n <= 100", "MEDIUM", VALID_STARTER, VALID_REF, 70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "1", 1)), updatedHidden);

        when(repairs.findContentRevision(problemId)).thenReturn(1L);
        when(repairs.findProposal(staleId)).thenReturn(Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                staleId, problemId, "HIDDEN_TEST_CASES", "MANUAL", "PENDING", baseUpdatedAt,
                staleProposed, List.of("hiddenTestCases"), adminId, baseUpdatedAt, null, null,
                1L, 1L, sampleSaveRequest(VALID_REF), null)));
        when(repairs.findProposal(freshId)).thenReturn(Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                freshId, problemId, "HIDDEN_TEST_CASES", "MANUAL", "PENDING", latestUpdatedAt,
                staleProposed, List.of("hiddenTestCases"), adminId, latestUpdatedAt, null, null,
                1L, 1L, sampleSaveRequest(VALID_REF), null)));
        org.mockito.Mockito.doAnswer(inv -> {
            when(repairs.findProposal(inv.getArgument(0))).thenReturn(Optional.of(new AiCourseStudioDtos.CodingRepairProposalDto(
                    inv.getArgument(0), problemId, "HIDDEN_TEST_CASES", "MANUAL", "PENDING", latestUpdatedAt,
                    inv.getArgument(7), List.of("hiddenTestCases"), adminId, latestUpdatedAt, null, null,
                    1L, 1L, inv.getArgument(4), null)));
            return null;
        }).when(repairs).insertProposal(any(), eq(problemId), eq(latestUpdatedAt), any(), any(), eq("HIDDEN_TEST_CASES"), eq("MANUAL"), any(), eq(List.of("hiddenTestCases")), eq(adminId));

        AiCourseStudioDtos.CodingRepairProposalDto rebased = service.rebase(staleId, latestUpdatedAt, adminId, "127.0.0.1");
        assertEquals("PENDING", rebased.status());
        assertEquals(latestUpdatedAt, rebased.baseUpdatedAt());
        assertEquals(List.of("hiddenTestCases"), rebased.changedFields());
        verify(repairs).assertCurrent(problemId, latestUpdatedAt);
        verify(repairs).resolveProposal(staleId, "SUPERSEDED", adminId);
        verify(repairs).insertProposal(any(), eq(problemId), eq(latestUpdatedAt), any(), any(), eq("HIDDEN_TEST_CASES"), eq("MANUAL"), any(), eq(List.of("hiddenTestCases")), eq(adminId));
        verify(review, never()).saveFullCodingProblem(any(), any(), any(), any());
    }

    @Test
    void restoreCreatesNewUnvalidatedRevisionAndThrows404WhenMissing() {
        UUID revA = UUID.randomUUID();
        UUID revC = UUID.randomUUID();
        AiCourseStudioDtos.SaveFullCodingProblemRequest snapA = sampleSaveRequest(VALID_REF);
        when(repairs.findRevision(revA)).thenReturn(Optional.of(new AiCourseStudioDtos.CodingAssessmentRevisionDto(
                revA, problemId, 1, "AI", List.of("referenceSolution"), "VALID", "APPROVED",
                adminId, baseUpdatedAt, snapA)));
        when(repairs.insertRevision(eq(problemId), eq(versionId), eq("RESTORE"), eq(List.of("referenceSolution")),
                eq("UNVALIDATED"), eq(adminId), eq(snapA)))
                .thenReturn(new AiCourseStudioDtos.CodingAssessmentRevisionDto(
                        revC, problemId, 3, "RESTORE", List.of("referenceSolution"), "UNVALIDATED", "PENDING",
                        adminId, baseUpdatedAt.plusSeconds(60), snapA));

        service.restore(revA, baseUpdatedAt, adminId, "127.0.0.1");
        verify(repairs).assertCurrent(problemId, baseUpdatedAt);
        verify(review).saveFullCodingProblem(problemId, snapA, adminId, "127.0.0.1");
        verify(repairs).makeActive(problemId, revC);
        verify(audit).recordEvent(eq(adminId), eq(AuditAction.CODING_REPAIR_REVISION_RESTORED), anyString(), eq(revA.toString()), any(), eq("127.0.0.1"));

        UUID missing = UUID.randomUUID();
        when(repairs.findRevision(missing)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.restore(missing, baseUpdatedAt, adminId, "127.0.0.1"));
    }

    @Test
    void staleRevisionAWorkerPassOrFailDoesNotOverwriteActiveRevisionB() {
        UUID staleSubA = UUID.randomUUID();
        UUID activeSubB = UUID.randomUUID();
        AdminCodingValidationService validationService = new AdminCodingValidationService(
                studio, audit, 45, 15, repairs);

        // Stale Revision A PASSED arrives after Revision B became active
        when(studio.findValidationSnapshot(problemId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", VALID_STARTER, VALID_REF,
                        "QUEUED", "REFERENCE_SOLUTION", null, staleSubA, null, null, 1L, 1L)));
        when(studio.findValidationSubmissionStatus(staleSubA)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.SubmissionStatusSnapshot(
                        staleSubA, "PASSED", null, 2, 2)));
        when(repairs.isSubmissionCurrentForProblem(problemId, staleSubA)).thenReturn(false);

        validationService.syncAndGetValidationStatus(problemId, adminId);
        verify(studio, never()).updateCodingProblemValidationOutcome(eq(problemId), eq("VALID"), anyString());
        verify(repairs, never()).updateBoundRevision(eq(staleSubA), anyString());

        // Stale Revision A FAILED arrives after Revision B became active
        when(studio.findValidationSubmissionStatus(staleSubA)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.SubmissionStatusSnapshot(
                        staleSubA, "COMPILATION_ERROR", "error", 0, 2)));
        validationService.syncAndGetValidationStatus(problemId, adminId);
        verify(studio, never()).updateCodingProblemValidationOutcome(eq(problemId), eq("INVALID"), anyString());
        verify(repairs, never()).updateBoundRevision(eq(staleSubA), anyString());

        // Current Revision B PASSED updates coding_problems AND Revision B
        when(studio.findValidationSnapshot(problemId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.ValidationProblemSnapshot(
                        problemId, versionId, "DRAFT", VALID_STARTER, FIXED_REF,
                        "QUEUED", "REFERENCE_SOLUTION", null, activeSubB, null, null, 1L, 1L)));
        when(studio.findValidationSubmissionStatus(activeSubB)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.SubmissionStatusSnapshot(
                        activeSubB, "PASSED", null, 2, 2)));
        when(repairs.isSubmissionCurrentForProblem(problemId, activeSubB)).thenReturn(true);

        validationService.syncAndGetValidationStatus(problemId, adminId);
        verify(studio).updateCodingProblemValidationOutcome(eq(problemId), eq("VALID"), anyString());
        verify(repairs).updateBoundRevision(activeSubB, "VALID");
    }

    @Test
    void pendingProposalAndAiContextSupplyRealCourseAndObjectives() {
        when(repairs.findRepairAiContext(problemId)).thenReturn(Optional.of(
                new CodingAssessmentRepairJdbcRepository.RepairAiContext(
                        "CS-301", List.of("Implement encapsulation", "Use method overloading"))));
        when(repairs.hasPendingProposal(problemId)).thenReturn(false);
        when(ai.generateCodingRepair(any())).thenReturn(new AiProposalDtos.RichCodingAssessmentPayload(
                "Original Title", "Original prompt", "One integer", "One integer", "1 <= n <= 100",
                "MEDIUM", VALID_STARTER, FIXED_REF, 70, 2000, 256,
                List.of(new AiProposalDtos.CodingTestCasePayload("1", "1", 1)),
                List.of(new AiProposalDtos.CodingTestCasePayload("2", "2", 2))));
        var expectedDto = new AiCourseStudioDtos.CodingRepairProposalDto(
                UUID.randomUUID(), problemId, "REFERENCE_SOLUTION", "AI", "PENDING", baseUpdatedAt,
                sampleSaveRequest(FIXED_REF), List.of("referenceSolution"), adminId, baseUpdatedAt, null, null);
        when(repairs.findProposal(any())).thenReturn(Optional.of(expectedDto));
        when(repairs.findPendingProposalByProblemId(problemId)).thenReturn(Optional.of(expectedDto));

        service.generate(problemId, new AiCourseStudioDtos.CreateCodingRepairProposalRequest("REFERENCE_SOLUTION", null),
                adminId, "127.0.0.1");

        ArgumentCaptor<AiProposalDtos.CodingRepairContext> ctxCaptor =
                ArgumentCaptor.forClass(AiProposalDtos.CodingRepairContext.class);
        verify(ai).generateCodingRepair(ctxCaptor.capture());
        assertEquals("CS-301", ctxCaptor.getValue().courseCode());
        assertEquals("Implement encapsulation\nUse method overloading", ctxCaptor.getValue().chapterObjectives());

        assertTrue(service.pendingProposal(problemId).isPresent());
        UUID missingProblem = UUID.randomUUID();
        when(studio.findReviewCodingProblem(missingProblem)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.pendingProposal(missingProblem));
    }

    @Test
    void codingLabApprovalSynchronizesActiveRevisionOnlyWhenValidated() {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository currRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assRepo = mock(AdminAssessmentJdbcRepository.class);
        AdminCourseVersionService versionSvc = mock(AdminCourseVersionService.class);
        AdminReviewStudioService realReview = new AdminReviewStudioService(
                courseRepo, currRepo, assRepo, studio,
                mock(AdminCodingValidationService.class), mock(AiCourseGenerationService.class),
                versionSvc, audit, repairs);

        UUID assessmentId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        when(assRepo.findAssessmentById(assessmentId)).thenReturn(Optional.of(
                new CourseStudioDtos.AssessmentResponse(
                        assessmentId, versionId, chapterId, "CODING", "Lab", "Solve", 70,
                        true, true, problemId, null, List.of(), baseUpdatedAt, baseUpdatedAt)));
        when(courseRepo.findVersionById(versionId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseVersionResponse(
                        versionId, UUID.randomUUID(), 1, "v1", "desc", "AI_GENERATED",
                        "PENDING_REVIEW", "DRAFT", adminId, null, null, null, null, baseUpdatedAt, baseUpdatedAt)));

        // Unvalidated coding problem -> blocked, repairRepository not called
        when(studio.findReviewCodingProblem(problemId)).thenReturn(Optional.of(sampleProblemDto()));
        assertThrows(InvalidOperationException.class, () -> realReview.saveAssessmentReview(
                assessmentId,
                new AiCourseStudioDtos.UpdateAssessmentReviewRequest("Lab", "Solve", 70, "APPROVED", null),
                adminId, "127.0.0.1"));
        verify(repairs, never()).approveActiveRevisionIfValid(any());

        // Validated coding problem -> approves active revision and records audit
        var validProblem = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                problemId, chapterId, "Original Title", "Original prompt",
                "One integer", "One integer", "1 <= n <= 100", "MEDIUM",
                VALID_STARTER, VALID_REF, 70, 2000, 256,
                "VALID", "REFERENCE_SOLUTION", "Passed", baseUpdatedAt,
                List.of(), List.of(), List.of(), baseUpdatedAt, baseUpdatedAt, "PASSED", "COMPLETED", false);
        when(studio.findReviewCodingProblem(problemId)).thenReturn(Optional.of(validProblem));
        when(repairs.isLatestValidationCurrent(problemId)).thenReturn(true);
        when(repairs.approveActiveRevisionIfValid(problemId)).thenReturn(true);
        when(studio.loadReviewChapters(versionId)).thenReturn(List.of(
                new AiCourseStudioDtos.ReviewStudioChapterDto(
                        chapterId, versionId, UUID.randomUUID(), 1, "Ch 1", "Summary",
                        List.of(), List.of(), 60, "PENDING_REVIEW", null, null,
                        List.of(), List.of(new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                                assessmentId, versionId, chapterId, "CODING", "Lab", "Solve",
                                70, true, true, "APPROVED", null, baseUpdatedAt,
                                problemId, validProblem, List.of(), baseUpdatedAt, baseUpdatedAt)),
                        List.of(), baseUpdatedAt, baseUpdatedAt)));

        realReview.saveAssessmentReview(
                assessmentId,
                new AiCourseStudioDtos.UpdateAssessmentReviewRequest("Lab", "Solve", 70, "APPROVED", null),
                adminId, "127.0.0.1");

        verify(repairs).approveActiveRevisionIfValid(problemId);
        verify(audit).recordEvent(eq(adminId), eq(AuditAction.CODING_REPAIR_APPROVED),
                eq("CODING_PROBLEM"), eq(problemId.toString()), any(), eq("127.0.0.1"));
    }

    private AiCourseStudioDtos.ReviewStudioCodingProblemDto sampleProblemDto() {
        return new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                problemId, UUID.randomUUID(), "Original Title", "Original prompt",
                "One integer", "One integer", "1 <= n <= 100", "MEDIUM",
                VALID_STARTER, VALID_REF, 70, 2000, 256,
                "UNVALIDATED", null, null, null,
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        UUID.randomUUID(), problemId, 1, true, "1", "1", 1, baseUpdatedAt)),
                List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        UUID.randomUUID(), problemId, 2, false, "2", "2", 2, baseUpdatedAt)),
                List.of(), baseUpdatedAt, baseUpdatedAt, null, null, false);
    }

    private static AiCourseStudioDtos.SaveFullCodingProblemRequest sampleSaveRequest(String ref) {
        return new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Original Title", "Original prompt", "One integer", "One integer", "1 <= n <= 100",
                "MEDIUM", VALID_STARTER, ref, 70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "1", 1)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "2", "2", 2)));
    }
}
