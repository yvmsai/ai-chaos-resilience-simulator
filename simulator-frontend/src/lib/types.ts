// Mirrors of the simulator-backend JSON contracts (Java records → JSON via Jackson).

export type FocusMode = 'EDGE_CASE_PAYLOADS' | 'MEMORY_STRESS' | 'TRAFFIC_BURST' | 'MIXED'
export type Severity = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL'
export type RunStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED'

export const STEP_TYPES = [
  'STEP_PARSING_OPENAPI',
  'STEP_ATTACKER_GENERATING',
  'STEP_EXECUTING_SPIKE',
  'STEP_DEFENDER_ANALYZING',
  'STEP_COMPLETED',
] as const
export type StepType = (typeof STEP_TYPES)[number]
export type RunEventType = StepType | 'STEP_FAILED'
export const ALL_EVENT_TYPES: RunEventType[] = [...STEP_TYPES, 'STEP_FAILED']

export interface DemoPreset {
  name: string
  baseUrl: string
  openApiUrl: string
  actuatorUrl: string
}

export interface TargetService extends DemoPreset {
  id: number
  createdAt: string
}

export interface StartChaosResponse {
  runId: number
  status: RunStatus
  streamUrl: string
  detailsUrl: string
}

export interface AttackPayload {
  endpoint: string
  method: string
  jsonBody: string | null
  attackCategory: string
  reasoning: string
}

export type Outcome = 'SUCCESS' | 'REJECTED' | 'SERVER_ERROR' | 'TIMEOUT' | 'CONNECTION_ERROR' | 'INVALID_REQUEST'

export interface AttackResult {
  endpoint: string
  method: string
  attackCategory: string
  outcome: Outcome
  statusCode: number
  latencyMs: number
  errorMessage: string | null
}

export interface LoadRunReport {
  concurrencyLevel: number
  totalRequests: number
  failedRequests: number
  rejectedRequests: number
  peakLatencyMs: number
  p50LatencyMs: number
  p95LatencyMs: number
  wallClockMs: number
  outcomeCounts: Partial<Record<Outcome, number>>
  statusCodeCounts: Record<string, number>
  sampleFailures: AttackResult[]
}

export interface TelemetrySnapshot {
  healthStatus: string
  heapUsedMb: number | null
  capturedAt: string
}

export interface TelemetryDelta {
  before: TelemetrySnapshot
  after: TelemetrySnapshot
  heapDeltaMb: number | null
}

export interface ChaosRun {
  id: number
  targetServiceId: number
  status: RunStatus
  focusMode: FocusMode
  concurrencyLevel: number
  totalRequests: number
  failedRequests: number
  peakLatencyMs: number
  memoryDeltaMb: number
  failureReason: string | null
  createdAt: string
}

export interface DefenseReport {
  id: number
  chaosRunId: number
  rootCauseSummary: string
  severity: Severity
  suggestedPatchDiff: string
  createdAt: string
}

export interface ChaosRunDetails {
  run: ChaosRun
  defenseReport: DefenseReport | null
}

/** One SSE frame's `data:` payload (RunEvent record). `data` depends on the step. */
export interface RunEvent {
  runId: number
  sequence: number
  type: RunEventType
  message: string
  timestamp: string
  data: StepData | null
}

export interface StepData {
  endpoints?: { path: string; method: string }[]
  payloads?: AttackPayload[]
  telemetryBefore?: TelemetrySnapshot
  report?: LoadRunReport
  telemetry?: TelemetryDelta
  run?: ChaosRun
  defenseReport?: DefenseReport
  details?: ChaosRunDetails
}
