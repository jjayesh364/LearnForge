package com.assessment.platform.service;

import com.assessment.platform.dto.BulkImportDtos;
import com.assessment.platform.dto.UserDtos;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.AuthTokenType;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.email.EmailOutboxService;
import com.assessment.platform.repository.BulkImportJdbcRepository;
import com.assessment.platform.repository.UserRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BulkImportRowProcessor {

    private final UserRepository userRepository;
    private final BulkImportJdbcRepository bulkImportRepository;
    private final TokenService tokenService;
    private final EmailOutboxService emailOutboxService;
    private final UserProvisioningValidator provisioningValidator;

    public BulkImportRowProcessor(
            UserRepository userRepository,
            BulkImportJdbcRepository bulkImportRepository,
            TokenService tokenService,
            EmailOutboxService emailOutboxService,
            UserProvisioningValidator provisioningValidator) {
        this.userRepository = userRepository;
        this.bulkImportRepository = bulkImportRepository;
        this.tokenService = tokenService;
        this.emailOutboxService = emailOutboxService;
        this.provisioningValidator = provisioningValidator;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RowOutcome processSingleRow(
            UserRole targetRole,
            BulkImportDtos.ImportRowInput row,
            UUID adminUserId) {
        UserProvisioningValidator.ProfileInput profileInput = new UserProvisioningValidator.ProfileInput(
                row.fullName(),
                row.email(),
                row.identifier(),
                row.department(),
                row.programme(),
                row.semester(),
                row.sectionGroup(),
                row.academicYear(),
                row.designation());

        List<String> fieldErrors = provisioningValidator.validateFields(targetRole, profileInput);
        if (!fieldErrors.isEmpty()) {
            return RowOutcome.failed(String.join("; ", fieldErrors));
        }

        List<String> duplicates = provisioningValidator.validateUniqueness(targetRole, profileInput);
        if (!duplicates.isEmpty()) {
            return RowOutcome.failed(String.join("; ", duplicates));
        }

        String normalizedEmail = User.normalizeEmail(row.email());
        User admin = userRepository.findById(adminUserId).orElse(null);
        User newUser = new User(
                UUID.randomUUID(),
                row.fullName().trim(),
                normalizedEmail,
                null,
                targetRole,
                AccountStatus.INVITED,
                true);
        User saved = userRepository.saveAndFlush(newUser);

        bulkImportRepository.updateUserProfileMetadata(
                saved.getId(),
                targetRole,
                row.identifier(),
                row.department(),
                row.programme(),
                UserProvisioningValidator.normalizeSemester(row.semester()),
                row.sectionGroup(),
                row.academicYear(),
                row.designation());

        UserDtos.IssuedTokenResponse issued =
                tokenService.issueToken(saved, AuthTokenType.ACCOUNT_ACTIVATION, admin);
        emailOutboxService.queueActivationEmail(saved, issued.oneTimeToken(), adminUserId, false);

        return RowOutcome.created(saved.getId());
    }

    public record RowOutcome(String status, String errorMessage, UUID createdUserId) {
        public static RowOutcome created(UUID userId) {
            return new RowOutcome("CREATED", null, userId);
        }

        public static RowOutcome failed(String errorMessage) {
            return new RowOutcome("FAILED", errorMessage, null);
        }
    }
}
