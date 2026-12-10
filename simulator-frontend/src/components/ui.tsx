import type { ReactNode } from 'react'

export function Panel({ title, subtitle, icon, children, className = '' }: {
  title: string
  subtitle?: ReactNode
  icon: ReactNode
  children: ReactNode
  className?: string
}) {
  return (
    <section className={`flex min-h-0 flex-col rounded-xl border border-slate-800 bg-slate-900/60 ${className}`}>
      <header className="flex items-center gap-3 border-b border-slate-800 px-5 py-3.5">
        <span className="text-slate-400">{icon}</span>
        <div className="min-w-0">
          <h2 className="text-sm font-semibold tracking-wide text-slate-100">{title}</h2>
          {subtitle && <p className="truncate text-xs text-slate-500">{subtitle}</p>}
        </div>
      </header>
      <div className="scroll-thin min-h-0 flex-1 overflow-y-auto p-5">{children}</div>
    </section>
  )
}

export function Label({ htmlFor, children, hint }: { htmlFor: string; children: ReactNode; hint?: string }) {
  return (
    <label htmlFor={htmlFor} className="mb-1.5 flex items-baseline justify-between text-xs font-medium text-slate-400">
      <span>{children}</span>
      {hint && <span className="font-normal text-slate-600">{hint}</span>}
    </label>
  )
}

export const inputClass =
  'w-full rounded-md border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 placeholder:text-slate-600 ' +
  'focus:border-sky-500 focus:outline-none focus:ring-1 focus:ring-sky-500 disabled:opacity-50'

export function Spinner({ className = 'size-4' }: { className?: string }) {
  return (
    <svg className={`animate-spin ${className}`} viewBox="0 0 24 24" fill="none" aria-hidden>
      <circle cx="12" cy="12" r="10" stroke="currentColor" strokeOpacity="0.25" strokeWidth="3" />
      <path d="M22 12a10 10 0 0 0-10-10" stroke="currentColor" strokeWidth="3" strokeLinecap="round" />
    </svg>
  )
}

export function EmptyState({ icon, title, children }: { icon: ReactNode; title: string; children?: ReactNode }) {
  return (
    <div className="flex h-full min-h-48 flex-col items-center justify-center gap-2 text-center">
      <div className="text-slate-700">{icon}</div>
      <p className="text-sm font-medium text-slate-400">{title}</p>
      {children && <p className="max-w-xs text-xs text-slate-600">{children}</p>}
    </div>
  )
}

const svg = (d: string, className = 'size-5') => (
  <svg className={className} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75"
       strokeLinecap="round" strokeLinejoin="round" aria-hidden>
    <path d={d} />
  </svg>
)

export const Icons = {
  target: (c?: string) => svg('M12 2v4M12 18v4M2 12h4M18 12h4M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z', c),
  bolt: (c?: string) => svg('M13 2 4 14h7l-1 8 9-12h-7z', c),
  shield: (c?: string) => svg('M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6z M9 12l2 2 4-4', c),
  sparkle: (c?: string) => svg('M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2 2M16 16l2 2M6 18l2-2M16 8l2-2', c),
  copy: (c?: string) => svg('M9 9h10v12H9z M5 15V3h10', c),
  check: (c?: string) => svg('M5 12l5 5L20 7', c),
  x: (c?: string) => svg('M6 6l12 12M18 6 6 18', c),
  alert: (c?: string) => svg('M12 9v4M12 17h.01M10.3 3.9 2 18a2 2 0 0 0 1.7 3h16.6a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z', c),
}
