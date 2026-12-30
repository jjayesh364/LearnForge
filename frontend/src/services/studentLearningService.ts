import { apiRequest } from '../api/client';
import type {
  CancelCodingSubmissionResponse,
  CodingAssessmentSubmissionsResponse,
  RunCodingRequest,
  StudentChapterDetailResponse,
  StudentChapterUnlockResponse,
  StudentCodingRunResponse,
  StudentCodingSubmissionDetailResponse,
  StudentOfferingSummaryResponse,
  StudentQuizAttemptResultResponse,
  StudentQuizDetailResponse,
  StudentWorkspaceResponse,
  SubmitCodingRequest,
  SubmitQuizAttemptRequest,
} from '../types/api';

export const studentLearningService = {
  async listOfferings(): Promise<StudentOfferingSummaryResponse[]> {
    return apiRequest<StudentOfferingSummaryResponse[]>('/api/v1/student/offerings');
  },

  async getWorkspace(offeringId: string): Promise<StudentWorkspaceResponse> {
    return apiRequest<StudentWorkspaceResponse>(
      `/api/v1/student/offerings/${offeringId}/workspace`,
    );
  },

  async getChapterDetail(offeringId: string, chapterId: string): Promise<StudentChapterDetailResponse> {
    return apiRequest<StudentChapterDetailResponse>(
      `/api/v1/student/offerings/${offeringId}/chapters/${chapterId}`,
    );
  },

  async getQuizDetail(offeringId: string, assessmentId: string): Promise<StudentQuizDetailResponse> {
    return apiRequest<StudentQuizDetailResponse>(
      `/api/v1/student/offerings/${offeringId}/quizzes/${assessmentId}`,
    );
  },

  async submitQuizAttempt(
    offeringId: string,
    assessmentId: string,
    payload: SubmitQuizAttemptRequest,
  ): Promise<StudentQuizAttemptResultResponse> {
    return apiRequest<StudentQuizAttemptResultResponse>(
      `/api/v1/student/offerings/${offeringId}/quizzes/${assessmentId}/attempts`,
      {
        method: 'POST',
        body: payload,
      },
    );
  },

  async getQuizAttemptDetail(
    offeringId: string,
    assessmentId: string,
    attemptId: string,
  ): Promise<StudentQuizAttemptResultResponse> {
    return apiRequest<StudentQuizAttemptResultResponse>(
      `/api/v1/student/offerings/${offeringId}/quizzes/${assessmentId}/attempts/${attemptId}`,
    );
  },

  async runCodingPreview(
    offeringId: string,
    assessmentId: string,
    payload: RunCodingRequest,
  ): Promise<StudentCodingRunResponse> {
    return apiRequest<StudentCodingRunResponse>(
      `/api/v1/student/offerings/${offeringId}/coding/${assessmentId}/run`,
      {
        method: 'POST',
        body: payload,
        timeoutMs: 45_000,
      },
    );
  },

  async submitCodingSolution(
    offeringId: string,
    assessmentId: string,
    payload: SubmitCodingRequest,
  ): Promise<StudentCodingSubmissionDetailResponse> {
    return apiRequest<StudentCodingSubmissionDetailResponse>(
      `/api/v1/student/offerings/${offeringId}/coding/${assessmentId}/submissions`,
      {
        method: 'POST',
        body: payload,
      },
    );
  },

  async listCodingSubmissions(
    offeringId: string,
    assessmentId: string,
  ): Promise<CodingAssessmentSubmissionsResponse> {
    return apiRequest<CodingAssessmentSubmissionsResponse>(
      `/api/v1/student/offerings/${offeringId}/coding/${assessmentId}/submissions`,
    );
  },

  async getCodingSubmissionDetail(
    submissionId: string,
  ): Promise<StudentCodingSubmissionDetailResponse> {
    return apiRequest<StudentCodingSubmissionDetailResponse>(
      `/api/v1/student/coding-submissions/${submissionId}`,
    );
  },

  async cancelCodingSubmission(submissionId: string): Promise<CancelCodingSubmissionResponse> {
    return apiRequest<CancelCodingSubmissionResponse>(
      `/api/v1/student/coding-submissions/${submissionId}/cancel`,
      {
        method: 'POST',
      },
    );
  },

  async evaluateChapterUnlock(
    offeringId: string,
    chapterId: string,
  ): Promise<StudentChapterUnlockResponse> {
    return apiRequest<StudentChapterUnlockResponse>(
      `/api/v1/student/offerings/${offeringId}/chapters/${chapterId}/evaluate-unlock`,
      {
        method: 'POST',
      },
    );
  },
};
