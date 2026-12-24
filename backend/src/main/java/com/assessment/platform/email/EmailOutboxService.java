package com.assessment.platform.email;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.UserRepository;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmailOutboxService {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxService.class);

    private final EmailOutboxJdbcRepository outboxRepository;
    private final EmailTemplateService templateService;
    private final EmailSender emailSender;
    private final MailProperties mailProperties;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final long activationTtlHours;
    private final long resetTtlHours;

    public EmailOutboxService(
            EmailOutboxJdbcRepository outboxRepository,
            EmailTemplateService templateService,
            EmailSender emailSender,
            MailProperties mailProperties,
            UserRepository userRepository,
            AuditService auditService,
            @Value("${app.security.activation-token-ttl-hours:24}") long activationTtlHours,
            @Value("${app.security.reset-token-ttl-hours:2}") long resetTtlHours) {
        this.outboxRepository = outboxRepository;
        this.templateService = templateService;
        this.emailSender = emailSender;
        this.mailProperties = mailProperties;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.activationTtlHours = activationTtlHours;
        this.resetTtlHours = resetTtlHours;
    }

    public UUID queueActivationEmail(User user, String rawToken, UUID actorUserId, boolean isResend) {
        String activationUrl = buildTokenUrl("/activate", rawToken);
        EmailTemplateService.RenderedEmail rendered;
        String emailType;
        if (isResend) {
            rendered = templateService.renderActivationResend(
                    user.getName(), user.getRole(), activationUrl, activationTtlHours);
            emailType = "ACTIVATION_RESEND";
        } else if (user.getRole() == UserRole.FACULTY) {
            rendered = templateService.renderFacultyActivation(user.getName(), activationUrl, activationTtlHours);
            emailType = "FACULTY_ACTIVATION";
        } else {
            rendered = templateService.renderStudentActivation(user.getName(), activationUrl, activationTtlHours);
            emailType = "STUDENT_ACTIVATION";
        }

        UUID outboxId = outboxRepository.enqueue(
                user.getId(),
                user.getEmail(),
                emailType,
                rendered.subject(),
                rendered.htmlBody(),
                rendered.textBody(),
                mailProperties.getOutbox().getMaxAttempts(),
                actorUserId);

        auditService.recordEvent(
                actorUserId,
                AuditAction.EMAIL_QUEUED,
                "EMAIL_OUTBOX",
                outboxId.toString(),
                Map.of("emailType", emailType, "recipientUserId", user.getId().toString()),
                null);
        return outboxId;
    }

    public UUID queuePasswordResetEmail(User user, String rawToken, UUID actorUserId) {
        String resetUrl = buildTokenUrl("/activate", rawToken);
        EmailTemplateService.RenderedEmail rendered =
                templateService.renderPasswordReset(user.getName(), resetUrl, resetTtlHours);

        UUID outboxId = outboxRepository.enqueue(
                user.getId(),
                user.getEmail(),
                "PASSWORD_RESET",
                rendered.subject(),
                rendered.htmlBody(),
                rendered.textBody(),
                mailProperties.getOutbox().getMaxAttempts(),
                actorUserId);

        auditService.recordEvent(
                actorUserId,
                AuditAction.EMAIL_QUEUED,
                "EMAIL_OUTBOX",
                outboxId.toString(),
                Map.of("emailType", "PASSWORD_RESET", "recipientUserId", user.getId().toString()),
                null);
        return outboxId;
    }

    @Scheduled(fixedDelayString = "${app.mail.outbox.poll-interval-ms:5000}")
    public void scheduledProcessOutbox() {
        if (!mailProperties.getOutbox().isEnabled()) {
            return;
        }
        try {
            processDueBatch();
        } catch (DataAccessException ex) {
            // Gracefully skip if running in an H2 unit test without V11 outbox table
            log.debug("Skipping scheduled outbox poll: {}", ex.getClass().getSimpleName());
        }
    }

    public int processDueBatch() {
        List<EmailOutboxJdbcRepository.OutboxJobRow> due =
                outboxRepository.claimDueBatch(mailProperties.getOutbox().getBatchSize());
        int sentCount = 0;
        for (EmailOutboxJdbcRepository.OutboxJobRow job : due) {
            EmailSender.EmailSendResult result = emailSender.send(
                    new EmailSender.EmailMessage(job.recipientEmail(), job.subject(), job.htmlBody(), job.textBody()));
            if (result.accepted()) {
                outboxRepository.markSent(job.id(), result.providerMessageId());
                sentCount++;
                auditService.recordEvent(
                        null,
                        AuditAction.EMAIL_SENT,
                        "EMAIL_OUTBOX",
                        job.id().toString(),
                        Map.of("emailType", job.emailType(), "attempt", job.attemptCount() + 1),
                        null);
            } else {
                int nextAttempt = job.attemptCount() + 1;
                long delaySeconds = mailProperties.getOutbox().getBaseBackoffSeconds() * (1L << Math.min(6, nextAttempt - 1));
                Instant nextAttemptAt = Instant.now().plusSeconds(delaySeconds);
                String status = outboxRepository.markFailedOrRetry(
                        job.id(),
                        nextAttempt,
                        job.maxAttempts(),
                        nextAttemptAt,
                        result.failureCategory() != null ? result.failureCategory() : "DELIVERY_ERROR",
                        result.errorMessage() != null ? result.errorMessage() : "Email delivery failed.");
                if ("FAILED".equals(status)) {
                    auditService.recordEvent(
                            null,
                            AuditAction.EMAIL_FAILED,
                            "EMAIL_OUTBOX",
                            job.id().toString(),
                            Map.of(
                                    "emailType", job.emailType(),
                                    "attempts", nextAttempt,
                                    "failureCategory", result.failureCategory() != null ? result.failureCategory() : "DELIVERY_ERROR"),
                            null);
                }
            }
        }
        return sentCount;
    }

    @Transactional
    public EmailOutboxJdbcRepository.OutboxSummaryRow retryEmail(UUID outboxId, UUID adminUserId, String ipAddress) {
        EmailOutboxJdbcRepository.OutboxSummaryRow existing = outboxRepository.findSummaryById(outboxId)
                .orElseThrow(() -> new ResourceNotFoundException("Email outbox record not found."));
        if (!"FAILED".equals(existing.status()) && !"QUEUED".equals(existing.status())) {
            throw new InvalidOperationException("Only FAILED or QUEUED emails can be retried.");
        }
        outboxRepository.resetForRetry(outboxId);
        auditService.recordEvent(
                adminUserId,
                AuditAction.EMAIL_RETRIED,
                "EMAIL_OUTBOX",
                outboxId.toString(),
                Map.of("emailType", existing.emailType()),
                ipAddress);
        return outboxRepository.findSummaryById(outboxId).orElse(existing);
    }

    @Transactional(readOnly = true)
    public List<EmailOutboxJdbcRepository.OutboxSummaryRow> listRecent(int limit) {
        return outboxRepository.listRecent(limit);
    }

    @Transactional(readOnly = true)
    public List<PendingActivationItem> listPendingActivations(int page, int size) {
        Page<User> invited = userRepository.searchUsers(
                null,
                AccountStatus.INVITED,
                null,
                PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)), Sort.by(Sort.Direction.DESC, "createdAt")));
        List<UUID> userIds = invited.getContent().stream().map(User::getId).toList();
        Map<UUID, EmailOutboxJdbcRepository.OutboxSummaryRow> latestByUser =
                outboxRepository.findLatestByRecipientUserIds(userIds);
        return invited.getContent().stream()
                .map(u -> new PendingActivationItem(
                        u.getId(),
                        u.getName(),
                        u.getEmail(),
                        u.getRole().name(),
                        u.getCreatedAt(),
                        latestByUser.get(u.getId())))
                .toList();
    }

    private String buildTokenUrl(String path, String rawToken) {
        String base = mailProperties.getPublicBaseUrl().replaceAll("/+$", "");
        return base + path + "?token=" + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
    }

    public record PendingActivationItem(
            UUID userId,
            String name,
            String email,
            String role,
            Instant createdAt,
            EmailOutboxJdbcRepository.OutboxSummaryRow latestEmail
    ) {
    }
}
