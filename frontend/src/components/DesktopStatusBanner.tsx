import { useEffect, useState } from 'react';
import { RefreshCw, WifiOff } from 'lucide-react';
import { getDesktopConfigError, isDesktopApp, resolveApiUrl } from '../config/runtimeConfig';

/**
 * Lightweight desktop-only connectivity & configuration status banner.
 * Renders nothing in normal web browser sessions so web behavior stays unchanged.
 */
export function DesktopStatusBanner() {
  const isDesktop = isDesktopApp();
  const configError = getDesktopConfigError();
  const [isOnline, setIsOnline] = useState<boolean>(
    typeof navigator !== 'undefined' ? navigator.onLine : true,
  );
  const [backendUnreachable, setBackendUnreachable] = useState(false);
  const [checking, setChecking] = useState(false);

  const checkBackend = async () => {
    if (!isDesktop || configError) return;
    setChecking(true);
    const controller = new AbortController();
    const timerId = setTimeout(() => controller.abort(), 15_000);
    try {
      const resp = await fetch(resolveApiUrl('/api/v1/health'), {
        method: 'GET',
        credentials: 'include',
        headers: { Accept: 'application/json' },
        signal: controller.signal,
      });
      setBackendUnreachable(!resp.ok);
    } catch {
      setBackendUnreachable(true);
    } finally {
      clearTimeout(timerId);
      setChecking(false);
    }
  };

  useEffect(() => {
    if (!isDesktop) return;

    const onOnline = () => {
      setIsOnline(true);
      void checkBackend();
    };
    const onOffline = () => setIsOnline(false);

    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);
    void checkBackend();

    return () => {
      window.removeEventListener('online', onOnline);
      window.removeEventListener('offline', onOffline);
    };
  }, [isDesktop, configError]);

  if (!isDesktop) {
    return null;
  }

  if (configError) {
    return (
      <div
        role="alert"
        className="border-b border-terracotta-border bg-terracotta-tint px-4 py-2.5 text-xs font-medium text-terracotta"
      >
        {configError}
      </div>
    );
  }

  if (!isOnline || backendUnreachable) {
    return (
      <div
        role="status"
        className="flex flex-wrap items-center justify-between gap-2 border-b border-mustard bg-mustard-tint px-4 py-2 text-xs text-charcoal"
      >
        <div className="flex items-center gap-2 font-medium">
          <WifiOff className="h-4 w-4 text-terracotta" aria-hidden="true" />
          <span>
            {!isOnline
              ? 'You appear to be offline. LearnForge requires an internet connection.'
              : 'Unable to reach the LearnForge server. Check your connection or try again.'}
          </span>
        </div>
        <button
          type="button"
          disabled={checking}
          onClick={() => void checkBackend()}
          className="inline-flex items-center gap-1 rounded-lg border border-sand-strong bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal hover:bg-sand-soft disabled:opacity-60"
        >
          <RefreshCw className={`h-3 w-3 ${checking ? 'animate-spin' : ''}`} aria-hidden="true" />
          <span>{checking ? 'Checking...' : 'Retry'}</span>
        </button>
      </div>
    );
  }

  return null;
}
