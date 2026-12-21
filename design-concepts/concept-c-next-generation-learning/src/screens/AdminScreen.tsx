import { useState } from 'react';
import { Lock, Search, UserPlus } from 'lucide-react';
import { PATHWAY_COURSES } from '../data/demoData';

function RingGauge({ percent, label, sub, color }: { percent: number; label: string; sub: string; color: string }) {
  const radius = 26;
  const circumference = 2 * Math.PI * radius;
  const dashOffset = circumference - (percent / 100) * circumference;

  return (
    <div className="flex items-center gap-4 rounded-2xl border border-stroke bg-surface p-4">
      <svg width="68" height="68" viewBox="0 0 68 68" className="shrink-0" aria-hidden="true">
        <circle cx="34" cy="34" r={radius} fill="none" stroke="#E5E7EB" strokeWidth="6" />
        <circle
          cx="34"
          cy="34"
          r={radius}
          fill="none"
          stroke={color}
          strokeWidth="6"
          strokeLinecap="round"
          strokeDasharray={circumference}
          strokeDashoffset={dashOffset}
          transform="rotate(-90 34 34)"
        />
        <text
          x="34"
          y="38"
          textAnchor="middle"
          fontSize="12"
          fontWeight="700"
          fill="#111827"
          fontFamily="Space Grotesk, sans-serif"
        >
          {percent}%
        </text>
      </svg>
      <div>
        <p className="font-display text-sm font-bold text-graphite">{label}</p>
        <p className="mt-0.5 text-xs text-slateText">{sub}</p>
      </div>
    </div>
  );
}

export function AdminScreen() {
  const [tab, setTab] = useState<'users' | 'courses' | 'activity'>('users');
  const [query, setQuery] = useState('');

  const users = [
    { name: 'Dr. Kavita Iyer', email: 'k.iyer@university.edu', role: 'FACULTY', status: 'ACTIVE', course: 'CS-301 · CS-202' },
    { name: 'Ananya Sharma', email: 'a.sharma@student.university.edu', role: 'STUDENT', status: 'ACTIVE', course: '3 Enrolled Courses' },
    { name: 'Rohan Deshmukh', email: 'r.deshmukh@student.university.edu', role: 'STUDENT', status: 'INVITED', course: 'Activation Pending' },
    { name: 'Meera Nair', email: 'm.nair@student.university.edu', role: 'STUDENT', status: 'LOCKED_INTEGRITY', course: 'Under Review' },
  ].filter((u) => !query.trim() || u.name.toLowerCase().includes(query.toLowerCase()) || u.email.toLowerCase().includes(query.toLowerCase()));

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="font-display text-2xl font-bold tracking-tight text-graphite">
            Platform Oversight Hub
          </h1>
          <p className="mt-0.5 text-sm text-slateText">
            Manage institutional identities, active courses, and live Java assessment health.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="inline-flex items-center gap-2 rounded-xl bg-iris-600 px-4 py-2 text-xs font-semibold text-white hover:bg-iris-700"
          >
            <UserPlus className="h-4 w-4" aria-hidden="true" />
            Invite Member
          </button>
          <button
            type="button"
            className="inline-flex items-center gap-2 rounded-xl border border-stroke bg-surface px-4 py-2 text-xs font-semibold text-graphite hover:bg-wash"
          >
            <Lock className="h-4 w-4 text-red-600" aria-hidden="true" />
            1 Integrity Lock
          </button>
        </div>
      </div>

      {/* Unified Visual Ring Summary Band */}
      <div className="grid gap-4 md:grid-cols-3">
        <RingGauge
          percent={98}
          label="Account Activation Rate"
          sub="1,458 of 1,484 accounts active"
          color="#059669"
        />
        <RingGauge
          percent={84}
          label="Course Chapter Readiness"
          sub="18 active courses · Fall 2026"
          color="#4F46E5"
        />
        <RingGauge
          percent={100}
          label="Execution Sandbox Health"
          sub="4/4 Java 21 containers healthy"
          color="#047857"
        />
      </div>

      {/* Pill Filter Bar + Content */}
      <div className="rounded-2xl border border-stroke bg-surface p-5">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-stroke pb-4">
          <div className="flex gap-1.5 rounded-xl bg-wash p-1">
            {(
              [
                ['users', 'Directory & Activation'],
                ['courses', 'Course Oversight'],
                ['activity', 'Recent System Activity'],
              ] as const
            ).map(([k, lbl]) => (
              <button
                key={k}
                type="button"
                onClick={() => setTab(k)}
                className={`rounded-lg px-3.5 py-1.5 text-xs font-semibold ${
                  tab === k ? 'bg-surface text-iris-700 shadow-sm' : 'text-slateText hover:text-graphite'
                }`}
              >
                {lbl}
              </button>
            ))}
          </div>

          {tab === 'users' ? (
            <div className="relative">
              <Search className="absolute left-3 top-2.5 h-3.5 w-3.5 text-mutedText" aria-hidden="true" />
              <input
                type="search"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Search students or faculty..."
                aria-label="Search directory"
                className="rounded-xl border border-strokeStrong bg-alabaster py-1.5 pl-8 pr-3 text-xs text-graphite focus:border-iris-600 focus:bg-surface"
              />
            </div>
          ) : null}
        </div>

        {tab === 'users' ? (
          <div className="mt-4 divide-y divide-stroke">
            {users.map((u) => (
              <div key={u.email} className="flex flex-wrap items-center justify-between gap-3 py-3.5">
                <div>
                  <p className="text-sm font-semibold text-graphite">{u.name}</p>
                  <p className="font-mono text-xs text-mutedText">{u.email}</p>
                </div>
                <div className="flex flex-wrap items-center gap-3 text-xs">
                  <span className="text-slateText">{u.course}</span>
                  <span className="rounded-full bg-wash px-2.5 py-0.5 font-mono text-[11px] font-semibold text-graphite">
                    {u.role}
                  </span>
                  <span
                    className={`rounded-full border px-2.5 py-0.5 font-mono text-[11px] font-semibold ${
                      u.status === 'ACTIVE'
                        ? 'border-mint-200 bg-mint-50 text-mint-700'
                        : u.status === 'INVITED'
                          ? 'border-amberPulse-200 bg-amberPulse-50 text-amberPulse-700'
                          : 'border-red-200 bg-red-50 text-red-700'
                    }`}
                  >
                    {u.status}
                  </span>
                </div>
              </div>
            ))}
          </div>
        ) : tab === 'courses' ? (
          <div className="mt-4 grid gap-4 md:grid-cols-3">
            {PATHWAY_COURSES.map((c) => (
              <div key={c.code} className="rounded-xl border border-stroke bg-alabaster p-4">
                <p className="font-mono text-xs font-semibold text-iris-600">{c.code}</p>
                <h2 className="mt-1 font-display text-base font-bold text-graphite">{c.title}</h2>
                <p className="mt-1 text-xs text-slateText">{c.instructor}</p>
                <p className="mt-3 font-mono text-xs font-semibold text-mint-700">
                  {c.percentComplete}% Cohort Avg Completion
                </p>
              </div>
            ))}
          </div>
        ) : (
          <ul className="mt-4 space-y-3 text-xs">
            <li className="rounded-xl border border-stroke bg-alabaster p-3">
              <strong>USER_CREATED:</strong> Provisioning token generated for Rohan Deshmukh (14m ago)
            </li>
            <li className="rounded-xl border border-stroke bg-alabaster p-3">
              <strong>ACCOUNT_UNLOCKED:</strong> Registrar restored USR-2310 access after review (2h ago)
            </li>
            <li className="rounded-xl border border-stroke bg-alabaster p-3">
              <strong>SANDBOX_TELEMETRY:</strong> 184 Java 21 jobs verified with 0 worker timeouts
            </li>
          </ul>
        )}
      </div>
    </div>
  );
}