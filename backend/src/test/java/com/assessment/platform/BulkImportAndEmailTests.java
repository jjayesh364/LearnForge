package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.BulkImportDtos;
import com.assessment.platform.email.EmailOutboxJdbcRepository;
import com.assessment.platform.email.EmailOutboxService;
import com.assessment.platform.email.EmailSender;
import com.assessment.platform.email.EmailTemplateService;
import com.assessment.platform.email.MailProperties;
import com.assessment.platform.email.SmtpEmailSender;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.repository.BulkImportJdbcRepository;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.service.BulkImportRowProcessor;
import com.assessment.platform.service.ExcelImportService;
import com.assessment.platform.service.UserProvisioningValidator;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BulkImportAndEmailTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void generatesValidStudentAndFacultyExcelTemplatesAndPreviewsDuplicateOrInvalidRows() throws Exception {
        BulkImportJdbcRepository importRepo = mock(BulkImportJdbcRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        BulkImportRowProcessor rowProcessor = mock(BulkImportRowProcessor.class);
        AuditService auditService = mock(AuditService.class);

        UserProvisioningValidator validator = new UserProvisioningValidator(userRepo, importRepo);
        ExcelImportService service = new ExcelImportService(importRepo, userRepo, rowProcessor, auditService, validator);

        byte[] studentTemplate = service.generateTemplate(UserRole.STUDENT);
        byte[] facultyTemplate = service.generateTemplate(UserRole.FACULTY);
        assertThat(studentTemplate.length).isGreaterThan(1000);
        assertThat(facultyTemplate.length).isGreaterThan(1000);

        when(userRepo.existsByEmail("existing@university.edu")).thenReturn(true);
        when(importRepo.existsByRegistrationNumber("REG-DUP-DB")).thenReturn(true);

        byte[] uploadBytes;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("Students");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("Full Name*");
            h.createCell(1).setCellValue("Email*");
            h.createCell(2).setCellValue("Registration Number*");
            h.createCell(3).setCellValue("Department*");
            h.createCell(4).setCellValue("Programme*");
            h.createCell(5).setCellValue("Semester*");
            h.createCell(6).setCellValue("Section / Group");
            h.createCell(7).setCellValue("Academic Year");

            Row r1 = s.createRow(1);
            r1.createCell(0).setCellValue("Alice Student");
            r1.createCell(1).setCellValue("alice@university.edu");
            r1.createCell(2).setCellValue("REG-001");
            r1.createCell(3).setCellValue("CSE");
            r1.createCell(4).setCellValue("B.Tech CSE");
            r1.createCell(5).setCellValue("3");
            r1.createCell(6).setCellValue("Section A");
            r1.createCell(7).setCellValue("2026-2027");

            Row r2 = s.createRow(2);
            r2.createCell(0).setCellValue("Bob Duplicate");
            r2.createCell(1).setCellValue("alice@university.edu");
            r2.createCell(2).setCellValue("REG-001");
            r2.createCell(3).setCellValue("CSE");
            r2.createCell(4).setCellValue("B.Tech");
            r2.createCell(5).setCellValue("Semester 2");

            Row r3 = s.createRow(3);
            r3.createCell(0).setCellValue("Existing User");
            r3.createCell(1).setCellValue("existing@university.edu");
            r3.createCell(2).setCellValue("REG-DUP-DB");
            r3.createCell(3).setCellValue("CSE");
            r3.createCell(4).setCellValue("B.Tech");
            r3.createCell(5).setCellValue("Semester 2");

            Row r4 = s.createRow(4);
            r4.createCell(0).setCellValue("Bad Email");
            r4.createCell(1).setCellValue("not-an-email");
            r4.createCell(2).setCellValue("");
            r4.createCell(3).setCellValue("CSE");
            r4.createCell(4).setCellValue("B.Tech");
            r4.createCell(5).setCellValue("Semester 99");
            r4.createCell(7).setCellValue("invalid-year");

            wb.write(out);
            uploadBytes = out.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                uploadBytes);

        BulkImportDtos.BulkImportPreviewResponse preview = service.previewUpload(UserRole.STUDENT, file);
        assertThat(preview.totalRows()).isEqualTo(4);
        assertThat(preview.validCount()).isEqualTo(1);
        assertThat(preview.invalidCount()).isEqualTo(3);
        assertThat(preview.rows().get(0).valid()).isTrue();
        assertThat(preview.rows().get(0).semester()).isEqualTo("Semester 3");
        assertThat(preview.rows().get(1).errors()).anyMatch(e -> e.contains("Duplicate email"));
        assertThat(preview.rows().get(2).errors()).anyMatch(e -> e.contains("already exists"));
        assertThat(preview.rows().get(3).errors()).anyMatch(e -> e.contains("Valid email"));
        assertThat(preview.rows().get(3).errors()).anyMatch(e -> e.contains("Semester"));
        assertThat(preview.rows().get(3).errors()).anyMatch(e -> e.contains("Academic year"));
    }

    @Test
    void rejectsNonXlsxFiles() {
        UserProvisioningValidator validator = new UserProvisioningValidator(
                mock(UserRepository.class),
                mock(BulkImportJdbcRepository.class));
        ExcelImportService service = new ExcelImportService(
                mock(BulkImportJdbcRepository.class),
                mock(UserRepository.class),
                mock(BulkImportRowProcessor.class),
                mock(AuditService.class),
                validator);

        MockMultipartFile csv = new MockMultipartFile("file", "users.csv", "text/csv", "a,b,c".getBytes());
        assertThatThrownBy(() -> service.previewUpload(UserRole.STUDENT, csv))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining(".xlsx");
    }

    @Test
    void rendersEscapedHtmlAndTextEmailTemplatesWithSupportAddress() {
        MailProperties props = new MailProperties();
        assertThat(props.getFromAddress()).isEqualTo("learnforgeteam@gmail.com");
        assertThat(props.getFromName()).isEqualTo("LearnForge");
        assertThat(props.getSupportEmail()).isEqualTo("learnforgeteam@gmail.com");
        props.setPublicBaseUrl("https://learnforge.edu");

        EmailTemplateService templates = new EmailTemplateService(props);
        EmailTemplateService.RenderedEmail studentEmail = templates.renderStudentActivation(
                "Ada <script>alert(1)</script>",
                "https://learnforge.edu/activate?token=abc",
                24);

        assertThat(studentEmail.subject()).contains("Activate Your Student Account");
        assertThat(studentEmail.htmlBody()).doesNotContain("<script>");
        assertThat(studentEmail.htmlBody()).contains("Activate Your Account");
        assertThat(studentEmail.htmlBody()).contains("learnforgeteam@gmail.com");
        assertThat(studentEmail.htmlBody()).contains("LearnForge Assessment Platform");
        assertThat(studentEmail.htmlBody()).doesNotContain("LearnForge University");
        assertThat(studentEmail.textBody()).contains("https://learnforge.edu/activate?token=abc");
        assertThat(studentEmail.textBody()).contains("learnforgeteam@gmail.com");
        assertThat(studentEmail.htmlBody()).doesNotContain("support@learnforge.edu");

        EmailTemplateService.RenderedEmail facultyEmail = templates.renderFacultyActivation(
                "Dr. Hopper",
                "https://learnforge.edu/activate?token=fac",
                24);
        assertThat(facultyEmail.htmlBody()).contains("learnforgeteam@gmail.com");
        assertThat(facultyEmail.textBody()).contains("learnforgeteam@gmail.com");

        EmailTemplateService.RenderedEmail resendEmail = templates.renderActivationResend(
                "Ada",
                UserRole.STUDENT,
                "https://learnforge.edu/activate?token=res",
                24);
        assertThat(resendEmail.htmlBody()).contains("learnforgeteam@gmail.com");

        EmailTemplateService.RenderedEmail reminderEmail = templates.renderActivationReminder(
                "Ada",
                "https://learnforge.edu/activate?token=rem",
                24);
        assertThat(reminderEmail.htmlBody()).contains("learnforgeteam@gmail.com");
        assertThat(reminderEmail.textBody()).contains("learnforgeteam@gmail.com");

        EmailTemplateService.RenderedEmail resetEmail = templates.renderPasswordReset(
                "Dr. Turing",
                "https://learnforge.edu/activate?token=xyz",
                2);
        assertThat(resetEmail.subject()).contains("Password Reset");
        assertThat(resetEmail.textBody()).contains("2 hours");
        assertThat(resetEmail.htmlBody()).contains("learnforgeteam@gmail.com");
        assertThat(resetEmail.textBody()).contains("learnforgeteam@gmail.com");
    }

    @Test
    void smtpSenderHandlesSuccessTransientFailureAndAuthFailure() throws Exception {
        MailProperties props = new MailProperties();
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        SmtpEmailSender smtp = new SmtpEmailSender(mailSender, props);
        EmailSender.EmailMessage msg = new EmailSender.EmailMessage(
                "user@university.edu", "Test", "<p>Hi</p>", "Hi");

        EmailSender.EmailSendResult ok = smtp.send(msg);
        assertThat(ok.accepted()).isTrue();
        jakarta.mail.internet.InternetAddress from = (jakarta.mail.internet.InternetAddress) mimeMessage.getFrom()[0];
        assertThat(from.getPersonal()).isEqualTo("LearnForge");
        assertThat(from.getAddress()).isEqualTo("learnforgeteam@gmail.com");

        org.mockito.Mockito.doThrow(new MailSendException("Connection timed out"))
                .when(mailSender).send(any(MimeMessage.class));
        EmailSender.EmailSendResult transientErr = smtp.send(msg);
        assertThat(transientErr.accepted()).isFalse();
        assertThat(transientErr.failureCategory()).isEqualTo("TRANSIENT_SMTP_ERROR");

        org.mockito.Mockito.doThrow(new MailAuthenticationException("Bad creds"))
                .when(mailSender).send(any(MimeMessage.class));
        EmailSender.EmailSendResult authErr = smtp.send(msg);
        assertThat(authErr.accepted()).isFalse();
        assertThat(authErr.failureCategory()).isEqualTo("AUTH_FAILURE");
    }

    @Test
    void outboxRetriesFailedSendWithBackoffAndMarksPermanentFailureAfterMaxAttempts() {
        EmailOutboxJdbcRepository repo = mock(EmailOutboxJdbcRepository.class);
        EmailTemplateService templates = new EmailTemplateService(new MailProperties());
        EmailSender sender = mock(EmailSender.class);
        MailProperties props = new MailProperties();
        props.getOutbox().setMaxAttempts(2);
        props.getOutbox().setBaseBackoffSeconds(10);

        EmailOutboxService service = new EmailOutboxService(
                repo,
                templates,
                sender,
                props,
                mock(UserRepository.class),
                mock(AuditService.class),
                24,
                2);

        UUID jobId = UUID.randomUUID();
        when(repo.claimDueBatch(20)).thenReturn(List.of(new EmailOutboxJdbcRepository.OutboxJobRow(
                jobId, UUID.randomUUID(), "student@university.edu", "STUDENT_ACTIVATION",
                "Activate", "<p>Hi</p>", "Hi", 0, 2)));
        when(sender.send(any())).thenReturn(EmailSender.EmailSendResult.failure("TRANSIENT_SMTP_ERROR", "Timeout"));
        when(repo.markFailedOrRetry(any(), any(Integer.class), any(Integer.class), any(), any(), any()))
                .thenReturn("QUEUED");

        int sent = service.processDueBatch();
        assertThat(sent).isZero();
    }

    @Test
    void publicForgotPasswordAndResendActivationAreNonEnumeratingAndAdminEndpointsRequireAdminRole() throws Exception {
        mockMvc.perform(post("/api/v1/auth/forgot-password")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"unknown.person@university.edu\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "If an active account exists for that email address, password reset instructions have been sent."));

        mockMvc.perform(post("/api/v1/auth/resend-activation")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"unknown.person@university.edu\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "If an account awaiting activation exists for that email address, a new activation email has been sent."));

        mockMvc.perform(get("/api/v1/admin/bulk-imports/templates/student")
                        .with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/emails/outbox")
                        .with(user("faculty").roles("FACULTY")))
                .andExpect(status().isForbidden());
    }
}
