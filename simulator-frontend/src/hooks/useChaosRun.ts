import { useCallback, useEffect, useReducer } from 'react'
import { api, ApiError, resolveService } from '../lib/api'
import { initialRunState, runReducer } from '../lib/runReducer'
import type { FocusMode, RunEvent } from '../lib/types'
import { ALL_EVENT_TYPES } from '../lib/types'

export interface LaunchConfig {
  name: string
  baseUrl: string
  openApiUrl: string
  actuatorUrl: string
  concurrencyLevel: number
  focusMode: FocusMode
  authHeader: string
}

/**
 * Starts chaos runs and follows them over Server-Sent Events.
 *
 * launch(): resolve/register the target → POST /api/chaos/run → runId.
 * The effect below then opens an EventSource on /api/chaos/stream/{runId}.
 */
export function useChaosRun() {
  const [state, dispatch] = useReducer(runReducer, initialRunState)
  const { runId, phase } = state
  const streaming = phase === 'streaming'

  const launch = useCallback(async (config: LaunchConfig) => {
    dispatch({ type: 'launching' })
    try {
      const serviceId = await resolveService(config)
      const started = await api.startRun({
        serviceId,
        focusMode: config.focusMode,
        concurrencyLevel: config.concurrencyLevel,
        // Sent once in the POST body (EventSource can't carry headers); the backend uses it
        // only on attack traffic and never stores it.
        authHeader: config.authHeader.trim() || undefined,
      })
      dispatch({ type: 'launched', runId: started.runId })
    } catch (e) {
      dispatch({ type: 'launchFailed', error: e instanceof ApiError ? e.message : String(e) })
    }
  }, [])

  useEffect(() => {
    if (runId === null || !streaming) return

    // One long-lived GET with Accept: text/event-stream. Spring's SseEmitter keeps the
    // response open and writes "id / event / data" frames as each step happens.
    const source = new EventSource(api.streamUrl(runId))

    const onEvent = (e: MessageEvent<string>) => {
      const event = JSON.parse(e.data) as RunEvent
      dispatch({ type: 'event', event })
      // The server completes the stream after a terminal event; EventSource would treat that
      // as a dropped connection and reconnect (replaying everything), so close it ourselves.
      if (event.type === 'STEP_COMPLETED' || event.type === 'STEP_FAILED') source.close()
    }

    // Frames carry "event: STEP_…", so they're delivered to listeners for that name only;
    // onmessage would only see unnamed frames and would never fire here.
    for (const type of ALL_EVENT_TYPES) source.addEventListener(type, onEvent)

    source.onerror = () => {
      // CONNECTING: the browser is auto-reconnecting (network blip); the reducer drops
      // replayed duplicates by sequence. CLOSED: it gave up (e.g. 404 / backend down).
      if (source.readyState === EventSource.CLOSED) {
        dispatch({ type: 'streamLost', error: `Lost the live stream for run ${runId}.` })
      }
    }

    // Unmount, a new run, or StrictMode's dev double-mount: always release the connection.
    return () => source.close()
  }, [runId, streaming])

  return { state, launch }
}
