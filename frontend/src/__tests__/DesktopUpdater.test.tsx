import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { DesktopAboutSection } from '../components/DesktopAboutSection';
import { DesktopUpdateBanner } from '../components/DesktopUpdateBanner';
import {
  UpdaterProvider,
  type DesktopUpdaterAdapter,
} from '../context/UpdaterContext';

function renderUpdater(adapter: DesktopUpdaterAdapter) {
  window.localStorage.clear();
  return render(
    <UpdaterProvider adapter={adapter}>
      <DesktopUpdateBanner />
      <DesktopAboutSection />
    </UpdaterProvider>,
  );
}

describe('Desktop Auto-Updater UI & Flows', () => {
  it('handles no update available (up to date)', async () => {
    const adapter: DesktopUpdaterAdapter = {
      isDesktop: () => true,
      getAppVersion: vi.fn().mockResolvedValue('1.2.0'),
      checkForUpdate: vi.fn().mockResolvedValue(null),
      relaunchApp: vi.fn(),
    };

    renderUpdater(adapter);

    fireEvent.click(screen.getByRole('button', { name: /Check for Updates/i }));
    await waitFor(() => {
      expect(screen.getByText('Up to date')).toBeInTheDocument();
    });
    expect(screen.queryByRole('button', { name: /Update Now/i })).not.toBeInTheDocument();
  });

  it('shows update notification, downloads with progress, and prompts restart on success', async () => {
    const relaunchApp = vi.fn().mockResolvedValue(undefined);
    const downloadAndInstall = vi.fn().mockImplementation(async (onEvent) => {
      onEvent?.({ event: 'Started', data: { contentLength: 1000 } });
      onEvent?.({ event: 'Progress', data: { chunkLength: 500 } });
      onEvent?.({ event: 'Finished' });
    });

    const adapter: DesktopUpdaterAdapter = {
      isDesktop: () => true,
      getAppVersion: vi.fn().mockResolvedValue('1.2.0'),
      checkForUpdate: vi.fn().mockResolvedValue({
        version: '1.3.0',
        currentVersion: '1.2.0',
        body: 'Dark mode code block fix and registration-number enrollment.',
        downloadAndInstall,
      }),
      relaunchApp,
    };

    renderUpdater(adapter);

    fireEvent.click(screen.getByRole('button', { name: /Check for Updates/i }));
    await waitFor(() => {
      expect(screen.getAllByText('LearnForge 1.3.0 is available').length).toBeGreaterThan(0);
    });
    expect(screen.getAllByText(/Dark mode code block fix/i).length).toBeGreaterThan(0);

    fireEvent.click(screen.getAllByRole('button', { name: /Update Now/i })[0]);
    await waitFor(() => {
      expect(screen.getAllByRole('button', { name: /Restart to Complete Update/i }).length).toBeGreaterThan(0);
    });

    fireEvent.click(screen.getAllByRole('button', { name: /Restart to Complete Update/i })[0]);
    await waitFor(() => {
      expect(relaunchApp).toHaveBeenCalledTimes(1);
    });
  });

  it('allows dismissing update notification with Later', async () => {
    const adapter: DesktopUpdaterAdapter = {
      isDesktop: () => true,
      getAppVersion: vi.fn().mockResolvedValue('1.2.0'),
      checkForUpdate: vi.fn().mockResolvedValue({
        version: '1.3.0',
        currentVersion: '1.2.0',
        body: 'New release',
        downloadAndInstall: vi.fn(),
      }),
      relaunchApp: vi.fn(),
    };

    renderUpdater(adapter);

    fireEvent.click(screen.getByRole('button', { name: /Check for Updates/i }));
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Later/i })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Later/i }));
    expect(screen.queryByRole('button', { name: /Later/i })).not.toBeInTheDocument();
    // Settings -> About still shows the available update
    expect(screen.getByText('LearnForge 1.3.0 is available')).toBeInTheDocument();
  });

  it('handles download failure, invalid signature, and offline errors with friendly messages', async () => {
    // 1. Offline
    const offlineAdapter: DesktopUpdaterAdapter = {
      isDesktop: () => true,
      getAppVersion: vi.fn().mockResolvedValue('1.2.0'),
      checkForUpdate: vi.fn().mockRejectedValue(new Error('Network offline / ECONNREFUSED')),
      relaunchApp: vi.fn(),
    };
    const { unmount } = renderUpdater(offlineAdapter);
    fireEvent.click(screen.getByRole('button', { name: /Check for Updates/i }));
    await waitFor(() => {
      expect(screen.getByText(/while offline or unreachable/i)).toBeInTheDocument();
    });
    unmount();

    // 2. Invalid signature
    const sigAdapter: DesktopUpdaterAdapter = {
      isDesktop: () => true,
      getAppVersion: vi.fn().mockResolvedValue('1.2.0'),
      checkForUpdate: vi.fn().mockResolvedValue({
        version: '1.3.0',
        downloadAndInstall: vi.fn().mockRejectedValue(new Error('Invalid minisign signature verification failed')),
      }),
      relaunchApp: vi.fn(),
    };
    const sigRender = renderUpdater(sigAdapter);
    fireEvent.click(screen.getByRole('button', { name: /Check for Updates/i }));
    await waitFor(() => expect(screen.getAllByRole('button', { name: /Update Now/i }).length).toBeGreaterThan(0));
    fireEvent.click(screen.getAllByRole('button', { name: /Update Now/i })[0]);
    await waitFor(() => {
      expect(screen.getByText(/could not be verified for security reasons/i)).toBeInTheDocument();
    });
    sigRender.unmount();

    // 3. Download failure
    const dlAdapter: DesktopUpdaterAdapter = {
      isDesktop: () => true,
      getAppVersion: vi.fn().mockResolvedValue('1.2.0'),
      checkForUpdate: vi.fn().mockResolvedValue({
        version: '1.3.0',
        downloadAndInstall: vi.fn().mockRejectedValue(new Error('Download failed with HTTP status code 502')),
      }),
      relaunchApp: vi.fn(),
    };
    renderUpdater(dlAdapter);
    fireEvent.click(screen.getByRole('button', { name: /Check for Updates/i }));
    await waitFor(() => expect(screen.getAllByRole('button', { name: /Update Now/i }).length).toBeGreaterThan(0));
    fireEvent.click(screen.getAllByRole('button', { name: /Update Now/i })[0]);
    await waitFor(() => {
      expect(screen.getByText(/download was interrupted/i)).toBeInTheDocument();
    });
  });
});
