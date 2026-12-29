import { useEffect, useMemo, useState } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { Calendar as CalendarIcon } from 'lucide-react';
import { Card, CardContent, DetailList, LoadingState, PageHeader } from '../../components/ui';
import { cn } from '../../lib/cn';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentWorkspaceResponse } from '../../types/api';

export function StudentCalendarPage() {
  const [selectedDay, setSelectedDay] = useState<number>(new Date().getDate());

  useEffect(() => {
    document.title = 'Calendar | LearnForge';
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

  const events = useMemo(() => {
    const list: Array<{ id: string; title: string; date: Date; courseLabel: string }> = [];
    workspaceQueries.forEach((q) => {
      const ws: StudentWorkspaceResponse | undefined = q.data;
      if (!ws) return;
      const courseLabel = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        if (ch.deadline?.dueAt) {
          const dt = new Date(ch.deadline.dueAt);
          if (!Number.isNaN(dt.getTime())) {
            list.push({
              id: ch.chapterId,
              title: `Chapter ${ch.chapterOrder}: ${ch.title}`,
              date: dt,
              courseLabel,
            });
          }
        }
      }
    });
    return list.sort((a, b) => a.date.getTime() - b.date.getTime());
  }, [workspaceQueries]);

  const now = new Date();
  const year = now.getFullYear();
  const month = now.getMonth();
  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const monthLabel = now.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
  const eventDays = new Set(
    events.filter((e) => e.date.getFullYear() === year && e.date.getMonth() === month).map((e) => e.date.getDate()),
  );

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading calendar..." rows={4} />;
  }

  return (
    <div className="space-y-5">
      <PageHeader
        title="Calendar"
        description="Classes, chapter deadlines, and assessment schedule"
      />

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card>
          <CardContent>
            <div className="mb-3 flex items-center gap-2">
              <CalendarIcon className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
              <h2 className="font-display text-base font-bold text-[var(--ink)]">{monthLabel}</h2>
            </div>
            <div className="grid grid-cols-7 gap-1.5 text-center text-[11px]">
              {['S', 'M', 'T', 'W', 'T', 'F', 'S'].map((d, idx) => (
                <span key={idx} className="py-1.5 font-semibold text-[var(--muted)]">
                  {d}
                </span>
              ))}
              {Array.from({ length: daysInMonth }, (_, i) => i + 1).map((day) => {
                const isSelected = day === selectedDay || eventDays.has(day);
                return (
                  <button
                    key={day}
                    type="button"
                    onClick={() => setSelectedDay(day)}
                    className={cn(
                      'rounded-[7px] py-2 text-[11px] font-medium transition-colors',
                      isSelected
                        ? 'bg-[var(--accent)] text-[var(--accent-ink)] font-semibold'
                        : 'bg-[var(--soft)] text-[var(--ink)] hover:bg-[var(--lav)]',
                    )}
                  >
                    {day}
                  </button>
                );
              })}
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardContent>
            <h2 className="mb-3 font-display text-base font-bold text-[var(--ink)]">Upcoming deadlines</h2>
            {events.length === 0 ? (
              <p className="py-4 text-xs text-[var(--muted)]">No upcoming chapter deadlines scheduled.</p>
            ) : (
              <DetailList
                items={events.slice(0, 8).map((ev) => ({
                  id: ev.id,
                  label: `${ev.courseLabel} · ${ev.title}`,
                  value: ev.date.toLocaleString(undefined, {
                    month: 'short',
                    day: 'numeric',
                    hour: '2-digit',
                    minute: '2-digit',
                  }),
                }))}
              />
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
