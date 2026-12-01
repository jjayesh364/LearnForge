import type { ApiErrorPayload } from '../types/api';

export class ApiClientError extends Error {
  public readonly status: number;
  public readonly errorCode: string;
  public readonly fieldErrors: Record<string, string> | null;

  constructor(payload: ApiErrorPayload) {
    super(payload.message || 'Request failed.');
    this.name = 'ApiClientError';
    this.status = payload.status;
    this.errorCode = payload.errorCode || 'REQUEST_FAILED';
    this.fieldErrors = payload.fieldErrors ?? null;
  }
}

const MUTATING_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

function readCookie(name: string): string | null {
  if (typeof document === 'undefined') {
    return null;
  }
  const cookies = document.cookie ? document.cookie.split('; ') : [];
  for (const cookie of cookies) {
    const idx = cookie.indexOf('=');
    if (idx > 0 && cookie.slice(0, idx) === name) {
      return decodeURIComponent(cookie.slice(idx + 1));
    }
  }
  return null;
}

let cachedCsrfToken: string | null = null;

export function resetCsrfCache(): void {
  cachedCsrfToken = null;
}

async function ensureCsrfToken(forceRefresh = false): Promise<string | null> {
  const cookieToken = readCookie('XSRF-TOKEN');
  if (cookieToken && !forceRefresh) {
    cachedCsrfToken = cookieToken;
    return cookieToken;
  }
  if (cachedCsrfToken && !forceRefresh) {
    return cachedCsrfToken;
  }

  const resp = await fetch('/api/v1/auth/csrf', {
    method: 'GET',
    credentials: 'include',
    headers: { Accept: 'application/json' },
  });
  if (!resp.ok) {
    return null;
  }
  const data = (await resp.json()) as { token?: string };
  cachedCsrfToken = readCookie('XSRF-TOKEN') ?? data.token ?? null;
  return cachedCsrfToken;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  headers?: Record<string, string>;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const method = options.method ?? 'GET';
  const isMutating = MUTATING_METHODS.has(method);

  const execute = async (forceCsrfRefresh: boolean): Promise<Response> => {
    const headers: Record<string, string> = {
      Accept: 'application/json',
      ...options.headers,
    };
    if (options.body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    if (isMutating) {
      const token = await ensureCsrfToken(forceCsrfRefresh);
      if (token) {
        headers['X-XSRF-TOKEN'] = token;
      }
    }

    return fetch(path, {
      method,
      credentials: 'include',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    });
  };

  let response = await execute(false);

  // If CSRF token rotated/expired (e.g., after session change), refresh token once and retry
  if (response.status === 403 && isMutating) {
    const cloned = response.clone();
    try {
      const payload = (await cloned.json()) as Partial<ApiErrorPayload>;
      if (!payload.errorCode || payload.errorCode === 'ACCESS_DENIED') {
        response = await execute(true);
      }
    } catch {
      response = await execute(true);
    }
  }

  if (!response.ok) {
    let parsed: ApiErrorPayload = {
      status: response.status,
      errorCode: 'HTTP_ERROR',
      message: `Request failed with status ${response.status}.`,
    };
    try {
      const body = (await response.json()) as Partial<ApiErrorPayload>;
      parsed = {
        status: body.status ?? response.status,
        errorCode: body.errorCode ?? 'HTTP_ERROR',
        message: body.message ?? parsed.message,
        fieldErrors: body.fieldErrors ?? null,
        path: body.path,
        timestamp: body.timestamp,
      };
    } catch {
      // Keep default structured error if body isn't JSON
    }
    throw new ApiClientError(parsed);
  }

  if (response.status === 204) {
    return undefined as T;
  }

  return (await response.json()) as T;
}
