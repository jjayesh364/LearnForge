import { useState } from 'react';
import { Activity, AlertTriangle, CheckSquare, Filter, Plus, ShieldAlert, Square } from 'lucide-react';
import { ACCOUNTS, DEPT_METRICS } from '../data/demoData';

export function AdminScreen() {
  const [selectedIds, setSelectedIds] = useState<string[]>(['U-4088']);
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ACTIVE' | 'INVITED' | 'LOCKED_INTEGRITY'>('ALL');
  const [drawerTab, setDrawerTab] = useState<'audit' | 'system'>('audit');

  const rows = ACCOUNTS.filter((a) => statusFilter === 'ALL' || a.status === statusFilter);

  const toggleRow = (id: string) => {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  return (
    <div className="space-y-4">
      {/* Operational Command Header */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded border border-steel bg-surface px-4 py-3">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-base font-bold text-ink">Platform Operations &amp; Identity Governance</h1>
            <span className="rounded bg-tealOps-50 px-2 py-0.5 font-mono text-[10px] font-semibold text-tealOps-700">
              ALL WORKERS ONLINE
            </span>
          </div>
          <p className="text-xs text-inkSub">
            Manage 1,484 institutional accounts, 18 active courses, and live sandbox assessment telemetry.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="inline-flex items-center gap-1.5 rounded bg-enterprise-700 px-3 py-1.5 text-xs font-semibold text-white hover:bg-enterprise-800"
          >
            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
            Provision Account
          </button>
          <button
            type="button"
            className="inline-flex items-center gap-1.5 rounded border border-steelStrong bg-surface px-3 py-1.5 text-xs font-semibold text-ink hover:bg-tint"
          >
            <ShieldAlert className="h-3.5 w-3.5 text-red-700" aria-hidden="true" />
            Review 1 Integrity Lock
          </button>
        </div>
      </div>

      {/* Top Split: Course Assessment Throughput SVG Chart + Department Breakdown */}
      <div className="grid gap-4 lg:grid-cols-12">
        <section className="rounded border border-steel bg-surface p-4 lg:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-steel pb-2.5">
            <div>
              <h2 className="text-xs font-bold uppercase tracking-wider text-ink">
                Department Course Enrollment vs. Dual-Gate Pass Rate
              </h2>
              <p className="text-[11px] text-inkMuted">
                Combined MCQ + Java 21 execution clearance across Fall 2026 cohorts
              </p>
            </div>
            <div className="flex items-center gap-4 font-mono text-[10px]">
              <span className="inline-flex items-center gap-1.5 text-inkSub">
                <span className="h-2.5 w-2.5 rounded-sm bg-enterprise-600" /> Enrolled Seats
              </span>
              <span className="inline-flex items-center gap-1.5 text-inkSub">
                <span className="h-2.5 w-2.5 rounded-sm bg-tealOps-700" /> Pass Rate (%)
              </span>
            </div>
          </div>

          <div className="mt-4 grid gap-4 sm:grid-cols-12 sm:items-center">
            <div className="sm:col-span-7">
              <svg
                viewBox="0 0 420 155"
                role="img"
                aria-label="Course enrollment and pass rate bar chart"
                className="w-full"
              >
                {[30, 65, 100, 135].map((y) => (
                  <line key={y} x1="25" y1={y} x2="410" y2={y} stroke="#EAEEF3" strokeWidth="1" />
                ))}
                {DEPT_METRICS.map((d, idx) => {
                  const x = 42 + idx * 94;
                  const enrolledH = Math.round((d.enrolled / 180) * 105);
                  const passH = Math.round((d.passedRate / 100) * 105);
                  return (
                    <g key={d.dept}>
                      <rect
                        x={x}
                        y={135 - enrolledH}
                        width="24"
                        height={enrolledH}
                        rx="2"
                        fill="#1D4ED8"
                      />
                      <rect
                        x={x + 28}
                        y={135 - passH}
                        width="24"
                        height={passH}
                        rx="2"
                        fill="#0F766E"
                      />
                      <text
                        x={x + 26}
                        y="149"
                        textAnchor="middle"
                        fontSize="10"
                        fill="#475569"
                        fontFamily="IBM Plex Mono, monospace"
                      >
                        {d.dept.split(' ')[0]}
                      </text>
                    </g>
                  );
                })}
              </svg>
            </div>

            <div className="space-y-2 border-t border-steel pt-3 sm:col-span-5 sm:border-l sm:border-t-0 sm:pl-4 sm:pt-0">
              {DEPT_METRICS.map((d) => (
                <div key={d.dept} className="flex items-center justify-between text-xs">
                  <span className="font-medium text-ink">{d.dept}</span>
                  <span className="font-mono text-[11px] text-inkSub tabular-nums">
                    {d.enrolled} seats · <strong className="text-tealOps-700">{d.passedRate}%</strong>
                  </span>
                </div>
              ))}
            </div>
          </div>
        </section>

        {/* System Health & Queue Inspection Panel */}
        <aside className="flex flex-col justify-between rounded border border-steel bg-surface p-4 lg:col-span-4">
          <div>
            <div className="flex items-center justify-between border-b border-steel pb-2">
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setDrawerTab('audit')}
                  className={`rounded px-2 py-1 text-[11px] font-semibold ${
                    drawerTab === 'audit' ? 'bg-enterprise-50 text-enterprise-700' : 'text-inkMuted'
                  }`}
                >
                  Activity Feed
                </button>
                <button
                  type="button"
                  onClick={() => setDrawerTab('system')}
                  className={`rounded px-2 py-1 text-[11px] font-semibold ${
                    drawerTab === 'system' ? 'bg-enterprise-50 text-enterprise-700' : 'text-inkMuted'
                  }`}
                >
                  System Metrics
                </button>
              </div>
              <Activity className="h-3.5 w-3.5 text-tealOps-700" aria-hidden="true" />
            </div>

            {drawerTab === 'audit' ? (
              <ul className="mt-3 space-y-2.5 text-xs">
                <li className="border-l-2 border-enterprise-600 pl-2.5">
                  <p className="font-mono text-[10px] font-semibold text-ink">USER_CREATED · 14m ago</p>
                  <p className="text-inkSub">Activation token issued for r.deshmukh</p>
                </li>
                <li className="border-l-2 border-red-600 pl-2.5">
                  <p className="font-mono text-[10px] font-semibold text-red-700">ACCOUNT_LOCKED · 2h ago</p>
                  <p className="text-inkSub">m.nair flagged by integrity policy</p>
                </li>
                <li className="border-l-2 border-tealOps-700 pl-2.5">
                  <p className="font-mono text-[10px] font-semibold text-tealOps-700">QUEUE_DRAIN · 3h ago</p>
                  <p className="text-inkSub">127 Java 21 jobs verified, 0 dead-letter</p>
                </li>
              </ul>
            ) : (
              <dl className="mt-3 space-y-2 text-xs">
                <div className="flex justify-between">
                  <dt className="text-inkSub">PostgreSQL Migration</dt>
                  <dd className="font-mono font-semibold text-tealOps-700">V2 Validated</dd>
                </div>
                <div className="flex justify-between">
                  <dt className="text-inkSub">Worker Pool Latency</dt>
                  <dd className="font-mono text-ink tabular-nums">1,380 ms p95</dd>
                </div>
                <div className="flex justify-between">
                  <dt className="text-inkSub">Dead-Letter Jobs</dt>
                  <dd className="font-mono text-ink tabular-nums">0</dd>
                </div>
              </dl>
            )}
          </div>

          <div className="mt-4 flex items-center gap-2 rounded border border-amber-200 bg-amber-50 px-3 py-2 text-[11px] text-amber-900">
            <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <span>3 invited users await first-time token activation.</span>
          </div>
        </aside>
      </div>

      {/* High-Density Governance Table */}
      <section className="rounded border border-steel bg-surface">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-steel px-4 py-2.5">
          <div className="flex items-center gap-2">
            <h2 className="text-xs font-bold uppercase tracking-wider text-ink">
              Accounts, Activation &amp; Course Assignment Directory
            </h2>
            {selectedIds.length > 0 ? (
              <span className="rounded bg-enterprise-50 px-2 py-0.5 font-mono text-[10px] font-semibold text-enterprise-700">
                {selectedIds.length} Selected
              </span>
            ) : null}
          </div>

          <div className="flex flex-wrap items-center gap-1.5">
            <Filter className="h-3.5 w-3.5 text-inkMuted" aria-hidden="true" />
            {(['ALL', 'ACTIVE', 'INVITED', 'LOCKED_INTEGRITY'] as const).map((st) => (
              <button
                key={st}
                type="button"
                onClick={() => setStatusFilter(st)}
                className={`rounded border px-2.5 py-1 font-mono text-[10px] font-semibold ${
                  statusFilter === st
                    ? 'border-enterprise-700 bg-enterprise-700 text-white'
                    : 'border-steel bg-mist text-inkSub hover:bg-tint'
                }`}
              >
                {st}
              </button>
            ))}
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-steel text-left text-xs">
            <thead className="bg-mist font-mono text-[10px] uppercase tracking-wider text-inkSub">
              <tr>
                <th className="w-8 px-3 py-2.5">Select</th>
                <th className="px-3 py-2.5">ID / Account</th>
                <th className="px-3 py-2.5">Role</th>
                <th className="px-3 py-2.5">Status</th>
                <th className="px-3 py-2.5">Courses</th>
                <th className="px-3 py-2.5">Security State</th>
                <th className="px-3 py-2.5 text-right">Updated</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-steel/70">
              {rows.map((u) => {
                const checked = selectedIds.includes(u.id);
                return (
                  <tr key={u.id} className="hover:bg-tint/40">
                    <td className="px-3 py-2.5">
                      <button
                        type="button"
                        aria-label={`Select ${u.name}`}
                        onClick={() => toggleRow(u.id)}
                        className="text-enterprise-700"
                      >
                        {checked ? <CheckSquare className="h-4 w-4" /> : <Square className="h-4 w-4 text-inkMuted" />}
                      </button>
                    </td>
                    <td className="px-3 py-2.5">
                      <p className="font-semibold text-ink">{u.name}</p>
                      <p className="font-mono text-[11px] text-inkMuted">
                        {u.id} · {u.email}
                      </p>
                    </td>
                    <td className="px-3 py-2.5 font-mono text-[11px] font-semibold text-ink">
                      {u.role}
                    </td>
                    <td className="px-3 py-2.5">
                      <span
                        className={`inline-flex rounded border px-2 py-0.5 font-mono text-[10px] font-semibold ${
                          u.status === 'ACTIVE'
                            ? 'border-tealOps-200 bg-tealOps-50 text-tealOps-700'
                            : u.status === 'INVITED'
                              ? 'border-amber-200 bg-amber-50 text-amber-800'
                              : 'border-red-200 bg-red-50 text-red-700'
                        }`}
                      >
                        {u.status}
                      </span>
                    </td>
                    <td className="px-3 py-2.5 font-mono text-[11px] text-inkSub">{u.courses}</td>
                    <td className="px-3 py-2.5 text-inkSub">{u.mfaOrToken}</td>
                    <td className="px-3 py-2.5 text-right font-mono text-[11px] text-inkMuted tabular-nums">
                      {u.updatedAt}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}