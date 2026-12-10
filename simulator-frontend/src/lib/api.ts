import type {
  ChaosRunDetails,
  DemoPreset,
  FocusMode,
  StartChaosResponse,
  TargetService,
} from './types'

declare global {
  interface Window {
    /** Written by /config.js; in Docker, generated from VITE_API_BASE_URL at container start. */
    __APP_CONFIG__?: { apiBaseUrl?: string }
  }
}

/**
 * Backend origin. Runtime config (/config.js) wins so one Docker image can target any
 * backend; otherwise the value Vite inlined at build time, then the local default.
 */
export const API_BASE_URL = (
  window.__APP_CONFIG__?.apiBaseUrl ||
  import.meta.env.VITE_API_BASE_URL ||
  'http://localhost:8080'
).replace(/\/+$/, '')

/** Error carrying the backend's RFC 7807 ProblemDetail fields. */
export class ApiError extends Error {
  readonly status: number
  readonly fieldErrors: Record<string, string>

  constructor(status: number, message: string, fieldErrors: Record<string, string> = {}) {
    super(message)
    this.status = status
    this.fieldErrors = fieldErrors
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response
  try {
    res = await fetch(API_BASE_URL + path, {
      ...init,
      headers: { 'Content-Type': 'application/json', Accept: 'application/json', ...init?.headers },
    })
  } catch {
    throw new ApiError(0, `Cannot reach the simulator backend at ${API_BASE_URL}. Is it running?`)
  }
  if (!res.ok) {
    const problem = await res.json().catch(() => ({}))
    const fields: Record<string, string> = problem.errors ?? {}
    const detail = problem.detail ?? problem.title ?? `HTTP ${res.status}`
    const fieldText = Object.entries(fields).map(([k, v]) => `${k}: ${v}`).join('; ')
    throw new ApiError(res.status, fieldText ? `${detail} (${fieldText})` : detail, fields)
  }
  return res.json() as Promise<T>
}

export const api = {
  demoPreset: () => request<DemoPreset>('/api/services/demo-preset'),
  listServices: () => request<TargetService[]>('/api/services'),
  registerService: (body: { name: string; baseUrl: string; openApiUrl?: string; actuatorUrl?: string }) =>
    request<TargetService>('/api/services', { method: 'POST', body: JSON.stringify(body) }),
  startRun: (body: {
    serviceId: number
    focusMode: FocusMode
    concurrencyLevel: number
    authHeader?: string
  }) => request<StartChaosResponse>('/api/chaos/run', { method: 'POST', body: JSON.stringify(body) }),
  runDetails: (runId: number) => request<ChaosRunDetails>(`/api/chaos/runs/${runId}`),
  streamUrl: (runId: number) => `${API_BASE_URL}/api/chaos/stream/${runId}`,
}

const trim = (url: string) => url.trim().replace(/\/+$/, '')

/**
 * Returns the id of a registered service with exactly these settings, registering it if
 * none exists, so repeated launches don't pile up duplicate rows.
 */
export async function resolveService(form: {
  name: string
  baseUrl: string
  openApiUrl: string
  actuatorUrl: string
}): Promise<number> {
  const base = trim(form.baseUrl)
  // Same defaults the backend applies when the optional URLs are left blank.
  const openApi = trim(form.openApiUrl) || `${base}/v3/api-docs`
  const actuator = trim(form.actuatorUrl) || `${base}/actuator`
  const existing = (await api.listServices()).find(
    (s) =>
      s.name === form.name.trim() &&
      trim(s.baseUrl) === base &&
      trim(s.openApiUrl) === openApi &&
      trim(s.actuatorUrl ?? '') === actuator,
  )
  if (existing) return existing.id
  const created = await api.registerService({
    name: form.name.trim(),
    baseUrl: base,
    openApiUrl: openApi,
    actuatorUrl: actuator,
  })
  return created.id
}
