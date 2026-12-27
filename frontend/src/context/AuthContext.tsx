import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { QueryClientContext } from '@tanstack/react-query';
import { ApiClientError } from '../api/client';
import { authService, type LoginPayload } from '../services/authService';
import type { UserResponse } from '../types/api';

interface AuthContextValue {
  user: UserResponse | null;
  isLoading: boolean;
  isBackendUnavailable: boolean;
  authError: string | null;
  login: (payload: LoginPayload) => Promise<UserResponse>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<UserResponse | null>;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

function isTransientUnavailableError(err: unknown): err is ApiClientError {
  return err instanceof ApiClientError && (err.status === 0 || err.status >= 502);
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  // Optional lookup preserves standalone <AuthProvider> rendering (e.g. LoginPage unit tests)
  // while clearing the shared QueryClient cache whenever App/QueryClientProvider is present.
  const queryClient = useContext(QueryClientContext);
  const [user, setUser] = useState<UserResponse | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [isBackendUnavailable, setIsBackendUnavailable] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);
  const activeUserIdRef = useRef<string | null>(null);

  const resetQueryCache = useCallback(async () => {
    if (!queryClient) {
      return;
    }
    await queryClient.cancelQueries();
    queryClient.clear();
  }, [queryClient]);

  const refreshUser = useCallback(async (): Promise<UserResponse | null> => {
    setIsLoading(true);
    try {
      const current = await authService.getCurrentUser();
      const prevId = activeUserIdRef.current;
      if (prevId !== null && prevId !== current.id) {
        await resetQueryCache();
      }
      activeUserIdRef.current = current.id;
      setUser(current);
      setIsBackendUnavailable(false);
      setAuthError(null);
      return current;
    } catch (err) {
      if (isTransientUnavailableError(err)) {
        setIsBackendUnavailable(true);
        setAuthError(err.message);
        return null;
      }
      const prevId = activeUserIdRef.current;
      activeUserIdRef.current = null;
      setUser(null);
      setIsBackendUnavailable(false);
      setAuthError(null);
      if (prevId !== null) {
        await resetQueryCache();
      }
      return null;
    } finally {
      setIsLoading(false);
    }
  }, [resetQueryCache]);

  useEffect(() => {
    void refreshUser();
  }, [refreshUser]);

  const login = useCallback(
    async (payload: LoginPayload): Promise<UserResponse> => {
      const authenticated = await authService.login(payload);
      await resetQueryCache();
      activeUserIdRef.current = authenticated.id;
      setUser(authenticated);
      setIsBackendUnavailable(false);
      setAuthError(null);
      return authenticated;
    },
    [resetQueryCache],
  );

  const logout = useCallback(async (): Promise<void> => {
    try {
      await authService.logout();
    } finally {
      // Clear user first so protected-route query observers unmount before the cache wipe.
      activeUserIdRef.current = null;
      setUser(null);
      setIsBackendUnavailable(false);
      setAuthError(null);
      await resetQueryCache();
    }
  }, [resetQueryCache]);

  return (
    <AuthContext.Provider value={{ user, isLoading, isBackendUnavailable, authError, login, logout, refreshUser }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider.');
  }
  return context;
}
