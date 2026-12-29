import type { UserResponse, UserRole } from '../types/api';

const AUDIT_ROLE_STORAGE_KEY = 'learnforge_audit_role';

const now = '2026-12-29T12:00:00Z';
const yesterday = '2026-12-28T10:30:00Z';

const USERS_BY_ROLE: Record<UserRole, UserResponse> = {
  ADMIN: {
    id: 'admin-1',
    name: 'Dr. Jayesh Admin',
    email: 'admin@learnforge.edu',
    role: 'ADMIN',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: yesterday,
    updatedAt: now,
  },
  FACULTY: {
    id: 'fac-1',
    name: 'Dr. Ananya Mehta',
    email: 'mehta@learnforge.edu',
    role: 'FACULTY',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: yesterday,
    updatedAt: now,
  },
  STUDENT: {
    id: 'stu-1',
    name: 'Alex Morgan',
    email: 'alex.morgan@learnforge.edu',
    role: 'STUDENT',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: yesterday,
    updatedAt: now,
  },
};

function getAuditRole(): UserRole | null {
  try {
    const params = new URLSearchParams(window.location.search);
    const qp = params.get('auditRole')?.toUpperCase();
    if (qp === 'ADMIN' || qp === 'FACULTY' || qp === 'STUDENT') {
      window.localStorage.setItem(AUDIT_ROLE_STORAGE_KEY, qp);
      return qp;
    }
    const stored = window.localStorage.getItem(AUDIT_ROLE_STORAGE_KEY)?.toUpperCase();
    if (stored === 'ADMIN' || stored === 'FACULTY' || stored === 'STUDENT') {
      return stored;
    }
  } catch {
    // Ignore storage errors
  }
  return 'ADMIN';
}

function jsonResponse(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const sampleCourses = [
  {
    id: 'course-oop',
    code: 'CSC2104',
    title: 'Object Oriented Programming',
    description: 'Java 21 object-oriented design, inheritance, polymorphism, and collections.',
    ownerAdminUserId: 'admin-1',
    creationSource: 'AI_GENERATED',
    status: 'ACTIVE',
    createdAt: yesterday,
    updatedAt: now,
    versionCount: 2,
    latestVersionNumber: 2,
    latestVersionStatus: 'DRAFT',
  },
  {
    id: 'course-dsa',
    code: 'CSC2201',
    title: 'Data Structures & Algorithms',
    description: 'Trees, graphs, heaps, dynamic programming, and asymptotic complexity.',
    ownerAdminUserId: 'admin-1',
    creationSource: 'MANUAL',
    status: 'ACTIVE',
    createdAt: yesterday,
    updatedAt: now,
    versionCount: 1,
    latestVersionNumber: 1,
    latestVersionStatus: 'PUBLISHED',
  },
  {
    id: 'course-db',
    code: 'CSC2302',
    title: 'Database Management Systems',
    description: 'Relational algebra, SQL, normalization, indexing, and transactions.',
    ownerAdminUserId: 'admin-1',
    creationSource: 'AI_GENERATED',
    status: 'ACTIVE',
    createdAt: yesterday,
    updatedAt: now,
    versionCount: 1,
    latestVersionNumber: 1,
    latestVersionStatus: 'PUBLISHED',
  },
];

const sampleVersions = [
  {
    id: 'ver-oop-draft',
    courseId: 'course-oop',
    versionNumber: 2,
    title: 'Object Oriented Programming (AI Draft v2)',
    description: '9-chapter Java 21 OOP curriculum',
    creationSource: 'AI_GENERATED',
    reviewStatus: 'PENDING_REVIEW',
    status: 'DRAFT',
    createdByUserId: 'admin-1',
    publishedByAdminUserId: null,
    publishedAt: null,
    archivedByAdminUserId: null,
    archivedAt: null,
    createdAt: yesterday,
    updatedAt: now,
  },
  {
    id: 'ver-oop-pub',
    courseId: 'course-oop',
    versionNumber: 1,
    title: 'Object Oriented Programming v1',
    description: 'Published OOP curriculum',
    creationSource: 'AI_GENERATED',
    reviewStatus: 'APPROVED',
    status: 'PUBLISHED',
    createdByUserId: 'admin-1',
    publishedByAdminUserId: 'admin-1',
    publishedAt: yesterday,
    archivedByAdminUserId: null,
    archivedAt: null,
    createdAt: yesterday,
    updatedAt: yesterday,
  },
];

const sampleOfferings = [
  {
    id: 'off-oop-1',
    courseId: 'course-oop',
    courseCode: 'CSC2104',
    courseTitle: 'Object Oriented Programming',
    currentOfferingVersionId: 'ov-1',
    currentCourseVersionId: 'ver-oop-pub',
    currentVersionNumber: 1,
    title: 'Section A (Fall 2026)',
    academicTerm: 'Fall 2026',
    createdByUserId: 'admin-1',
    createdByRole: 'ADMIN',
    status: 'ACTIVE',
    createdAt: yesterday,
    updatedAt: now,
  },
  {
    id: 'off-dsa-1',
    courseId: 'course-dsa',
    courseCode: 'CSC2201',
    courseTitle: 'Data Structures & Algorithms',
    currentOfferingVersionId: 'ov-2',
    currentCourseVersionId: 'ver-oop-pub',
    currentVersionNumber: 1,
    title: 'Section B (Fall 2026)',
    academicTerm: 'Fall 2026',
    createdByUserId: 'fac-1',
    createdByRole: 'FACULTY',
    status: 'ACTIVE',
    createdAt: yesterday,
    updatedAt: now,
  },
];

const sampleReviewChapters = Array.from({ length: 9 }, (_, i) => {
  const n = i + 1;
  const chId = `ch-oop-${n}`;
  const lId = `les-oop-${n}`;
  const qId = `quiz-oop-${n}`;
  const cId = `cod-oop-${n}`;
  const probId = `prob-oop-${n}`;
  return {
    id: chId,
    courseVersionId: 'ver-oop-draft',
    lineageId: chId,
    chapterOrder: n,
    title: `Chapter ${n}: ${['OOP Foundations', 'Classes & Objects', 'Encapsulation', 'Inheritance', 'Polymorphism', 'Interfaces & Abstraction', 'Exception Handling', 'Generics & Collections', 'Streams & Lambdas'][i]}`,
    summary: `Core concepts and Java 21 examples for chapter ${n}.`,
    learningObjectives: [`Understand chapter ${n} principles`, `Apply Java 21 patterns`],
    topicsCovered: [`Topic ${n}.1`, `Topic ${n}.2`],
    estimatedLearningMinutes: 90,
    reviewStatus: n <= 3 ? 'APPROVED' : 'PENDING_REVIEW',
    reviewNotes: null,
    reviewedAt: n <= 3 ? yesterday : null,
    lessons: [
      {
        id: lId,
        chapterId: chId,
        lessonOrder: 1,
        title: `Lesson ${n}.1: Core Theory`,
        contentMarkdown: `### Chapter ${n} Overview\n\nExplore key Java 21 object-oriented concepts with concise examples.`,
        learningObjectives: [`Master core concepts of chapter ${n}`],
        reviewStatus: n <= 3 ? 'APPROVED' : 'PENDING_REVIEW',
        reviewNotes: null,
        reviewedAt: null,
        materials: [
          {
            id: `mat-${n}`,
            lessonId: lId,
            materialOrder: 1,
            materialType: 'SLIDES',
            title: `Lecture ${n} Slides`,
            contentUrl: null,
            contentText: 'Extracted lecture slide summary.',
            sourceFilename: `CSC2104_Ch${n}.pptx`,
            sourceReference: 'Slides 1-18',
            verificationStatus: 'VERIFIED',
            createdAt: yesterday,
            updatedAt: now,
          },
        ],
        createdAt: yesterday,
        updatedAt: now,
      },
    ],
    assessments: [
      {
        id: qId,
        courseVersionId: 'ver-oop-draft',
        chapterId: chId,
        assessmentType: 'QUIZ',
        title: `Quiz ${n}: Concept Check`,
        instructionsMarkdown: 'Select the best answer for each question.',
        passingScorePercent: 70,
        isRequired: true,
        isActive: true,
        reviewStatus: n <= 3 ? 'APPROVED' : 'PENDING_REVIEW',
        reviewNotes: null,
        reviewedAt: null,
        codingProblemId: null,
        codingProblem: null,
        questions: [
          {
            id: `q-${n}-1`,
            assessmentId: qId,
            questionOrder: 1,
            questionType: 'SINGLE_CHOICE',
            promptMarkdown: `Which Java 21 feature best demonstrates chapter ${n} design?`,
            points: 10,
            explanationMarkdown: 'Encapsulation and clear contracts improve maintainability.',
            isActive: true,
            createdAt: yesterday,
            updatedAt: now,
            options: [
              { id: `o-${n}-1`, questionId: `q-${n}-1`, optionOrder: 1, optionText: 'Well-typed interfaces', isCorrect: true, isActive: true, createdAt: yesterday },
              { id: `o-${n}-2`, questionId: `q-${n}-1`, optionOrder: 2, optionText: 'Global mutable state', isCorrect: false, isActive: true, createdAt: yesterday },
              { id: `o-${n}-3`, questionId: `q-${n}-1`, optionOrder: 3, optionText: 'Unchecked raw types', isCorrect: false, isActive: true, createdAt: yesterday },
              { id: `o-${n}-4`, questionId: `q-${n}-1`, optionOrder: 4, optionText: 'Duplicated static helpers', isCorrect: false, isActive: true, createdAt: yesterday },
            ],
          },
        ],
        createdAt: yesterday,
        updatedAt: now,
      },
      {
        id: cId,
        courseVersionId: 'ver-oop-draft',
        chapterId: chId,
        assessmentType: 'CODING',
        title: `Lab ${n}: Java 21 Implementation`,
        instructionsMarkdown: 'Implement Main.java passing all public and hidden test cases.',
        passingScorePercent: 70,
        isRequired: true,
        isActive: true,
        reviewStatus: n <= 3 ? 'APPROVED' : 'PENDING_REVIEW',
        reviewNotes: null,
        reviewedAt: null,
        codingProblemId: probId,
        codingProblem: {
          id: probId,
          chapterId: chId,
          title: `Java 21 Lab ${n}`,
          promptMarkdown: `Write a Java 21 program that reads N and outputs the computed result for Chapter ${n}.`,
          inputFormat: 'Single integer N on stdin.',
          outputFormat: 'Single line output.',
          constraintsText: '1 <= N <= 1000',
          difficulty: 'MEDIUM',
          starterCode: 'import java.util.*;\npublic class Main {\n  public static void main(String[] args) {\n    // TODO\n  }\n}',
          referenceSolutionCode: 'import java.util.*;\npublic class Main {\n  public static void main(String[] args) {\n    System.out.println("OK");\n  }\n}',
          passingScorePercent: 70,
          timeLimitMs: 2000,
          memoryLimitMb: 256,
          validationStatus: 'VALID',
          validationStage: 'REFERENCE_SOLUTION',
          lastValidationSummary: 'Starter compiled cleanly and reference solution passed 2/2 test cases.',
          lastValidatedAt: now,
          publicTestCases: [{ id: `ptc-${n}`, problemId: probId, caseOrder: 1, isPublic: true, inputData: '5', expectedOutput: 'OK', weight: 50, createdAt: yesterday }],
          hiddenTestCases: [{ id: `htc-${n}`, problemId: probId, caseOrder: 2, isPublic: false, inputData: '10', expectedOutput: 'OK', weight: 50, createdAt: yesterday }],
          latestValidationResults: [
            { caseOrder: 1, isPublic: true, outcome: 'PASSED', actualOutputExcerpt: 'OK', errorExcerpt: null, durationMs: 14 },
            { caseOrder: 2, isPublic: false, outcome: 'PASSED', actualOutputExcerpt: 'OK', errorExcerpt: null, durationMs: 16 },
          ],
          createdAt: yesterday,
          updatedAt: now,
          latestSubmissionStatus: 'PASSED',
          executionJobStatus: 'COMPLETED',
          workerUnavailable: false,
        },
        questions: [],
        createdAt: yesterday,
        updatedAt: now,
      },
    ],
    warnings: n <= 3 ? [] : ['Chapter review pending sign-off.'],
    createdAt: yesterday,
    updatedAt: now,
  };
});

function handleMockRequest(urlStr: string, init?: RequestInit): Response | null {
  const url = new URL(urlStr, window.location.origin);
  const path = url.pathname;
  const method = (init?.method ?? 'GET').toUpperCase();

  if (!path.startsWith('/api/')) {
    return null;
  }

  // Auth
  if (path === '/api/v1/auth/csrf') {
    return jsonResponse({ token: 'local-audit-csrf-token', headerName: 'X-XSRF-TOKEN', parameterName: '_csrf' });
  }
  if (path === '/api/v1/auth/me') {
    const role = getAuditRole();
    return role ? jsonResponse(USERS_BY_ROLE[role]) : jsonResponse({ status: 401, errorCode: 'UNAUTHORIZED', message: 'Not signed in' }, 401);
  }
  if (path === '/api/v1/auth/login' && method === 'POST') {
    let role: UserRole = 'ADMIN';
    try {
      const body = JSON.parse(String(init?.body ?? '{}')) as { email?: string };
      const em = (body.email ?? '').toLowerCase();
      if (em.includes('faculty') || em.includes('mehta')) role = 'FACULTY';
      else if (em.includes('student') || em.includes('alex')) role = 'STUDENT';
    } catch {
      // keep default
    }
    window.localStorage.setItem(AUDIT_ROLE_STORAGE_KEY, role);
    return jsonResponse(USERS_BY_ROLE[role]);
  }
  if (path === '/api/v1/auth/logout' && method === 'POST') {
    return new Response(null, { status: 204 });
  }
  if (path === '/api/v1/health') {
    return jsonResponse({ status: 'UP' });
  }

  // Admin
  if (path === '/api/v1/admin/dashboard') {
    return jsonResponse({
      totalUsers: 2840,
      activeUsers: 2712,
      invitedUsers: 86,
      inactiveUsers: 30,
      lockedUsers: 12,
      totalAdmins: 4,
      totalFaculty: 124,
      totalStudents: 2712,
      activeLockCount: 5,
      recentAuditLogs: [
        { id: 'aud-1', actorUserId: 'admin-1', action: 'COURSE_PUBLISHED', entityType: 'COURSE_VERSION', entityId: 'ver-oop-pub', detailsJson: '{}', ipAddress: '127.0.0.1', createdAt: now },
        { id: 'aud-2', actorUserId: 'fac-1', action: 'DEADLINE_UPDATED', entityType: 'OFFERING', entityId: 'off-oop-1', detailsJson: '{}', ipAddress: '127.0.0.1', createdAt: yesterday },
        { id: 'aud-3', actorUserId: 'admin-1', action: 'BULK_IMPORT_COMPLETED', entityType: 'BULK_IMPORT', entityId: 'imp-1', detailsJson: '{}', ipAddress: '127.0.0.1', createdAt: yesterday },
      ],
    });
  }
  if (path === '/api/v1/admin/users') {
    return jsonResponse({
      items: [
        USERS_BY_ROLE.STUDENT,
        USERS_BY_ROLE.FACULTY,
        USERS_BY_ROLE.ADMIN,
        { id: 'stu-2', name: 'Priya Sharma', email: 'priya.sharma@learnforge.edu', role: 'STUDENT', status: 'INVITED', mustChangePassword: true, lastLoginAt: null, createdAt: yesterday, updatedAt: yesterday },
      ],
      page: 0,
      size: 20,
      totalElements: 4,
      totalPages: 1,
    });
  }
  if (path.startsWith('/api/v1/admin/users/')) {
    return jsonResponse(USERS_BY_ROLE.STUDENT);
  }
  if (path === '/api/v1/admin/bulk-imports') {
    return jsonResponse([
      { id: 'imp-1', uploadedByAdminId: 'admin-1', filename: 'students_fall_2026.csv', totalRows: 240, createdCount: 238, skippedCount: 2, failedCount: 0, status: 'COMPLETED', createdAt: yesterday },
    ]);
  }
  if (path === '/api/v1/admin/emails/outbox') {
    return jsonResponse([
      { id: 'mail-1', recipientEmail: 'alex.morgan@learnforge.edu', emailType: 'ACCOUNT_ACTIVATION', status: 'SENT', provider: 'brevo', attemptCount: 1, maxAttempts: 3, lastError: null, createdAt: now, sentAt: now },
      { id: 'mail-2', recipientEmail: 'priya.sharma@learnforge.edu', emailType: 'PASSWORD_RESET', status: 'QUEUED', provider: 'brevo', attemptCount: 0, maxAttempts: 3, lastError: null, createdAt: now, sentAt: null },
    ]);
  }
  if (path === '/api/v1/admin/emails/pending-activations') {
    return jsonResponse({
      items: [
        { id: 'stu-2', name: 'Priya Sharma', email: 'priya.sharma@learnforge.edu', role: 'STUDENT', status: 'INVITED', mustChangePassword: true, lastLoginAt: null, createdAt: yesterday, updatedAt: yesterday },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
  }
  if (path === '/api/v1/admin/locks') {
    return jsonResponse({
      items: [
        { id: 'lock-1', userId: 'stu-9', userEmail: 'locked.student@learnforge.edu', userName: 'Riya Wilson', lockReason: 'Repeated failed sign-ins', failedAttempts: 8, lockedAt: yesterday, unlockedAt: null, status: 'LOCKED' },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
  }
  if (path === '/api/v1/admin/audit-logs') {
    return jsonResponse({
      items: [
        { id: 'aud-1', actorUserId: 'admin-1', action: 'COURSE_PUBLISHED', entityType: 'COURSE_VERSION', entityId: 'ver-oop-pub', details: '{"version":1}', ipAddress: '127.0.0.1', createdAt: now },
        { id: 'aud-2', actorUserId: 'fac-1', action: 'CODING_VALIDATION_PASSED', entityType: 'CODING_PROBLEM', entityId: 'prob-oop-1', details: '{}', ipAddress: '127.0.0.1', createdAt: yesterday },
      ],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
    });
  }
  if (path.endsWith('/repair-proposals/pending')) {
    return new Response(null, { status: 204 });
  }
  if (path === '/api/v1/admin/courses') {
    return jsonResponse(sampleCourses);
  }
  if (path.match(/^\/api\/v1\/admin\/courses\/[^/]+$/)) {
    return jsonResponse(sampleCourses[0]);
  }
  if (path.match(/^\/api\/v1\/admin\/courses\/[^/]+\/versions$/)) {
    return jsonResponse(sampleVersions);
  }
  if (path.match(/^\/api\/v1\/admin\/courses\/[^/]+\/edit-permissions$/)) {
    return jsonResponse([]);
  }
  if (path.match(/^\/api\/v1\/admin\/versions\/[^/]+\/review-studio$/)) {
    return jsonResponse({
      course: sampleCourses[0],
      version: sampleVersions[0],
      latestGenerationJob: {
        jobId: 'job-1',
        courseId: 'course-oop',
        courseVersionId: 'ver-oop-draft',
        jobScope: 'FULL_COURSE_DRAFT',
        targetChapterId: null,
        status: 'COMPLETED',
        currentStage: 'PREPARING_REVIEW_STUDIO',
        stageMessage: 'All 9 chapters generated and ready for review.',
        chaptersPlanned: 9,
        chaptersCompleted: 9,
        courseLanguage: 'English',
        difficultyLevel: 'University undergraduate',
        programmingLanguage: 'Java 21',
        useUploadedDocuments: true,
        useOnlineMaterials: false,
        providerName: 'GEMINI',
        errorCategory: null,
        errorMessage: null,
        onlineRetrievalLimitationNotice: null,
        sources: [{ id: 'src-1', sourceOrder: 1, sourceRole: 'SYLLABUS', sourceType: 'DOCX', sanitizedFilename: 'CSC2104_Syllabus.docx', sourceTitle: 'CSC2104 Syllabus', fileSha256: 'abc', unitCount: 12, extractedCharCount: 14500, unitBoundaries: [], warnings: [], createdAt: yesterday }],
        createdAt: yesterday,
        updatedAt: now,
        completedAt: now,
      },
      summary: {
        chaptersTotal: 9, chaptersReviewed: 3, chaptersApproved: 3, chaptersChangesRequired: 0,
        lessonsTotal: 9, lessonsApproved: 3, materialsTotal: 9,
        quizzesTotal: 9, quizzesApproved: 3, mcqQuestionsTotal: 9,
        codingTotal: 9, codingApproved: 3, codingValidated: 9,
      },
      checklist: {
        canPublish: false,
        blockingReasons: ['Approve remaining 6 chapters before publishing.'],
        warnings: [],
        checks: [
          { key: 'chapters_approved', label: 'All Chapters Reviewed & Approved', satisfied: false, detail: '3/9 chapters approved' },
          { key: 'coding_worker_validated', label: 'All Java 21 Coding Labs Validated by Worker & Approved', satisfied: true, detail: '9/9 labs validated' },
        ],
      },
      chapters: sampleReviewChapters,
    });
  }
  if (path === '/api/v1/admin/offerings') {
    return jsonResponse(sampleOfferings);
  }
  if (path === '/api/v1/admin/groups') {
    return jsonResponse([
      { id: 'grp-1', name: 'CS-2026-A', academicTerm: 'Fall 2026', description: 'Section A Computer Science', status: 'ACTIVE', memberCount: 42, createdAt: yesterday, updatedAt: now },
    ]);
  }
  if (path.includes('/enrollments') || path.includes('/groups') || path.includes('/deadlines') || path.includes('/faculty')) {
    if (path.startsWith('/api/v1/admin/')) return jsonResponse([]);
  }

  // Faculty
  if (path === '/api/v1/faculty/overview') {
    return jsonResponse({
      facultyName: 'Dr. Ananya Mehta',
      assignedOfferingsCount: 2,
      activeCoursesCount: 2,
      pendingAiProposalsCount: 1,
      upcomingDeadlinesCount: 3,
      totalEnrolledStudents: 70,
    });
  }
  if (path === '/api/v1/faculty/courses') {
    return jsonResponse(sampleCourses);
  }
  if (path === '/api/v1/faculty/offerings') {
    return jsonResponse(sampleOfferings);
  }
  if (path === '/api/v1/faculty/edit-permissions') {
    return jsonResponse([
      { id: 'perm-1', courseId: 'course-oop', courseCode: 'CSC2104', courseTitle: 'Object Oriented Programming', courseVersionId: 'ver-oop-draft', versionNumber: 2, facultyUserId: 'fac-1', facultyName: 'Dr. Ananya Mehta', facultyEmail: 'mehta@learnforge.edu', permissionScope: 'EDIT_DRAFT', status: 'ACTIVE', grantedByAdminUserId: 'admin-1', grantedAt: yesterday, revokedAt: null, notes: null },
    ]);
  }
  if (path === '/api/v1/faculty/groups') {
    return jsonResponse([
      { id: 'grp-1', name: 'CS-2026-A', academicTerm: 'Fall 2026', description: 'Section A', status: 'ACTIVE', memberCount: 42, createdAt: yesterday, updatedAt: now },
    ]);
  }
  if (path.match(/^\/api\/v1\/faculty\/courses\/[^/]+\/versions$/)) {
    return jsonResponse(sampleVersions);
  }
  if (path.match(/^\/api\/v1\/faculty\/versions\/[^/]+\/preview$/)) {
    return jsonResponse({ course: sampleCourses[0], version: sampleVersions[1], chapters: [] });
  }
  if (path.match(/^\/api\/v1\/faculty\/offerings\/[^/]+\/progress$/)) {
    return jsonResponse({
      offering: sampleOfferings[0],
      enrollments: [
        { id: 'enr-1', offeringId: 'off-oop-1', studentUserId: 'stu-1', studentLabel: 'Student #1', status: 'ACTIVE', enrolledAt: yesterday, droppedAt: null },
      ],
      unlocks: [],
      quizAttempts: [
        { id: 'qa-1', assessmentId: 'quiz-oop-1', assessmentTitle: 'Quiz 1: Concept Check', studentUserId: 'stu-1', scorePercent: 90, effectiveScorePercent: 90, passed: true, submittedAt: now },
      ],
      codingSubmissions: [
        { id: 'cs-1', assessmentId: 'cod-oop-1', assessmentTitle: 'Lab 1: Java 21 Implementation', studentUserId: 'stu-1', fileName: 'Main.java', status: 'PASSED', passedCount: 2, totalCount: 2, scorePercent: 100, passed: true, submittedAt: now },
      ],
    });
  }
  if (path.match(/^\/api\/v1\/faculty\/offerings\/[^/]+\/deadlines$/)) {
    return jsonResponse([
      { id: 'dl-1', offeringId: 'off-oop-1', chapterId: 'ch-oop-4', chapterOrder: 4, chapterTitle: 'Inheritance', dueAt: '2026-12-31T23:59:00Z', hardLockAfterDue: false, reason: 'Term schedule', updatedAt: now },
    ]);
  }
  if (path.startsWith('/api/v1/faculty/')) {
    return jsonResponse([]);
  }

  // Student
  if (path === '/api/v1/student/overview') {
    return jsonResponse({
      studentName: 'Alex Morgan',
      enrolledOfferingsCount: 2,
      unlockedChaptersCount: 4,
      pendingAssessmentsCount: 2,
      averageScorePercent: 88,
    });
  }
  if (path === '/api/v1/student/offerings') {
    return jsonResponse([
      {
        offeringId: 'off-oop-1',
        courseId: 'course-oop',
        courseCode: 'CSC2104',
        courseTitle: 'Object Oriented Programming',
        offeringTitle: 'Object Oriented Programming',
        academicTerm: 'Fall 2026',
        offeringStatus: 'ACTIVE',
        offeringVersionId: 'ov-1',
        courseVersionId: 'ver-oop-pub',
        versionNumber: 1,
        courseVersionStatus: 'PUBLISHED',
        enrollmentId: 'enr-1',
        enrollmentStatus: 'ACTIVE',
        enrolledAt: yesterday,
        endedAt: null,
        endedReason: null,
        totalChapters: 9,
        unlockedChapters: 4,
        nextDeadlineAt: '2026-12-31T23:59:00Z',
        accessibleForLearning: true,
      },
    ]);
  }
  if (path.match(/^\/api\/v1\/student\/offerings\/[^/]+\/workspace$/)) {
    return jsonResponse({
      offering: {
        offeringId: 'off-oop-1',
        courseId: 'course-oop',
        courseCode: 'CSC2104',
        courseTitle: 'Object Oriented Programming',
        offeringTitle: 'Object Oriented Programming',
        academicTerm: 'Fall 2026',
        offeringStatus: 'ACTIVE',
        offeringVersionId: 'ov-1',
        courseVersionId: 'ver-oop-pub',
        versionNumber: 1,
        courseVersionStatus: 'PUBLISHED',
        enrollmentId: 'enr-1',
        enrollmentStatus: 'ACTIVE',
        enrolledAt: yesterday,
        endedAt: null,
        endedReason: null,
        totalChapters: 9,
        unlockedChapters: 4,
        nextDeadlineAt: '2026-12-31T23:59:00Z',
        accessibleForLearning: true,
      },
      chapters: [
        {
          chapterId: 'ch-oop-1',
          courseVersionId: 'ver-oop-pub',
          lineageId: 'ch-oop-1',
          chapterOrder: 1,
          title: 'OOP Foundations',
          summary: 'Classes, objects, and Java 21 runtime fundamentals.',
          unlocked: true,
          unlockedAt: yesterday,
          unlockReason: 'INITIAL_UNLOCK',
          deadline: { dueAt: '2026-12-31T23:59:00Z', hardLockAfterDue: false, expired: false },
          assessments: [
            { assessmentId: 'quiz-oop-1', chapterId: 'ch-oop-1', courseVersionId: 'ver-oop-pub', assessmentType: 'QUIZ', title: 'Quiz 1: OOP Basics', instructionsMarkdown: null, passingScorePercent: 70, required: true, active: true, codingProblemId: null, attemptCount: 1, bestEffectiveScorePercent: 90, passedEffectively: true, latestCodingStatus: null },
            { assessmentId: 'cod-oop-1', chapterId: 'ch-oop-1', courseVersionId: 'ver-oop-pub', assessmentType: 'CODING', title: 'Lab 1: Hello OOP', instructionsMarkdown: null, passingScorePercent: 70, required: true, active: true, codingProblemId: 'prob-oop-1', attemptCount: 1, bestEffectiveScorePercent: 100, passedEffectively: true, latestCodingStatus: 'PASSED' },
          ],
        },
        {
          chapterId: 'ch-oop-2',
          courseVersionId: 'ver-oop-pub',
          lineageId: 'ch-oop-2',
          chapterOrder: 2,
          title: 'Inheritance & Polymorphism',
          summary: 'Method overriding, interfaces, and runtime dispatch.',
          unlocked: true,
          unlockedAt: now,
          unlockReason: 'CHAPTER_COMPLETED',
          deadline: { dueAt: '2027-01-05T23:59:00Z', hardLockAfterDue: false, expired: false },
          assessments: [
            { assessmentId: 'cod-oop-2', chapterId: 'ch-oop-2', courseVersionId: 'ver-oop-pub', assessmentType: 'CODING', title: 'Lab 2: Shape Hierarchy', instructionsMarkdown: null, passingScorePercent: 70, required: true, active: true, codingProblemId: 'prob-oop-2', attemptCount: 0, bestEffectiveScorePercent: null, passedEffectively: null, latestCodingStatus: null },
          ],
        },
      ],
    });
  }
  if (path.match(/^\/api\/v1\/student\/offerings\/[^/]+\/chapters\/[^/]+$/)) {
    return jsonResponse({
      offeringId: 'off-oop-1',
      offeringVersionId: 'ov-1',
      courseVersionId: 'ver-oop-pub',
      chapterId: 'ch-oop-1',
      lineageId: 'ch-oop-1',
      chapterOrder: 1,
      title: 'OOP Foundations',
      summary: 'Classes, objects, and Java 21 runtime fundamentals.',
      unlocked: true,
      unlockedAt: yesterday,
      unlockReason: 'INITIAL_UNLOCK',
      deadline: { dueAt: '2026-12-31T23:59:00Z', hardLockAfterDue: false, expired: false },
      lessons: [
        { id: 'les-1', lessonOrder: 1, title: 'Lesson 1.1: Classes & Objects', contentMarkdown: '## Classes and Objects\n\nIn Java 21, classes encapsulate state and behavior.', materials: [] },
      ],
      quizzes: [
        { assessmentId: 'quiz-oop-1', chapterId: 'ch-oop-1', courseVersionId: 'ver-oop-pub', assessmentType: 'QUIZ', title: 'Quiz 1: OOP Basics', instructionsMarkdown: null, passingScorePercent: 70, required: true, active: true, codingProblemId: null, attemptCount: 1, bestEffectiveScorePercent: 90, passedEffectively: true, latestCodingStatus: null },
      ],
      codingAssessments: [
        { assessmentId: 'cod-oop-1', chapterId: 'ch-oop-1', courseVersionId: 'ver-oop-pub', assessmentType: 'CODING', title: 'Lab 1: Hello OOP', instructionsMarkdown: null, passingScorePercent: 70, required: true, active: true, codingProblemId: 'prob-oop-1', attemptCount: 1, bestEffectiveScorePercent: 100, passedEffectively: true, latestCodingStatus: 'PASSED', problem: { id: 'prob-oop-1', title: 'Hello OOP', promptMarkdown: 'Print Hello OOP', inputFormat: 'None', outputFormat: 'Hello OOP', constraintsText: 'None', difficulty: 'EASY', starterCode: 'public class Main { public static void main(String[] args) {} }', passingScorePercent: 70, timeLimitMs: 2000, memoryLimitMb: 256, publicTestCases: [] } },
      ],
    });
  }
  if (path.match(/^\/api\/v1\/student\/offerings\/[^/]+\/quizzes\/[^/]+$/)) {
    return jsonResponse({
      offeringId: 'off-oop-1',
      offeringVersionId: 'ov-1',
      assessmentId: 'quiz-oop-1',
      chapterId: 'ch-oop-1',
      title: 'Quiz 1: OOP Basics',
      instructionsMarkdown: 'Select the best answer for each question.',
      passingScorePercent: 70,
      required: true,
      active: true,
      canAttempt: true,
      deadline: { dueAt: '2026-12-31T23:59:00Z', hardLockAfterDue: false, expired: false },
      questions: [
        {
          id: 'q-stu-1',
          questionOrder: 1,
          questionType: 'SINGLE_CHOICE',
          promptMarkdown: 'Which keyword creates a new object instance in Java?',
          points: 10,
          options: [
            { id: 'opt-1', optionOrder: 1, optionText: 'new' },
            { id: 'opt-2', optionOrder: 2, optionText: 'class' },
            { id: 'opt-3', optionOrder: 3, optionText: 'static' },
            { id: 'opt-4', optionOrder: 4, optionText: 'void' },
          ],
        },
      ],
      attemptHistory: [
        {
          id: 'att-1',
          assessmentId: 'quiz-oop-1',
          offeringId: 'off-oop-1',
          offeringVersionId: 'ov-1',
          enrollmentId: 'enr-1',
          attemptNumber: 1,
          status: 'GRADED',
          rawScorePercent: 90,
          effectiveScorePercent: 90,
          passed: true,
          passedEffective: true,
          submittedAt: yesterday,
          adjustment: null,
          answers: [
            {
              id: 'ans-1',
              questionId: 'q-stu-1',
              selectedOptionIds: ['opt-1'],
              earnedPoints: 10,
              maxPoints: 10,
              fullyCorrect: true,
            },
          ],
        },
      ],
      nextChapterUnlock: null,
    });
  }
  if (path.match(/^\/api\/v1\/student\/offerings\/[^/]+\/coding\/[^/]+\/submissions$/)) {
    return jsonResponse({
      offeringId: 'off-oop-1',
      offeringVersionId: 'ov-1',
      assessmentId: 'cod-oop-1',
      chapterId: 'ch-oop-1',
      title: 'Lab 1: Hello OOP',
      instructionsMarkdown: 'Implement Main.java in Java 21.',
      passingScorePercent: 70,
      required: true,
      active: true,
      canSubmit: true,
      deadline: { dueAt: '2026-12-31T23:59:00Z', hardLockAfterDue: false, expired: false },
      problem: {
        id: 'prob-oop-1',
        title: 'Hello OOP',
        promptMarkdown: 'Print `Hello OOP` to standard output.',
        inputFormat: 'None',
        outputFormat: 'Hello OOP',
        constraintsText: 'Java 21 single-file Main.java',
        difficulty: 'EASY',
        starterCode: 'public class Main {\n  public static void main(String[] args) {\n    System.out.println("Hello OOP");\n  }\n}',
        passingScorePercent: 70,
        timeLimitMs: 2000,
        memoryLimitMb: 256,
        publicTestCases: [
          { id: 'ptc-1', caseOrder: 1, inputData: '', expectedOutput: 'Hello OOP', weight: 100 },
        ],
      },
      submissions: [
        {
          id: 'sub-1',
          assessmentId: 'cod-oop-1',
          problemId: 'prob-oop-1',
          offeringId: 'off-oop-1',
          offeringVersionId: 'ov-1',
          enrollmentId: 'enr-1',
          fileName: 'Main.java',
          status: 'PASSED',
          scorePercent: 100,
          passed: true,
          compilerOutput: null,
          submittedAt: yesterday,
          startedAt: yesterday,
          completedAt: yesterday,
          sourceCode: 'public class Main {\n  public static void main(String[] args) {\n    System.out.println("Hello OOP");\n  }\n}',
          publicTestCaseResults: [
            { caseOrder: 1, outcome: 'PASSED', actualOutputExcerpt: 'Hello OOP', errorExcerpt: null, durationMs: 12 },
          ],
          nextChapterUnlock: null,
        },
      ],
      nextChapterUnlock: null,
    });
  }

  return jsonResponse([]);
}

export function installLocalVisualAuditMock(): void {
  const originalFetch = window.fetch.bind(window);
  window.fetch = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const urlStr = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    const mocked = handleMockRequest(urlStr, init);
    if (mocked) {
      return mocked;
    }
    return originalFetch(input, init);
  };
}
