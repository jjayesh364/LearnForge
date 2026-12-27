import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiRequest, isCrossOriginApi, resetCsrfCache } from '../api/client';

describe('API Client Cross-Origin & Same-Origin CSRF Handling', () => {
  beforeEach(() => {
    resetCsrfCache();
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  });

  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
    resetCsrfCache();
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  });

  it('ignores stale localhost cookie and uses JSON CSRF token for cross-origin Render requests', async () => {
    vi.stubEnv('VITE_API_BASE_URL', 'https://learnforge-backend-7ty6.onrender.com');
    document.cookie = 'XSRF-TOKEN=stale-localhost-cookie-uuid; path=/';

    expect(isCrossOriginApi()).toBe(true);

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === 'https://learnforge-backend-7ty6.onrender.com/api/v1/auth/csrf') {
        expect(init?.credentials).toBe('include');
        return new Response(
          JSON.stringify({ headerName: 'X-XSRF-TOKEN', parameterName: '_csrf', token: 'render-masked-json-token' }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        );
      }
      if (url === 'https://learnforge-backend-7ty6.onrender.com/api/v1/auth/login') {
        const headers = init?.headers as Record<string, string>;
        expect(init?.credentials).toBe('include');
        expect(headers['X-XSRF-TOKEN']).toBe('render-masked-json-token');
        expect(headers['X-XSRF-TOKEN']).not.toBe('stale-localhost-cookie-uuid');
        return new Response(JSON.stringify({ authenticated: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      throw new Error(`Unexpected URL: ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const result = await apiRequest<{ authenticated: boolean }>('/api/v1/auth/login', {
      method: 'POST',
      body: { email: 'user@learnforge.edu', password: 'Password#1234' },
    });

    expect(result.authenticated).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('uses same-origin XSRF-TOKEN cookie when API base URL is relative', async () => {
    vi.stubEnv('VITE_API_BASE_URL', '');
    document.cookie = 'XSRF-TOKEN=same-origin-cookie-uuid; path=/';

    expect(isCrossOriginApi()).toBe(false);

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      expect(url).toBe('/api/v1/auth/login');
      const headers = init?.headers as Record<string, string>;
      expect(headers['X-XSRF-TOKEN']).toBe('same-origin-cookie-uuid');
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const result = await apiRequest<{ ok: boolean }>('/api/v1/auth/login', {
      method: 'POST',
      body: { email: 'user@learnforge.edu', password: 'Password#1234' },
    });

    expect(result.ok).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('deduplicates concurrent CSRF initialization across simultaneous mutating requests', async () => {
    vi.stubEnv('VITE_API_BASE_URL', 'https://learnforge-backend-7ty6.onrender.com');
    let csrfCalls = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/api/v1/auth/csrf')) {
        csrfCalls += 1;
        await new Promise((r) => setTimeout(r, 10));
        return new Response(JSON.stringify({ token: 'shared-csrf-token' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      const headers = init?.headers as Record<string, string>;
      expect(headers['X-XSRF-TOKEN']).toBe('shared-csrf-token');
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const [r1, r2] = await Promise.all([
      apiRequest<{ ok: boolean }>('/api/v1/student/action-a', { method: 'POST', body: {} }),
      apiRequest<{ ok: boolean }>('/api/v1/student/action-b', { method: 'POST', body: {} }),
    ]);

    expect(r1.ok).toBe(true);
    expect(r2.ok).toBe(true);
    expect(csrfCalls).toBe(1);
  });

  it('uses fresh JSON token on forced 403 refresh even when stale localhost cookie exists', async () => {
    vi.stubEnv('VITE_API_BASE_URL', 'https://learnforge-backend-7ty6.onrender.com');
    document.cookie = 'XSRF-TOKEN=stale-localhost-cookie-uuid; path=/';

    let csrfCall = 0;
    let postCall = 0;
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/api/v1/auth/csrf')) {
        csrfCall += 1;
        const token = csrfCall === 1 ? 'expired-json-token' : 'refreshed-json-token';
        return new Response(JSON.stringify({ token }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      postCall += 1;
      const headers = init?.headers as Record<string, string>;
      if (postCall === 1) {
        expect(headers['X-XSRF-TOKEN']).toBe('expired-json-token');
        return new Response(
          JSON.stringify({ status: 403, errorCode: 'ACCESS_DENIED', message: 'CSRF expired' }),
          { status: 403, headers: { 'Content-Type': 'application/json' } },
        );
      }
      expect(headers['X-XSRF-TOKEN']).toBe('refreshed-json-token');
      expect(headers['X-XSRF-TOKEN']).not.toBe('stale-localhost-cookie-uuid');
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const res = await apiRequest<{ ok: boolean }>('/api/v1/auth/login', { method: 'POST', body: {} });
    expect(res.ok).toBe(true);
    expect(csrfCall).toBe(2);
    expect(postCall).toBe(2);
  });

  it('clears in-flight promise after failed CSRF initialization so later retries succeed', async () => {
    vi.stubEnv('VITE_API_BASE_URL', 'https://learnforge-backend-7ty6.onrender.com');
    let csrfAttempt = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/api/v1/auth/csrf')) {
        csrfAttempt += 1;
        if (csrfAttempt === 1) {
          throw new Error('Temporary network error');
        }
        return new Response(JSON.stringify({ token: 'recovered-json-token' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      const headers = init?.headers as Record<string, string>;
      if (csrfAttempt === 1) {
        expect(headers['X-XSRF-TOKEN']).toBeUndefined();
        return new Response(
          JSON.stringify({ status: 403, errorCode: 'ACCESS_DENIED', message: 'Missing CSRF' }),
          { status: 403, headers: { 'Content-Type': 'application/json' } },
        );
      }
      expect(headers['X-XSRF-TOKEN']).toBe('recovered-json-token');
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const res = await apiRequest<{ ok: boolean }>('/api/v1/auth/login', { method: 'POST', body: {} });
    expect(res.ok).toBe(true);
    expect(csrfAttempt).toBe(2);
  });
});
