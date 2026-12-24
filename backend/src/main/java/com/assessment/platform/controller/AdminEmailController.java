package com.assessment.platform.controller;

import com.assessment.platform.dto.UserDtos;
import com.assessment.platform.email.DevCaptureEmailSender;
import com.assessment.platform.email.EmailOutboxJdbcRepository;
import com.assessment.platform.email.EmailOutboxService;
import com.assessment.platform.email.MailProperties;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/emails")
@PreAuthorize("hasRole('ADMIN')")
public class AdminEmailController {

    private final EmailOutboxService emailOutboxService;
    private final UserService userService;
    private final MailProperties mailProperties;
    private final Optional<DevCaptureEmailSender> devCaptureEmailSender;
    private final ClientIpResolver ipResolver;

    public AdminEmailController(
            EmailOutboxService emailOutboxService,
            UserService userService,
            MailProperties mailProperties,
            Optional<DevCaptureEmailSender> devCaptureEmailSender,
            ClientIpResolver ipResolver) {
        this.emailOutboxService = emailOutboxService;
        this.userService = userService;
        this.mailProperties = mailProperties;
        this.devCaptureEmailSender = devCaptureEmailSender;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/pending-activations")
    public ResponseEntity<List<EmailOutboxService.PendingActivationItem>> listPendingActivations(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(emailOutboxService.listPendingActivations(page, size));
    }

    @PostMapping("/pending-activations/{userId}/resend")
    public ResponseEntity<Map<String, Object>> resendActivation(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID userId,
            HttpServletRequest httpRequest) {
        UserDtos.IssuedTokenResponse issued = userService.reissueProvisioningToken(
                userId, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(Map.of(
                "message", "Activation email queued for delivery.",
                "expiresAt", issued.expiresAt().toString()));
    }

    @GetMapping("/outbox")
    public ResponseEntity<List<EmailOutboxJdbcRepository.OutboxSummaryRow>> listOutbox(
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(emailOutboxService.listRecent(limit));
    }

    @PostMapping("/outbox/{outboxId}/retry")
    public ResponseEntity<EmailOutboxJdbcRepository.OutboxSummaryRow> retryOutbox(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID outboxId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(
                emailOutboxService.retryEmail(outboxId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/dev-captured")
    public ResponseEntity<List<DevCaptureEmailSender.CapturedEmail>> listDevCaptured() {
        if (!mailProperties.isDevCaptureEnabled() || devCaptureEmailSender.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Development mail capture is disabled.");
        }
        return ResponseEntity.ok(devCaptureEmailSender.get().listCaptured());
    }
}
