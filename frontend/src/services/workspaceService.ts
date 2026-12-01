import { apiRequest } from '../api/client';
import type { HealthResponse, RoleOverviewResponse } from '../types/api';

export const workspaceService = {
  getHealth(): Promise<HealthResponse> {
    return apiRequest<HealthResponse>('/api/v1/health');
  },

  getFacultyOverview(): Promise<RoleOverviewResponse> {
    return apiRequest<RoleOverviewResponse>('/api/v1/faculty/overview');
  },

  getStudentOverview(): Promise<RoleOverviewResponse> {
    return apiRequest<RoleOverviewResponse>('/api/v1/student/overview');
  },
};
