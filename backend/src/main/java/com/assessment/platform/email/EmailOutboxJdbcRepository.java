package com.assessment.platform.email;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class EmailOutboxJdbcRepository {

    private final JdbcTemplate jdbcTemplate;

    public EmailOutboxJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public UUID enqueue(
            UUID recipientUserId,
            String recipientEmail,
            String emailType,
            String subject,
            String htmlBody,
            String textBody,
            int maxAttempts,
            UUID createdByUserId) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO email_outbox (
                    id, recipient_user_id, recipient_email, email_type, subject, html_body, text_body,
                    status, attempt_count, max_attempts, next_attempt_at, created_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'QUEUED', 0, ?, ?, ?, ?, ?)
                """,
                id,
                recipientUserId,
                recipientEmail,
                emailType,
                subject,
                htmlBody,
                textBody,
                maxAttempts,
                Timestamp.from(now),
                createdByUserId,
                Timestamp.from(now),
                Timestamp.from(now));
        return id;
    }

    @Transactional
    public List<OutboxJobRow> claimDueBatch(int limit) {
        Instant now = Instant.now();
        List<OutboxJobRow> claimed = jdbcTemplate.query(
                """
                SELECT id, recipient_user_id, recipient_email, email_type, subject, html_body, text_body,
                       attempt_count, max_attempts
                FROM email_outbox
                WHERE status = 'QUEUED' AND next_attempt_at <= ?
                ORDER BY next_attempt_at ASC, created_at ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """,
                (rs, rowNum) -> new OutboxJobRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("recipient_user_id", UUID.class),
                        rs.getString("recipient_email"),
                        rs.getString("email_type"),
                        rs.getString("subject"),
                        rs.getString("html_body"),
                        rs.getString("text_body"),
                        rs.getInt("attempt_count"),
                        rs.getInt("max_attempts")),
                Timestamp.from(now),
                limit);

        for (OutboxJobRow row : claimed) {
            jdbcTemplate.update(
                    "UPDATE email_outbox SET status = 'SENDING', last_attempt_at = ?, updated_at = ? WHERE id = ?",
                    Timestamp.from(now),
                    Timestamp.from(now),
                    row.id());
        }
        return claimed;
    }

    public void markSent(UUID id, String providerMessageId) {
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                UPDATE email_outbox
                SET status = 'SENT_TO_SMTP',
                    attempt_count = attempt_count + 1,
                    sent_at = ?,
                    provider_message_id = ?,
                    failure_category = NULL,
                    last_error = NULL,
                    updated_at = ?
                WHERE id = ?
                """,
                Timestamp.from(now),
                providerMessageId,
                Timestamp.from(now),
                id);
    }

    public String markFailedOrRetry(
            UUID id,
            int nextAttemptCount,
            int maxAttempts,
            Instant nextAttemptAt,
            String failureCategory,
            String lastError) {
        Instant now = Instant.now();
        boolean exhausted = nextAttemptCount >= maxAttempts;
        String nextStatus = exhausted ? "FAILED" : "QUEUED";
        jdbcTemplate.update(
                """
                UPDATE email_outbox
                SET status = ?,
                    attempt_count = ?,
                    next_attempt_at = ?,
                    failure_category = ?,
                    last_error = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                nextStatus,
                nextAttemptCount,
                Timestamp.from(nextAttemptAt),
                failureCategory,
                truncate(lastError, 500),
                Timestamp.from(now),
                id);
        return nextStatus;
    }

    public Optional<OutboxSummaryRow> findSummaryById(UUID id) {
        List<OutboxSummaryRow> rows = jdbcTemplate.query(
                """
                SELECT id, recipient_user_id, recipient_email, email_type, subject, status,
                       attempt_count, max_attempts, next_attempt_at, last_attempt_at, sent_at,
                       failure_category, last_error, created_at
                FROM email_outbox
                WHERE id = ?
                """,
                (rs, rowNum) -> mapSummary(rs),
                id);
        return rows.stream().findFirst();
    }

    public boolean resetForRetry(UUID id) {
        Instant now = Instant.now();
        int updated = jdbcTemplate.update(
                """
                UPDATE email_outbox
                SET status = 'QUEUED',
                    attempt_count = 0,
                    next_attempt_at = ?,
                    failure_category = NULL,
                    last_error = NULL,
                    updated_at = ?
                WHERE id = ? AND status IN ('FAILED', 'QUEUED')
                """,
                Timestamp.from(now),
                Timestamp.from(now),
                id);
        return updated > 0;
    }

    public List<OutboxSummaryRow> listRecent(int limit) {
        return jdbcTemplate.query(
                """
                SELECT id, recipient_user_id, recipient_email, email_type, subject, status,
                       attempt_count, max_attempts, next_attempt_at, last_attempt_at, sent_at,
                       failure_category, last_error, created_at
                FROM email_outbox
                ORDER BY created_at DESC
                LIMIT ?
                """,
                (rs, rowNum) -> mapSummary(rs),
                Math.min(200, Math.max(1, limit)));
    }

    public Map<UUID, OutboxSummaryRow> findLatestByRecipientUserIds(Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", userIds.stream().map(id -> "?").toList());
        List<OutboxSummaryRow> rows = jdbcTemplate.query(
                """
                SELECT id, recipient_user_id, recipient_email, email_type, subject, status,
                       attempt_count, max_attempts, next_attempt_at, last_attempt_at, sent_at,
                       failure_category, last_error, created_at
                FROM email_outbox
                WHERE recipient_user_id IN (""" + placeholders + """
                )
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> mapSummary(rs),
                userIds.toArray());

        Map<UUID, OutboxSummaryRow> latest = new HashMap<>();
        for (OutboxSummaryRow row : rows) {
            if (row.recipientUserId() != null) {
                latest.putIfAbsent(row.recipientUserId(), row);
            }
        }
        return latest;
    }

    private static OutboxSummaryRow mapSummary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new OutboxSummaryRow(
                rs.getObject("id", UUID.class),
                rs.getObject("recipient_user_id", UUID.class),
                rs.getString("recipient_email"),
                rs.getString("email_type"),
                rs.getString("subject"),
                rs.getString("status"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                toInstant(rs.getTimestamp("next_attempt_at")),
                toInstant(rs.getTimestamp("last_attempt_at")),
                toInstant(rs.getTimestamp("sent_at")),
                rs.getString("failure_category"),
                rs.getString("last_error"),
                toInstant(rs.getTimestamp("created_at")));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public record OutboxJobRow(
            UUID id,
            UUID recipientUserId,
            String recipientEmail,
            String emailType,
            String subject,
            String htmlBody,
            String textBody,
            int attemptCount,
            int maxAttempts
    ) {
    }

    public record OutboxSummaryRow(
            UUID id,
            UUID recipientUserId,
            String recipientEmail,
            String emailType,
            String subject,
            String status,
            int attemptCount,
            int maxAttempts,
            Instant nextAttemptAt,
            Instant lastAttemptAt,
            Instant sentAt,
            String failureCategory,
            String lastError,
            Instant createdAt
    ) {
    }
}
