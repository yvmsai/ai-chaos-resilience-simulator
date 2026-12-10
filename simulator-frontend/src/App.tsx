import { BattlePanel } from './components/BattlePanel'
import { ConfigPanel } from './components/ConfigPanel'
import { DefenderPanel } from './components/DefenderPanel'
import { Icons } from './components/ui'
import { useChaosRun } from './hooks/useChaosRun'
import { API_BASE_URL } from './lib/api'

const PHASE_LABEL = {
  idle: { text: 'Idle', dot: 'bg-slate-500' },
  launching: { text: 'Launching', dot: 'bg-sky-400 animate-pulse' },
  streaming: { text: 'Live', dot: 'bg-rose-500 animate-pulse' },
  completed: { text: 'Completed', dot: 'bg-emerald-400' },
  failed: { text: 'Failed', dot: 'bg-rose-500' },
} as const

export default function App() {
  const { state, launch } = useChaosRun()
  const busy = state.phase === 'launching' || state.phase === 'streaming'
  const phase = PHASE_LABEL[state.phase]

  return (
    <div className="flex min-h-screen flex-col lg:h-screen">
      <header className="flex items-center justify-between border-b border-slate-800 bg-slate-950/80 px-6 py-3">
        <div className="flex items-center gap-3">
          <span className="grid size-8 place-items-center rounded-lg bg-rose-600/20 text-rose-400">{Icons.bolt('size-4')}</span>
          <div>
            <h1 className="text-sm font-bold text-slate-100">AI Chaos &amp; Resilience Simulator</h1>
            <p className="text-[11px] text-slate-500">Attacker vs Defender · SRE observability dashboard</p>
          </div>
        </div>
        <div className="flex items-center gap-4 text-xs">
          <span className="hidden font-mono text-slate-600 md:inline">{API_BASE_URL}</span>
          <span className="flex items-center gap-2 rounded-full border border-slate-800 px-3 py-1 text-slate-300">
            <span className={`size-2 rounded-full ${phase.dot}`} />
            {phase.text}
            {state.runId !== null && <span className="text-slate-500">· run #{state.runId}</span>}
          </span>
        </div>
      </header>

      <main className="grid min-h-0 flex-1 gap-4 p-4 lg:grid-cols-[340px_minmax(0,1fr)_minmax(0,1fr)]">
        <ConfigPanel busy={busy} onLaunch={launch} />
        <BattlePanel state={state} />
        <DefenderPanel state={state} />
      </main>
    </div>
  )
}
