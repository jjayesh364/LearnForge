package com.assessment.platform.dto;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.AuthTokenType;
import com.assessment.platform.entity.UserRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class UserDtos {

    private UserDtos() {
    }

    public record CreateUserRequest(
            @NotBlank(message = "Name is required.")
            @Size(min = 2, max = 150, message = "Name must be between 2 and 150 characters.")
            String name,

            @NotBlank(message = "Email is required.")
            @Email(message = "Enter a valid email address.")
            @Size(max = 320, message = "Email must not exceed 320 characters.")
            String email,

            @NotNull(message = "Role is required.")
            UserRole role,

            String registrationNumber,
            String facultyIdentifier,
            String department,
            String programme,
            String semester,
            String sectionGroup,
            String academicYear,
            String designation) {
        public CreateUserRequest {
            name = name != null ? name.trim() : null;
            email = email != null ? email.trim() : null;
            registrationNumber = registrationNumber != null ? registrationNumber.trim() : null;
            facultyIdentifier = facultyIdentifier != null ? facultyIdentifier.trim() : null;
            department = department != null ? department.trim() : null;
            programme = programme != null ? programme.trim() : null;
            semester = semester != null ? semester.trim() : null;
            sectionGroup = sectionGroup != null ? sectionGroup.trim() : null;
            academicYear = academicYear != null ? academicYear.trim() : null;
            designation = designation != null ? designation.trim() : null;
        }
    }

    public record UpdateUserStatusRequest(
            @NotNull(message = "Target status is required.")
            AccountStatus status) {
    }

    public record IssuedTokenResponse(
            String oneTimeToken,
            AuthTokenType tokenType,
            Instant expiresAt) {
    }

    public record CreateUserResponse(
            AuthDtos.UserResponse user,
            IssuedTokenResponse provisioningToken) {
    }

    public record UserDetailResponse(
            AuthDtos.UserResponse user,
            List<LockDtos.AccountLockResponse> lockHistory) {
    }

    public record AdminDashboardResponse(
            long totalUsers,
            long activeUsers,
            long invitedUsers,
            long inactiveUsers,
            long lockedUsers,
            long totalAdmins,
            long totalFaculty,
            long totalStudents,
            long activeLockCount,
            List<AuditDtos.AuditLogResponse> recentAuditLogs) {
    }
}
