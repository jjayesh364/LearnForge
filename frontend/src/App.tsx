import { useEffect, useState } from 'react';
import { BrowserRouter, Link, Navigate, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ThemeProvider } from './context/ThemeContext';
import { UpdaterProvider } from './context/UpdaterContext';
import { DesktopStatusBanner } from './components/DesktopStatusBanner';
import { ProtectedRoute, getHomePathForRole } from './components/ProtectedRoute';
import { AppLayout } from './layouts/AppLayout';
import { AuthLayout } from './layouts/AuthLayout';
import { LoginPage } from './pages/LoginPage';
import { ForgotPasswordPage } from './pages/ForgotPasswordPage';
import { ActivateAccountPage } from './pages/ActivateAccountPage';
import { ChangePasswordPage } from './pages/ChangePasswordPage';
import { AdminDashboardPage } from './pages/AdminDashboardPage';
import { AdminAssessmentsPage } from './pages/AdminAssessmentsPage';
import { AdminAnalyticsPage } from './pages/AdminAnalyticsPage';
import { AdminAiStudioOverviewPage } from './pages/AdminAiStudioOverviewPage';
import { AdminSettingsPage } from './pages/AdminSettingsPage';
import { AdminHelpCenterPage } from './pages/AdminHelpCenterPage';
import { UserManagementPage } from './pages/UserManagementPage';
import { AdminBulkImportPage } from './pages/AdminBulkImportPage';
import { AdminEmailDeliveryPage } from './pages/AdminEmailDeliveryPage';
import { CreateUserPage } from './pages/CreateUserPage';
import { UserDetailsPage } from './pages/UserDetailsPage';
import { AccountLockManagementPage } from './pages/AccountLockManagementPage';
import { AuditLogsPage } from './pages/AuditLogsPage';
import { AdminCourseGenerationWizardPage } from './pages/AdminCourseGenerationWizardPage';
import { AdminCourseReviewStudioPage } from './pages/AdminCourseReviewStudioPage';
import { AdminCourseStudioPage } from './pages/AdminCourseStudioPage';
import { AdminOfferingsPage } from './pages/AdminOfferingsPage';
import { FacultyLandingPage } from './pages/FacultyLandingPage';
import { FacultyControlPlanePage } from './pages/FacultyControlPlanePage';
import { FacultyCoursesPage } from './pages/faculty/FacultyCoursesPage';
import { FacultyAssessmentsPage } from './pages/faculty/FacultyAssessmentsPage';
import { FacultyStudentsPage } from './pages/faculty/FacultyStudentsPage';
import { FacultyDraftStudioPage } from './pages/faculty/FacultyDraftStudioPage';
import { FacultyAiReviewPage } from './pages/faculty/FacultyAiReviewPage';
import { FacultyAnalyticsPage } from './pages/faculty/FacultyAnalyticsPage';
import { FacultyCalendarPage } from './pages/faculty/FacultyCalendarPage';
import { FacultyMarkingPage } from './pages/faculty/FacultyMarkingPage';
import { FacultySettingsPage } from './pages/faculty/FacultySettingsPage';
import { StudentLandingPage } from './pages/StudentLandingPage';
import { StudentCourseWorkspacePage } from './pages/StudentCourseWorkspacePage';
import { StudentCoursesPage } from './pages/student/StudentCoursesPage';
import { StudentAssessmentsPage } from './pages/student/StudentAssessmentsPage';
import { StudentCalendarPage } from './pages/student/StudentCalendarPage';
import { StudentCodingLabsPage } from './pages/student/StudentCodingLabsPage';
import { StudentLearningRedirectPage } from './pages/student/StudentLearningRedirectPage';
import { StudentNotificationsPage } from './pages/student/StudentNotificationsPage';
import { StudentResultsPage } from './pages/student/StudentResultsPage';
import { StudentSettingsPage } from './pages/student/StudentSettingsPage';
import { UnauthorizedPage } from './pages/UnauthorizedPage';
import { NotFoundPage } from './pages/NotFoundPage';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: false,
      refetchOnWindowFocus: false,
    },
  },
});

function RoleHomeRedirect() {
  const { user, isLoading, isBackendUnavailable, authError, refreshUser } = useAuth();
  const [wakingUp, setWakingUp] = useState(false);

  useEffect(() => {
    if (!isLoading) {
      setWakingUp(false);
      return;
    }
    const timerId = setTimeout(() => setWakingUp(true), 4000);
    return () => clearTimeout(timerId);
  }, [isLoading]);

  if (isLoading) {
    return (
      <div className="flex min-h-screen flex-col items-center justify-center gap-2 bg-cream px-4 text-center" role="status" aria-live="polite">
        <p className="text-sm font-medium text-charcoal-muted">Loading platform...</p>
        {wakingUp && (
          <p className="text-xs text-charcoal-muted">Waking up LearnForge server...</p>
        )}
      </div>
    );
  }
  if (!user) {
    if (isBackendUnavailable) {
      return (
        <div className="flex min-h-screen flex-col items-center justify-center gap-4 bg-cream px-4 text-center" role="alert">
          <div className="max-w-md rounded-2xl border border-sand-strong bg-white p-6 shadow-sm">
            <h1 className="text-base font-semibold text-charcoal">Unable to reach LearnForge server</h1>
            <p className="mt-2 text-xs text-charcoal-muted">
              {authError || 'The LearnForge server is waking up or temporarily unreachable.'}
            </p>
            <div className="mt-4 flex flex-wrap items-center justify-center gap-3">
              <button
                type="button"
                onClick={() => void refreshUser()}
                className="rounded-lg bg-charcoal px-4 py-2 text-xs font-semibold text-cream hover:opacity-90"
              >
                Retry
              </button>
              <Link
                to="/login"
                className="rounded-lg border border-sand-strong bg-cream px-4 py-2 text-xs font-semibold text-charcoal hover:bg-sand-soft"
              >
                Continue to Sign In
              </Link>
            </div>
          </div>
        </div>
      );
    }
    return <Navigate to="/login" replace />;
  }
  if (user.mustChangePassword) {
    return <Navigate to="/change-password" replace />;
  }
  return <Navigate to={getHomePathForRole(user.role)} replace />;
}

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/" element={<RoleHomeRedirect />} />

      <Route element={<AuthLayout />}>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/forgot-password" element={<ForgotPasswordPage />} />
        <Route path="/activate" element={<ActivateAccountPage />} />
      </Route>

      <Route
        element={
          <ProtectedRoute allowPasswordChangePending>
            <AppLayout />
          </ProtectedRoute>
        }
      >
        <Route path="/change-password" element={<ChangePasswordPage />} />
        <Route path="/unauthorized" element={<UnauthorizedPage />} />
      </Route>

      <Route
        element={
          <ProtectedRoute allowedRoles={['ADMIN']}>
            <AppLayout />
          </ProtectedRoute>
        }
      >
        <Route path="/admin" element={<AdminDashboardPage />} />
        <Route path="/admin/users" element={<UserManagementPage />} />
        <Route path="/admin/users/bulk-import" element={<AdminBulkImportPage />} />
        <Route path="/admin/users/new" element={<CreateUserPage />} />
        <Route path="/admin/users/:id" element={<UserDetailsPage />} />
        <Route path="/admin/emails" element={<AdminEmailDeliveryPage />} />
        <Route path="/admin/locks" element={<AccountLockManagementPage />} />
        <Route path="/admin/audit-logs" element={<AuditLogsPage />} />
        <Route path="/admin/courses" element={<AdminCourseStudioPage />} />
        <Route path="/admin/courses/:courseId/generate" element={<AdminCourseGenerationWizardPage />} />
        <Route path="/admin/courses/:courseId/versions/:versionId/review" element={<AdminCourseReviewStudioPage />} />
        <Route path="/admin/offerings" element={<AdminOfferingsPage />} />
        <Route path="/admin/assessments" element={<AdminAssessmentsPage />} />
        <Route path="/admin/analytics" element={<AdminAnalyticsPage />} />
        <Route path="/admin/studio" element={<AdminAiStudioOverviewPage />} />
        <Route path="/admin/settings" element={<AdminSettingsPage />} />
        <Route path="/admin/help" element={<AdminHelpCenterPage />} />
      </Route>

      <Route
        element={
          <ProtectedRoute allowedRoles={['FACULTY']}>
            <AppLayout />
          </ProtectedRoute>
        }
      >
        <Route path="/faculty" element={<FacultyLandingPage />} />
        <Route path="/faculty/courses" element={<FacultyCoursesPage />} />
        <Route path="/faculty/assessments" element={<FacultyAssessmentsPage />} />
        <Route path="/faculty/students" element={<FacultyStudentsPage />} />
        <Route path="/faculty/marking" element={<FacultyMarkingPage />} />
        <Route path="/faculty/calendar" element={<FacultyCalendarPage />} />
        <Route path="/faculty/drafts" element={<FacultyDraftStudioPage />} />
        <Route path="/faculty/ai-review" element={<FacultyAiReviewPage />} />
        <Route path="/faculty/analytics" element={<FacultyAnalyticsPage />} />
        <Route path="/faculty/settings" element={<FacultySettingsPage />} />
        <Route path="/faculty/control-plane" element={<FacultyControlPlanePage />} />
      </Route>

      <Route
        element={
          <ProtectedRoute allowedRoles={['STUDENT']}>
            <AppLayout />
          </ProtectedRoute>
        }
      >
        <Route path="/student" element={<StudentLandingPage />} />
        <Route path="/student/courses" element={<StudentCoursesPage />} />
        <Route path="/student/learning" element={<StudentLearningRedirectPage />} />
        <Route path="/student/assessments" element={<StudentAssessmentsPage />} />
        <Route path="/student/coding" element={<StudentCodingLabsPage />} />
        <Route path="/student/results" element={<StudentResultsPage />} />
        <Route path="/student/calendar" element={<StudentCalendarPage />} />
        <Route path="/student/notifications" element={<StudentNotificationsPage />} />
        <Route path="/student/settings" element={<StudentSettingsPage />} />
        <Route path="/student/offerings/:offeringId" element={<StudentCourseWorkspacePage />} />
      </Route>

      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <UpdaterProvider>
          <AuthProvider>
            <BrowserRouter>
              <DesktopStatusBanner />
              <AppRoutes />
            </BrowserRouter>
          </AuthProvider>
        </UpdaterProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

export default App;
