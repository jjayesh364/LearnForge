import { apiRequest } from '../api/client';
import type {
  AiJobResponse,
  AiProposalResponse,
  AiProposalReviewHistoryResponse,
  AssessmentResponse,
  ChapterResponse,
  CodingTestCaseResponse,
  CourseSummaryResponse,
  CourseVersionPreviewResponse,
  CourseVersionResponse,
  CreateAssessmentRequest,
  CreateChapterRequest,
  CreateLessonRequest,
  CreateMaterialRequest,
  CreateQuestionRequest,
  DeadlineHistoryResponse,
  DeadlineResponse,
  EditPermissionResponse,
  EnrollmentResponse,
  EnrollmentTransferResponse,
  FacultyAiJobSummaryResponse,
  FacultyAiReviewRequest,
  FacultyCreateOfferingRequest,
  LessonResponse,
  MaterialResponse,
  OfferingGroupMappingResponse,
  OfferingProgressResponse,
  OfferingResponse,
  OfferingVersionHistoryResponse,
  QuestionResponse,
  RequestAiRegenerationRequest,
  RequestAiRegenerationResponse,
  StudentGroupMemberResponse,
  StudentGroupResponse,
  TransferEnrollmentRequest,
  UpdateChapterRequest,
  UpdateCourseVersionRequest,
  UpdateLessonRequest,
  UpsertCodingTestCaseRequest,
  UpsertDeadlineRequest,
} from '../types/api';

export const facultyControlPlaneService = {
  // Courses & Curriculum Preview
  async listVisibleCourses(): Promise<CourseSummaryResponse[]> {
    return apiRequest<CourseSummaryResponse[]>('/api/v1/faculty/courses');
  },

  async listVisibleVersions(courseId: string): Promise<CourseVersionResponse[]> {
    return apiRequest<CourseVersionResponse[]>(`/api/v1/faculty/courses/${courseId}/versions`);
  },

  async previewVersion(versionId: string): Promise<CourseVersionPreviewResponse> {
    return apiRequest<CourseVersionPreviewResponse>(`/api/v1/faculty/versions/${versionId}/preview`);
  },

  async listMyEditPermissions(): Promise<EditPermissionResponse[]> {
    return apiRequest<EditPermissionResponse[]>('/api/v1/faculty/edit-permissions');
  },

  // Permitted DRAFT Edits (enforced by PostgreSQL RLS)
  async updateDraftVersion(
    versionId: string,
    payload: UpdateCourseVersionRequest,
  ): Promise<CourseVersionResponse> {
    return apiRequest<CourseVersionResponse>(`/api/v1/faculty/versions/${versionId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async createDraftChapter(versionId: string, payload: CreateChapterRequest): Promise<ChapterResponse> {
    return apiRequest<ChapterResponse>(`/api/v1/faculty/versions/${versionId}/chapters`, {
      method: 'POST',
      body: payload,
    });
  },

  async reorderDraftChapters(versionId: string, orderedIds: string[]): Promise<ChapterResponse[]> {
    return apiRequest<ChapterResponse[]>(`/api/v1/faculty/versions/${versionId}/chapters/reorder`, {
      method: 'PUT',
      body: { orderedIds },
    });
  },

  async updateDraftChapter(chapterId: string, payload: UpdateChapterRequest): Promise<ChapterResponse> {
    return apiRequest<ChapterResponse>(`/api/v1/faculty/chapters/${chapterId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async deleteDraftChapter(chapterId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/faculty/chapters/${chapterId}`, { method: 'DELETE' });
  },

  async createDraftLesson(chapterId: string, payload: CreateLessonRequest): Promise<LessonResponse> {
    return apiRequest<LessonResponse>(`/api/v1/faculty/chapters/${chapterId}/lessons`, {
      method: 'POST',
      body: payload,
    });
  },

  async updateDraftLesson(lessonId: string, payload: UpdateLessonRequest): Promise<LessonResponse> {
    return apiRequest<LessonResponse>(`/api/v1/faculty/lessons/${lessonId}`, {
      method: 'PUT',
      body: payload,
    });
  },

  async deleteDraftLesson(lessonId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/faculty/lessons/${lessonId}`, { method: 'DELETE' });
  },

  async createDraftMaterial(
    lessonId: string,
    payload: CreateMaterialRequest,
  ): Promise<MaterialResponse> {
    return apiRequest<MaterialResponse>(`/api/v1/faculty/lessons/${lessonId}/materials`, {
      method: 'POST',
      body: payload,
    });
  },

  async createDraftAssessment(
    chapterId: string,
    payload: CreateAssessmentRequest,
  ): Promise<AssessmentResponse> {
    return apiRequest<AssessmentResponse>(`/api/v1/faculty/chapters/${chapterId}/assessments`, {
      method: 'POST',
      body: payload,
    });
  },

  async createDraftQuestion(
    assessmentId: string,
    payload: CreateQuestionRequest,
  ): Promise<QuestionResponse> {
    return apiRequest<QuestionResponse>(`/api/v1/faculty/assessments/${assessmentId}/questions`, {
      method: 'POST',
      body: payload,
    });
  },

  async createDraftTestCase(
    problemId: string,
    payload: UpsertCodingTestCaseRequest,
  ): Promise<CodingTestCaseResponse> {
    return apiRequest<CodingTestCaseResponse>(`/api/v1/faculty/coding-problems/${problemId}/test-cases`, {
      method: 'POST',
      body: payload,
    });
  },

  // Offerings & Delivery Control Plane
  async listOfferings(): Promise<OfferingResponse[]> {
    return apiRequest<OfferingResponse[]>('/api/v1/faculty/offerings');
  },

  async createOffering(payload: FacultyCreateOfferingRequest): Promise<OfferingResponse> {
    return apiRequest<OfferingResponse>('/api/v1/faculty/offerings', {
      method: 'POST',
      body: payload,
    });
  },

  async listOfferingVersions(offeringId: string): Promise<OfferingVersionHistoryResponse[]> {
    return apiRequest<OfferingVersionHistoryResponse[]>(
      `/api/v1/faculty/offerings/${offeringId}/versions`,
    );
  },

  async upgradeOffering(
    offeringId: string,
    targetCourseVersionId: string,
  ): Promise<OfferingVersionHistoryResponse> {
    return apiRequest<OfferingVersionHistoryResponse>(
      `/api/v1/faculty/offerings/${offeringId}/upgrade`,
      {
        method: 'POST',
        body: { targetCourseVersionId },
      },
    );
  },

  async listActiveGroups(): Promise<StudentGroupResponse[]> {
    return apiRequest<StudentGroupResponse[]>('/api/v1/faculty/groups');
  },

  async listOfferingGroups(offeringId: string): Promise<OfferingGroupMappingResponse[]> {
    return apiRequest<OfferingGroupMappingResponse[]>(
      `/api/v1/faculty/offerings/${offeringId}/groups`,
    );
  },

  async listMappedGroupMembers(
    offeringId: string,
    groupId: string,
  ): Promise<StudentGroupMemberResponse[]> {
    return apiRequest<StudentGroupMemberResponse[]>(
      `/api/v1/faculty/offerings/${offeringId}/groups/${groupId}/members`,
    );
  },

  async mapGroupToOffering(
    offeringId: string,
    groupId: string,
  ): Promise<OfferingGroupMappingResponse> {
    return apiRequest<OfferingGroupMappingResponse>(
      `/api/v1/faculty/offerings/${offeringId}/groups`,
      {
        method: 'POST',
        body: { groupId },
      },
    );
  },

  async unmapGroupFromOffering(offeringId: string, groupId: string): Promise<void> {
    return apiRequest<void>(`/api/v1/faculty/offerings/${offeringId}/groups/${groupId}`, {
      method: 'DELETE',
    });
  },

  async listEnrollments(offeringId: string): Promise<EnrollmentResponse[]> {
    return apiRequest<EnrollmentResponse[]>(`/api/v1/faculty/offerings/${offeringId}/enrollments`);
  },

  async enrollStudentDirect(
    offeringId: string,
    studentOrPayload: string | { studentUserId?: string; registrationNumber?: string },
  ): Promise<EnrollmentResponse> {
    const body =
      typeof studentOrPayload === 'string'
        ? { studentUserId: studentOrPayload }
        : studentOrPayload;
    return apiRequest<EnrollmentResponse>(`/api/v1/faculty/offerings/${offeringId}/enrollments`, {
      method: 'POST',
      body,
    });
  },

  async dropEnrollment(
    offeringId: string,
    enrollmentId: string,
    reason?: string,
  ): Promise<EnrollmentResponse> {
    return apiRequest<EnrollmentResponse>(
      `/api/v1/faculty/offerings/${offeringId}/enrollments/${enrollmentId}/drop`,
      {
        method: 'POST',
        body: reason ? { reason } : {},
      },
    );
  },

  async transferStudent(payload: TransferEnrollmentRequest): Promise<EnrollmentTransferResponse> {
    return apiRequest<EnrollmentTransferResponse>('/api/v1/faculty/offerings/transfer', {
      method: 'POST',
      body: payload,
    });
  },

  async listDeadlines(offeringId: string): Promise<DeadlineResponse[]> {
    return apiRequest<DeadlineResponse[]>(`/api/v1/faculty/offerings/${offeringId}/deadlines`);
  },

  async upsertDeadline(
    offeringId: string,
    payload: UpsertDeadlineRequest,
  ): Promise<DeadlineResponse> {
    return apiRequest<DeadlineResponse>(`/api/v1/faculty/offerings/${offeringId}/deadlines`, {
      method: 'PUT',
      body: payload,
    });
  },

  async listDeadlineHistory(
    offeringId: string,
    chapterId: string,
  ): Promise<DeadlineHistoryResponse[]> {
    return apiRequest<DeadlineHistoryResponse[]>(
      `/api/v1/faculty/offerings/${offeringId}/deadlines/${chapterId}/history`,
    );
  },

  async getOfferingProgress(offeringId: string): Promise<OfferingProgressResponse> {
    return apiRequest<OfferingProgressResponse>(`/api/v1/faculty/offerings/${offeringId}/progress`);
  },

  // Stage 3.4C-2 Faculty Two-Stage AI Proposal Review (assessment_faculty RLS pool)
  async listAiJobsByVersion(versionId: string): Promise<FacultyAiJobSummaryResponse[]> {
    return apiRequest<FacultyAiJobSummaryResponse[]>(
      `/api/v1/faculty/versions/${versionId}/ai-jobs`,
    );
  },

  async getAiJob(jobId: string): Promise<AiJobResponse> {
    return apiRequest<AiJobResponse>(`/api/v1/faculty/ai-jobs/${jobId}`);
  },

  async listAiProposalHistory(proposalId: string): Promise<AiProposalReviewHistoryResponse[]> {
    return apiRequest<AiProposalReviewHistoryResponse[]>(
      `/api/v1/faculty/ai-proposals/${proposalId}/history`,
    );
  },

  async reviewAiProposal(
    proposalId: string,
    payload: FacultyAiReviewRequest,
  ): Promise<AiProposalResponse> {
    return apiRequest<AiProposalResponse>(`/api/v1/faculty/ai-proposals/${proposalId}/review`, {
      method: 'POST',
      body: payload,
    });
  },

  async requestAiRegeneration(
    jobId: string,
    payload: RequestAiRegenerationRequest,
  ): Promise<RequestAiRegenerationResponse> {
    return apiRequest<RequestAiRegenerationResponse>(
      `/api/v1/faculty/ai-jobs/${jobId}/request-regeneration`,
      {
        method: 'POST',
        body: payload,
      },
    );
  },
};
