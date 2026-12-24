import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ProtectedRoute, getHomePathForRole } from './components/ProtectedRoute';
import { AppLayout } from './layouts/AppLayout';
import { AuthLayout } from './layouts/AuthLayout';
import { LoginPage } from './pages/LoginPage';
import { ForgotPasswordPage } from './pages/ForgotPasswordPage';
import { ActivateAccountPage } from './pages/ActivateAccountPage';
import { ChangePasswordPage } from './pages/ChangePasswordPage';
import { AdminDashboardPage } from './pages/AdminDashboardPage';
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
import { StudentLandingPage } from './pages/StudentLandingPage';
import { StudentCourseWorkspacePage } from './pages/StudentCourseWorkspacePage';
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
  const { user, isLoading } = useAuth();
  if (isLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-cream" role="status" aria-live="polite">
        <p className="text-sm font-medium text-charcoal-muted">Loading platform...</p>
      </div>
    );
  }
  if (!user) {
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
      </Route>

      <Route
        element={
          <ProtectedRoute allowedRoles={['FACULTY']}>
            <AppLayout />
          </ProtectedRoute>
        }
      >
        <Route path="/faculty" element={<FacultyLandingPage />} />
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
        <Route path="/student/offerings/:offeringId" element={<StudentCourseWorkspacePage />} />
      </Route>

      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <BrowserRouter>
          <AppRoutes />
        </BrowserRouter>
      </AuthProvider>
    </QueryClientProvider>
  );
}

export default App;
