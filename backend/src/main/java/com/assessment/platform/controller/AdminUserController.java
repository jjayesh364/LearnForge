package com.assessment.platform.controller;

import com.assessment.platform.dto.AuditDtos;
import com.assessment.platform.dto.AuthDtos;
import com.assessment.platform.dto.UserDtos;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final UserService userService;
    private final ClientIpResolver ipResolver;

    public AdminUserController(UserService userService, ClientIpResolver ipResolver) {
        this.userService = userService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/dashboard")
    public ResponseEntity<UserDtos.AdminDashboardResponse> dashboard() {
        return ResponseEntity.ok(userService.getAdminDashboardStats());
    }

    @GetMapping("/users")
    public ResponseEntity<AuditDtos.PagedResponse<AuthDtos.UserResponse>> listUsers(
            @RequestParam(required = false) UserRole role,
            @RequestParam(required = false) AccountStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(userService.listUsers(role, status, search, page, size));
    }

    @PostMapping("/users")
    public ResponseEntity<UserDtos.CreateUserResponse> createUser(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody UserDtos.CreateUserRequest request,
            HttpServletRequest httpRequest) {
        UserDtos.CreateUserResponse created = userService.createUser(
                request,
                principal.getUserId(),
                ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/users/{id}")
    public ResponseEntity<UserDtos.UserDetailResponse> getUserDetail(@PathVariable UUID id) {
        return ResponseEntity.ok(userService.getUserDetail(id));
    }

    @PatchMapping("/users/{id}/status")
    public ResponseEntity<AuthDtos.UserResponse> updateUserStatus(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID id,
            @Valid @RequestBody UserDtos.UpdateUserStatusRequest request,
            HttpServletRequest httpRequest) {
        AuthDtos.UserResponse updated = userService.updateUserStatus(
                id,
                request.status(),
                principal.getUserId(),
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/users/{id}/reissue-token")
    public ResponseEntity<UserDtos.IssuedTokenResponse> reissueToken(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID id,
            HttpServletRequest httpRequest) {
        UserDtos.IssuedTokenResponse issued = userService.reissueProvisioningToken(
                id,
                principal.getUserId(),
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(issued);
    }
}
