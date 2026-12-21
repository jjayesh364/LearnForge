import { useState } from 'react';
import { Filter, Lock, Search, Server, ShieldAlert, UserPlus } from 'lucide-react';
import { ADMIN_ACTIVITY, COURSE_CATALOG, DIRECTORY_USERS } from '../data/demoData';

export function AdminScreen() {
  const [activeTab, setActiveTab] = useState<'directory' | 'courses' | 'assessments'>('directory');
  const [roleFilter, setRoleFilter] = useState<'ALL' | 'FACULTY' | 'STUDENT'>('ALL');
  const [search, setSearch] = useState('');

  const filteredUsers = DIRECTORY_USERS.filter((u) => {
    const matchesRole = roleFilter === 'ALL' || u.role === roleFilter;
    const matchesQuery =
      !search.trim() ||
      u.name.toLowerCase().includes(search.toLowerCase()) ||
      u.email.toLowerCase().includes(search.toLowerCase());
    return matchesRole && matchesQuery;
  });

  return (
    <div className="space-y-8">
      {/* Editorial Section Header */}
      <div className="flex flex-wrap items-end justify-between gap-4 border-b-2 border-oxford-900 pb-5">
        <div>
          <p className="font-mono text-[11px] uppercase tracking-[0.08em] text-crimson-700">
            Office of the Registrar &amp; Platform Governance
          </p>
          <h1 className="mt-1 font-serif text-3xl font-bold tracking-tight text-oxford-900">
            Institutional Directory &amp; Oversight
          </h1>
        </div>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="inline-flex items-center gap-2 rounded-sm bg-oxford-900 px-4 py-2 text-xs font-semibold text-ivory hover:bg-oxford-800"
          >
            <UserPlus className="h-3.5 w-3.5" aria-hidden="true" />
            Provision Account
          </button>
          <button
            type="button"
            className="inline-flex items-center gap-2 rounded-sm border border-ruleDark bg-paper px-4 py-2 text-xs font-semibold text-charcoal hover:bg-parchment"
          >
            <Lock className="h-3.5 w-3.5 text-crimson-700" aria-hidden="true" />
            1 Active Integrity Lock
          </button>
        </div>
      </div>

      {/* Horizontal Editorial Ledger Strip (replaces repetitive KPI card grid) */}
      <section
        aria-label="Registrar figures"
        className="grid grid-cols-2 divide-y divide-rule border border-rule bg-paper sm:grid-cols-4 sm:divide-x sm:divide-y-0"
      >
        <div className="p-4">
          <p className="font-mono text-[11px] uppercase tracking-wider text-ash">Enrolled Students</p>
          <p className="mt-1 font-serif text-2xl font-bold text-oxford-900 tabular-nums">1,420</p>
          <p className="mt-0.5 text-xs text-sage-700">98.4% activated</p>
        </div>
        <div className="p-4">
          <p className="font-mono text-[11px] uppercase tracking-wider text-ash">Faculty Chairs</p>
          <p className="mt-1 font-serif text-2xl font-bold text-oxford-900 tabular-nums">64</p>
          <p className="mt-0.5 text-xs text-graphite">Across 6 departments</p>
        </div>
        <div className="p-4">
          <p className="font-mono text-[11px] uppercase tracking-wider text-ash">Published Courses</p>
          <p className="mt-1 font-serif text-2xl font-bold text-oxford-900 tabular-nums">18</p>
          <p className="mt-0.5 text-xs text-graphite">324 active assessments</p>
        </div>
        <div className="p-4">
          <p className="font-mono text-[11px] uppercase tracking-wider text-ash">Sandbox Evaluators</p>
          <p className="mt-1 font-serif text-2xl font-bold text-oxford-900 tabular-nums">4 / 4</p>
          <p className="mt-0.5 text-xs text-sage-700">Java 21 · Healthy</p>
        </div>
      </section>

      {/* Asymmetric 8 / 4 Editorial Workspace */}
      <div className="grid gap-8 lg:grid-cols-12">
        {/* Left Wide Governance Ledger */}
        <section className="space-y-4 lg:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-rule pb-2">
            <div className="flex gap-1" role="tablist" aria-label="Registrar sections">
              {(
                [
                  ['directory', 'Student & Faculty Registry'],
                  ['courses', 'Course Catalog Governance'],
                  ['assessments', 'Assessment Readiness'],
                ] as const
              ).map(([tabKey, label]) => (
                <button
                  key={tabKey}
                  type="button"
                  role="tab"
                  aria-selected={activeTab === tabKey}
                  onClick={() => setActiveTab(tabKey)}
                  className={`border-b-2 px-3 py-2 text-xs font-semibold transition-colors ${
                    activeTab === tabKey
                      ? 'border-oxford-900 text-oxford-900'
                      : 'border-transparent text-ash hover:text-charcoal'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          {activeTab === 'directory' ? (
            <div className="space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3 bg-parchment/60 p-3 border border-rule">
                <div className="relative flex-1 min-w-[200px]">
                  <Search className="absolute left-3 top-2.5 h-3.5 w-3.5 text-ash" aria-hidden="true" />
                  <input
                    type="search"
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    placeholder="Filter by scholar name or email..."
                    aria-label="Filter users"
                    className="w-full rounded-sm border border-ruleDark bg-paper py-1.5 pl-8 pr-3 text-xs text-charcoal"
                  />
                </div>
                <div className="flex items-center gap-2">
                  <Filter className="h-3.5 w-3.5 text-ash" aria-hidden="true" />
                  {(['ALL', 'FACULTY', 'STUDENT'] as const).map((r) => (
                    <button
                      key={r}
                      type="button"
                      onClick={() => setRoleFilter(r)}
                      className={`rounded-sm border px-2.5 py-1 text-[11px] font-semibold ${
                        roleFilter === r
                          ? 'border-oxford-900 bg-oxford-900 text-ivory'
                          : 'border-rule bg-paper text-graphite hover:bg-parchment'
                      }`}
                    >
                      {r}
                    </button>
                  ))}
                </div>
              </div>

              <div className="overflow-x-auto border border-rule bg-paper">
                <table className="min-w-full divide-y divide-rule text-left text-xs">
                  <thead className="bg-parchment/70 font-mono text-[10px] uppercase tracking-wider text-graphite">
                    <tr>
                      <th className="px-4 py-3 font-semibold">Scholar / ID</th>
                      <th className="px-4 py-3 font-semibold">Department</th>
                      <th className="px-4 py-3 font-semibold">Role</th>
                      <th className="px-4 py-3 font-semibold">Status</th>
                      <th className="px-4 py-3 font-semibold">Last Activity</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-rule/70">
                    {filteredUsers.map((u) => (
                      <tr key={u.id} className="hover:bg-ivory">
                        <td className="px-4 py-3">
                          <p className="font-semibold text-charcoal">{u.name}</p>
                          <p className="font-mono text-[11px] text-ash">
                            {u.id} · {u.email}
                          </p>
                        </td>
                        <td className="px-4 py-3 text-graphite">
                          <p>{u.department}</p>
                          <p className="text-[11px] text-ash">{u.enrolledOrAssigned}</p>
                        </td>
                        <td className="px-4 py-3 font-mono text-[11px] font-medium text-oxford-900">
                          {u.role}
                        </td>
                        <td className="px-4 py-3">
                          <span
                            className={`inline-flex items-center gap-1 rounded-sm border px-2 py-0.5 font-mono text-[10px] font-semibold ${
                              u.status === 'ACTIVE'
                                ? 'border-sage-200 bg-sage-50 text-sage-700'
                                : u.status === 'INVITED'
                                  ? 'border-ochre-200 bg-ochre-50 text-ochre-700'
                                  : 'border-crimson-200 bg-crimson-50 text-crimson-800'
                            }`}
                          >
                            {u.status === 'LOCKED_INTEGRITY' ? (
                              <ShieldAlert className="h-3 w-3" aria-hidden="true" />
                            ) : null}
                            {u.status}
                          </span>
                        </td>
                        <td className="whitespace-nowrap px-4 py-3 text-ash">{u.lastActive}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          ) : activeTab === 'courses' ? (
            <div className="divide-y divide-rule border border-rule bg-paper">
              {COURSE_CATALOG.map((course) => (
                <div key={course.code} className="flex flex-wrap items-center justify-between gap-4 p-4">
                  <div>
                    <p className="font-mono text-[11px] font-semibold text-crimson-700">
                      {course.code} · {course.status}
                    </p>
                    <h2 className="mt-0.5 font-serif text-lg font-semibold text-oxford-900">
                      {course.title}
                    </h2>
                    <p className="text-xs text-graphite">
                      Instructor: {course.instructor} · {course.chapters} Chapters
                    </p>
                  </div>
                  <div className="text-right font-mono text-xs tabular-nums">
                    <p className="font-semibold text-charcoal">{course.enrolled} Enrolled</p>
                    <p className="text-sage-700">{course.passRate}% Chapter Pass Rate</p>
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <div className="space-y-3 border border-rule bg-paper p-5">
              <h2 className="font-serif text-lg font-semibold text-oxford-900">
                Institutional Assessment Verification Policy
              </h2>
              <p className="text-xs leading-relaxed text-graphite">
                All courses enforce sequential chapter progression requiring both conceptual MCQ mastery
                and isolated Java 21 sandbox verification. AI-drafted questions remain quarantined until
                a Department Faculty Chair records explicit sign-off.
              </p>
              <div className="grid gap-3 pt-2 sm:grid-cols-3">
                <div className="border-t-2 border-oxford-900 pt-2">
                  <p className="font-mono text-[10px] uppercase text-ash">Evaluations (24h)</p>
                  <p className="font-serif text-xl font-bold text-oxford-900 tabular-nums">612 Runs</p>
                </div>
                <div className="border-t-2 border-crimson-700 pt-2">
                  <p className="font-mono text-[10px] uppercase text-ash">AI Questions Pending</p>
                  <p className="font-serif text-xl font-bold text-crimson-700 tabular-nums">14 Drafts</p>
                </div>
                <div className="border-t-2 border-sage-700 pt-2">
                  <p className="font-mono text-[10px] uppercase text-ash">Mean Evaluation Time</p>
                  <p className="font-serif text-xl font-bold text-sage-700 tabular-nums">1.42 s</p>
                </div>
              </div>
            </div>
          )}
        </section>

        {/* Right Chancellery Activity & System Health Column */}
        <aside className="space-y-6 lg:col-span-4 lg:border-l lg:border-rule lg:pl-7">
          <div>
            <h2 className="border-b border-rule pb-2 font-serif text-lg font-semibold text-oxford-900">
              Recent Administrative Activity
            </h2>
            <ol className="mt-4 space-y-4">
              {ADMIN_ACTIVITY.map((item, idx) => (
                <li key={idx} className="border-l-2 border-ruleDark pl-3.5">
                  <div className="flex items-center justify-between gap-2 font-mono text-[10px] text-ash">
                    <span className="font-semibold text-oxford-900">{item.event}</span>
                    <span>{item.time}</span>
                  </div>
                  <p className="mt-1 text-xs leading-snug text-charcoal">{item.detail}</p>
                  <p className="mt-0.5 text-[11px] text-ash">{item.actor}</p>
                </li>
              ))}
            </ol>
          </div>

          <div className="border border-rule bg-parchment/50 p-4">
            <div className="flex items-center gap-2 text-xs font-semibold text-oxford-900">
              <Server className="h-4 w-4" aria-hidden="true" />
              System Integrity Ledger
            </div>
            <dl className="mt-3 space-y-2 text-xs">
              <div className="flex justify-between">
                <dt className="text-graphite">PostgreSQL Flyway</dt>
                <dd className="font-mono text-sage-700">V2 Verified</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-graphite">Java 21 Seccomp Pool</dt>
                <dd className="font-mono text-sage-700">4 Workers Ready</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-graphite">Pending Activation Tokens</dt>
                <dd className="font-mono text-ochre-700 tabular-nums">7 Issued</dd>
              </div>
            </dl>
          </div>
        </aside>
      </div>
    </div>
  );
}