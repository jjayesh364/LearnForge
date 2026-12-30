import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { evaluateRuntimeConfig } from '../config/runtimeConfig';

export const LEARNFORGE_DESKTOP_RELEASES_URL =
  'https://github.com/jjayesh364/LearnForge/releases/latest';
const AUTO_CHECK_STORAGE_KEY = 'learnforge.updater.autoCheck';
const DISMISSED_VERSION_STORAGE_KEY = 'learnforge.updater.dismissedVersion';
const LAST_CHECKED_STORAGE_KEY = 'learnforge.updater.lastCheckedAt';
const INITIAL_CHECK_DELAY_MS = 3500;
const PERIODIC_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000; // 6 hours
export const FALLBACK_APP_VERSION = '1.2.1';

export type UpdaterStatus =
  | 'idle'
  | 'checking'
  | 'up-to-date'
  | 'available'
  | 'downloading'
  | 'ready-to-restart'
  | 'error';

export interface UpdaterProgressEvent {
  event: 'Started' | 'Progress' | 'Finished';
  data?: {
    contentLength?: number;
    chunkLength?: number;
  };
}

export interface AvailableUpdateHandle {
  version: string;
  currentVersion?: string;
  body?: string | null;
  date?: string | null;
  downloadAndInstall: (onEvent?: (event: UpdaterProgressEvent) => void) => Promise<void>;
}

export interface DesktopUpdaterAdapter {
  isDesktop: () => boolean;
  getAppVersion: () => Promise<string>;
  checkForUpdate: () => Promise<AvailableUpdateHandle | null>;
  relaunchApp: () => Promise<void>;
}

function createDefaultAdapter(): DesktopUpdaterAdapter {
  return {
    isDesktop: () => evaluateRuntimeConfig().isDesktop,
    getAppVersion: async () => {
      try {
        const { getVersion } = await import('@tauri-apps/api/app');
        return await getVersion();
      } catch {
        return FALLBACK_APP_VERSION;
      }
    },
    checkForUpdate: async () => {
      const { check } = await import('@tauri-apps/plugin-updater');
      const update = await check();
      if (!update) return null;
      return {
        version: update.version,
        currentVersion: update.currentVersion,
        body: update.body ?? null,
        date: update.date ?? null,
        downloadAndInstall: (onEvent) => update.downloadAndInstall(onEvent),
      };
    },
    relaunchApp: async () => {
      const { relaunch } = await import('@tauri-apps/plugin-process');
      await relaunch();
    },
  };
}

export function toFriendlyUpdaterError(err: unknown): string {
  const raw = err instanceof Error ? err.message : String(err ?? '');
  if (/signature|pubkey|minisign|verify|integrity|tamper/i.test(raw)) {
    return 'The update could not be verified for security reasons. Please try again later or download the signed installer from GitHub Releases.';
  }
  if (/offline|network|fetch|dns|timed?\s*out|connection|econn|unreachable/i.test(raw)) {
    return 'Unable to check for updates while offline or unreachable. Check your internet connection and try again.';
  }
  if (/download|http\s*4\d\d|http\s*5\d\d|status\s*code/i.test(raw)) {
    return 'The update download was interrupted. Please try again or download the latest installer manually.';
  }
  return 'Unable to complete the update right now. You can retry or download the latest installer manually.';
}

function readBooleanStorage(key: string, defaultValue: boolean): boolean {
  try {
    const val = window.localStorage.getItem(key);
    if (val === 'true') return true;
    if (val === 'false') return false;
    return defaultValue;
  } catch {
    return defaultValue;
  }
}

function readStringStorage(key: string): string | null {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeStringStorage(key: string, value: string | null) {
  try {
    if (value === null) {
      window.localStorage.removeItem(key);
    } else {
      window.localStorage.setItem(key, value);
    }
  } catch {
    // Ignore storage failures in restricted contexts
  }
}

export interface UpdaterContextValue {
  isDesktop: boolean;
  currentVersion: string;
  status: UpdaterStatus;
  availableVersion: string | null;
  releaseNotes: string | null;
  lastCheckedAt: string | null;
  autoCheckEnabled: boolean;
  progressPercent: number | null;
  errorMessage: string | null;
  bannerDismissed: boolean;
  setAutoCheckEnabled: (enabled: boolean) => void;
  checkForUpdates: (options?: { manual?: boolean }) => Promise<void>;
  installUpdate: () => Promise<void>;
  dismissBanner: () => void;
  restartApp: () => Promise<void>;
}

const UpdaterContext = createContext<UpdaterContextValue | null>(null);

export function UpdaterProvider({
  children,
  adapter: providedAdapter,
}: {
  children: React.ReactNode;
  adapter?: DesktopUpdaterAdapter;
}) {
  const adapterRef = useRef<DesktopUpdaterAdapter>(providedAdapter ?? createDefaultAdapter());
  const isDesktop = adapterRef.current.isDesktop();

  const [currentVersion, setCurrentVersion] = useState(FALLBACK_APP_VERSION);
  const [status, setStatus] = useState<UpdaterStatus>('idle');
  const [availableVersion, setAvailableVersion] = useState<string | null>(null);
  const [releaseNotes, setReleaseNotes] = useState<string | null>(null);
  const [lastCheckedAt, setLastCheckedAt] = useState<string | null>(() =>
    readStringStorage(LAST_CHECKED_STORAGE_KEY),
  );
  const [autoCheckEnabled, setAutoCheckEnabledState] = useState<boolean>(() =>
    readBooleanStorage(AUTO_CHECK_STORAGE_KEY, true),
  );
  const [dismissedVersion, setDismissedVersion] = useState<string | null>(() =>
    readStringStorage(DISMISSED_VERSION_STORAGE_KEY),
  );
  const [progressPercent, setProgressPercent] = useState<number | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const pendingUpdateRef = useRef<AvailableUpdateHandle | null>(null);
  const inFlightRef = useRef(false);

  useEffect(() => {
    if (!isDesktop) return;
    let active = true;
    void adapterRef.current.getAppVersion().then((v) => {
      if (active && v) setCurrentVersion(v);
    });
    return () => {
      active = false;
    };
  }, [isDesktop]);

  const setAutoCheckEnabled = useCallback((enabled: boolean) => {
    setAutoCheckEnabledState(enabled);
    writeStringStorage(AUTO_CHECK_STORAGE_KEY, enabled ? 'true' : 'false');
  }, []);

  const checkForUpdates = useCallback(
    async (options?: { manual?: boolean }) => {
      if (!isDesktop || inFlightRef.current) return;
      inFlightRef.current = true;
      setErrorMessage(null);
      setStatus('checking');
      try {
        const update = await adapterRef.current.checkForUpdate();
        const checkedIso = new Date().toISOString();
        setLastCheckedAt(checkedIso);
        writeStringStorage(LAST_CHECKED_STORAGE_KEY, checkedIso);

        if (update) {
          pendingUpdateRef.current = update;
          setAvailableVersion(update.version);
          setReleaseNotes(update.body ?? null);
          if (update.currentVersion) {
            setCurrentVersion(update.currentVersion);
          }
          if (options?.manual) {
            setDismissedVersion(null);
            writeStringStorage(DISMISSED_VERSION_STORAGE_KEY, null);
          }
          setStatus('available');
        } else {
          pendingUpdateRef.current = null;
          setAvailableVersion(null);
          setReleaseNotes(null);
          setStatus('up-to-date');
        }
      } catch (err) {
        if (options?.manual) {
          setErrorMessage(toFriendlyUpdaterError(err));
          setStatus('error');
        } else {
          // Background checks fail silently without disrupting startup/usage
          setStatus('idle');
        }
      } finally {
        inFlightRef.current = false;
      }
    },
    [isDesktop],
  );

  const installUpdate = useCallback(async () => {
    if (!isDesktop || inFlightRef.current || !pendingUpdateRef.current) return;
    inFlightRef.current = true;
    setErrorMessage(null);
    setProgressPercent(0);
    setStatus('downloading');

    let totalBytes = 0;
    let downloadedBytes = 0;
    try {
      await pendingUpdateRef.current.downloadAndInstall((event) => {
        if (event.event === 'Started') {
          totalBytes = event.data?.contentLength ?? 0;
          downloadedBytes = 0;
          setProgressPercent(0);
        } else if (event.event === 'Progress') {
          downloadedBytes += event.data?.chunkLength ?? 0;
          if (totalBytes > 0) {
            setProgressPercent(Math.min(100, Math.round((downloadedBytes / totalBytes) * 100)));
          }
        } else if (event.event === 'Finished') {
          setProgressPercent(100);
        }
      });
      setStatus('ready-to-restart');
    } catch (err) {
      setErrorMessage(toFriendlyUpdaterError(err));
      setStatus('error');
    } finally {
      inFlightRef.current = false;
    }
  }, [isDesktop]);

  const dismissBanner = useCallback(() => {
    if (!availableVersion) return;
    setDismissedVersion(availableVersion);
    writeStringStorage(DISMISSED_VERSION_STORAGE_KEY, availableVersion);
  }, [availableVersion]);

  const restartApp = useCallback(async () => {
    if (!isDesktop) return;
    try {
      await adapterRef.current.relaunchApp();
    } catch (err) {
      setErrorMessage(toFriendlyUpdaterError(err));
      setStatus('error');
    }
  }, [isDesktop]);

  useEffect(() => {
    if (!isDesktop || !autoCheckEnabled) return;
    const startupTimer = window.setTimeout(() => {
      void checkForUpdates({ manual: false });
    }, INITIAL_CHECK_DELAY_MS);

    const periodicTimer = window.setInterval(() => {
      void checkForUpdates({ manual: false });
    }, PERIODIC_CHECK_INTERVAL_MS);

    return () => {
      window.clearTimeout(startupTimer);
      window.clearInterval(periodicTimer);
    };
  }, [isDesktop, autoCheckEnabled, checkForUpdates]);

  const bannerDismissed = Boolean(
    availableVersion && dismissedVersion === availableVersion && status === 'available',
  );

  return (
    <UpdaterContext.Provider
      value={{
        isDesktop,
        currentVersion,
        status,
        availableVersion,
        releaseNotes,
        lastCheckedAt,
        autoCheckEnabled,
        progressPercent,
        errorMessage,
        bannerDismissed,
        setAutoCheckEnabled,
        checkForUpdates,
        installUpdate,
        dismissBanner,
        restartApp,
      }}
    >
      {children}
    </UpdaterContext.Provider>
  );
}

export function useOptionalUpdater(): UpdaterContextValue | null {
  return useContext(UpdaterContext);
}

export function useUpdater(): UpdaterContextValue {
  const ctx = useContext(UpdaterContext);
  if (!ctx) {
    throw new Error('useUpdater must be used inside UpdaterProvider');
  }
  return ctx;
}
