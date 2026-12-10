import type {
  AttackPayload,
  ChaosRun,
  DefenseReport,
  LoadRunReport,
  RunEvent,
  StepType,
  TelemetryDelta,
  TelemetrySnapshot,
} from './types'
import { STEP_TYPES } from './types'

export type StepStatus = 'pending' | 'active' | 'done' | 'failed'
export type Phase = 'idle' | 'launching' | 'streaming' | 'completed' | 'failed'

export interface RunState {
  phase: Phase
  runId: number | null
  error: string | null
  /** Highest SSE sequence applied; replays and auto-reconnects re-send older ones. */
  lastSequence: number
  steps: Record<StepType, StepStatus>
  feed: RunEvent[]
  endpointCount: number | null
  payloads: AttackPayload[]
  telemetryBefore: TelemetrySnapshot | null
  report: LoadRunReport | null
  telemetry: TelemetryDelta | null
  run: ChaosRun | null
  defense: DefenseReport | null
}

const pendingSteps = () =>
  Object.fromEntries(STEP_TYPES.map((s) => [s, 'pending'])) as Record<StepType, StepStatus>

export const initialRunState: RunState = {
  phase: 'idle',
  runId: null,
  error: null,
  lastSequence: 0,
  steps: pendingSteps(),
  feed: [],
  endpointCount: null,
  payloads: [],
  telemetryBefore: null,
  report: null,
  telemetry: null,
  run: null,
  defense: null,
}

export type RunAction =
  | { type: 'launching' }
  | { type: 'launched'; runId: number }
  | { type: 'launchFailed'; error: string }
  | { type: 'event'; event: RunEvent }
  | { type: 'streamLost'; error: string }

/** Pure state machine: every SSE event is folded into the dashboard state here. */
export function runReducer(state: RunState, action: RunAction): RunState {
  switch (action.type) {
    case 'launching':
      return { ...initialRunState, phase: 'launching' }
    case 'launched':
      return { ...state, phase: 'streaming', runId: action.runId }
    case 'launchFailed':
      return { ...state, phase: 'failed', error: action.error }
    case 'streamLost':
      return state.phase === 'streaming' ? { ...state, phase: 'failed', error: action.error } : state
    case 'event':
      return applyEvent(state, action.event)
  }
}

function applyEvent(state: RunState, event: RunEvent): RunState {
  // Ignore events from another run and anything already applied (replay / reconnect).
  if (event.runId !== state.runId || event.sequence <= state.lastSequence) return state

  const steps = { ...state.steps }
  const next: RunState = { ...state, steps, lastSequence: event.sequence, feed: [...state.feed, event] }
  const data = event.data ?? {}

  if (event.type === 'STEP_FAILED') {
    for (const s of STEP_TYPES) if (steps[s] === 'active') steps[s] = 'failed'
    const run = data.run ?? data.details?.run ?? null
    return { ...next, phase: 'failed', run, error: run?.failureReason ?? event.message }
  }

  // Everything before this step is finished; this step is now running.
  const index = STEP_TYPES.indexOf(event.type)
  STEP_TYPES.forEach((s, i) => {
    if (i < index) steps[s] = 'done'
  })
  steps[event.type] = event.type === 'STEP_COMPLETED' ? 'done' : 'active'

  if (data.endpoints) next.endpointCount = data.endpoints.length
  if (data.payloads) next.payloads = data.payloads
  if (data.telemetryBefore) next.telemetryBefore = data.telemetryBefore
  if (data.report) next.report = data.report
  if (data.telemetry) next.telemetry = data.telemetry
  if (data.run) next.run = data.run
  if (data.defenseReport) next.defense = data.defenseReport
  if (data.details) {
    next.run = data.details.run
    next.defense = data.details.defenseReport
  }
  if (event.type === 'STEP_COMPLETED') next.phase = 'completed'
  return next
}
