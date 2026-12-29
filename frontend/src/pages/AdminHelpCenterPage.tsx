import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { HelpCircle, Search } from 'lucide-react';
import { buttonClasses, Card, CardContent, DetailList, PageHeader } from '../components/ui';

const HELP_ARTICLES = [
  {
    id: 'ai-studio',
    title: 'Generating & reviewing courses in AI Course Studio',
    path: '/admin/courses',
    summary: 'Upload syllabus and slide decks, monitor chapter generation, and approve every chapter in Review Studio.',
  },
  {
    id: 'users',
    title: 'Provisioning users & CSV bulk imports',
    path: '/admin/users/bulk-import',
    summary: 'Create individual faculty or student accounts or import cohorts in bulk with preview validation.',
  },
  {
    id: 'locks',
    title: 'Managing account locks & security audit logs',
    path: '/admin/locks',
    summary: 'Inspect failed sign-in lockouts, unlock verified users, and audit administrative actions.',
  },
  {
    id: 'email',
    title: 'Monitoring transactional email delivery',
    path: '/admin/emails',
    summary: 'Check activation and password-reset outbox delivery status and retry failed messages.',
  },
];

export function AdminHelpCenterPage() {
  const [query, setQuery] = useState('');

  useEffect(() => {
    document.title = 'Help Center | University Assessment Platform';
  }, []);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return HELP_ARTICLES;
    return HELP_ARTICLES.filter(
      (a) => a.title.toLowerCase().includes(q) || a.summary.toLowerCase().includes(q),
    );
  }, [query]);

  return (
    <div className="space-y-5">
      <PageHeader
        title="Help Center"
        description="Guides, operational workflows, and platform documentation"
      />

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card>
          <CardContent className="space-y-4">
            <div className="flex items-center gap-2">
              <HelpCircle className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
              <h2 className="font-display text-base font-bold text-[var(--ink)]">How can we help?</h2>
            </div>
            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--muted)]" />
              <input
                type="search"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Search help articles..."
                className="h-9 w-full rounded-[8px] border border-[var(--line)] bg-[var(--paper)] pl-8 pr-3 text-xs"
              />
            </div>
            <div className="divide-y divide-[var(--line)]">
              {filtered.map((article) => (
                <div key={article.id} className="flex items-center justify-between gap-3 py-3">
                  <div>
                    <p className="text-xs font-semibold text-[var(--ink)]">{article.title}</p>
                    <p className="mt-0.5 text-[11px] text-[var(--muted)]">{article.summary}</p>
                  </div>
                  <Link to={article.path} className={buttonClasses({ variant: 'outline', size: 'sm' })}>
                    Open →
                  </Link>
                </div>
              ))}
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardContent className="space-y-4">
            <h2 className="font-display text-base font-bold text-[var(--ink)]">Quick Reference</h2>
            <DetailList
              items={[
                { label: 'Course authoring', value: 'Course Studio → AI Generate → Review' },
                { label: 'Cohort delivery', value: 'Offerings & Groups → Enrollments' },
                { label: 'Java 21 validation', value: 'Isolated execution worker' },
                { label: 'Security & access', value: 'Session + CSRF + Account Locks' },
              ]}
            />
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
