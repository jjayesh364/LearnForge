package com.assessment.platform.controller;

import com.assessment.platform.dto.AuthDtos;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final ClientIpResolver ipResolver;

    public AuthController(AuthService authService, ClientIpResolver ipResolver) {
        this.authService = authService;
        this.ipResolver = ipResolver;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthDtos.UserResponse> login(
            @Valid @RequestBody AuthDtos.LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        AuthDtos.UserResponse user = authService.login(
                request,
                httpRequest,
                httpResponse,
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(user);
    }

    @PostMapping("/logout")
    public ResponseEntity<AuthDtos.ApiMessageResponse> logout(
            @AuthenticationPrincipal PlatformUserDetails principal,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        authService.logout(
                principal != null ? principal.getUserId() : null,
                httpRequest,
                httpResponse,
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(new AuthDtos.ApiMessageResponse("Logged out successfully."));
    }

    @GetMapping("/me")
    public ResponseEntity<AuthDtos.UserResponse> me(
            @AuthenticationPrincipal PlatformUserDetails principal) {
        return ResponseEntity.ok(authService.getCurrentUser(principal.getUserId()));
    }

    @PostMapping("/change-password")
    public ResponseEntity<AuthDtos.ApiMessageResponse> changePassword(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody AuthDtos.ChangePasswordRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        authService.changePassword(
                principal.getUserId(),
                request,
                httpRequest,
                httpResponse,
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(new AuthDtos.ApiMessageResponse("Password changed successfully."));
    }

    @PostMapping("/activate")
    public ResponseEntity<AuthDtos.UserResponse> activate(
            @Valid @RequestBody AuthDtos.ActivateAccountRequest request,
            HttpServletRequest httpRequest) {
        AuthDtos.UserResponse user = authService.activateOrResetWithToken(
                request,
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(user);
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<AuthDtos.ApiMessageResponse> forgotPassword(
            @Valid @RequestBody AuthDtos.EmailActionRequest request,
            HttpServletRequest httpRequest) {
        authService.requestPasswordReset(request.email(), ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(new AuthDtos.ApiMessageResponse(
                "If an active account exists for that email address, password reset instructions have been sent."));
    }

    @PostMapping("/resend-activation")
    public ResponseEntity<AuthDtos.ApiMessageResponse> resendActivation(
            @Valid @RequestBody AuthDtos.EmailActionRequest request,
            HttpServletRequest httpRequest) {
        authService.requestActivationResend(request.email(), ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(new AuthDtos.ApiMessageResponse(
                "If an account awaiting activation exists for that email address, a new activation email has been sent."));
    }
}
