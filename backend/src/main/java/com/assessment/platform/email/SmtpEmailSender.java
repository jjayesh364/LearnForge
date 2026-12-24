package com.assessment.platform.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.mail.provider", havingValue = "smtp")
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    private final JavaMailSender mailSender;
    private final MailProperties mailProperties;

    public SmtpEmailSender(JavaMailSender mailSender, MailProperties mailProperties) {
        this.mailSender = mailSender;
        this.mailProperties = mailProperties;
    }

    @Override
    public EmailSendResult send(EmailMessage message) {
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, "UTF-8");
            helper.setFrom(new InternetAddress(mailProperties.getFromAddress(), mailProperties.getFromName()));
            helper.setTo(message.to());
            helper.setSubject(message.subject());
            helper.setText(message.textBody(), message.htmlBody());

            mailSender.send(mimeMessage);
            String messageId = mimeMessage.getMessageID();
            return EmailSendResult.success(messageId != null ? messageId : "smtp-accepted");
        } catch (MailAuthenticationException ex) {
            log.warn("SMTP authentication failed during email delivery");
            return EmailSendResult.failure("AUTH_FAILURE", "SMTP authentication failed.");
        } catch (MailParseException | UnsupportedEncodingException ex) {
            log.warn("SMTP rejected invalid recipient or message encoding");
            return EmailSendResult.failure("INVALID_RECIPIENT", "Invalid email recipient or formatting.");
        } catch (MailException | MessagingException ex) {
            log.warn("Transient SMTP delivery error: {}", ex.getClass().getSimpleName());
            return EmailSendResult.failure("TRANSIENT_SMTP_ERROR", "Temporary SMTP delivery failure.");
        } catch (RuntimeException ex) {
            log.warn("Unexpected email delivery error: {}", ex.getClass().getSimpleName());
            return EmailSendResult.failure("DELIVERY_ERROR", "Unexpected email delivery failure.");
        }
    }
}
