package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.assessment.platform.email.BrevoEmailSender;
import com.assessment.platform.email.EmailSender;
import com.assessment.platform.email.MailProperties;
import java.io.IOException;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@ExtendWith(OutputCaptureExtension.class)
class BrevoEmailSenderTests {

    private static final String FAKE_API_KEY = "xkeysib-test-secret-never-log-123456";

    private MailProperties mailProperties;
    private MockRestServiceServer server;
    private BrevoEmailSender sender;

    @BeforeEach
    void setUp() {
        mailProperties = new MailProperties();
        mailProperties.setProvider("brevo");
        mailProperties.setFromName("LearnForge");
        mailProperties.setFromAddress("noreply@learnforge.example");
        mailProperties.getBrevo().setApiKey(FAKE_API_KEY);
        mailProperties.getBrevo().setBaseUrl("https://api.brevo.com");

        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.brevo.com");
        server = MockRestServiceServer.bindTo(builder).build();
        sender = new BrevoEmailSender(mailProperties, builder.build());
    }

    @Test
    void sendsTransactionalEmailWithApiKeyHeaderAndMaps201MessageId(CapturedOutput output) {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("api-key", FAKE_API_KEY))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.sender.name").value("LearnForge"))
                .andExpect(jsonPath("$.sender.email").value("noreply@learnforge.example"))
                .andExpect(jsonPath("$.to[0].email").value("student@university.edu"))
                .andExpect(jsonPath("$.subject").value("Activate your account"))
                .andExpect(jsonPath("$.htmlContent").value("<p>Hello</p>"))
                .andExpect(jsonPath("$.textContent").value("Hello"))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"messageId\":\"<20261227.123@smtp-relay.mailin.fr>\"}"));

        EmailSender.EmailSendResult result = sender.send(new EmailSender.EmailMessage(
                "student@university.edu",
                "Activate your account",
                "<p>Hello</p>",
                "Hello"));

        server.verify();
        assertThat(result.accepted()).isTrue();
        assertThat(result.providerMessageId()).isEqualTo("<20261227.123@smtp-relay.mailin.fr>");
        assertThat(result.failureCategory()).isNull();
        assertThat(output.getOut()).doesNotContain(FAKE_API_KEY);
    }

    @Test
    void maps401And403ToAuthFailureWithoutLeakingApiKey(CapturedOutput output) {
        for (HttpStatus status : new HttpStatus[]{HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN}) {
            server.reset();
            server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                    .andRespond(withStatus(status).body("{\"message\":\"Key not found: " + FAKE_API_KEY + "\"}"));

            EmailSender.EmailSendResult result = sender.send(sampleMessage());
            server.verify();

            assertThat(result.accepted()).isFalse();
            assertThat(result.failureCategory()).isEqualTo("AUTH_FAILURE");
            assertThat(result.errorMessage()).doesNotContain(FAKE_API_KEY);
        }
        assertThat(output.getOut()).doesNotContain(FAKE_API_KEY);
    }

    @Test
    void maps400ToInvalidRequest() {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"code\":\"invalid_parameter\"}"));

        EmailSender.EmailSendResult result = sender.send(sampleMessage());
        server.verify();

        assertThat(result.accepted()).isFalse();
        assertThat(result.failureCategory()).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void maps429ToRateLimited() {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        EmailSender.EmailSendResult result = sender.send(sampleMessage());
        server.verify();

        assertThat(result.accepted()).isFalse();
        assertThat(result.failureCategory()).isEqualTo("RATE_LIMITED");
    }

    @Test
    void maps5xxToTransientProviderError() {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        EmailSender.EmailSendResult result = sender.send(sampleMessage());
        server.verify();

        assertThat(result.accepted()).isFalse();
        assertThat(result.failureCategory()).isEqualTo("TRANSIENT_PROVIDER_ERROR");
    }

    @Test
    void mapsSocketTimeoutToNetworkTimeoutWithoutLeakingApiKey(CapturedOutput output) {
        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andRespond(request -> {
                    throw new SocketTimeoutException("Read timed out for " + FAKE_API_KEY);
                });

        EmailSender.EmailSendResult result = sender.send(sampleMessage());
        server.verify();

        assertThat(result.accepted()).isFalse();
        assertThat(result.failureCategory()).isEqualTo("NETWORK_TIMEOUT");
        assertThat(result.errorMessage()).doesNotContain(FAKE_API_KEY);
        assertThat(output.getOut()).doesNotContain(FAKE_API_KEY);
    }

    @Test
    void failsFastWhenBrevoSelectedWithoutApiKey() {
        MailProperties missingKeyProps = new MailProperties();
        missingKeyProps.setProvider("brevo");
        missingKeyProps.getBrevo().setApiKey("   ");

        assertThatThrownBy(() -> new BrevoEmailSender(missingKeyProps, RestClient.builder()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BREVO_API_KEY");
    }

    private static EmailSender.EmailMessage sampleMessage() {
        return new EmailSender.EmailMessage(
                "student@university.edu",
                "Subject",
                "<p>Body</p>",
                "Body");
    }
}
