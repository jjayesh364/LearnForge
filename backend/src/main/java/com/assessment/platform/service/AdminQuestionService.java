package com.assessment.platform.service;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.InvalidOperationException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminQuestionService {

    private final AdminCourseJdbcRepository courseRepository;
    private final AdminAssessmentJdbcRepository assessmentRepository;
    private final AuditService auditService;

    public AdminQuestionService(
            AdminCourseJdbcRepository courseRepository,
            AdminAssessmentJdbcRepository assessmentRepository,
            AuditService auditService) {
        this.courseRepository = courseRepository;
        this.assessmentRepository = assessmentRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<CourseStudioDtos.QuestionResponse> listQuestions(UUID assessmentId) {
        requireQuizAssessment(assessmentId);
        return assessmentRepository.listQuestionsByAssessment(assessmentId);
    }

    @Transactional
    public CourseStudioDtos.QuestionResponse createQuestion(
            UUID assessmentId,
            CourseStudioDtos.CreateQuestionRequest request,
            UUID adminUserId,
            String ipAddress) {
        CourseStudioDtos.AssessmentResponse assessment = requireQuizAssessment(assessmentId);
        StudioValidationSupport.requireDraftVersion(requireVersion(assessment.courseVersionId()));
        StudioValidationSupport.validateQuestionPayload(request.questionType(), request.options());

        UUID questionId = UUID.randomUUID();
        int qOrder = request.questionOrder() != null
                ? request.questionOrder()
                : assessmentRepository.nextQuestionOrder(assessmentId);
        assessmentRepository.insertQuestion(
                questionId,
                assessmentId,
                qOrder,
                request.questionType(),
                request.promptMarkdown(),
                request.points(),
                request.explanationMarkdown(),
                request.isActive() == null || request.isActive());

        int optOrderFallback = 1;
        for (CourseStudioDtos.QuestionOptionRequest opt : request.options()) {
            int order = opt.optionOrder() != null ? opt.optionOrder() : optOrderFallback;
            assessmentRepository.insertOption(
                    UUID.randomUUID(),
                    questionId,
                    order,
                    opt.optionText(),
                    opt.isCorrect(),
                    opt.isActive() == null || opt.isActive());
            optOrderFallback++;
        }

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT_QUESTION",
                questionId.toString(),
                Map.of("operation", "CREATE", "assessmentId", assessmentId.toString()),
                ipAddress);
        return assessmentRepository.findQuestionById(questionId).orElseThrow();
    }

    @Transactional
    public CourseStudioDtos.QuestionResponse updateQuestion(
            UUID questionId,
            CourseStudioDtos.UpdateQuestionRequest request,
            UUID adminUserId,
            String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByQuestionId(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment question not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        if (!"SINGLE_CHOICE".equals(request.questionType()) && !"MULTIPLE_CHOICE".equals(request.questionType())) {
            throw new InvalidOperationException("Question type must be SINGLE_CHOICE or MULTIPLE_CHOICE.");
        }

        CourseStudioDtos.QuestionResponse updated = assessmentRepository.updateQuestion(
                questionId,
                request.questionType(),
                request.promptMarkdown(),
                request.points(),
                request.explanationMarkdown(),
                request.isActive());

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT_QUESTION",
                questionId.toString(),
                Map.of("operation", "UPDATE"),
                ipAddress);
        return updated;
    }

    @Transactional
    public void deleteQuestion(UUID questionId, UUID adminUserId, String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByQuestionId(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment question not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        assessmentRepository.deleteQuestion(questionId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "ASSESSMENT_QUESTION",
                questionId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    @Transactional
    public CourseStudioDtos.QuestionResponse addOption(
            UUID questionId,
            CourseStudioDtos.QuestionOptionRequest request,
            UUID adminUserId,
            String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByQuestionId(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment question not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        int order = request.optionOrder() != null
                ? request.optionOrder()
                : assessmentRepository.nextOptionOrder(questionId);
        UUID optionId = UUID.randomUUID();
        assessmentRepository.insertOption(
                optionId,
                questionId,
                order,
                request.optionText(),
                request.isCorrect(),
                request.isActive() == null || request.isActive());

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "QUESTION_OPTION",
                optionId.toString(),
                Map.of("operation", "CREATE", "questionId", questionId.toString()),
                ipAddress);
        return assessmentRepository.findQuestionById(questionId).orElseThrow();
    }

    @Transactional
    public void deleteOption(UUID optionId, UUID adminUserId, String ipAddress) {
        UUID versionId = assessmentRepository.findVersionIdByOptionId(optionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question option not found."));
        StudioValidationSupport.requireDraftVersion(requireVersion(versionId));
        assessmentRepository.deleteOption(optionId);

        auditService.recordEvent(
                adminUserId,
                AuditAction.ASSESSMENT_UPDATED,
                "QUESTION_OPTION",
                optionId.toString(),
                Map.of("operation", "DELETE"),
                ipAddress);
    }

    private CourseStudioDtos.AssessmentResponse requireQuizAssessment(UUID assessmentId) {
        CourseStudioDtos.AssessmentResponse assessment = assessmentRepository.findAssessmentById(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found."));
        if (!"QUIZ".equals(assessment.assessmentType())) {
            throw new InvalidOperationException("Questions can only be managed on QUIZ assessments.");
        }
        return assessment;
    }

    private CourseStudioDtos.CourseVersionResponse requireVersion(UUID versionId) {
        return courseRepository.findVersionById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Course version not found."));
    }
}
