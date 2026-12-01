import { Shield } from 'lucide-react';
import { Outlet } from 'react-router-dom';

export function AuthLayout() {
  return (
    <div className="flex min-h-screen flex-col justify-center bg-slate-100 px-4 py-12 sm:px-6">
      <div className="mx-auto w-full max-w-md">
        <div className="mb-6 flex items-center justify-center gap-2.5 text-navy-950">
          <Shield className="h-7 w-7 text-navy-900" aria-hidden="true" />
          <span className="text-lg font-bold tracking-tight">University Assessment Platform</span>
        </div>
        <main className="rounded-2xl border border-slate-200 bg-white p-6 shadow-sm sm:p-8">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
