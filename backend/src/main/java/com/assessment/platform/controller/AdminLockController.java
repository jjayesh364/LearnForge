package com.assessment.platform.controller;

import com.assessment.platform.dto.AuditDtos;
import com.assessment.platform.dto.LockDtos;
import com.assessment.platform.entity.LockStatus;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.AccountLockService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminLockController {

    private final AccountLockService accountLockService;
    private final ClientIpResolver ipResolver;

    public AdminLockController(AccountLockService accountLockService, ClientIpResolver ipResolver) {
        this.accountLockService = accountLockService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/locks")
    public ResponseEntity<AuditDtos.PagedResponse<LockDtos.AccountLockResponse>> listLocks(
            @RequestParam(required = false) LockStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(accountLockService.listLocks(status, page, size));
    }

    @PostMapping("/users/{id}/lock")
    public ResponseEntity<LockDtos.AccountLockResponse> lockAccount(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID id,
            @Valid @RequestBody LockDtos.LockAccountRequest request,
            HttpServletRequest httpRequest) {
        LockDtos.AccountLockResponse lock = accountLockService.lockAccount(
                id,
                request,
                principal.getUserId(),
                ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(lock);
    }

    @PostMapping("/locks/{lockId}/unlock")
    public ResponseEntity<LockDtos.AccountLockResponse> unlockAccount(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID lockId,
            @Valid @RequestBody LockDtos.UnlockAccountRequest request,
            HttpServletRequest httpRequest) {
        LockDtos.AccountLockResponse unlocked = accountLockService.unlockAccount(
                lockId,
                request,
                principal.getUserId(),
                ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(unlocked);
    }
}
