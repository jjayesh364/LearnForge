package com.assessment.platform.dto;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.UserRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "Email is required.")
            @Email(message = "Enter a valid email address.")
            @Size(max = 320, message = "Email must not exceed 320 characters.")
            String email,

            @NotBlank(message = "Password is required.")
            @Size(max = 128, message = "Password length is invalid.")
            String password) {
        public LoginRequest {
            email = email != null ? email.trim() : null;
        }
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "Current password is required.")
            @Size(max = 128, message = "Password length is invalid.")
            String currentPassword,

            @NotBlank(message = "New password is required.")
            @Size(min = 12, max = 128, message = "New password must be between 12 and 128 characters.")
            String newPassword) {
    }

    public record ActivateAccountRequest(
            @NotBlank(message = "Activation or reset token is required.")
            @Size(min = 16, max = 256, message = "Token format is invalid.")
            String token,

            @NotBlank(message = "Password is required.")
            @Size(min = 12, max = 128, message = "Password must be between 12 and 128 characters.")
            String newPassword) {
    }

    public record UserResponse(
            UUID id,
            String name,
            String email,
            UserRole role,
            AccountStatus status,
            boolean mustChangePassword,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record ApiMessageResponse(String message) {
    }

    public record EmailActionRequest(
            @NotBlank(message = "Email is required.")
            @Email(message = "Enter a valid email address.")
            @Size(max = 320, message = "Email must not exceed 320 characters.")
            String email) {
        public EmailActionRequest {
            email = email != null ? email.trim() : null;
        }
    }
}
