package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.actuate.health.SystemHealth;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.mail.provider=dev-capture",
                "spring.mail.host=localhost",
                "spring.mail.port=587",
                "spring.mail.username=",
                "spring.mail.password="
        })
@ActiveProfiles({"test", "prod"})
class ActuatorHealthConfigTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private HealthEndpoint healthEndpoint;

    @Test
    void actuatorHealthIsUpWithoutSmtpAndKeepsDatabaseHealthEnabled() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/actuator/health", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "UP");

        HealthComponent health = healthEndpoint.health();
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health).isInstanceOf(SystemHealth.class);
        Map<String, HealthComponent> components = ((SystemHealth) health).getComponents();
        assertThat(components).containsKey("db");
        assertThat(components.get("db").getStatus()).isEqualTo(Status.UP);
        assertThat(components).doesNotContainKey("mail");
    }
}
