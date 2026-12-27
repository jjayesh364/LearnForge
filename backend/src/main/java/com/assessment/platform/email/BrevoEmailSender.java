package com.assessment.platform.email;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Transactional email provider using Brevo's v3 HTTPS API (/v3/smtp/email).
 * Retries and backoff are delegated exclusively to {@link EmailOutboxService}.
 */
@Component
@ConditionalOnProperty(name = "app.mail.provider", havingValue = "brevo")
public class BrevoEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(BrevoEmailSender.class);
    private static final String SEND_EMAIL_PATH = "/v3/smtp/email";

    private final MailProperties mailProperties;
    private final RestClient restClient;
    private final String apiKey;

    @Autowired
    public BrevoEmailSender(MailProperties mailProperties, RestClient.Builder restClientBuilder) {
        this(mailProperties, configureBuilder(mailProperties, restClientBuilder).build());
    }

    public BrevoEmailSender(MailProperties mailProperties, RestClient restClient) {
        this.mailProperties = mailProperties;
        String configuredKey = mailProperties.getBrevo() != null ? mailProperties.getBrevo().getApiKey() : null;
        if (!StringUtils.hasText(configuredKey)) {
            throw new IllegalStateException("BREVO_API_KEY must be configured when app.mail.provider=brevo.");
        }
        this.apiKey = configuredKey.trim();
        this.restClient = restClient;
    }

    static RestClient.Builder configureBuilder(MailProperties mailProperties, RestClient.Builder builder) {
        MailProperties.Brevo brevo = mailProperties.getBrevo();
        String baseUrl = StringUtils.hasText(brevo.getBaseUrl())
                ? brevo.getBaseUrl().trim().replaceAll("/+$", "")
                : "https://api.brevo.com";

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(Math.max(100, brevo.getConnectTimeoutMs())));
        requestFactory.setReadTimeout(Duration.ofMillis(Math.max(100, brevo.getRequestTimeoutMs())));

        return builder.baseUrl(baseUrl).requestFactory(requestFactory);
    }

    @Override
    public EmailSendResult send(EmailMessage message) {
        BrevoSendRequest payload = new BrevoSendRequest(
                new BrevoSender(mailProperties.getFromName(), mailProperties.getFromAddress()),
                List.of(new BrevoRecipient(message.to())),
                message.subject(),
                message.htmlBody(),
                message.textBody());

        try {
            ResponseEntity<BrevoSendResponse> response = restClient.post()
                    .uri(SEND_EMAIL_PATH)
                    .header("api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toEntity(BrevoSendResponse.class);

            BrevoSendResponse body = response.getBody();
            String messageId = (body != null && StringUtils.hasText(body.messageId()))
                    ? body.messageId().trim()
                    : "brevo-accepted";
            return EmailSendResult.success(messageId);
        } catch (HttpClientErrorException ex) {
            int status = ex.getStatusCode().value();
            if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
                log.warn("Brevo API authentication failed (status={})", status);
                return EmailSendResult.failure("AUTH_FAILURE", "Brevo API authentication failed.");
            }
            if (status == HttpStatus.TOO_MANY_REQUESTS.value()) {
                log.warn("Brevo API rate limit exceeded (status=429)");
                return EmailSendResult.failure("RATE_LIMITED", "Brevo API rate limit exceeded.");
            }
            log.warn("Brevo API rejected email request (status={})", status);
            return EmailSendResult.failure("INVALID_REQUEST", "Brevo rejected email request (HTTP " + status + ").");
        } catch (HttpServerErrorException ex) {
            int status = ex.getStatusCode().value();
            log.warn("Transient Brevo API server error (status={})", status);
            return EmailSendResult.failure("TRANSIENT_PROVIDER_ERROR", "Temporary Brevo server failure (HTTP " + status + ").");
        } catch (ResourceAccessException ex) {
            if (isTimeout(ex)) {
                log.warn("Brevo API request timed out");
                return EmailSendResult.failure("NETWORK_TIMEOUT", "Brevo API request timed out.");
            }
            log.warn("Transient Brevo API network error: {}", ex.getClass().getSimpleName());
            return EmailSendResult.failure("TRANSIENT_NETWORK_ERROR", "Temporary Brevo network failure.");
        } catch (RuntimeException ex) {
            log.warn("Unexpected Brevo email delivery error: {}", ex.getClass().getSimpleName());
            return EmailSendResult.failure("DELIVERY_ERROR", "Unexpected Brevo email delivery failure.");
        }
    }

    private static boolean isTimeout(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof SocketTimeoutException || cur instanceof HttpTimeoutException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    record BrevoSendRequest(
            BrevoSender sender,
            List<BrevoRecipient> to,
            String subject,
            String htmlContent,
            String textContent
    ) {
    }

    record BrevoSender(String name, String email) {
    }

    record BrevoRecipient(String email) {
    }

    record BrevoSendResponse(String messageId) {
    }
}
