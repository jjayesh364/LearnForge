import { apiRequest, apiUpload } from '../api/client';
import type {
  AdminAttemptLookupResponse,
  AiJobResponse,
  AiProposalResponse,
  AiProposalReviewHistoryResponse,
  AiUploadJobResponse,
  AssessmentResponse,
  AttemptAdjustmentRequest,
  AttemptAdjustmentResponse,
  ChapterResponse,
  CodingProblemResponse,
  CodingTestCaseResponse,
  CodingValidationStatusResponse,
  CodingRepairProposalDto,
  CodingAssessmentRevisionDto,
  CodingRepairScope,
  CourseSummaryResponse,
  CourseVersionPreviewResponse,
  CourseVersionResponse,
  CreateAiGenerationJobRequest,
  CreateAssessmentRequest,
  CreateChapterRequest,
  CreateCourseRequest,
  CreateCourseVersionRequest,
  CreateLessonRequest,
  CreateMaterialRequest,
  CreateOfferingRequest,
  CreateQuestionRequest,
  CreateStudentGroupRequest,
  DeadlineHistoryResponse,
  DeadlineResponse,
  EditPermissionResponse,
  EnrollmentResponse,
  EnrollmentTransferResponse,
  GrantEditPermissionRequest,
  LessonResponse,
  MaterialResponse,
  OfferingFacultyAssignmentResponse,
  OfferingGroupMappingResponse,
  OfferingResponse,
  OfferingVersionHistoryResponse,
  QuestionOptionRequest,
  QuestionResponse,
  ReviewAiProposalRequest,
  ReviewStudioAssessmentDto,
  ReviewStudioChapterDto,
  ReviewStudioCodingProblemDto,
  ReviewStudioLessonDto,
  ReviewStudioMaterialDto,
  ReviewStudioWorkspaceResponse,
  SaveFullCodingProblemRequest,
  SaveFullMcqQuestionRequest,
  SaveMaterialMetadataRequest,
  StudentGroupMemberResponse,
  StudentGroupResponse,
  TransferEnrollmentRequest,
  UpdateAssessmentRequest,
  UpdateAssessmentReviewRequest,
  UpdateChapterRequest,
  UpdateChapterReviewRequest,
  UpdateCourseRequest,
  UpdateCourseVersionRequest,
  UpdateLessonRequest,
  UpdateLessonReviewRequest,
  UpdateMaterialRequest,
  UpdateOfferingRequest,
  UpdateQuestionRequest,
  UpdateStudentGroupRequest,
  UpsertCodingProblemRequest,
  UpsertCodingTestCaseRequest,
  UpsertDeadlineRequest,
  AiCourseGenerationStatusResponse,
} from '../types/api';

export const courseStudioService = {
  // Courses
  async listCourses(status = '', search = ''): Promise<CourseSummaryResponse[]> {
    const params = new URLSearchParams();
    if (status) params.set('status', status);
    if (search.trim()) params.set('search', search.trim());
    const q = params.toString();
    return apiRequest<CourseSummaryResponse[]>(`/api/v1/admin/courses${q ? `?${q}` : ''}`);
  },

  async createCourse(payload: CreateCourseRequest): Promise<CourseSummaryResponse> {
    return apiRequest<CourseSummaryResponse>('/api/v1/admin/courses', {
      method: 'POST',
      body: payload,
    });
  },

  async updateCourse(courseId: string, payload: UpdateCourseRequest): Promise<CourseSummaryResponse> {
    return apiRequest<CourseSummaryResponse>(`/api/v1/admin/courses/${courseId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async archiveCourse(courseId: string): Promise<CourseSummaryResponse> {
    return apiRequest<CourseSummaryResponse>(`/api/v1/admin/courses/${courseId}/archive`, {
      method: 'POST',
    });
  },

  // Edit Permissions
  async listEditPermissions(courseId: string): Promise<EditPermissionResponse[]> {
    return apiRequest<EditPermissionResponse[]>(`/api/v1/admin/courses/${courseId}/edit-permissions`);
  },

  async grantEditPermission(
    courseId: string,
    payload: GrantEditPermissionRequest,
  ): Promise<EditPermissionResponse> {
    return apiRequest<EditPermissionResponse>(`/api/v1/admin/courses/${courseId}/edit-permissions`, {
      method: 'POST',
      body: payload,
    });
  },

  async revokeEditPermission(
    courseId: string,
    permissionId: string,
    notes?: string,
  ): Promise<EditPermissionResponse> {
    return apiRequest<EditPermissionResponse>(
      `/api/v1/admin/courses/${courseId}/edit-permissions/${permissionId}/revoke`,
      {
        method: 'POST',
        body: notes ? { notes } : {},
      },
    );
  },

  // Versions
  async listVersions(courseId: string): Promise<CourseVersionResponse[]> {
    return apiRequest<CourseVersionResponse[]>(`/api/v1/admin/courses/${courseId}/versions`);
  },

  async createVersion(
    courseId: string,
    payload: CreateCourseVersionRequest,
  ): Promise<CourseVersionResponse> {
    return apiRequest<CourseVersionResponse>(`/api/v1/admin/courses/${courseId}/versions`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateDraftVersion(
    versionId: string,
    payload: UpdateCourseVersionRequest,
  ): Promise<CourseVersionResponse> {
    return apiRequest<CourseVersionResponse>(`/api/v1/admin/versions/${versionId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async publishVersion(versionId: string): Promise<CourseVersionResponse> {
    return apiRequest<CourseVersionResponse>(`/api/v1/admin/versions/${versionId}/publish`, {
      method: 'POST',
    });
  },

  async archiveVersion(versionId: string): Promise<CourseVersionResponse> {
    return apiRequest<CourseVersionResponse>(`/api/v1/admin/versions/${versionId}/archive`, {
      method: 'POST',
    });
  },

  async previewVersion(versionId: string): Promise<CourseVersionPreviewResponse> {
    return apiRequest<CourseVersionPreviewResponse>(`/api/v1/admin/versions/${versionId}/preview`);
  },

  // Chapters & Lessons & Materials
  async createChapter(versionId: string, payload: CreateChapterRequest): Promise<ChapterResponse> {
    return apiRequest<ChapterResponse>(`/api/v1/admin/versions/${versionId}/chapters`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateChapter(chapterId: string, payload: UpdateChapterRequest): Promise<ChapterResponse> {
    return apiRequest<ChapterResponse>(`/api/v1/admin/chapters/${chapterId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async reorderChapters(versionId: string, orderedIds: string[]): Promise<ChapterResponse[]> {
    return apiRequest<ChapterResponse[]>(`/api/v1/admin/versions/${versionId}/chapters/reorder`, {
      method: 'PUT',
      body: { orderedIds },
    });
  },

  async deleteChapter(chapterId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/chapters/${chapterId}`, { method: 'DELETE' });
  },

  async createLesson(chapterId: string, payload: CreateLessonRequest): Promise<LessonResponse> {
    return apiRequest<LessonResponse>(`/api/v1/admin/chapters/${chapterId}/lessons`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateLesson(lessonId: string, payload: UpdateLessonRequest): Promise<LessonResponse> {
    return apiRequest<LessonResponse>(`/api/v1/admin/lessons/${lessonId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async deleteLesson(lessonId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/lessons/${lessonId}`, { method: 'DELETE' });
  },

  async createMaterial(lessonId: string, payload: CreateMaterialRequest): Promise<MaterialResponse> {
    return apiRequest<MaterialResponse>(`/api/v1/admin/lessons/${lessonId}/materials`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateMaterial(materialId: string, payload: UpdateMaterialRequest): Promise<MaterialResponse> {
    return apiRequest<MaterialResponse>(`/api/v1/admin/materials/${materialId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async deleteMaterial(materialId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/materials/${materialId}`, { method: 'DELETE' });
  },

  // Assessments, Questions & Coding
  async createAssessment(
    chapterId: string,
    payload: CreateAssessmentRequest,
  ): Promise<AssessmentResponse> {
    return apiRequest<AssessmentResponse>(`/api/v1/admin/chapters/${chapterId}/assessments`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateAssessment(
    assessmentId: string,
    payload: UpdateAssessmentRequest,
  ): Promise<AssessmentResponse> {
    return apiRequest<AssessmentResponse>(`/api/v1/admin/assessments/${assessmentId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async deleteAssessment(assessmentId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/assessments/${assessmentId}`, { method: 'DELETE' });
  },

  async createQuestion(
    assessmentId: string,
    payload: CreateQuestionRequest,
  ): Promise<QuestionResponse> {
    return apiRequest<QuestionResponse>(`/api/v1/admin/assessments/${assessmentId}/questions`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateQuestion(
    questionId: string,
    payload: UpdateQuestionRequest,
  ): Promise<QuestionResponse> {
    return apiRequest<QuestionResponse>(`/api/v1/admin/questions/${questionId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async deleteQuestion(questionId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/questions/${questionId}`, { method: 'DELETE' });
  },

  async addQuestionOption(
    questionId: string,
    payload: QuestionOptionRequest,
  ): Promise<QuestionResponse> {
    return apiRequest<QuestionResponse>(`/api/v1/admin/questions/${questionId}/options`, {
      method: 'POST',
      body: payload,
    });
  },

  async deleteQuestionOption(optionId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/options/${optionId}`, { method: 'DELETE' });
  },

  async updateCodingProblem(
    problemId: string,
    payload: UpsertCodingProblemRequest,
  ): Promise<CodingProblemResponse> {
    return apiRequest<CodingProblemResponse>(`/api/v1/admin/coding-problems/${problemId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async createCodingTestCase(
    problemId: string,
    payload: UpsertCodingTestCaseRequest,
  ): Promise<CodingTestCaseResponse> {
    return apiRequest<CodingTestCaseResponse>(`/api/v1/admin/coding-problems/${problemId}/test-cases`, {
      method: 'POST',
      body: payload,
    });
  },

  async deleteCodingTestCase(testCaseId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/coding-test-cases/${testCaseId}`, { method: 'DELETE' });
  },

  // AI Jobs & Proposals
  async listAiJobs(versionId: string): Promise<AiJobResponse[]> {
    return apiRequest<AiJobResponse[]>(`/api/v1/admin/versions/${versionId}/ai-jobs`);
  },

  async createAiJob(
    versionId: string,
    payload: CreateAiGenerationJobRequest,
  ): Promise<AiJobResponse> {
    return apiRequest<AiJobResponse>(`/api/v1/admin/versions/${versionId}/ai-jobs`, {
      method: 'POST',
      body: payload,
    });
  },

  async uploadAiPdf(
    versionId: string,
    file: File,
    sourceTitle?: string,
    onProgress?: (percent: number) => void,
  ): Promise<AiUploadJobResponse> {
    const formData = new FormData();
    formData.append('file', file);
    if (sourceTitle?.trim()) {
      formData.append('sourceTitle', sourceTitle.trim());
    }
    return apiUpload<AiUploadJobResponse>(
      `/api/v1/admin/versions/${versionId}/ai-jobs/pdf`,
      formData,
      onProgress,
    );
  },

  async uploadAiPresentation(
    versionId: string,
    file: File,
    sourceTitle?: string,
    onProgress?: (percent: number) => void,
  ): Promise<AiUploadJobResponse> {
    const formData = new FormData();
    formData.append('file', file);
    if (sourceTitle?.trim()) {
      formData.append('sourceTitle', sourceTitle.trim());
    }
    return apiUpload<AiUploadJobResponse>(
      `/api/v1/admin/versions/${versionId}/ai-jobs/presentation`,
      formData,
      onProgress,
    );
  },

  async listAiProposalHistory(proposalId: string): Promise<AiProposalReviewHistoryResponse[]> {
    return apiRequest<AiProposalReviewHistoryResponse[]>(
      `/api/v1/admin/ai-proposals/${proposalId}/history`,
    );
  },

  async reviewAiProposal(
    proposalId: string,
    payload: ReviewAiProposalRequest,
  ): Promise<AiProposalResponse> {
    return apiRequest<AiProposalResponse>(`/api/v1/admin/ai-proposals/${proposalId}/review`, {
      method: 'POST',
      body: payload,
    });
  },

  // Offerings, Faculty Assignment, Groups, Enrollments & Adjustments
  async listOfferings(): Promise<OfferingResponse[]> {
    return apiRequest<OfferingResponse[]>('/api/v1/admin/offerings');
  },

  async createOffering(payload: CreateOfferingRequest): Promise<OfferingResponse> {
    return apiRequest<OfferingResponse>('/api/v1/admin/offerings', {
      method: 'POST',
      body: payload,
    });
  },

  async updateOffering(offeringId: string, payload: UpdateOfferingRequest): Promise<OfferingResponse> {
    return apiRequest<OfferingResponse>(`/api/v1/admin/offerings/${offeringId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async listOfferingVersions(offeringId: string): Promise<OfferingVersionHistoryResponse[]> {
    return apiRequest<OfferingVersionHistoryResponse[]>(
      `/api/v1/admin/offerings/${offeringId}/versions`,
    );
  },

  async upgradeOffering(
    offeringId: string,
    targetCourseVersionId: string,
  ): Promise<OfferingVersionHistoryResponse> {
    return apiRequest<OfferingVersionHistoryResponse>(
      `/api/v1/admin/offerings/${offeringId}/upgrade`,
      {
        method: 'POST',
        body: { targetCourseVersionId },
      },
    );
  },

  async listOfferingFaculty(offeringId: string): Promise<OfferingFacultyAssignmentResponse[]> {
    return apiRequest<OfferingFacultyAssignmentResponse[]>(
      `/api/v1/admin/offerings/${offeringId}/faculty`,
    );
  },

  async assignOfferingFaculty(
    offeringId: string,
    facultyUserId: string,
    assignmentRole = 'PRIMARY_INSTRUCTOR',
  ): Promise<OfferingFacultyAssignmentResponse> {
    return apiRequest<OfferingFacultyAssignmentResponse>(
      `/api/v1/admin/offerings/${offeringId}/faculty`,
      {
        method: 'POST',
        body: { facultyUserId, assignmentRole },
      },
    );
  },

  async removeOfferingFaculty(offeringId: string, facultyUserId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/offerings/${offeringId}/faculty/${facultyUserId}`, {
      method: 'DELETE',
    });
  },

  async listOfferingDeadlines(offeringId: string): Promise<DeadlineResponse[]> {
    return apiRequest<DeadlineResponse[]>(`/api/v1/admin/offerings/${offeringId}/deadlines`);
  },

  async upsertOfferingDeadline(
    offeringId: string,
    payload: UpsertDeadlineRequest,
  ): Promise<DeadlineResponse> {
    return apiRequest<DeadlineResponse>(`/api/v1/admin/offerings/${offeringId}/deadlines`, {
      method: 'PUT',
      body: payload,
    });
  },

  async listOfferingDeadlineHistory(
    offeringId: string,
    chapterId: string,
  ): Promise<DeadlineHistoryResponse[]> {
    return apiRequest<DeadlineHistoryResponse[]>(
      `/api/v1/admin/offerings/${offeringId}/deadlines/${chapterId}/history`,
    );
  },

  async listGroups(): Promise<StudentGroupResponse[]> {
    return apiRequest<StudentGroupResponse[]>('/api/v1/admin/groups');
  },

  async createGroup(payload: CreateStudentGroupRequest): Promise<StudentGroupResponse> {
    return apiRequest<StudentGroupResponse>('/api/v1/admin/groups', {
      method: 'POST',
      body: payload,
    });
  },

  async updateGroup(
    groupId: string,
    payload: UpdateStudentGroupRequest,
  ): Promise<StudentGroupResponse> {
    return apiRequest<StudentGroupResponse>(`/api/v1/admin/groups/${groupId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async listGroupMembers(groupId: string): Promise<StudentGroupMemberResponse[]> {
    return apiRequest<StudentGroupMemberResponse[]>(`/api/v1/admin/groups/${groupId}/members`);
  },

  async addGroupMember(groupId: string, studentUserId: string): Promise<StudentGroupMemberResponse> {
    return apiRequest<StudentGroupMemberResponse>(`/api/v1/admin/groups/${groupId}/members`, {
      method: 'POST',
      body: { studentUserId },
    });
  },

  async removeGroupMember(groupId: string, studentUserId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/groups/${groupId}/members/${studentUserId}`, {
      method: 'DELETE',
    });
  },

  async listOfferingGroups(offeringId: string): Promise<OfferingGroupMappingResponse[]> {
    return apiRequest<OfferingGroupMappingResponse[]>(
      `/api/v1/admin/offerings/${offeringId}/groups`,
    );
  },

  async mapGroupToOffering(
    offeringId: string,
    groupId: string,
  ): Promise<OfferingGroupMappingResponse> {
    return apiRequest<OfferingGroupMappingResponse>(
      `/api/v1/admin/offerings/${offeringId}/groups`,
      {
        method: 'POST',
        body: { groupId },
      },
    );
  },

  async unmapGroupFromOffering(offeringId: string, groupId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/offerings/${offeringId}/groups/${groupId}`, {
      method: 'DELETE',
    });
  },

  async listOfferingEnrollments(offeringId: string): Promise<EnrollmentResponse[]> {
    return apiRequest<EnrollmentResponse[]>(`/api/v1/admin/offerings/${offeringId}/enrollments`);
  },

  async enrollStudentDirect(offeringId: string, studentUserId: string): Promise<EnrollmentResponse> {
    return apiRequest<EnrollmentResponse>(`/api/v1/admin/offerings/${offeringId}/enrollments`, {
      method: 'POST',
      body: { studentUserId },
    });
  },

  async dropEnrollment(enrollmentId: string, reason?: string): Promise<EnrollmentResponse> {
    return apiRequest<EnrollmentResponse>(`/api/v1/admin/enrollments/${enrollmentId}/drop`, {
      method: 'POST',
      body: reason ? { reason } : {},
    });
  },

  async transferStudent(payload: TransferEnrollmentRequest): Promise<EnrollmentTransferResponse> {
    return apiRequest<EnrollmentTransferResponse>('/api/v1/admin/enrollments/transfer', {
      method: 'POST',
      body: payload,
    });
  },

  async listTransfersByStudent(studentUserId: string): Promise<EnrollmentTransferResponse[]> {
    return apiRequest<EnrollmentTransferResponse[]>(
      `/api/v1/admin/enrollments/transfers?studentUserId=${encodeURIComponent(studentUserId)}`,
    );
  },

  async listSubmittedAttemptsByRegistrationNumber(
    offeringId: string,
    registrationNumber: string,
  ): Promise<AdminAttemptLookupResponse[]> {
    return apiRequest<AdminAttemptLookupResponse[]>(
      `/api/v1/admin/offerings/${offeringId}/attempts?registrationNumber=${encodeURIComponent(registrationNumber)}`,
    );
  },

  async adjustAttemptScore(
    attemptId: string,
    payload: AttemptAdjustmentRequest,
  ): Promise<AttemptAdjustmentResponse> {
    return apiRequest<AttemptAdjustmentResponse>(`/api/v1/admin/attempts/${attemptId}/adjustments`, {
      method: 'POST',
      body: payload,
    });
  },

  // Stage 3.4E AI-First Course Generation & Review Studio
  async getCourse(courseId: string): Promise<CourseSummaryResponse> {
    return apiRequest<CourseSummaryResponse>(`/api/v1/admin/courses/${courseId}`);
  },

  async startCourseGeneration(
    courseId: string,
    params: {
      syllabusFile: File;
      studyMaterials: File[];
      useUploadedDocuments: boolean;
      useOnlineMaterials: boolean;
      courseLanguage: string;
      difficultyLevel: string;
      programmingLanguage: string;
    },
    onProgress?: (percent: number) => void,
  ): Promise<AiCourseGenerationStatusResponse> {
    const formData = new FormData();
    formData.append('syllabusFile', params.syllabusFile);
    for (const file of params.studyMaterials) {
      formData.append('studyMaterials', file);
    }
    formData.append('useUploadedDocuments', String(params.useUploadedDocuments));
    formData.append('useOnlineMaterials', String(params.useOnlineMaterials));
    formData.append('courseLanguage', params.courseLanguage);
    formData.append('difficultyLevel', params.difficultyLevel);
    formData.append('programmingLanguage', params.programmingLanguage);
    return apiUpload<AiCourseGenerationStatusResponse>(
      `/api/v1/admin/courses/${courseId}/ai-generate`,
      formData,
      onProgress,
    );
  },

  async getAiJobStatus(jobId: string): Promise<AiCourseGenerationStatusResponse> {
    return apiRequest<AiCourseGenerationStatusResponse>(`/api/v1/admin/ai-jobs/${jobId}/status`);
  },

  async retryAiCourseJob(jobId: string): Promise<AiCourseGenerationStatusResponse> {
    return apiRequest<AiCourseGenerationStatusResponse>(`/api/v1/admin/ai-jobs/${jobId}/retry`, {
      method: 'POST',
    });
  },

  async regenerateChapter(chapterId: string, feedback?: string): Promise<AiCourseGenerationStatusResponse> {
    return apiRequest<AiCourseGenerationStatusResponse>(`/api/v1/admin/chapters/${chapterId}/ai-regenerate`, {
      method: 'POST',
      body: feedback ? { feedback } : {},
    });
  },

  async getReviewStudioWorkspace(versionId: string): Promise<ReviewStudioWorkspaceResponse> {
    return apiRequest<ReviewStudioWorkspaceResponse>(`/api/v1/admin/versions/${versionId}/review-studio`);
  },

  async saveChapterReview(
    chapterId: string,
    payload: UpdateChapterReviewRequest,
  ): Promise<ReviewStudioChapterDto> {
    return apiRequest<ReviewStudioChapterDto>(`/api/v1/admin/chapters/${chapterId}/review`, {
      method: 'PUT',
      body: payload,
    });
  },

  async saveLessonReview(
    lessonId: string,
    payload: UpdateLessonReviewRequest,
  ): Promise<ReviewStudioLessonDto> {
    return apiRequest<ReviewStudioLessonDto>(`/api/v1/admin/lessons/${lessonId}/review`, {
      method: 'PUT',
      body: payload,
    });
  },

  async addReviewMaterial(
    lessonId: string,
    payload: SaveMaterialMetadataRequest,
  ): Promise<ReviewStudioMaterialDto> {
    return apiRequest<ReviewStudioMaterialDto>(`/api/v1/admin/lessons/${lessonId}/review-materials`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateReviewMaterial(
    materialId: string,
    payload: SaveMaterialMetadataRequest,
  ): Promise<ReviewStudioMaterialDto> {
    return apiRequest<ReviewStudioMaterialDto>(`/api/v1/admin/review-materials/${materialId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async saveAssessmentReview(
    assessmentId: string,
    payload: UpdateAssessmentReviewRequest,
  ): Promise<ReviewStudioAssessmentDto> {
    return apiRequest<ReviewStudioAssessmentDto>(`/api/v1/admin/assessments/${assessmentId}/review`, {
      method: 'PUT',
      body: payload,
    });
  },

  async createFullMcqQuestion(
    assessmentId: string,
    payload: SaveFullMcqQuestionRequest,
  ): Promise<QuestionResponse> {
    return apiRequest<QuestionResponse>(`/api/v1/admin/assessments/${assessmentId}/full-questions`, {
      method: 'POST',
      body: payload,
    });
  },

  async saveFullMcqQuestion(
    questionId: string,
    payload: SaveFullMcqQuestionRequest,
  ): Promise<QuestionResponse> {
    return apiRequest<QuestionResponse>(`/api/v1/admin/questions/${questionId}/full`, {
      method: 'PUT',
      body: payload,
    });
  },

  async saveFullCodingProblem(
    problemId: string,
    payload: SaveFullCodingProblemRequest,
  ): Promise<ReviewStudioCodingProblemDto> {
    return apiRequest<ReviewStudioCodingProblemDto>(`/api/v1/admin/coding-problems/${problemId}/full`, {
      method: 'PUT',
      body: payload,
    });
  },

  async validateCodingProblemWithWorker(problemId: string): Promise<CodingValidationStatusResponse> {
    return apiRequest<CodingValidationStatusResponse>(`/api/v1/admin/coding-problems/${problemId}/validate`, {
      method: 'POST',
    });
  },

  async getCodingProblemValidationStatus(problemId: string): Promise<CodingValidationStatusResponse> {
    return apiRequest<CodingValidationStatusResponse>(`/api/v1/admin/coding-problems/${problemId}/validation`);
  },

  async getPendingCodingRepairProposal(problemId: string): Promise<CodingRepairProposalDto | null> {
    const res = await apiRequest<CodingRepairProposalDto | undefined>(
      `/api/v1/admin/coding-problems/${problemId}/repair-proposals/pending`,
    );
    return res ?? null;
  },
  async generateCodingRepairProposal(problemId: string, correctionScope: CodingRepairScope, instruction?: string): Promise<CodingRepairProposalDto> {
    return apiRequest<CodingRepairProposalDto>(`/api/v1/admin/coding-problems/${problemId}/repair-proposals/ai`, { method: 'POST', body: { correctionScope, instruction } });
  },
  async createManualCodingRepairProposal(problemId: string, correctionScope: CodingRepairScope, assessment: SaveFullCodingProblemRequest): Promise<CodingRepairProposalDto> {
    return apiRequest<CodingRepairProposalDto>(`/api/v1/admin/coding-problems/${problemId}/repair-proposals/manual`, { method: 'POST', body: { correctionScope, assessment } });
  },
  async acceptCodingRepairProposal(proposalId: string, expectedUpdatedAt: string): Promise<ReviewStudioCodingProblemDto> {
    return apiRequest<ReviewStudioCodingProblemDto>(`/api/v1/admin/coding-repair-proposals/${proposalId}/accept`, { method: 'POST', body: { expectedUpdatedAt } });
  },
  async refreshCodingRepairProposal(proposalId: string): Promise<CodingRepairProposalDto> {
    return apiRequest<CodingRepairProposalDto>(`/api/v1/admin/coding-repair-proposals/${proposalId}/refresh`, { method: 'POST' });
  },
  async rebaseCodingRepairProposal(
    proposalId: string,
    expectedUpdatedAt: string,
    conflictResolutions?: Record<string, 'CURRENT' | 'PROPOSED'>,
  ): Promise<CodingRepairProposalDto> {
    return apiRequest<CodingRepairProposalDto>(`/api/v1/admin/coding-repair-proposals/${proposalId}/rebase`, {
      method: 'POST',
      body: { expectedUpdatedAt, conflictResolutions },
    });
  },
  async rejectCodingRepairProposal(proposalId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/admin/coding-repair-proposals/${proposalId}/reject`, { method: 'POST' });
  },
  async listCodingRepairRevisions(problemId: string): Promise<CodingAssessmentRevisionDto[]> {
    return apiRequest<CodingAssessmentRevisionDto[]>(`/api/v1/admin/coding-problems/${problemId}/revisions`);
  },
  async restoreCodingRepairRevision(revisionId: string, expectedUpdatedAt: string): Promise<ReviewStudioCodingProblemDto> {
    return apiRequest<ReviewStudioCodingProblemDto>(`/api/v1/admin/coding-assessment-revisions/${revisionId}/restore`, { method: 'POST', body: { expectedUpdatedAt } });
  },

  async publishReviewedCourse(versionId: string): Promise<CourseVersionResponse> {
    return apiRequest<CourseVersionResponse>(`/api/v1/admin/versions/${versionId}/review-publish`, {
      method: 'POST',
      timeoutMs: 45_000,
    });
  },
};
