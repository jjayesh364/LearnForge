import { isTauri } from '@tauri-apps/api/core';

export interface DesktopConfigStatus {
  isDesktop: boolean;
  apiBaseUrl: string;
  configError: string | null;
}

function detectTauriRuntime(): boolean {
  try {
    return isTauri();
  } catch {
    return false;
  }
}

export function evaluateRuntimeConfig(options?: {
  isDesktop?: boolean;
  isDev?: boolean;
  rawApiBaseUrl?: string;
}): DesktopConfigStatus {
  const isDesktop =
    options?.isDesktop ??
    (detectTauriRuntime() || import.meta.env.VITE_DESKTOP_APP === 'true');
  const isDev = options?.isDev ?? import.meta.env.DEV;
  const raw = (options?.rawApiBaseUrl ?? import.meta.env.VITE_API_BASE_URL ?? '').trim();

  if (!isDesktop) {
    return {
      isDesktop: false,
      apiBaseUrl: raw ? raw.replace(/\/+$/, '') : '',
      configError: null,
    };
  }

  // Desktop development mode: allow Vite proxy ('') or explicit http/https local URL
  if (isDev) {
    if (!raw) {
      return { isDesktop: true, apiBaseUrl: '', configError: null };
    }
    try {
      const parsed = new URL(raw);
      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        return {
          isDesktop: true,
          apiBaseUrl: '',
          configError: 'Desktop API URL must use http:// or https:// in development mode.',
        };
      }
      return {
        isDesktop: true,
        apiBaseUrl: parsed.origin + parsed.pathname.replace(/\/+$/, ''),
        configError: null,
      };
    } catch {
      return {
        isDesktop: true,
        apiBaseUrl: '',
        configError: 'Configured VITE_API_BASE_URL is not a valid URL.',
      };
    }
  }

  // Desktop production mode: MUST have a valid HTTPS backend URL, never silently fall back to localhost
  if (!raw) {
    return {
      isDesktop: true,
      apiBaseUrl: '',
      configError:
        'Production desktop build requires VITE_API_BASE_URL to be configured to the hosted HTTPS LearnForge backend.',
    };
  }

  try {
    const parsed = new URL(raw);
    const host = parsed.hostname.toLowerCase();
    if (parsed.protocol !== 'https:') {
      return {
        isDesktop: true,
        apiBaseUrl: '',
        configError: 'Production desktop builds must connect over HTTPS (https://).',
      };
    }
    if (host === 'localhost' || host === '127.0.0.1' || host === '::1') {
      return {
        isDesktop: true,
        apiBaseUrl: '',
        configError: 'Production desktop builds cannot target localhost.',
      };
    }
    return {
      isDesktop: true,
      apiBaseUrl: parsed.origin + parsed.pathname.replace(/\/+$/, ''),
      configError: null,
    };
  } catch {
    return {
      isDesktop: true,
      apiBaseUrl: '',
      configError: 'Configured VITE_API_BASE_URL is not a valid HTTPS URL.',
    };
  }
}

export function isDesktopApp(): boolean {
  return evaluateRuntimeConfig().isDesktop;
}

export function getDesktopConfigError(): string | null {
  return evaluateRuntimeConfig().configError;
}

export function resolveApiUrl(path: string): string {
  if (!path.startsWith('/')) {
    return path;
  }
  const { apiBaseUrl } = evaluateRuntimeConfig();
  return apiBaseUrl ? `${apiBaseUrl}${path}` : path;
}
