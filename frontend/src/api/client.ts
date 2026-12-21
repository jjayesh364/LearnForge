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

function parseErrorPayload(status: number, rawText: string): ApiErrorPayload {
  const fallback: ApiErrorPayload = {
    status,
    errorCode: 'HTTP_ERROR',
    message: `Request failed with status ${status}.`,
  };
  if (!rawText) {
    return fallback;
  }
  try {
    const body = JSON.parse(rawText) as Partial<ApiErrorPayload>;
    return {
      status: body.status ?? status,
      errorCode: body.errorCode ?? 'HTTP_ERROR',
      message: body.message ?? fallback.message,
      fieldErrors: body.fieldErrors ?? null,
      path: body.path,
      timestamp: body.timestamp,
    };
  } catch {
    return fallback;
  }
}

export async function apiUpload<T>(
  path: string,
  formData: FormData,
  onProgress?: (percent: number) => void,
): Promise<T> {
  const sendOnce = async (
    forceCsrfRefresh: boolean,
  ): Promise<{ status: number; responseText: string }> => {
    const token = await ensureCsrfToken(forceCsrfRefresh);
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open('POST', path, true);
      xhr.withCredentials = true;
      xhr.setRequestHeader('Accept', 'application/json');
      if (token) {
        xhr.setRequestHeader('X-XSRF-TOKEN', token);
      }
      if (onProgress && xhr.upload) {
        xhr.upload.onprogress = (event) => {
          if (event.lengthComputable && event.total > 0) {
            onProgress(Math.min(100, Math.round((event.loaded / event.total) * 100)));
          }
        };
      }
      xhr.onload = () => {
        resolve({ status: xhr.status, responseText: xhr.responseText });
      };
      xhr.onerror = () => {
        reject(
          new ApiClientError({
            status: 0,
            errorCode: 'NETWORK_ERROR',
            message: 'Network error while uploading syllabus document.',
          }),
        );
      };
      xhr.onabort = () => {
        reject(
          new ApiClientError({
            status: 0,
            errorCode: 'UPLOAD_ABORTED',
            message: 'Document upload was cancelled.',
          }),
        );
      };
      xhr.send(formData);
    });
  };

  let result = await sendOnce(false);
  if (result.status === 403) {
    const payload = parseErrorPayload(result.status, result.responseText);
    if (!payload.errorCode || payload.errorCode === 'HTTP_ERROR' || payload.errorCode === 'ACCESS_DENIED') {
      result = await sendOnce(true);
    }
  }

  if (result.status < 200 || result.status >= 300) {
    throw new ApiClientError(parseErrorPayload(result.status, result.responseText));
  }

  onProgress?.(100);
  if (!result.responseText) {
    return undefined as T;
  }
  return JSON.parse(result.responseText) as T;
}
