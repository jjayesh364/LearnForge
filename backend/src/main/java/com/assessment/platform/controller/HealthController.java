package com.assessment.platform.controller;

import com.assessment.platform.dto.HealthDtos;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import javax.sql.DataSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping
    public ResponseEntity<HealthDtos.HealthResponse> health() {
        boolean dbUp = isDatabaseReachable();
        if (!dbUp) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new HealthDtos.HealthResponse("DEGRADED", "UNREACHABLE", Instant.now()));
        }
        return ResponseEntity.ok(new HealthDtos.HealthResponse("UP", "CONNECTED", Instant.now()));
    }

    private boolean isDatabaseReachable() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT 1");
             ResultSet rs = statement.executeQuery()) {
            return rs.next();
        } catch (Exception ex) {
            return false;
        }
    }
}
