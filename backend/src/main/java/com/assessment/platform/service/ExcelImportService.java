package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.BulkImportDtos;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.BulkImportJdbcRepository;
import com.assessment.platform.repository.UserRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ExcelImportService {

    public static final long MAX_EXCEL_FILE_BYTES = 5L * 1024 * 1024;
    public static final int MAX_IMPORT_ROWS = 2000;

    private final BulkImportJdbcRepository bulkImportRepository;
    private final UserRepository userRepository;
    private final BulkImportRowProcessor rowProcessor;
    private final AuditService auditService;
    private final UserProvisioningValidator provisioningValidator;

    public ExcelImportService(
            BulkImportJdbcRepository bulkImportRepository,
            UserRepository userRepository,
            BulkImportRowProcessor rowProcessor,
            AuditService auditService,
            UserProvisioningValidator provisioningValidator) {
        this.bulkImportRepository = bulkImportRepository;
        this.userRepository = userRepository;
        this.rowProcessor = rowProcessor;
        this.auditService = auditService;
        this.provisioningValidator = provisioningValidator;
    }

    public byte[] generateTemplate(UserRole role) {
        if (role != UserRole.STUDENT && role != UserRole.FACULTY) {
            throw new InvalidOperationException("Bulk import templates are only available for STUDENT or FACULTY.");
        }
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(role == UserRole.STUDENT ? "Students" : "Faculty");
            CellStyle headerStyle = workbook.createCellStyle();
            Font bold = workbook.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);

            Row header = sheet.createRow(0);
            List<String> headers = role == UserRole.STUDENT
                    ? List.of("Full Name*", "Email*", "Registration Number*", "Department*", "Programme*", "Semester*", "Section / Group", "Academic Year")
                    : List.of("Full Name*", "Institutional Email*", "Faculty Identifier*", "Department*", "Designation");

            for (int i = 0; i < headers.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(i, 24 * 256);
            }

            Row sample = sheet.createRow(1);
            if (role == UserRole.STUDENT) {
                sample.createCell(0).setCellValue("Ada Lovelace");
                sample.createCell(1).setCellValue("ada.lovelace@university.edu");
                sample.createCell(2).setCellValue("REG2026001");
                sample.createCell(3).setCellValue("Computer Science");
                sample.createCell(4).setCellValue("B.Tech CSE");
                sample.createCell(5).setCellValue("Semester 3");
                sample.createCell(6).setCellValue("Section A");
                sample.createCell(7).setCellValue("2026-2027");
            } else {
                sample.createCell(0).setCellValue("Dr. Alan Turing");
                sample.createCell(1).setCellValue("alan.turing@university.edu");
                sample.createCell(2).setCellValue("FAC2026001");
                sample.createCell(3).setCellValue("Computer Science");
                sample.createCell(4).setCellValue("Associate Professor");
            }

            Sheet notes = workbook.createSheet("Instructions");
            notes.createRow(0).createCell(0).setCellValue("LearnForge Bulk Import Instructions");
            notes.createRow(1).createCell(0).setCellValue("1. Do not include passwords. Each imported user receives an activation email.");
            notes.createRow(2).createCell(0).setCellValue("2. Columns marked with * are required. Emails and identifiers must be unique.");
            notes.createRow(3).createCell(0).setCellValue(role == UserRole.STUDENT
                    ? "3. Student required: Full Name, Email, Registration Number, Department, Programme, Semester (1-12 or Semester 1-12). Optional: Section / Group, Academic Year (YYYY-YYYY)."
                    : "3. Faculty required: Full Name, Institutional Email, Faculty Identifier, Department. Optional: Designation.");
            notes.createRow(4).createCell(0).setCellValue("4. Replace the sample row before uploading.");
            notes.setColumnWidth(0, 96 * 256);

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to generate Excel template.", ex);
        }
    }

    public BulkImportDtos.BulkImportPreviewResponse previewUpload(UserRole targetRole, MultipartFile file) {
        if (targetRole != UserRole.STUDENT && targetRole != UserRole.FACULTY) {
            throw new InvalidOperationException("Bulk import only supports STUDENT or FACULTY roles.");
        }
        validateExcelFile(file);

        List<BulkImportDtos.ImportRowInput> parsed = parseExcelRows(targetRole, file);
        List<BulkImportDtos.ParsedUserRow> validated = validateRows(targetRole, parsed);
        int validCount = (int) validated.stream().filter(BulkImportDtos.ParsedUserRow::valid).count();

        return new BulkImportDtos.BulkImportPreviewResponse(
                targetRole,
                sanitizeFilename(file.getOriginalFilename()),
                validated.size(),
                validCount,
                validated.size() - validCount,
                validated);
    }

    public BulkImportDtos.BulkImportDetailResponse executeImport(
            BulkImportDtos.BulkImportExecuteRequest request,
            UUID adminUserId,
            String ipAddress) {
        if (request.targetRole() != UserRole.STUDENT && request.targetRole() != UserRole.FACULTY) {
            throw new InvalidOperationException("Bulk import only supports STUDENT or FACULTY roles.");
        }
        if (request.rows().size() > MAX_IMPORT_ROWS) {
            throw new InvalidOperationException("Maximum " + MAX_IMPORT_ROWS + " rows allowed per import.");
        }

        List<BulkImportDtos.ParsedUserRow> prevalidated = validateRows(request.targetRole(), request.rows());
        String filename = sanitizeFilename(request.filename());

        UUID importId = bulkImportRepository.createImportJob(
                request.targetRole(),
                filename,
                adminUserId,
                "COMPLETED",
                request.rows().size(),
                0,
                0,
                0);

        int createdCount = 0;
        int failedCount = 0;

        for (int i = 0; i < request.rows().size(); i++) {
            BulkImportDtos.ImportRowInput input = request.rows().get(i);
            BulkImportDtos.ParsedUserRow validation = prevalidated.get(i);

            if (!validation.valid()) {
                failedCount++;
                bulkImportRepository.insertImportRow(
                        importId,
                        input.rowNumber(),
                        input.fullName(),
                        input.email(),
                        input.identifier(),
                        input.department(),
                        input.programme(),
                        input.semester(),
                        input.sectionGroup(),
                        input.academicYear(),
                        input.designation(),
                        "FAILED",
                        String.join("; ", validation.errors()),
                        null);
                continue;
            }

            try {
                BulkImportRowProcessor.RowOutcome outcome =
                        rowProcessor.processSingleRow(request.targetRole(), input, adminUserId);
                if ("CREATED".equals(outcome.status())) {
                    createdCount++;
                    bulkImportRepository.insertImportRow(
                            importId,
                            input.rowNumber(),
                            input.fullName(),
                            User.normalizeEmail(input.email()),
                            input.identifier(),
                            input.department(),
                            input.programme(),
                            input.semester(),
                            input.sectionGroup(),
                            input.academicYear(),
                            input.designation(),
                            "CREATED",
                            null,
                            outcome.createdUserId());
                } else {
                    failedCount++;
                    bulkImportRepository.insertImportRow(
                            importId,
                            input.rowNumber(),
                            input.fullName(),
                            input.email(),
                            input.identifier(),
                            input.department(),
                            input.programme(),
                            input.semester(),
                            input.sectionGroup(),
                            input.academicYear(),
                            input.designation(),
                            "FAILED",
                            outcome.errorMessage(),
                            null);
                }
            } catch (RuntimeException ex) {
                failedCount++;
                bulkImportRepository.insertImportRow(
                        importId,
                        input.rowNumber(),
                        input.fullName(),
                        input.email(),
                        input.identifier(),
                        input.department(),
                        input.programme(),
                        input.semester(),
                        input.sectionGroup(),
                        input.academicYear(),
                        input.designation(),
                        "FAILED",
                        "Unable to provision account due to duplicate or invalid data.",
                        null);
            }
        }

        String jobStatus = failedCount == 0
                ? "COMPLETED"
                : createdCount == 0 ? "FAILED" : "PARTIAL_FAILURE";
        bulkImportRepository.updateJobCounts(importId, jobStatus, createdCount, failedCount, 0);

        auditService.recordEvent(
                adminUserId,
                AuditAction.BULK_USER_IMPORT_EXECUTED,
                "USER_BULK_IMPORT",
                importId.toString(),
                Map.of(
                        "targetRole", request.targetRole().name(),
                        "totalRows", request.rows().size(),
                        "createdCount", createdCount,
                        "failedCount", failedCount),
                ipAddress);

        return getImportDetail(importId);
    }

    public BulkImportDtos.BulkImportDetailResponse retryFailedRows(
            UUID importId,
            UUID adminUserId,
            String ipAddress) {
        BulkImportDtos.BulkImportJobResponse job = bulkImportRepository.findJob(importId)
                .orElseThrow(() -> new ResourceNotFoundException("Bulk import record not found."));
        UserRole targetRole = UserRole.valueOf(job.targetRole());
        List<BulkImportDtos.BulkImportRowResultResponse> rows = bulkImportRepository.listRows(importId);

        int createdCount = 0;
        int failedCount = 0;
        int skippedCount = 0;

        for (BulkImportDtos.BulkImportRowResultResponse row : rows) {
            if ("CREATED".equals(row.rowStatus())) {
                createdCount++;
                continue;
            }
            if ("SKIPPED".equals(row.rowStatus())) {
                skippedCount++;
                continue;
            }

            BulkImportDtos.ImportRowInput input = new BulkImportDtos.ImportRowInput(
                    row.rowNumber(),
                    row.fullName(),
                    row.email(),
                    row.identifier(),
                    row.department(),
                    row.programme(),
                    row.semester(),
                    row.sectionGroup(),
                    row.academicYear(),
                    row.designation());

            List<String> rowErrors = validateSingleRowBasics(targetRole, input);
            if (!rowErrors.isEmpty()) {
                failedCount++;
                bulkImportRepository.updateRowResult(row.id(), "FAILED", String.join("; ", rowErrors), null);
                continue;
            }

            try {
                BulkImportRowProcessor.RowOutcome outcome =
                        rowProcessor.processSingleRow(targetRole, input, adminUserId);
                if ("CREATED".equals(outcome.status())) {
                    createdCount++;
                    bulkImportRepository.updateRowResult(row.id(), "CREATED", null, outcome.createdUserId());
                } else {
                    failedCount++;
                    bulkImportRepository.updateRowResult(row.id(), "FAILED", outcome.errorMessage(), null);
                }
            } catch (RuntimeException ex) {
                failedCount++;
                bulkImportRepository.updateRowResult(row.id(), "FAILED", "Unable to provision account.", null);
            }
        }

        String jobStatus = failedCount == 0
                ? "COMPLETED"
                : createdCount == 0 ? "FAILED" : "PARTIAL_FAILURE";
        bulkImportRepository.updateJobCounts(importId, jobStatus, createdCount, failedCount, skippedCount);

        auditService.recordEvent(
                adminUserId,
                AuditAction.BULK_USER_IMPORT_RETRIED,
                "USER_BULK_IMPORT",
                importId.toString(),
                Map.of("createdCount", createdCount, "failedCount", failedCount),
                ipAddress);

        return getImportDetail(importId);
    }

    public byte[] generateErrorReport(UUID importId) {
        BulkImportDtos.BulkImportDetailResponse detail = getImportDetail(importId);
        List<BulkImportDtos.BulkImportRowResultResponse> failedRows = detail.rows().stream()
                .filter(r -> "FAILED".equals(r.rowStatus()))
                .toList();

        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Failed Rows");
            Row header = sheet.createRow(0);
            String[] cols = {"Row #", "Full Name", "Email", "Identifier", "Department", "Error"};
            for (int i = 0; i < cols.length; i++) {
                header.createCell(i).setCellValue(cols[i]);
                sheet.setColumnWidth(i, i == 5 ? 48 * 256 : 22 * 256);
            }

            int rIdx = 1;
            for (BulkImportDtos.BulkImportRowResultResponse row : failedRows) {
                Row r = sheet.createRow(rIdx++);
                r.createCell(0).setCellValue(row.rowNumber());
                r.createCell(1).setCellValue(nullSafe(row.fullName()));
                r.createCell(2).setCellValue(nullSafe(row.email()));
                r.createCell(3).setCellValue(nullSafe(row.identifier()));
                r.createCell(4).setCellValue(nullSafe(row.department()));
                r.createCell(5).setCellValue(nullSafe(row.errorMessage()));
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to generate error report.", ex);
        }
    }

    public List<BulkImportDtos.BulkImportJobResponse> listImports(int limit) {
        return bulkImportRepository.listJobs(limit);
    }

    public BulkImportDtos.BulkImportDetailResponse getImportDetail(UUID importId) {
        BulkImportDtos.BulkImportJobResponse job = bulkImportRepository.findJob(importId)
                .orElseThrow(() -> new ResourceNotFoundException("Bulk import record not found."));
        return new BulkImportDtos.BulkImportDetailResponse(job, bulkImportRepository.listRows(importId));
    }

    private void validateExcelFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Please select an .xlsx Excel file to upload.");
        }
        if (file.getSize() > MAX_EXCEL_FILE_BYTES) {
            throw new InvalidOperationException("Excel file exceeds the 5 MB maximum upload limit.");
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new InvalidOperationException("Only .xlsx Excel workbooks are supported.");
        }
    }

    private List<BulkImportDtos.ImportRowInput> parseExcelRows(UserRole targetRole, MultipartFile file) {
        try (InputStream is = file.getInputStream(); Workbook workbook = new XSSFWorkbook(is)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new InvalidOperationException("The uploaded Excel workbook contains no sheets.");
            }
            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) {
                throw new InvalidOperationException("The Excel file must contain a header row on line 1.");
            }

            Map<String, Integer> colMap = new HashMap<>();
            for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                String h = formatter.formatCellValue(headerRow.getCell(c))
                        .replace("*", "")
                        .trim()
                        .toLowerCase(Locale.ROOT);
                if (!h.isEmpty()) {
                    colMap.put(h, c);
                }
            }

            List<BulkImportDtos.ImportRowInput> rows = new ArrayList<>();
            int lastRow = sheet.getLastRowNum();
            for (int r = 1; r <= lastRow; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isRowBlank(row, formatter)) {
                    continue;
                }
                if (rows.size() >= MAX_IMPORT_ROWS) {
                    throw new InvalidOperationException("Excel file exceeds maximum of " + MAX_IMPORT_ROWS + " data rows.");
                }

                String fullName = getCell(row, colMap, formatter, List.of("full name", "name"), 0);
                String email = getCell(row, colMap, formatter, List.of("email", "institutional email", "email address"), 1);
                String identifier = targetRole == UserRole.STUDENT
                        ? getCell(row, colMap, formatter, List.of("registration number", "reg no", "student id", "identifier"), 2)
                        : getCell(row, colMap, formatter, List.of("faculty identifier", "faculty id", "employee id", "identifier"), 2);
                String department = getCell(row, colMap, formatter, List.of("department", "dept"), 3);

                if (targetRole == UserRole.STUDENT) {
                    String programme = getCell(row, colMap, formatter, List.of("programme", "program"), 4);
                    String semester = getCell(row, colMap, formatter, List.of("semester"), 5);
                    String sectionGroup = getCell(row, colMap, formatter, List.of("section / group", "section", "group"), 6);
                    String academicYear = getCell(row, colMap, formatter, List.of("academic year", "year"), 7);
                    rows.add(new BulkImportDtos.ImportRowInput(
                            r + 1, fullName, email, identifier, department, programme, semester, sectionGroup, academicYear, null));
                } else {
                    String designation = getCell(row, colMap, formatter, List.of("designation", "title"), 4);
                    rows.add(new BulkImportDtos.ImportRowInput(
                            r + 1, fullName, email, identifier, department, null, null, null, null, designation));
                }
            }

            if (rows.isEmpty()) {
                throw new InvalidOperationException("No data rows found in the uploaded Excel file.");
            }
            return rows;
        } catch (InvalidOperationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidOperationException("Unable to read the uploaded .xlsx workbook. Ensure it is a valid Excel file.");
        }
    }

    private List<BulkImportDtos.ParsedUserRow> validateRows(
            UserRole targetRole,
            List<BulkImportDtos.ImportRowInput> rows) {
        Set<String> seenEmails = new HashSet<>();
        Set<String> seenIdentifiers = new HashSet<>();
        List<BulkImportDtos.ParsedUserRow> result = new ArrayList<>(rows.size());

        for (BulkImportDtos.ImportRowInput row : rows) {
            UserProvisioningValidator.ProfileInput profileInput = toProfileInput(row);
            List<String> errors = new ArrayList<>(provisioningValidator.validateFields(targetRole, profileInput));
            String normEmail = User.normalizeEmail(row.email());
            String normId = UserProvisioningValidator.normalizeIdentifier(row.identifier());

            if (normEmail != null && !normEmail.isEmpty()) {
                if (!seenEmails.add(normEmail)) {
                    errors.add("Duplicate email in uploaded file.");
                } else if (userRepository.existsByEmail(normEmail)) {
                    errors.add("An account with this email address already exists.");
                }
            }

            if (normId != null) {
                if (!seenIdentifiers.add(normId)) {
                    errors.add("Duplicate identifier in uploaded file.");
                } else if (targetRole == UserRole.STUDENT
                        && bulkImportRepository.existsByRegistrationNumber(row.identifier())) {
                    errors.add("A student with this registration number already exists.");
                } else if (targetRole == UserRole.FACULTY
                        && bulkImportRepository.existsByFacultyIdentifier(row.identifier())) {
                    errors.add("A faculty member with this identifier already exists.");
                }
            }

            result.add(new BulkImportDtos.ParsedUserRow(
                    row.rowNumber(),
                    row.fullName(),
                    normEmail,
                    row.identifier(),
                    row.department(),
                    row.programme(),
                    UserProvisioningValidator.normalizeSemester(row.semester()),
                    row.sectionGroup(),
                    row.academicYear(),
                    row.designation(),
                    errors.isEmpty(),
                    errors));
        }
        return result;
    }

    private List<String> validateSingleRowBasics(UserRole targetRole, BulkImportDtos.ImportRowInput row) {
        return provisioningValidator.validateFields(targetRole, toProfileInput(row));
    }

    private static UserProvisioningValidator.ProfileInput toProfileInput(BulkImportDtos.ImportRowInput row) {
        return new UserProvisioningValidator.ProfileInput(
                row.fullName(),
                row.email(),
                row.identifier(),
                row.department(),
                row.programme(),
                row.semester(),
                row.sectionGroup(),
                row.academicYear(),
                row.designation());
    }

    private static String getCell(
            Row row,
            Map<String, Integer> colMap,
            DataFormatter formatter,
            List<String> aliases,
            int fallbackIndex) {
        Integer idx = null;
        for (String alias : aliases) {
            if (colMap.containsKey(alias)) {
                idx = colMap.get(alias);
                break;
            }
        }
        if (idx == null) {
            idx = fallbackIndex;
        }
        Cell cell = row.getCell(idx);
        if (cell == null) return "";
        return formatter.formatCellValue(cell).trim();
    }

    private static boolean isRowBlank(Row row, DataFormatter formatter) {
        for (int c = row.getFirstCellNum(); c >= 0 && c < row.getLastCellNum(); c++) {
            String val = formatter.formatCellValue(row.getCell(c));
            if (val != null && !val.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static String sanitizeFilename(String raw) {
        if (raw == null || raw.isBlank()) return "import.xlsx";
        String base = raw.replace("\\", "/");
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        return base.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String nullSafe(String s) {
        return s != null ? s : "";
    }
}
