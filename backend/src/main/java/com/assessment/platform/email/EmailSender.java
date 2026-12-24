package com.assessment.platform.email;

public interface EmailSender {

    EmailSendResult send(EmailMessage message);

    record EmailMessage(
            String to,
            String subject,
            String htmlBody,
            String textBody
    ) {
    }

    record EmailSendResult(
            boolean accepted,
            String providerMessageId,
            String failureCategory,
            String errorMessage
    ) {
        public static EmailSendResult success(String providerMessageId) {
            return new EmailSendResult(true, providerMessageId, null, null);
        }

        public static EmailSendResult failure(String failureCategory, String errorMessage) {
            return new EmailSendResult(false, null, failureCategory, errorMessage);
        }
    }
}
