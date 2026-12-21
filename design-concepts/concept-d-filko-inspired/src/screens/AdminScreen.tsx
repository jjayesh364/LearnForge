import { useState } from 'react';
import { ArrowUpRight, Filter, Search, ShieldAlert } from 'lucide-react';
import {
  ArchitecturalCodeArt,
  GovernanceLedgerArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { PLATFORM_USERS } from '../data/conceptData';

export function AdminScreen() {
  const [activeTab, setActiveTab] = useState<'directory' | 'courses'>('directory');
  const [filterMode, setFilterMode] = useState<'ALL' | 'FACULTY' | 'STUDENT' | 'INVITED' | 'LOCKED_INTEGRITY'>('ALL');
  const [query, setQuery] = useState('');

  const filtered = PLATFORM_USERS.filter((u) => {
    const matchesFilter =
      filterMode === 'ALL' || u.role === filterMode || u.status === filterMode;
    const matchesSearch =
      !query.trim() ||
      u.name.toLowerCase().includes(query.toLowerCase()) ||
      u.email.toLowerCase().includes(query.toLowerCase());
    return matchesFilter && matchesSearch;
  });

  return (
    <div className="space-y-8">
      {/* Large Editorial Sand Hero */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">Office of the Registrar</p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              1,420 active scholars across 18 courses
            </h1>
            <p className="mt-3 text-xs leading-relaxed text-charcoal-muted">
              Manage institutional invitations, account integrity locks, and Java 21 execution
              worker health from one unified ledger.
            </p>
            <div className="mt-6 flex flex-wrap gap-2.5">
              <button
                type="button"
                className="inline-flex items-center gap-2 bg-charcoal px-4 py-2.5 text-xs font-semibold text-cream hover:bg-charcoal-ink"
              >
                <span>Provision Account</span>
                <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
              <button
                type="button"
                onClick={() => setFilterMode('LOCKED_INTEGRITY')}
                className="border border-sand-strong bg-cream px-4 py-2.5 text-xs font-semibold text-charcoal hover:bg-sand-soft"
              >
                Review 1 Lock
              </button>
            </div>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Identity Directory · 98.4% Active
                </h2>
              </div>
              <div className="mt-3">
                <GovernanceLedgerArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">02</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  18 Published Courses
                </h2>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4 text-cream">
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">03</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug">
                  4 / 4 Java Workers Ready
                </h2>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </div>
      </section>

      {/* Below Hero Asymmetric Split */}
      <div className="grid gap-8 lg:grid-cols-12">
        {/* Left: Dense Searchable Directory & Course Table */}
        <section className="space-y-4 lg:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-sand-line pb-3">
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => setActiveTab('directory')}
                className={`px-3 py-1.5 text-xs font-semibold ${
                  activeTab === 'directory'
                    ? 'bg-charcoal text-cream'
                    : 'bg-sand text-charcoal-muted hover:text-charcoal'
                }`}
              >
                Students &amp; Faculty Directory
              </button>
              <button
                type="button"
                onClick={() => setActiveTab('courses')}
                className={`px-3 py-1.5 text-xs font-semibold ${
                  activeTab === 'courses'
                    ? 'bg-charcoal text-cream'
                    : 'bg-sand text-charcoal-muted hover:text-charcoal'
                }`}
              >
                Course Governance (3)
              </button>
            </div>
            <span className="font-mono text-[11px] text-charcoal-subtle">Fall 2026 Registry</span>
          </div>

          {activeTab === 'directory' ? (
            <>
              <div className="flex flex-wrap items-center justify-between gap-3 bg-sand/70 p-3">
                <div className="relative min-w-[200px] flex-1">
                  <Search className="absolute left-3 top-2.5 h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
                  <input
                    type="search"
                    value={query}
                    onChange={(e) => setQuery(e.target.value)}
                    placeholder="Filter by scholar name or email..."
                    aria-label="Filter users"
                    className="w-full border border-sand-strong bg-cream py-1.5 pl-8 pr-3 text-xs text-charcoal"
                  />
                </div>
                <div className="flex flex-wrap items-center gap-1.5">
                  <Filter className="h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
                  {(['ALL', 'FACULTY', 'STUDENT', 'INVITED', 'LOCKED_INTEGRITY'] as const).map((f) => (
                    <button
                      key={f}
                      type="button"
                      onClick={() => setFilterMode(f)}
                      className={`px-2.5 py-1 font-mono text-[10px] font-semibold ${
                        filterMode === f
                          ? 'bg-lavender text-cream'
                          : 'border border-sand-strong bg-cream text-charcoal-muted hover:bg-sand'
                      }`}
                    >
                      {f}
                    </button>
                  ))}
                </div>
              </div>

              <div className="overflow-x-auto border border-sand-line bg-cream">
                <table className="min-w-full divide-y divide-sand-line text-left text-xs">
                  <thead className="bg-sand/70 font-mono text-[10px] uppercase tracking-wider text-charcoal-muted">
                    <tr>
                      <th className="px-4 py-3 font-semibold">Scholar / Email</th>
                      <th className="px-4 py-3 font-semibold">Role</th>
                      <th className="px-4 py-3 font-semibold">Status</th>
                      <th className="px-4 py-3 font-semibold">Assigned / Detail</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-sand-line/80">
                    {filtered.map((u) => (
                      <tr key={u.id} className="hover:bg-sand-soft/70">
                        <td className="px-4 py-3">
                          <p className="font-semibold text-charcoal">{u.name}</p>
                          <p className="font-mono text-[11px] text-charcoal-subtle">
                            {u.id} · {u.email}
                          </p>
                        </td>
                        <td className="px-4 py-3 font-mono text-[11px] font-semibold text-lavender-deep">
                          {u.role}
                        </td>
                        <td className="px-4 py-3">
                          <span
                            className={`inline-flex items-center gap-1 border px-2 py-0.5 font-mono text-[10px] font-semibold ${
                              u.status === 'ACTIVE'
                                ? 'border-olive-border bg-olive-tint text-olive'
                                : u.status === 'INVITED'
                                  ? 'border-mustard-deep bg-mustard-tint text-charcoal'
                                  : 'border-terracotta-border bg-terracotta-tint text-terracotta'
                            }`}
                          >
                            {u.status === 'LOCKED_INTEGRITY' ? (
                              <ShieldAlert className="h-3 w-3" aria-hidden="true" />
                            ) : null}
                            {u.status}
                          </span>
                        </td>
                        <td className="px-4 py-3">
                          <p className="font-medium text-charcoal">{u.cohortOrCourses}</p>
                          <p className="text-[11px] text-charcoal-subtle">{u.detail}</p>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </>
          ) : (
            <div className="divide-y divide-sand-line border border-sand-line bg-cream">
              {[
                { code: 'CS-301', title: 'Data Structures and Algorithms', lead: 'Dr. Kavita Iyer', enrolled: 142, rate: 84 },
                { code: 'CS-304', title: 'Database Management Systems', lead: 'Prof. Arvind Menon', enrolled: 128, rate: 79 },
                { code: 'CS-202', title: 'Object-Oriented Programming', lead: 'Dr. Kavita Iyer', enrolled: 165, rate: 91 },
              ].map((c) => (
                <div key={c.code} className="flex flex-wrap items-center justify-between gap-4 p-4">
                  <div>
                    <p className="font-mono text-[11px] font-semibold text-lavender-deep">{c.code}</p>
                    <p className="font-display text-base font-bold text-charcoal">{c.title}</p>
                    <p className="text-xs text-charcoal-muted">Lead Faculty: {c.lead}</p>
                  </div>
                  <div className="w-40">
                    <div className="flex justify-between font-mono text-[11px] tabular-nums">
                      <span>{c.enrolled} enrolled</span>
                      <span className="font-semibold text-lavender-deep">{c.rate}% pass</span>
                    </div>
                    <div className="mt-1.5 h-2 w-full bg-sand">
                      <div className="h-full bg-lavender" style={{ width: `${c.rate}%` }} />
                    </div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </section>

        {/* Right Contextual Panel (Filko "Scheduled / Activity" Aesthetic) */}
        <aside className="space-y-5 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7">
          <div className="flex items-center justify-between">
            <h2 className="font-display text-xl font-bold text-charcoal">Governance Queue</h2>
            <span className="text-xs font-medium text-charcoal-muted">Live Feed</span>
          </div>

          <div className="space-y-2.5">
            <p className="text-xs font-medium text-charcoal-subtle">Today</p>
            <div className="bg-sand p-4">
              <p className="font-display text-sm font-bold text-charcoal">
                Integrity Lock · Meera Nair
              </p>
              <p className="mt-1 text-xs text-charcoal-muted">
                Requires registrar &amp; faculty sign-off before restoring session.
              </p>
              <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal">
                <span className="h-2 w-2 rounded-full bg-terracotta" /> Pending Review
              </span>
            </div>

            <div className="bg-sand p-4">
              <p className="font-display text-sm font-bold text-charcoal">
                7 Provisioning Tokens Active
              </p>
              <p className="mt-1 text-xs text-charcoal-muted">
                Single-use SHA-256 activation links awaiting scholar onboarding.
              </p>
              <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal">
                <span className="h-2 w-2 rounded-full bg-mustard" /> Activation Watch
              </span>
            </div>
          </div>

          <div className="space-y-2.5">
            <p className="text-xs font-medium text-charcoal-subtle">Infrastructure</p>
            <div className="bg-sand p-4">
              <p className="font-display text-sm font-bold text-charcoal">
                Java 21 Sandbox Workers
              </p>
              <p className="mt-1 font-mono text-[11px] text-charcoal-muted tabular-nums">
                184 runs verified today · 0 dead-letter jobs
              </p>
              <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal">
                <span className="h-2 w-2 rounded-full bg-lavender" /> Healthy · V2 Schema
              </span>
            </div>
          </div>
        </aside>
      </div>
    </div>
  );
}