import { Download, RefreshCw, X } from 'lucide-react';
import { Button } from './ui/Button';
import { useOptionalUpdater } from '../context/UpdaterContext';

export function DesktopUpdateBanner() {
  const updater = useOptionalUpdater();
  if (!updater) {
    return null;
  }

  const {
    isDesktop,
    currentVersion,
    status,
    availableVersion,
    releaseNotes,
    progressPercent,
    bannerDismissed,
    installUpdate,
    dismissBanner,
    restartApp,
  } = updater;

  if (!isDesktop || bannerDismissed) {
    return null;
  }

  if (status !== 'available' && status !== 'downloading' && status !== 'ready-to-restart') {
    return null;
  }

  return (
    <div
      role="status"
      aria-live="polite"
      className="mb-5 rounded-[12px] border border-[var(--lav-border)] bg-[var(--lav)] px-4 py-3 text-[var(--ink)] shadow-[var(--shadow)]"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0 flex-1 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-bold text-[var(--lav-ink)]">
              {status === 'ready-to-restart'
                ? `LearnForge ${availableVersion ?? ''} is ready to install`
                : `LearnForge ${availableVersion ?? ''} is available`}
            </span>
            <span className="font-mono text-[11px] text-[var(--muted)]">
              Current: v{currentVersion}
            </span>
          </div>
          <p className="text-xs text-[var(--ink)]">
            {status === 'downloading'
              ? `Downloading signed update${progressPercent !== null ? ` (${progressPercent}%)` : '...'}`
              : status === 'ready-to-restart'
                ? 'The update has been verified and installed. Restart LearnForge to apply it.'
                : 'An updated version of LearnForge is ready. Update now to get the latest improvements and fixes.'}
          </p>
          {releaseNotes && status === 'available' ? (
            <p className="line-clamp-2 text-[11px] text-[var(--muted)]">{releaseNotes}</p>
          ) : null}
          {status === 'downloading' ? (
            <div className="mt-2 h-1.5 w-full max-w-md overflow-hidden rounded-full bg-[var(--paper)]">
              <div
                className="h-full bg-[var(--purple)] transition-all"
                style={{ width: `${progressPercent ?? 15}%` }}
              />
            </div>
          ) : null}
        </div>

        <div className="flex shrink-0 items-center gap-2">
          {status === 'available' ? (
            <>
              <Button
                type="button"
                size="sm"
                variant="primary"
                onClick={() => void installUpdate()}
              >
                <Download className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Update Now</span>
              </Button>
              <Button type="button" size="sm" variant="ghost" onClick={dismissBanner}>
                <X className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Later</span>
              </Button>
            </>
          ) : null}

          {status === 'ready-to-restart' ? (
            <Button
              type="button"
              size="sm"
              variant="primary"
              onClick={() => void restartApp()}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Restart to Complete Update</span>
            </Button>
          ) : null}
        </div>
      </div>
    </div>
  );
}
