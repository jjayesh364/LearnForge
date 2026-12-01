package com.assessment.platform.controller;

import com.assessment.platform.dto.HealthDtos;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/faculty")
@PreAuthorize("hasRole('FACULTY')")
public class FacultyController {

    @GetMapping("/overview")
    public ResponseEntity<HealthDtos.RoleOverviewResponse> overview() {
        return ResponseEntity.ok(new HealthDtos.RoleOverviewResponse(
                "FACULTY",
                "Faculty workspace verified. Course authoring, AI question review, and assessment management arrive in later phases.",
                "PHASE_1_FOUNDATION"));
    }
}
