package com.assessment.platform.controller;

import com.assessment.platform.dto.HealthDtos;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/student")
@PreAuthorize("hasRole('STUDENT')")
public class StudentController {

    @GetMapping("/overview")
    public ResponseEntity<HealthDtos.RoleOverviewResponse> overview() {
        return ResponseEntity.ok(new HealthDtos.RoleOverviewResponse(
                "STUDENT",
                "Student workspace verified. Enrolled courses, chapter progression, quizzes, and coding assessments arrive in later phases.",
                "PHASE_1_FOUNDATION"));
    }
}
