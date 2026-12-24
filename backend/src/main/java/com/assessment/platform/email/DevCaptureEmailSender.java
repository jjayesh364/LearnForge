package com.assessment.platform.email;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.mail.provider", havingValue = "dev-capture", matchIfMissing = true)
public class DevCaptureEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(DevCaptureEmailSender.class);
    private static final int MAX_CAPTURED = 200;

    private final MailProperties mailProperties;
    private final Deque<CapturedEmail> captured = new ConcurrentLinkedDeque<>();

    public DevCaptureEmailSender(MailProperties mailProperties) {
        this.mailProperties = mailProperties;
    }

    @Override
    public EmailSendResult send(EmailMessage message) {
        String id = "dev-capture-" + UUID.randomUUID();
        if (mailProperties.isDevCaptureEnabled()) {
            captured.addFirst(new CapturedEmail(id, message.to(), message.subject(), message.htmlBody(), message.textBody(), Instant.now()));
            while (captured.size() > MAX_CAPTURED) {
                captured.pollLast();
            }
        }
        // Never log raw tokens or bodies
        log.info("Captured development email id={} subject={}", id, message.subject());
        return EmailSendResult.success(id);
    }

    public List<CapturedEmail> listCaptured() {
        if (!mailProperties.isDevCaptureEnabled()) {
            return List.of();
        }
        return new ArrayList<>(captured);
    }

    public void clear() {
        captured.clear();
    }

    public record CapturedEmail(
            String id,
            String to,
            String subject,
            String htmlBody,
            String textBody,
            Instant capturedAt
    ) {
    }
}
