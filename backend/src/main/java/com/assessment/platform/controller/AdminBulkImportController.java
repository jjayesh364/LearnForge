package com.assessment.platform.controller;

import com.assessment.platform.dto.BulkImportDtos;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.ExcelImportService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/admin/bulk-imports")
@PreAuthorize("hasRole('ADMIN')")
public class AdminBulkImportController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final ExcelImportService excelImportService;
    private final ClientIpResolver ipResolver;

    public AdminBulkImportController(ExcelImportService excelImportService, ClientIpResolver ipResolver) {
        this.excelImportService = excelImportService;
        this.ipResolver = ipResolver;
    }

    @GetMapping("/templates/{role}")
    public ResponseEntity<byte[]> downloadTemplate(@PathVariable String role) {
        UserRole targetRole = "faculty".equalsIgnoreCase(role) ? UserRole.FACULTY : UserRole.STUDENT;
        byte[] bytes = excelImportService.generateTemplate(targetRole);
        String filename = targetRole == UserRole.FACULTY
                ? "faculty_import_template.xlsx"
                : "student_import_template.xlsx";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<BulkImportDtos.BulkImportPreviewResponse> preview(
            @RequestParam UserRole targetRole,
            @RequestParam("file") MultipartFile file) {
        return ResponseEntity.ok(excelImportService.previewUpload(targetRole, file));
    }

    @PostMapping("/execute")
    public ResponseEntity<BulkImportDtos.BulkImportDetailResponse> execute(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @Valid @RequestBody BulkImportDtos.BulkImportExecuteRequest request,
            HttpServletRequest httpRequest) {
        BulkImportDtos.BulkImportDetailResponse result = excelImportService.executeImport(
                request, principal.getUserId(), ipResolver.resolve(httpRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @GetMapping
    public ResponseEntity<List<BulkImportDtos.BulkImportJobResponse>> listImports(
            @RequestParam(defaultValue = "25") int limit) {
        return ResponseEntity.ok(excelImportService.listImports(limit));
    }

    @GetMapping("/{importId}")
    public ResponseEntity<BulkImportDtos.BulkImportDetailResponse> getImportDetail(@PathVariable UUID importId) {
        return ResponseEntity.ok(excelImportService.getImportDetail(importId));
    }

    @PostMapping("/{importId}/retry")
    public ResponseEntity<BulkImportDtos.BulkImportDetailResponse> retryFailedRows(
            @AuthenticationPrincipal PlatformUserDetails principal,
            @PathVariable UUID importId,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(excelImportService.retryFailedRows(
                importId, principal.getUserId(), ipResolver.resolve(httpRequest)));
    }

    @GetMapping("/{importId}/error-report")
    public ResponseEntity<byte[]> downloadErrorReport(@PathVariable UUID importId) {
        byte[] bytes = excelImportService.generateErrorReport(importId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(
                ContentDisposition.attachment().filename("bulk_import_errors_" + importId + ".xlsx").build());
        return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
    }
}
