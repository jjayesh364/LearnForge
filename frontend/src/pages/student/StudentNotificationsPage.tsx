import { useEffect, useMemo, useState } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { Bell } from 'lucide-react';
import { Button, Card, CardContent, DetailList, LoadingState, PageHeader } from '../../components/ui';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentWorkspaceResponse } from '../../types/api';

const READ_STORAGE_KEY = 'learnforge_notifications_read';

export function StudentNotificationsPage() {
  const [filter, setFilter] = useState<'ALL' | 'UNREAD'>('ALL');
  const [readIds, setReadIds] = useState<Set<string>>(() => {
    try {
      const raw = window.localStorage.getItem(READ_STORAGE_KEY);
      return raw ? new Set(JSON.parse(raw) as string[]) : new Set();
    } catch {
      return new Set();
    }
  });

  useEffect(() => {
    document.title = 'Notifications | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const workspaceQueries = useQueries({
    queries: offerings.slice(0, 6).map((o) => ({
      queryKey: ['student', 'workspace', o.offeringId],
      queryFn: () => studentLearningService.getWorkspace(o.offeringId),
      enabled: offerings.length > 0,
    })),
  });

  const notifications = useMemo(() => {
    const list: Array<{ id: string; text: string; time: string; unread: boolean }> = [];
    workspaceQueries.forEach((q) => {
      const ws: StudentWorkspaceResponse | undefined = q.data;
      if (!ws) return;
      const course = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        if (ch.unlocked && ch.unlockedAt) {
          const id = `ch-${ch.chapterId}`;
          list.push({
            id,
            text: `Chapter ${ch.chapterOrder} unlocked · ${course} (${ch.title})`,
            time: new Date(ch.unlockedAt).toLocaleDateString(),
            unread: !readIds.has(id),
          });
        }
        for (const a of ch.assessments) {
          if (a.bestEffectiveScorePercent !== null) {
            const id = `res-${a.assessmentId}`;
            list.push({
              id,
              text: `Result recorded · ${course} ${a.title} (${a.bestEffectiveScorePercent}%)`,
              time: a.passedEffectively ? 'Passed' : 'Recorded',
              unread: !readIds.has(id),
            });
          }
        }
      }
    });
    return list;
  }, [workspaceQueries, readIds]);

  const visible = filter === 'UNREAD' ? notifications.filter((n) => n.unread) : notifications;

  const markAllRead = () => {
    const next = new Set(notifications.map((n) => n.id));
    setReadIds(next);
    try {
      window.localStorage.setItem(READ_STORAGE_KEY, JSON.stringify(Array.from(next)));
    } catch {
      // Ignore storage errors
    }
  };

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading notifications..." rows={4} />;
  }

  return (
    <div className="space-y-5">
      <PageHeader
        title="Notifications"
        description="Course announcements, unlocked chapters, and assessment updates"
      />

      <div className="flex flex-wrap items-center gap-2">
        <Button
          type="button"
          variant={filter === 'ALL' ? 'primary' : 'outline'}
          size="sm"
          onClick={() => setFilter('ALL')}
        >
          All ({notifications.length})
        </Button>
        <Button
          type="button"
          variant={filter === 'UNREAD' ? 'primary' : 'outline'}
          size="sm"
          onClick={() => setFilter('UNREAD')}
        >
          Unread ({notifications.filter((n) => n.unread).length})
        </Button>
        <Button type="button" variant="outline" size="sm" onClick={markAllRead}>
          Mark all as read
        </Button>
      </div>

      <Card>
        <CardContent>
          <div className="mb-3 flex items-center gap-2">
            <Bell className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
            <h2 className="font-display text-base font-bold text-[var(--ink)]">Updates</h2>
          </div>
          {visible.length === 0 ? (
            <p className="py-4 text-xs text-[var(--muted)]">No notifications to display.</p>
          ) : (
            <DetailList
              items={visible.map((n) => ({
                id: n.id,
                label: n.text,
                value: `${n.time} · ${n.unread ? 'Unread' : 'Read'}`,
              }))}
            />
          )}
        </CardContent>
      </Card>
    </div>
  );
}
