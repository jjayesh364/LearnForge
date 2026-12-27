import { getDesktopConfigError, resolveApiUrl } from '../config/runtimeConfig';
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
export const DEFAULT_REQUEST_TIMEOUT_MS = 20_000;

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
  networkErrorMessage = 'Unable to reach the LearnForge server. Check your internet connection and try again.',
): Promise<Response> {
  const externalSignal = init.signal;
  if (externalSignal?.aborted) {
    throw new ApiClientError({
      status: 0,
      errorCode: 'REQUEST_ABORTED',
      message: 'Request was cancelled.',
    });
  }

  const controller = new AbortController();
  let timedOut = false;
  let externalAborted = false;

  const onExternalAbort = () => {
    externalAborted = true;
    controller.abort(externalSignal?.reason);
  };

  if (externalSignal) {
    externalSignal.addEventListener('abort', onExternalAbort, { once: true });
  }

  const timerId =
    timeoutMs > 0
      ? setTimeout(() => {
          timedOut = true;
          controller.abort();
        }, timeoutMs)
      : null;

  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } catch {
    if (timedOut) {
      throw new ApiClientError({
        status: 0,
        errorCode: 'REQUEST_TIMEOUT',
        message: 'The LearnForge server is taking longer than expected to respond. Please try again.',
      });
    }
    if (externalAborted || externalSignal?.aborted) {
      throw new ApiClientError({
        status: 0,
        errorCode: 'REQUEST_ABORTED',
        message: 'Request was cancelled.',
      });
    }
    throw new ApiClientError({
      status: 0,
      errorCode: 'NETWORK_ERROR',
      message: networkErrorMessage,
    });
  } finally {
    if (timerId !== null) {
      clearTimeout(timerId);
    }
    if (externalSignal) {
      externalSignal.removeEventListener('abort', onExternalAbort);
    }
  }
}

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
let inFlightCsrfRequest: Promise<string | null> | null = null;

export function resetCsrfCache(): void {
  cachedCsrfToken = null;
  inFlightCsrfRequest = null;
}

export function isCrossOriginApi(): boolean {
  if (typeof window === 'undefined' || !window.location?.origin) {
    return false;
  }
  try {
    const csrfUrl = new URL(resolveApiUrl('/api/v1/auth/csrf'), window.location.origin);
    return csrfUrl.origin !== window.location.origin;
  } catch {
    return false;
  }
}

async function ensureCsrfToken(forceRefresh = false): Promise<string | null> {
  const crossOrigin = isCrossOriginApi();

  if (!crossOrigin) {
    const cookieToken = readCookie('XSRF-TOKEN');
    if (cookieToken && !forceRefresh) {
      cachedCsrfToken = cookieToken;
      return cookieToken;
    }
  }

  if (cachedCsrfToken && !forceRefresh) {
    return cachedCsrfToken;
  }

  if (inFlightCsrfRequest && !forceRefresh) {
    return inFlightCsrfRequest;
  }

  let requestPromise!: Promise<string | null>;
  requestPromise = (async () => {
    try {
      const resp = await fetchWithTimeout(
        resolveApiUrl('/api/v1/auth/csrf'),
        {
          method: 'GET',
          credentials: 'include',
          headers: { Accept: 'application/json' },
        },
        DEFAULT_REQUEST_TIMEOUT_MS,
      );
      if (!resp.ok) {
        return null;
      }
      const data = (await resp.json()) as { token?: string };
      const resolved = crossOrigin
        ? (data.token ?? null)
        : (readCookie('XSRF-TOKEN') ?? data.token ?? null);
      cachedCsrfToken = resolved;
      return resolved;
    } catch {
      return null;
    } finally {
      if (inFlightCsrfRequest === requestPromise) {
        inFlightCsrfRequest = null;
      }
    }
  })();

  inFlightCsrfRequest = requestPromise;
  return requestPromise;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  headers?: Record<string, string>;
  signal?: AbortSignal;
  timeoutMs?: number;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const desktopConfigError = getDesktopConfigError();
  if (desktopConfigError) {
    throw new ApiClientError({
      status: 0,
      errorCode: 'DESKTOP_CONFIG_ERROR',
      message: desktopConfigError,
    });
  }

  const method = options.method ?? 'GET';
  const isMutating = MUTATING_METHODS.has(method);
  const resolvedPath = resolveApiUrl(path);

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

    return await fetchWithTimeout(
      resolvedPath,
      {
        method,
        credentials: 'include',
        headers,
        body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
        signal: options.signal,
      },
      options.timeoutMs ?? DEFAULT_REQUEST_TIMEOUT_MS,
    );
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
  const desktopConfigError = getDesktopConfigError();
  if (desktopConfigError) {
    throw new ApiClientError({
      status: 0,
      errorCode: 'DESKTOP_CONFIG_ERROR',
      message: desktopConfigError,
    });
  }

  const resolvedPath = resolveApiUrl(path);
  const sendOnce = async (
    forceCsrfRefresh: boolean,
  ): Promise<{ status: number; responseText: string }> => {
    const token = await ensureCsrfToken(forceCsrfRefresh);
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open('POST', resolvedPath, true);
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
