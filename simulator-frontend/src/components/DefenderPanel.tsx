import type { RunState } from '../lib/runReducer'
import type { Severity } from '../lib/types'
import { PatchViewer } from './PatchViewer'
import { EmptyState, Icons, Panel, Spinner } from './ui'

const SEVERITY_STYLES: Record<Severity, string> = {
  LOW: 'border-emerald-500/50 bg-emerald-500/15 text-emerald-300',
  MEDIUM: 'border-amber-500/50 bg-amber-500/15 text-amber-300',
  HIGH: 'border-orange-500/60 bg-orange-500/15 text-orange-300',
  CRITICAL: 'border-rose-500/70 bg-rose-500/20 text-rose-300 shadow-lg shadow-rose-900/40',
}

export function DefenderPanel({ state }: { state: RunState }) {
  const { defense, phase, steps } = state
  const analyzing = steps.STEP_DEFENDER_ANALYZING === 'active'

  let body
  if (defense) {
    const heuristic = defense.rootCauseSummary.startsWith('[heuristic]')
    const summary = defense.rootCauseSummary.replace(/^\[heuristic\]\s*/, '')
    body = (
      <div className="space-y-5">
        <div className="flex flex-wrap items-center gap-3">
          <span className={`rounded-md border px-3 py-1 text-sm font-bold tracking-wider ${SEVERITY_STYLES[defense.severity]}`}>
            {defense.severity}
          </span>
          <span className="text-xs text-slate-500">
            Report #{defense.id} · {heuristic ? 'rule-based engine (no OpenAI key)' : 'AI Defender (Principal SRE)'}
          </span>
        </div>

        <div>
          <h3 className="mb-2 text-xs font-semibold uppercase tracking-wider text-slate-500">Root cause</h3>
          <p className="text-sm leading-relaxed text-slate-300">{summary}</p>
        </div>

        <div>
          <h3 className="mb-2 text-xs font-semibold uppercase tracking-wider text-slate-500">Suggested patch</h3>
          <PatchViewer patch={defense.suggestedPatchDiff} />
        </div>
      </div>
    )
  } else if (analyzing) {
    body = (
      <EmptyState icon={<Spinner className="size-8 text-sky-400" />} title="Defender is analyzing the evidence">
        Status-code breakdown, error samples, latency and heap delta are being diagnosed.
      </EmptyState>
    )
  } else if (phase === 'failed') {
    body = (
      <EmptyState icon={Icons.alert('size-10')} title="No diagnosis">
        The run ended before the Defender could analyze it.
      </EmptyState>
    )
  } else {
    body = (
      <EmptyState icon={Icons.shield('size-10')} title="No diagnosis yet">
        After the traffic spike, the Defender agent reports the root cause, a severity and an exact patch.
      </EmptyState>
    )
  }

  return (
    <Panel title="AI Defender Diagnosis" subtitle="Root cause, severity and patch" icon={Icons.shield()}>
      {body}
    </Panel>
  )
}
