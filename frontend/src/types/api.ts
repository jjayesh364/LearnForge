export type UserRole = 'ADMIN' | 'FACULTY' | 'STUDENT';

export type AccountStatus = 'INVITED' | 'ACTIVE' | 'INACTIVE' | 'LOCKED_INTEGRITY';

export type AuthTokenType = 'ACCOUNT_ACTIVATION' | 'PASSWORD_RESET';

export type LockSource = 'ADMIN_MANUAL' | 'INTEGRITY_ENGINE';

export type LockStatus = 'ACTIVE_LOCK' | 'UNLOCKED';

export interface UserResponse {
  id: string;
  name: string;
  email: string;
  role: UserRole;
  status: AccountStatus;
  mustChangePassword: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface IssuedTokenResponse {
  oneTimeToken: string;
  tokenType: AuthTokenType;
  expiresAt: string;
}

export interface CreateUserResponse {
  user: UserResponse;
  provisioningToken: IssuedTokenResponse;
}

export interface AccountLockResponse {
  id: string;
  userId: string;
  userName: string;
  userEmail: string;
  lockSource: LockSource;
  lockReason: string;
  status: LockStatus;
  lockedByUserId: string | null;
  lockedByName: string | null;
  lockedAt: string;
  unlockedByUserId: string | null;
  unlockedByName: string | null;
  unlockedAt: string | null;
  resolutionReason: string | null;
}

export interface UserDetailResponse {
  user: UserResponse;
  lockHistory: AccountLockResponse[];
}

export interface AuditLogResponse {
  id: string;
  actorUserId: string | null;
  actorDisplay?: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  entityDisplay?: string | null;
  details: string | null;
  ipAddress: string | null;
  createdAt: string;
}

export interface AdminAttemptLookupResponse {
  id: string;
  studentRegistrationNumber: string | null;
  studentName: string;
  courseCode: string;
  offeringTitle: string;
  chapterTitle: string;
  assessmentTitle: string;
  scorePercent: number;
  passed: boolean;
  submittedAt: string | null;
}

export interface AdminDashboardResponse {
  totalUsers: number;
  activeUsers: number;
  invitedUsers: number;
  inactiveUsers: number;
  lockedUsers: number;
  totalAdmins: number;
  totalFaculty: number;
  totalStudents: number;
  activeLockCount: number;
  recentAuditLogs: AuditLogResponse[];
}

export interface PagedResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface HealthResponse {
  status: string;
  database: string;
  timestamp: string;
}

export interface RoleOverviewResponse {
  role: string;
  message: string;
  phaseStatus: string;
}

export interface ApiErrorPayload {
  timestamp?: string;
  status: number;
  errorCode: string;
  message: string;
  path?: string;
  fieldErrors?: Record<string, string> | null;
}

// Stage 3.3B-2 — Admin Course Studio & Faculty Control Plane types

export interface CourseSummaryResponse {
  id: string;
  code: string;
  title: string;
  description: string | null;
  ownerAdminUserId: string;
  creationSource: string;
  status: string;
  createdAt: string;
  updatedAt: string;
  versionCount: number;
  latestVersionNumber: number | null;
  latestVersionStatus: string | null;
}

export interface CreateCourseRequest {
  code: string;
  title: string;
  description?: string;
  creationSource?: string;
}

export interface UpdateCourseRequest {
  title: string;
  description?: string;
}

export interface CourseVersionResponse {
  id: string;
  courseId: string;
  versionNumber: number;
  title: string;
  description: string | null;
  creationSource: string;
  reviewStatus: string;
  status: string;
  createdByUserId: string;
  publishedByAdminUserId: string | null;
  publishedAt: string | null;
  archivedByAdminUserId: string | null;
  archivedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CreateCourseVersionRequest {
  title: string;
  description?: string;
  creationSource?: string;
  reviewStatus?: string;
}

export interface UpdateCourseVersionRequest {
  title: string;
  description?: string;
  reviewStatus?: string;
}

export interface ChapterResponse {
  id: string;
  courseVersionId: string;
  lineageId: string;
  chapterOrder: number;
  title: string;
  summary: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CreateChapterRequest {
  title: string;
  summary?: string;
  chapterOrder?: number;
  lineageId?: string;
}

export interface UpdateChapterRequest {
  title: string;
  summary?: string;
}

export interface LessonResponse {
  id: string;
  chapterId: string;
  lessonOrder: number;
  title: string;
  contentMarkdown: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CreateLessonRequest {
  title: string;
  contentMarkdown?: string;
  lessonOrder?: number;
}

export interface UpdateLessonRequest {
  title: string;
  contentMarkdown?: string;
}

export interface MaterialResponse {
  id: string;
  lessonId: string;
  materialOrder: number;
  materialType: string;
  title: string;
  contentUrl: string | null;
  contentText: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CreateMaterialRequest {
  materialType: string;
  title: string;
  contentUrl?: string;
  contentText?: string;
  materialOrder?: number;
}

export interface UpdateMaterialRequest {
  materialType: string;
  title: string;
  contentUrl?: string;
  contentText?: string;
}

export interface CodingTestCaseResponse {
  id: string;
  problemId: string;
  caseOrder: number;
  isPublic: boolean;
  inputData: string;
  expectedOutput: string;
  weight: number;
  createdAt: string;
}

export interface UpsertCodingTestCaseRequest {
  caseOrder?: number;
  isPublic: boolean;
  inputData: string;
  expectedOutput: string;
  weight?: number;
}

export interface CodingProblemResponse {
  id: string;
  chapterId: string;
  title: string;
  promptMarkdown: string;
  starterCode: string | null;
  passingScorePercent: number;
  timeLimitMs: number;
  memoryLimitMb: number;
  createdByUserId: string;
  createdAt: string;
  updatedAt: string;
  testCases: CodingTestCaseResponse[];
}

export interface UpsertCodingProblemRequest {
  title: string;
  promptMarkdown: string;
  starterCode?: string;
  passingScorePercent: number;
  timeLimitMs?: number;
  memoryLimitMb?: number;
}

export interface QuestionOptionResponse {
  id: string;
  questionId: string;
  optionOrder: number;
  optionText: string;
  isCorrect: boolean;
  isActive: boolean;
  createdAt: string;
}

export interface QuestionOptionRequest {
  optionText: string;
  isCorrect: boolean;
  optionOrder?: number;
  isActive?: boolean;
}

export interface QuestionResponse {
  id: string;
  assessmentId: string;
  questionOrder: number;
  questionType: string;
  promptMarkdown: string;
  points: number;
  explanationMarkdown: string | null;
  isActive: boolean;
  createdAt: string;
  updatedAt: string;
  options: QuestionOptionResponse[];
}

export interface CreateQuestionRequest {
  questionType: string;
  promptMarkdown: string;
  points: number;
  explanationMarkdown?: string;
  questionOrder?: number;
  isActive?: boolean;
  options: QuestionOptionRequest[];
}

export interface UpdateQuestionRequest {
  questionType: string;
  promptMarkdown: string;
  points: number;
  explanationMarkdown?: string;
  isActive: boolean;
}

export interface AssessmentResponse {
  id: string;
  courseVersionId: string;
  chapterId: string;
  assessmentType: string;
  title: string;
  instructionsMarkdown: string | null;
  passingScorePercent: number;
  isRequired: boolean;
  isActive: boolean;
  codingProblemId: string | null;
  codingProblem: CodingProblemResponse | null;
  questions: QuestionResponse[];
  createdAt: string;
  updatedAt: string;
}

export interface CreateAssessmentRequest {
  assessmentType: string;
  title: string;
  instructionsMarkdown?: string;
  passingScorePercent: number;
  isRequired?: boolean;
  isActive?: boolean;
  codingProblem?: UpsertCodingProblemRequest;
}

export interface UpdateAssessmentRequest {
  title: string;
  instructionsMarkdown?: string;
  passingScorePercent: number;
  isRequired: boolean;
  isActive: boolean;
}

export interface LessonPreviewResponse {
  lesson: LessonResponse;
  materials: MaterialResponse[];
}

export interface ChapterPreviewResponse {
  chapter: ChapterResponse;
  lessons: LessonPreviewResponse[];
  assessments: AssessmentResponse[];
}

export interface CourseVersionPreviewResponse {
  course: CourseSummaryResponse;
  version: CourseVersionResponse;
  chapters: ChapterPreviewResponse[];
}

export interface EditPermissionResponse {
  id: string;
  courseId: string;
  courseVersionId?: string | null;
  facultyUserId: string;
  facultyIdentifier?: string | null;
  facultyName?: string | null;
  grantedByAdminUserId: string;
  status: string;
  grantedAt: string;
  expiresAt: string | null;
  revokedAt: string | null;
  revokedByAdminUserId: string | null;
  notes: string | null;
}

export interface GrantEditPermissionRequest {
  facultyUserId: string;
  courseVersionId?: string | null;
  expiresAt?: string | null;
  notes?: string;
}

export interface AiProposalResponse {
  id: string;
  jobId: string;
  proposalType: string;
  proposalOrder: number;
  proposedPayloadJson: string;
  editedPayloadJson: string | null;
  sourceTrace: string | null;
  reviewStatus: string;
  appliedEntityId: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface AiJobResponse {
  id: string;
  targetCourseVersionId: string;
  requestedByUserId: string;
  providerName: string;
  sourceType: string;
  sanitizedFilename?: string | null;
  sourceTitle: string | null;
  sourceText: string;
  sourceFileSha256: string | null;
  status: string;
  createdAt: string;
  updatedAt: string;
  proposals: AiProposalResponse[];
}

export interface FacultyAiJobSummaryResponse {
  id: string;
  targetCourseVersionId: string;
  requestedByUserId: string;
  providerName: string;
  sourceType: string;
  sanitizedFilename: string | null;
  sourceTitle: string | null;
  sourceFileSha256: string | null;
  status: string;
  createdAt: string;
  updatedAt: string;
  proposalCount: number;
  pendingCount: number;
  proposals: AiProposalResponse[];
}

export type FacultyAiReviewDecision =
  | 'FACULTY_ACCEPTED'
  | 'FACULTY_EDITED'
  | 'FACULTY_REJECTED';

export interface FacultyAiReviewRequest {
  decision: FacultyAiReviewDecision;
  editedPayloadJson?: string;
  reviewNotes?: string;
  expectedUpdatedAt: string;
}

export interface AiProposalReviewHistoryResponse {
  id: string;
  proposalId: string;
  previousStatus: string;
  newStatus: string;
  reviewerUserId: string;
  reviewerRole: string;
  reviewNotes: string | null;
  reviewedAt: string;
}

export interface RequestAiRegenerationRequest {
  reason: string;
  targetProposalId?: string;
}

export interface RequestAiRegenerationResponse {
  jobId: string;
  courseVersionId: string;
  targetProposalId: string | null;
  requestedByUserId: string;
  requestedByRole: string;
  reason: string;
  requestedAt: string;
}

export interface CreateAiGenerationJobRequest {
  sourceType: string;
  sourceTitle?: string;
  sourceText: string;
}

export interface AiUploadJobResponse {
  job: AiJobResponse;
  detectedSourceType: 'PDF_UPLOAD' | 'PPTX_UPLOAD' | 'PPT_UPLOAD' | string;
  sanitizedFilename: string;
  documentTitle: string;
  unitCount: number;
  extractedCharCount: number;
  unitBoundaries: string[];
  extractionMetadata: Record<string, string>;
  warnings: string[];
}

export interface ReviewAiProposalRequest {
  decision: 'ACCEPTED' | 'EDITED_ACCEPTED' | 'REJECTED';
  editedPayloadJson?: string;
  reviewNotes?: string;
  targetChapterId?: string;
  expectedUpdatedAt?: string;
}

export interface OfferingResponse {
  id: string;
  courseId: string;
  courseCode: string;
  courseTitle: string;
  currentOfferingVersionId: string;
  currentCourseVersionId: string;
  currentVersionNumber: number | null;
  title: string;
  academicTerm: string;
  createdByUserId: string;
  createdByRole: string;
  status: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateOfferingRequest {
  courseVersionId: string;
  title: string;
  academicTerm: string;
  facultyUserId?: string;
}

export interface FacultyCreateOfferingRequest {
  courseVersionId: string;
  title: string;
  academicTerm: string;
}

export interface UpdateOfferingRequest {
  title: string;
  academicTerm: string;
  status: string;
}

export interface OfferingVersionHistoryResponse {
  id: string;
  offeringId: string;
  courseId: string;
  courseVersionId: string;
  versionNumber: number;
  versionTitle: string;
  assignmentSequence: number;
  status: string;
  assignedByUserId: string;
  assignedAt: string;
  supersededAt: string | null;
}

export interface OfferingFacultyAssignmentResponse {
  id: string;
  offeringId: string;
  facultyUserId: string;
  facultyIdentifier?: string | null;
  facultyName?: string | null;
  assignmentRole: string;
  assignmentSource: string;
  status: string;
  assignedByUserId: string;
  createdAt: string;
  removedAt: string | null;
}

export interface StudentGroupResponse {
  id: string;
  code: string;
  name: string;
  academicTerm: string | null;
  status: string;
  createdByUserId: string;
  createdAt: string;
  updatedAt: string;
  activeMemberCount: number;
}

export interface CreateStudentGroupRequest {
  code: string;
  name: string;
  academicTerm?: string;
}

export interface UpdateStudentGroupRequest {
  name: string;
  academicTerm?: string;
  status: string;
}

export interface StudentGroupMemberResponse {
  id: string;
  groupId: string;
  studentUserId: string;
  studentRegistrationNumber?: string | null;
  status: string;
  addedByUserId: string;
  addedAt: string;
  removedAt: string | null;
}

export interface OfferingGroupMappingResponse {
  id: string;
  offeringId: string;
  groupId: string;
  groupCode: string;
  groupName: string;
  status: string;
  mappedByUserId: string;
  mappedAt: string;
  unmappedAt: string | null;
}

export interface EnrollmentResponse {
  id: string;
  offeringId: string;
  courseId: string;
  studentUserId: string;
  studentRegistrationNumber?: string | null;
  status: string;
  enrolledAt: string;
  endedAt: string | null;
  endedReason: string | null;
  hasDirectSource: boolean;
  activeGroupSourceCount: number;
}

export interface EnrollmentTransferResponse {
  id: string;
  courseId: string;
  studentUserId: string;
  fromOfferingId: string;
  toOfferingId: string;
  fromEnrollmentId: string;
  toEnrollmentId: string;
  initiatedByUserId: string;
  reason: string | null;
  createdAt: string;
}

export interface TransferEnrollmentRequest {
  studentUserId?: string;
  registrationNumber?: string;
  fromOfferingId: string;
  toOfferingId: string;
  reason?: string;
}

export interface DeadlineResponse {
  id: string;
  offeringId: string;
  offeringVersionId: string;
  courseVersionId: string;
  chapterId: string;
  chapterOrder: number;
  chapterTitle: string;
  dueAt: string;
  blockAfterDeadline: boolean;
  updatedByUserId: string;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertDeadlineRequest {
  chapterId: string;
  dueAt: string;
  blockAfterDeadline: boolean;
  changeReason?: string;
}

export interface DeadlineHistoryResponse {
  id: string;
  chapterDeadlineId: string;
  previousDueAt: string | null;
  newDueAt: string;
  previousBlockAfterDeadline: boolean | null;
  newBlockAfterDeadline: boolean;
  changeReason: string | null;
  changedByUserId: string;
  changedAt: string;
}

export interface AttemptAdjustmentRequest {
  newScorePercent: number;
  newPassed: boolean;
  adjustmentReason: string;
}

export interface AttemptAdjustmentResponse {
  id: string;
  attemptId: string;
  previousScorePercent: number;
  newScorePercent: number;
  previousPassed: boolean;
  newPassed: boolean;
  adjustmentReason: string;
  adjustedByAdminUserId: string;
  adjustedAt: string;
}

export interface StudentUnlockProgressResponse {
  id: string;
  enrollmentId: string;
  studentUserId: string;
  offeringId: string;
  offeringVersionId: string;
  courseVersionId: string;
  chapterId: string;
  chapterLineageId: string;
  unlockReason: string;
  unlockedAt: string;
}

export interface AttemptMonitoringResponse {
  id: string;
  assessmentId: string;
  chapterId: string;
  offeringId: string;
  offeringVersionId: string;
  enrollmentId: string;
  studentUserId: string;
  studentRegistrationNumber?: string | null;
  status: string;
  rawScore: number | null;
  maxScore: number | null;
  scorePercent: number;
  passed: boolean;
  adjustedScorePercent: number | null;
  adjustedPassed: boolean | null;
  startedAt: string;
  submittedAt: string | null;
}

export interface CodingSubmissionMonitoringResponse {
  id: string;
  problemId: string;
  assessmentId: string;
  studentUserId: string;
  studentRegistrationNumber?: string | null;
  offeringId: string;
  offeringVersionId: string;
  enrollmentId: string;
  fileName: string;
  status: string;
  passedCount: number;
  totalCount: number;
  scorePercent: number;
  passed: boolean;
  submittedAt: string;
  startedAt: string | null;
  completedAt: string | null;
}

export interface OfferingProgressResponse {
  offering: OfferingResponse;
  enrollments: EnrollmentResponse[];
  unlocks: StudentUnlockProgressResponse[];
  quizAttempts: AttemptMonitoringResponse[];
  codingSubmissions: CodingSubmissionMonitoringResponse[];
}

// Stage 3.3B-3C — Student Learning Workflow types

export interface SubmitQuizAttemptRequest {
  attemptKey: string;
  answers: Record<string, string[]>;
}

export interface SubmitCodingRequest {
  fileName: string;
  sourceCode: string;
  idempotencyKey: string;
}

export interface StudentOfferingSummaryResponse {
  offeringId: string;
  courseId: string;
  courseCode: string | null;
  courseTitle: string | null;
  offeringTitle: string;
  academicTerm: string;
  offeringStatus: string;
  offeringVersionId: string;
  courseVersionId: string | null;
  versionNumber: number | null;
  courseVersionStatus: string | null;
  enrollmentId: string;
  enrollmentStatus: string;
  enrolledAt: string;
  endedAt: string | null;
  endedReason: string | null;
  totalChapters: number;
  unlockedChapters: number;
  nextDeadlineAt: string | null;
  accessibleForLearning: boolean;
}

export interface StudentChapterDeadlineResponse {
  id: string;
  dueAt: string;
  blockAfterDeadline: boolean;
}

export interface StudentAssessmentSummaryResponse {
  assessmentId: string;
  chapterId: string;
  courseVersionId: string;
  assessmentType: 'QUIZ' | 'CODING' | string;
  title: string;
  instructionsMarkdown: string | null;
  passingScorePercent: number;
  required: boolean;
  active: boolean;
  codingProblemId: string | null;
  attemptCount: number;
  bestEffectiveScorePercent: number | null;
  passedEffectively: boolean | null;
  latestCodingStatus: string | null;
}

export interface StudentWorkspaceChapterResponse {
  chapterId: string;
  courseVersionId: string;
  lineageId: string;
  chapterOrder: number;
  title: string;
  summary: string | null;
  unlocked: boolean;
  unlockedAt: string | null;
  unlockReason: string | null;
  deadline: StudentChapterDeadlineResponse | null;
  assessments: StudentAssessmentSummaryResponse[];
}

export interface StudentWorkspaceResponse {
  offering: StudentOfferingSummaryResponse;
  completedChapters: number;
  totalChapters: number;
  chapters: StudentWorkspaceChapterResponse[];
}

export interface StudentMaterialResponse {
  id: string;
  lessonId: string;
  materialOrder: number;
  materialType: string;
  title: string;
  contentUrl: string | null;
  contentText: string | null;
}

export interface StudentLessonResponse {
  id: string;
  chapterId: string;
  lessonOrder: number;
  title: string;
  contentMarkdown: string;
  materials: StudentMaterialResponse[];
}

export interface StudentPublicTestCaseResponse {
  id: string;
  problemId: string;
  caseOrder: number;
  inputData: string;
  expectedOutput: string;
  weight: number;
}

export interface StudentCodingProblemResponse {
  id: string;
  chapterId: string;
  title: string;
  promptMarkdown: string;
  starterCode: string | null;
  passingScorePercent: number;
  timeLimitMs: number;
  memoryLimitMb: number;
  publicTestCases: StudentPublicTestCaseResponse[];
}

export interface StudentChapterCodingAssessmentResponse {
  assessmentId: string;
  chapterId: string;
  title: string;
  instructionsMarkdown: string | null;
  passingScorePercent: number;
  required: boolean;
  active: boolean;
  problem: StudentCodingProblemResponse | null;
  latestSubmission: StudentCodingSubmissionSummaryResponse | null;
}

export interface StudentChapterDetailResponse {
  offeringId: string;
  offeringVersionId: string;
  courseVersionId: string;
  chapterId: string;
  lineageId: string;
  chapterOrder: number;
  title: string;
  summary: string | null;
  unlocked: boolean;
  unlockedAt: string | null;
  unlockReason: string | null;
  deadline: StudentChapterDeadlineResponse | null;
  lessons: StudentLessonResponse[];
  quizzes: StudentAssessmentSummaryResponse[];
  codingAssessments: StudentChapterCodingAssessmentResponse[];
}

export interface StudentQuizOptionResponse {
  id: string;
  questionId: string;
  optionOrder: number;
  optionText: string;
}

export interface StudentQuizQuestionResponse {
  id: string;
  assessmentId: string;
  questionOrder: number;
  questionType: 'SINGLE_CHOICE' | 'MULTIPLE_CHOICE' | string;
  promptMarkdown: string;
  points: number;
  options: StudentQuizOptionResponse[];
}

export interface StudentAttemptAdjustmentResponse {
  id: string;
  previousScorePercent: number;
  newScorePercent: number;
  previousPassed: boolean;
  newPassed: boolean;
  adjustmentReason: string;
  adjustedAt: string;
}

export interface StudentQuizAttemptSummaryResponse {
  id: string;
  assessmentId: string;
  offeringId: string;
  offeringVersionId: string;
  enrollmentId: string;
  attemptKey: string;
  status: string;
  rawScore: number;
  maxScore: number;
  scorePercent: number;
  passed: boolean;
  effectiveScorePercent: number;
  effectivePassed: boolean;
  adjustedAt: string | null;
  adjustmentReason: string | null;
  startedAt: string;
  submittedAt: string | null;
}

export interface StudentQuizDetailResponse {
  offeringId: string;
  offeringVersionId: string;
  courseVersionId: string;
  chapterId: string;
  assessmentId: string;
  title: string;
  instructionsMarkdown: string | null;
  passingScorePercent: number;
  required: boolean;
  active: boolean;
  canSubmit: boolean;
  deadline: StudentChapterDeadlineResponse | null;
  questions: StudentQuizQuestionResponse[];
  attemptHistory: StudentQuizAttemptSummaryResponse[];
}

export interface StudentAttemptAnswerResultResponse {
  id: string;
  attemptId: string;
  questionId: string;
  selectedOptionIds: string[];
  questionPoints: number;
  earnedPoints: number;
  fullyCorrect: boolean;
  answeredAt: string;
}

export interface StudentChapterUnlockResponse {
  offeringId: string;
  chapterId: string;
  unlocked: boolean;
  unlockedAt: string | null;
  reasonCode: string;
}

export interface StudentQuizAttemptResultResponse {
  id: string;
  assessmentId: string;
  chapterId: string;
  courseVersionId: string;
  offeringId: string;
  offeringVersionId: string;
  enrollmentId: string;
  attemptKey: string;
  status: string;
  rawScore: number;
  maxScore: number;
  scorePercent: number;
  passed: boolean;
  effectiveScorePercent: number;
  effectivePassed: boolean;
  startedAt: string;
  submittedAt: string | null;
  adjustments: StudentAttemptAdjustmentResponse[];
  answers: StudentAttemptAnswerResultResponse[];
  nextChapterUnlock: StudentChapterUnlockResponse | null;
}

export interface StudentPublicTestCaseResultResponse {
  id: string;
  submissionId: string;
  testCaseId: string;
  caseOrder: number;
  outcome: string;
  passed: boolean;
  executionTimeMs: number | null;
  actualOutputExcerpt: string | null;
  errorExcerpt: string | null;
}

export interface StudentCodingSubmissionSummaryResponse {
  id: string;
  assessmentId: string;
  problemId: string;
  offeringId: string;
  offeringVersionId: string;
  enrollmentId: string;
  fileName: string;
  status: string;
  scorePercent: number;
  passed: boolean;
  compilerOutput: string | null;
  submittedAt: string;
  startedAt: string | null;
  completedAt: string | null;
  sourceCode: string;
}

export interface StudentCodingSubmissionDetailResponse {
  id: string;
  assessmentId: string;
  problemId: string;
  offeringId: string;
  offeringVersionId: string;
  enrollmentId: string;
  fileName: string;
  status: string;
  scorePercent: number;
  passed: boolean;
  compilerOutput: string | null;
  submittedAt: string;
  startedAt: string | null;
  completedAt: string | null;
  sourceCode: string;
  publicTestCaseResults: StudentPublicTestCaseResultResponse[];
  nextChapterUnlock: StudentChapterUnlockResponse | null;
}

export interface CodingAssessmentSubmissionsResponse {
  offeringId: string;
  offeringVersionId: string;
  assessmentId: string;
  chapterId: string;
  title: string;
  instructionsMarkdown: string | null;
  passingScorePercent: number;
  required: boolean;
  active: boolean;
  canSubmit: boolean;
  deadline: StudentChapterDeadlineResponse | null;
  problem: StudentCodingProblemResponse | null;
  submissions: StudentCodingSubmissionDetailResponse[];
  nextChapterUnlock: StudentChapterUnlockResponse | null;
}

export interface CancelCodingSubmissionResponse {
  cancelledOrSignalled: boolean;
  submission: StudentCodingSubmissionDetailResponse;
}

export interface RunCodingRequest {
  fileName: string;
  sourceCode: string;
  stdin?: string;
}

export interface StudentCodingRunResponse {
  status: string;
  stdout: string;
  stderr: string;
  exitCode: number | null;
  executionTimeMs: number | null;
  memoryKb: number | null;
  outputTruncated: boolean;
  timedOut: boolean;
  memoryExceeded: boolean;
  message: string;
}

export interface AiGenerationJobSourceResponse {
  id: string;
  sourceOrder: number;
  sourceRole: 'SYLLABUS' | 'STUDY_MATERIAL';
  sourceType: string;
  sanitizedFilename: string | null;
  sourceTitle: string | null;
  fileSha256: string;
  unitCount: number;
  extractedCharCount: number;
  unitBoundaries: string[];
  warnings: string[];
  createdAt: string;
}

export interface AiCourseGenerationStatusResponse {
  jobId: string;
  courseId: string;
  courseVersionId: string;
  jobScope: string;
  targetChapterId: string | null;
  status: string;
  currentStage: string | null;
  stageMessage: string | null;
  chaptersPlanned: number;
  chaptersCompleted: number;
  courseLanguage: string;
  difficultyLevel: string;
  programmingLanguage: string;
  useUploadedDocuments: boolean;
  useOnlineMaterials: boolean;
  providerName: string;
  errorCategory: string | null;
  errorMessage: string | null;
  onlineRetrievalLimitationNotice: string | null;
  sources: AiGenerationJobSourceResponse[];
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
}

export interface ReviewStudioMaterialDto {
  id: string;
  lessonId: string;
  materialOrder: number;
  materialType: string;
  title: string;
  contentUrl: string | null;
  contentText: string | null;
  sourceFilename: string | null;
  sourceReference: string | null;
  verificationStatus: 'VERIFIED' | 'UNVERIFIED' | 'NEEDS_REVIEW';
  createdAt: string;
  updatedAt: string;
}

export interface ReviewStudioLessonDto {
  id: string;
  chapterId: string;
  lessonOrder: number;
  title: string;
  contentMarkdown: string;
  learningObjectives: string[];
  reviewStatus: 'PENDING_REVIEW' | 'APPROVED' | 'CHANGES_REQUIRED';
  reviewNotes: string | null;
  reviewedAt: string | null;
  materials: ReviewStudioMaterialDto[];
  createdAt: string;
  updatedAt: string;
}

export interface ReviewStudioCodingCaseDto {
  id: string;
  problemId: string;
  caseOrder: number;
  isPublic: boolean;
  inputData: string;
  expectedOutput: string;
  weight: number;
  createdAt: string;
}

export interface ReviewStudioCodingValidationCaseResultDto {
  caseOrder: number;
  isPublic: boolean;
  outcome: string;
  actualOutputExcerpt: string | null;
  errorExcerpt: string | null;
  durationMs: number | null;
}

export interface ReviewStudioCodingProblemDto {
  id: string;
  chapterId: string;
  title: string;
  promptMarkdown: string;
  inputFormat: string | null;
  outputFormat: string | null;
  constraintsText: string | null;
  difficulty: string;
  starterCode: string | null;
  referenceSolutionCode: string;
  passingScorePercent: number;
  timeLimitMs: number;
  memoryLimitMb: number;
  validationStatus: 'NOT_REQUIRED' | 'UNVALIDATED' | 'QUEUED' | 'VALID' | 'INVALID';
  validationStage: string | null;
  lastValidationSummary: string | null;
  lastValidatedAt: string | null;
  publicTestCases: ReviewStudioCodingCaseDto[];
  hiddenTestCases: ReviewStudioCodingCaseDto[];
  latestValidationResults: ReviewStudioCodingValidationCaseResultDto[];
  createdAt: string;
  updatedAt: string;
  latestSubmissionStatus?: string | null;
  executionJobStatus?: string | null;
  workerUnavailable?: boolean;
}

export interface ReviewStudioAssessmentDto {
  id: string;
  courseVersionId: string;
  chapterId: string;
  assessmentType: 'QUIZ' | 'CODING';
  title: string;
  instructionsMarkdown: string | null;
  passingScorePercent: number;
  isRequired: boolean;
  isActive: boolean;
  reviewStatus: 'PENDING_REVIEW' | 'APPROVED' | 'CHANGES_REQUIRED';
  reviewNotes: string | null;
  reviewedAt: string | null;
  codingProblemId: string | null;
  codingProblem: ReviewStudioCodingProblemDto | null;
  questions: QuestionResponse[];
  createdAt: string;
  updatedAt: string;
}

export interface ReviewStudioChapterDto {
  id: string;
  courseVersionId: string;
  lineageId: string;
  chapterOrder: number;
  title: string;
  summary: string | null;
  learningObjectives: string[];
  topicsCovered: string[];
  estimatedLearningMinutes: number | null;
  reviewStatus: 'PENDING_REVIEW' | 'REVIEWED' | 'CHANGES_REQUIRED' | 'APPROVED';
  reviewNotes: string | null;
  reviewedAt: string | null;
  lessons: ReviewStudioLessonDto[];
  assessments: ReviewStudioAssessmentDto[];
  warnings: string[];
  createdAt: string;
  updatedAt: string;
}

export interface ReviewStudioSummaryCountsDto {
  chaptersTotal: number;
  chaptersReviewed: number;
  chaptersApproved: number;
  chaptersChangesRequired: number;
  lessonsTotal: number;
  lessonsApproved: number;
  materialsTotal: number;
  quizzesTotal: number;
  quizzesApproved: number;
  mcqQuestionsTotal: number;
  codingTotal: number;
  codingApproved: number;
  codingValidated: number;
}

export interface PublicationCheckItemDto {
  key: string;
  label: string;
  satisfied: boolean;
  detail: string;
}

export interface PublicationChecklistDto {
  canPublish: boolean;
  blockingReasons: string[];
  warnings: string[];
  checks: PublicationCheckItemDto[];
}

export interface ReviewStudioWorkspaceResponse {
  course: CourseSummaryResponse;
  version: CourseVersionResponse;
  latestGenerationJob: AiCourseGenerationStatusResponse | null;
  summary: ReviewStudioSummaryCountsDto;
  checklist: PublicationChecklistDto;
  chapters: ReviewStudioChapterDto[];
}

export interface CodingValidationStatusResponse {
  problemId: string;
  validationStatus: 'NOT_REQUIRED' | 'UNVALIDATED' | 'QUEUED' | 'VALID' | 'INVALID';
  validationStage: string | null;
  lastValidationSummary: string | null;
  lastValidatedAt: string | null;
  latestSubmissionStatus: string | null;
  compilerOutput: string | null;
  passedCount: number | null;
  totalCount: number | null;
  caseResults: ReviewStudioCodingValidationCaseResultDto[];
  executionJobStatus?: string | null;
  workerUnavailable?: boolean;
}

export interface UpdateChapterReviewRequest {
  title: string;
  summary?: string;
  learningObjectives: string[];
  topicsCovered: string[];
  estimatedLearningMinutes?: number | null;
  reviewStatus: 'PENDING_REVIEW' | 'REVIEWED' | 'CHANGES_REQUIRED' | 'APPROVED';
  reviewNotes?: string;
}

export interface UpdateLessonReviewRequest {
  title: string;
  contentMarkdown: string;
  learningObjectives: string[];
  reviewStatus: 'PENDING_REVIEW' | 'APPROVED' | 'CHANGES_REQUIRED';
  reviewNotes?: string;
}

export interface SaveMaterialMetadataRequest {
  materialType: string;
  title: string;
  contentUrl?: string | null;
  contentText?: string | null;
  sourceFilename?: string | null;
  sourceReference?: string | null;
  verificationStatus?: 'VERIFIED' | 'UNVERIFIED' | 'NEEDS_REVIEW';
}

export interface UpdateAssessmentReviewRequest {
  title: string;
  instructionsMarkdown?: string;
  passingScorePercent: number;
  reviewStatus: 'PENDING_REVIEW' | 'APPROVED' | 'CHANGES_REQUIRED';
  reviewNotes?: string;
}

export interface SaveFullMcqQuestionRequest {
  promptMarkdown: string;
  explanationMarkdown: string;
  difficulty: string;
  points: number;
  isActive?: boolean;
  options: Array<{ optionText: string; isCorrect: boolean }>;
}

export interface SaveFullCodingProblemRequest {
  title: string;
  promptMarkdown: string;
  inputFormat: string;
  outputFormat: string;
  constraintsText: string;
  difficulty: string;
  starterCode: string;
  referenceSolutionCode: string;
  passingScorePercent: number;
  timeLimitMs: number;
  memoryLimitMb: number;
  publicTestCases: Array<{ isPublic: true; inputData: string; expectedOutput: string; weight: number }>;
  hiddenTestCases: Array<{ isPublic: false; inputData: string; expectedOutput: string; weight: number }>;
}

export type CodingRepairScope = 'STARTER_CODE' | 'REFERENCE_SOLUTION' | 'PUBLIC_TEST_CASES' | 'HIDDEN_TEST_CASES' | 'PROBLEM_STATEMENT' | 'ENTIRE_ASSESSMENT';
export type RepairProposalStatus =
  | 'PENDING'
  | 'STALE'
  | 'REBASE_AVAILABLE'
  | 'CONFLICT_REVIEW_REQUIRED'
  | 'ACCEPTED'
  | 'REJECTED'
  | 'SUPERSEDED';

export interface RepairFieldConflictDto {
  field: string;
  label: string;
  originalValue: string;
  currentValue: string;
  proposedValue: string;
}

export interface RepairConflictReportDto {
  baseRevisionNumber: number;
  currentRevisionNumber: number;
  baseUpdatedAt: string;
  currentUpdatedAt: string;
  contentChanged: boolean;
  changedInCurrent: string[];
  autoMergedFields: string[];
  sameValueFields: string[];
  conflictedFields: RepairFieldConflictDto[];
  preservedFields: string[];
}

export interface CodingRepairProposalDto {
  id: string; problemId: string; correctionScope: CodingRepairScope; source: 'AI' | 'MANUAL' | 'REGENERATION';
  status: RepairProposalStatus | string;
  baseUpdatedAt: string; proposedAssessment: SaveFullCodingProblemRequest; changedFields: string[];
  createdByUserId: string; createdAt: string; resolvedByUserId: string | null; resolvedAt: string | null;
  baseRevisionNumber?: number | null;
  currentRevisionNumber?: number | null;
  baseAssessment?: SaveFullCodingProblemRequest | null;
  conflictReport?: RepairConflictReportDto | null;
}
export interface CodingAssessmentRevisionDto {
  id: string; problemId: string; revisionNumber: number; source: string; changedFields: string[];
  validationStatus: string; approvalStatus: string; actorUserId: string; createdAt: string; assessment: SaveFullCodingProblemRequest;
}

// Bulk Excel Import & Email Outbox types

export interface ParsedUserRow {
  rowNumber: number;
  fullName: string;
  email: string | null;
  identifier: string;
  department: string | null;
  programme: string | null;
  semester: string | null;
  sectionGroup: string | null;
  academicYear: string | null;
  designation: string | null;
  valid: boolean;
  errors: string[];
}

export interface BulkImportPreviewResponse {
  targetRole: UserRole;
  filename: string;
  totalRows: number;
  validCount: number;
  invalidCount: number;
  rows: ParsedUserRow[];
}

export interface ImportRowInput {
  rowNumber: number;
  fullName: string;
  email: string;
  identifier: string;
  department?: string | null;
  programme?: string | null;
  semester?: string | null;
  sectionGroup?: string | null;
  academicYear?: string | null;
  designation?: string | null;
}

export interface BulkImportExecuteRequest {
  targetRole: UserRole;
  filename?: string;
  rows: ImportRowInput[];
}

export interface BulkImportJobResponse {
  id: string;
  targetRole: UserRole | string;
  originalFilename: string;
  uploadedByUserId: string;
  status: 'COMPLETED' | 'PARTIAL_FAILURE' | 'FAILED' | string;
  totalRows: number;
  createdCount: number;
  failedCount: number;
  skippedCount: number;
  createdAt: string;
}

export interface BulkImportRowResultResponse {
  id: string;
  rowNumber: number;
  fullName: string | null;
  email: string | null;
  identifier: string | null;
  department: string | null;
  programme: string | null;
  semester: string | null;
  sectionGroup: string | null;
  academicYear: string | null;
  designation: string | null;
  rowStatus: 'CREATED' | 'FAILED' | 'SKIPPED' | string;
  errorMessage: string | null;
  createdUserId: string | null;
}

export interface BulkImportDetailResponse {
  job: BulkImportJobResponse;
  rows: BulkImportRowResultResponse[];
}

export interface EmailOutboxSummaryResponse {
  id: string;
  recipientUserId: string | null;
  recipientEmail: string;
  emailType: string;
  subject: string;
  status: 'QUEUED' | 'SENDING' | 'SENT_TO_SMTP' | 'FAILED' | string;
  attemptCount: number;
  maxAttempts: number;
  nextAttemptAt: string | null;
  lastAttemptAt: string | null;
  sentAt: string | null;
  failureCategory: string | null;
  lastError: string | null;
  createdAt: string;
}

export interface PendingActivationItem {
  userId: string;
  name: string;
  email: string;
  role: UserRole | string;
  createdAt: string;
  latestEmail: EmailOutboxSummaryResponse | null;
}
