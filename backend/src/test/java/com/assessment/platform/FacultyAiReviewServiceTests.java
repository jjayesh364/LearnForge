package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.repository.FacultyAiReviewJdbcRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.FacultyAiReviewService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

class FacultyAiReviewServiceTests {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ActorDbContextExecutor> executorProvider(ActorDbContextExecutor executor) {
        ObjectProvider<ActorDbContextExecutor> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(executor);
        return provider;
    }

    private static PlatformUserDetails facultyPrincipal(UUID id) {
        User u = new User(id, "Prof. Rivera", "rivera@u.edu", "$argon2id$h", UserRole.FACULTY, AccountStatus.ACTIVE, false);
        return new PlatformUserDetails(u);
    }

    @Test
    void enforcesDecisionsValidationStaleTokensAndRegenerationRequestsWithoutGemini() {
        ActorDbContextExecutor executor = mock(ActorDbContextExecutor.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FacultyAiReviewJdbcRepository repo = mock(FacultyAiReviewJdbcRepository.class);
        AuditService auditService = mock(AuditService.class);
        HttpSession session = mock(HttpSession.class);
        ObjectMapper mapper = new ObjectMapper();

        when(executor.inFacultyReadTx(any(), any(), any())).thenAnswer(inv -> {
            Function<JdbcTemplate, Object> fn = inv.getArgument(2);
            return fn.apply(jdbc);
        });
        when(executor.inFacultyWriteTx(any(), any(), any())).thenAnswer(inv -> {
            Function<JdbcTemplate, Object> fn = inv.getArgument(2);
            return fn.apply(jdbc);
        });

        FacultyAiReviewService service = new FacultyAiReviewService(
                executorProvider(executor), repo, auditService, mapper);

        UUID facId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID propId = UUID.randomUUID();
        Instant ts0 = Instant.parse("2026-12-10T10:00:00Z");
        Instant tsStale = Instant.parse("2026-12-10T09:00:00Z");
        PlatformUserDetails principal = facultyPrincipal(facId);

        CourseStudioDtos.AiProposalResponse pendingProposal = new CourseStudioDtos.AiProposalResponse(
                propId, jobId, "CHAPTER_OUTLINE", 1,
                "{\"title\":\"Trees\",\"chapterOrder\":1,\"summary\":\"AVL trees\",\"learningObjectives\":[\"Balance factors\"]}",
                null, "page:1;", "PENDING", null, ts0, ts0);

        when(repo.isPermittedDraftVersion(jdbc, verId)).thenReturn(false);
        assertThatThrownBy(() -> service.listAiJobsByVersion(principal, session, verId))
                .isInstanceOf(AccessDeniedException.class);

        when(repo.findPermittedDraftProposal(jdbc, propId)).thenReturn(Optional.of(pendingProposal));

        // Disallow Admin decision 'ACCEPTED' on Faculty endpoint
        assertThatThrownBy(() -> service.reviewProposal(
                principal, session, propId,
                new CourseStudioDtos.FacultyAiReviewRequest("ACCEPTED", null, "note", ts0), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);

        // Stale concurrency token -> 409 ResourceConflictException
        assertThatThrownBy(() -> service.reviewProposal(
                principal, session, propId,
                new CourseStudioDtos.FacultyAiReviewRequest("FACULTY_ACCEPTED", null, "looks good", ts0.minusSeconds(10)), "127.0.0.1"))
                .isInstanceOf(ResourceConflictException.class);

        // Already Admin-resolved proposal -> 409 ResourceConflictException
        CourseStudioDtos.AiProposalResponse adminResolved = new CourseStudioDtos.AiProposalResponse(
                propId, jobId, "CHAPTER_OUTLINE", 1, pendingProposal.proposedPayloadJson(),
                null, "page:1;", "ACCEPTED", UUID.randomUUID(), ts0, ts0);
        when(repo.findPermittedDraftProposal(jdbc, propId)).thenReturn(Optional.of(adminResolved));
        assertThatThrownBy(() -> service.reviewProposal(
                principal, session, propId,
                new CourseStudioDtos.FacultyAiReviewRequest("FACULTY_REJECTED", null, "late", ts0), "127.0.0.1"))
                .isInstanceOf(ResourceConflictException.class);

        // Invalid edited proposal payload -> 400 InvalidOperationException
        when(repo.findPermittedDraftProposal(jdbc, propId)).thenReturn(Optional.of(pendingProposal));
        assertThatThrownBy(() -> service.reviewProposal(
                principal, session, propId,
                new CourseStudioDtos.FacultyAiReviewRequest("FACULTY_EDITED", "{\"title\":\"\"}", "bad edit", ts0), "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);

        // Valid FACULTY_EDITED delegates cleanly & audits without raw source text
        String validEdited = "{\"title\":\"Balanced Trees\",\"chapterOrder\":1,\"summary\":\"Rotations\",\"learningObjectives\":[\"Explain LL/RR\"]}";
        CourseStudioDtos.AiProposalResponse updated = new CourseStudioDtos.AiProposalResponse(
                propId, jobId, "CHAPTER_OUTLINE", 1, pendingProposal.proposedPayloadJson(),
                validEdited, "page:1;", "FACULTY_EDITED", null, ts0, ts0.plusSeconds(5));
        when(repo.applyFacultyProposalReviewAtomic(
                eq(jdbc), eq(propId), eq(jobId), eq("PENDING"), eq(ts0),
                eq("FACULTY_EDITED"), eq(validEdited), eq(facId), eq("Refined title")))
                .thenReturn(updated);

        CourseStudioDtos.AiProposalResponse res = service.reviewProposal(
                principal, session, propId,
                new CourseStudioDtos.FacultyAiReviewRequest("FACULTY_EDITED", validEdited, "Refined title", ts0),
                "127.0.0.1");
        assertThat(res.reviewStatus()).isEqualTo("FACULTY_EDITED");
        assertThat(res.appliedEntityId()).isNull();
        verify(auditService).recordEvent(eq(facId), eq(AuditAction.AI_PROPOSAL_FACULTY_REVIEWED),
                eq("AI_GENERATION_PROPOSAL"), eq(propId.toString()), any(), eq("127.0.0.1"));

        // Regeneration request validates proposal belongs to job & records audit log without invoking AI
        CourseStudioDtos.AiJobResponse permittedJob = new CourseStudioDtos.AiJobResponse(
                jobId, verId, UUID.randomUUID(), "MOCK_DETERMINISTIC", "PDF_UPLOAD", "syllabus.pdf",
                "Syllabus", "Page 1: Trees", "a".repeat(64), "PARTIALLY_REVIEWED", ts0, ts0, List.of(updated));
        when(repo.findPermittedDraftAiJob(jdbc, jobId)).thenReturn(Optional.of(permittedJob));

        assertThatThrownBy(() -> service.requestRegeneration(
                principal, session, jobId,
                new CourseStudioDtos.RequestAiRegenerationRequest("Regenerate", UUID.randomUUID()),
                "127.0.0.1"))
                .isInstanceOf(InvalidOperationException.class);

        CourseStudioDtos.RequestAiRegenerationResponse regenRes = service.requestRegeneration(
                principal, session, jobId,
                new CourseStudioDtos.RequestAiRegenerationRequest("Need deeper binary heap coding tasks", propId),
                "127.0.0.1");
        assertThat(regenRes.requestedByRole()).isEqualTo("FACULTY");
        assertThat(regenRes.reason()).isEqualTo("Need deeper binary heap coding tasks");
        verify(auditService).recordEvent(eq(facId), eq(AuditAction.AI_REGENERATION_REQUESTED),
                eq("AI_GENERATION_JOB"), eq(jobId.toString()), any(), eq("127.0.0.1"));
        assertThat(tsStale).isBefore(ts0);
    }
}
