import { Download, ExternalLink, GraduationCap, RefreshCw } from 'lucide-react';
import {
  LEARNFORGE_DESKTOP_RELEASES_URL,
  useOptionalUpdater,
  type UpdaterStatus,
} from '../context/UpdaterContext';
import { Button } from './ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from './ui/Card';
import { StatusPill } from './ui/StatusPill';

function statusPillMeta(status: UpdaterStatus) {
  switch (status) {
    case 'checking':
      return { label: 'Checking for updates...', tone: 'lavender' as const };
    case 'up-to-date':
      return { label: 'Up to date', tone: 'success' as const };
    case 'available':
      return { label: 'Update available', tone: 'mustard' as const };
    case 'downloading':
      return { label: 'Downloading update...', tone: 'lavender' as const };
    case 'ready-to-restart':
      return { label: 'Restart required', tone: 'success' as const };
    case 'error':
      return { label: 'Check failed', tone: 'danger' as const };
    default:
      return { label: 'Ready', tone: 'neutral' as const };
  }
}

export function DesktopAboutSection() {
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
    lastCheckedAt,
    autoCheckEnabled,
    progressPercent,
    errorMessage,
    setAutoCheckEnabled,
    checkForUpdates,
    installUpdate,
    restartApp,
  } = updater;

  const pill = statusPillMeta(status);

  return (
    <Card className="rounded-2xl">
      <CardHeader>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--lav)] text-[var(--lav-ink)]">
              <GraduationCap className="h-5 w-5" aria-hidden="true" />
            </div>
            <div>
              <CardTitle className="text-base">About LearnForge</CardTitle>
              <CardDescription>
                {isDesktop
                  ? `Desktop application v${currentVersion}`
                  : `Web application v${currentVersion}`}
              </CardDescription>
            </div>
          </div>
          {isDesktop ? <StatusPill label={pill.label} tone={pill.tone} /> : null}
        </div>
      </CardHeader>

      <CardContent className="space-y-4 text-xs">
        <div className="flex items-center justify-between border-b border-[var(--line)] pb-2.5">
          <span className="text-[var(--muted)]">Installed Version</span>
          <span className="font-mono font-semibold text-[var(--ink)]">v{currentVersion}</span>
        </div>

        {!isDesktop ? (
          <p className="text-[var(--muted)]">
            Automatic desktop updates are managed in the LearnForge Windows desktop application.
          </p>
        ) : (
          <>
            <div className="flex items-center justify-between border-b border-[var(--line)] pb-2.5">
              <div>
                <p className="font-semibold text-[var(--ink)]">Automatically check for updates</p>
                <p className="text-[11px] text-[var(--muted)]">
                  Checks periodically in the background for signed LearnForge releases.
                </p>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked={autoCheckEnabled}
                aria-label="Automatically check for updates"
                onClick={() => setAutoCheckEnabled(!autoCheckEnabled)}
                className={`relative inline-flex h-5 w-9 shrink-0 cursor-pointer items-center rounded-full border transition-colors ${
                  autoCheckEnabled
                    ? 'border-[var(--purple)] bg-[var(--purple)]'
                    : 'border-[var(--line-strong)] bg-[var(--soft)]'
                }`}
              >
                <span
                  className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white transition-transform ${
                    autoCheckEnabled ? 'translate-x-4' : 'translate-x-0.5'
                  }`}
                />
              </button>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--line)] pb-2.5">
              <div>
                <span className="text-[var(--muted)]">Last checked: </span>
                <span className="font-mono text-[var(--ink)]">
                  {lastCheckedAt ? new Date(lastCheckedAt).toLocaleString() : 'Never'}
                </span>
              </div>
              <Button
                type="button"
                size="sm"
                variant="outline"
                disabled={status === 'checking' || status === 'downloading'}
                onClick={() => void checkForUpdates({ manual: true })}
              >
                <RefreshCw
                  className={`h-3.5 w-3.5 ${status === 'checking' ? 'animate-spin' : ''}`}
                  aria-hidden="true"
                />
                <span>{status === 'checking' ? 'Checking...' : 'Check for Updates'}</span>
              </Button>
            </div>

            {status === 'available' || status === 'downloading' || status === 'ready-to-restart' ? (
              <div className="space-y-2.5 rounded-xl border border-[var(--lav-border)] bg-[var(--lav)] p-3.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p className="font-semibold text-[var(--lav-ink)]">
                    LearnForge {availableVersion} is available
                  </p>
                  <span className="font-mono text-[11px] text-[var(--muted)]">
                    v{currentVersion} → v{availableVersion}
                  </span>
                </div>
                {releaseNotes ? (
                  <div className="rounded-lg border border-[var(--line)] bg-[var(--paper)] p-2.5 text-[11px] whitespace-pre-wrap text-[var(--ink)]">
                    {releaseNotes}
                  </div>
                ) : null}
                {status === 'downloading' ? (
                  <div className="space-y-1">
                    <p className="text-[11px] text-[var(--ink)]">
                      Downloading signed update{progressPercent !== null ? ` (${progressPercent}%)` : '...'}
                    </p>
                    <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--paper)]">
                      <div
                        className="h-full bg-[var(--purple)] transition-all"
                        style={{ width: `${progressPercent ?? 15}%` }}
                      />
                    </div>
                  </div>
                ) : null}
                <div className="flex flex-wrap gap-2">
                  {status === 'available' ? (
                    <Button
                      type="button"
                      size="sm"
                      variant="primary"
                      onClick={() => void installUpdate()}
                    >
                      <Download className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Update Now</span>
                    </Button>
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
            ) : null}

            {errorMessage ? (
              <div
                role="alert"
                className="space-y-2 rounded-xl border border-[var(--rose-border)] bg-[var(--rose)] p-3 text-[var(--rose-ink)]"
              >
                <p className="font-medium">{errorMessage}</p>
                <div className="flex flex-wrap items-center gap-3">
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() => void checkForUpdates({ manual: true })}
                  >
                    Try Again
                  </Button>
                  <a
                    href={LEARNFORGE_DESKTOP_RELEASES_URL}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex items-center gap-1 text-[11px] font-semibold underline"
                  >
                    <span>Manual Download</span>
                    <ExternalLink className="h-3 w-3" aria-hidden="true" />
                  </a>
                </div>
              </div>
            ) : null}
          </>
        )}
      </CardContent>
    </Card>
  );
}
