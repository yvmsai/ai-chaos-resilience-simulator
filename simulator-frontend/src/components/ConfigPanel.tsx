import { useState, type FormEvent } from 'react'
import type { LaunchConfig } from '../hooks/useChaosRun'
import { api, ApiError } from '../lib/api'
import type { FocusMode } from '../lib/types'
import { Icons, inputClass, Label, Panel, Spinner } from './ui'

const CONCURRENCY_OPTIONS = [10, 25, 50] as const

const FOCUS_MODES: { value: FocusMode; label: string; description: string }[] = [
  { value: 'EDGE_CASE_PAYLOADS', label: 'Edge-case payloads', description: 'Nulls, missing fields, wrong types, malformed JSON' },
  { value: 'MEMORY_STRESS', label: 'Memory stress', description: 'Huge strings, big arrays, unique cache keys' },
  { value: 'TRAFFIC_BURST', label: 'Traffic burst', description: 'Valid requests at high concurrency' },
]

const EMPTY: LaunchConfig = {
  name: '',
  baseUrl: '',
  openApiUrl: '',
  actuatorUrl: '',
  concurrencyLevel: 25,
  focusMode: 'EDGE_CASE_PAYLOADS',
  authHeader: '',
}

export function ConfigPanel({ busy, onLaunch }: { busy: boolean; onLaunch: (config: LaunchConfig) => void }) {
  const [form, setForm] = useState<LaunchConfig>(EMPTY)
  const [loadingPreset, setLoadingPreset] = useState(false)
  const [presetError, setPresetError] = useState<string | null>(null)

  const set = <K extends keyof LaunchConfig>(key: K, value: LaunchConfig[K]) =>
    setForm((f) => ({ ...f, [key]: value }))

  async function loadDemo() {
    setLoadingPreset(true)
    setPresetError(null)
    try {
      const preset = await api.demoPreset()
      setForm((f) => ({ ...f, ...preset }))
    } catch (e) {
      setPresetError(e instanceof ApiError ? e.message : String(e))
    } finally {
      setLoadingPreset(false)
    }
  }

  function submit(e: FormEvent) {
    e.preventDefault()
    onLaunch(form)
  }

  return (
    <Panel title="Target & Chaos Config" subtitle="What to attack, and how hard" icon={Icons.target()}>
      <button
        type="button"
        onClick={loadDemo}
        disabled={loadingPreset || busy}
        className="mb-5 flex w-full items-center justify-center gap-2 rounded-lg border border-sky-500/40 bg-sky-500/10
                   px-4 py-2.5 text-sm font-semibold text-sky-300 transition hover:bg-sky-500/20 disabled:opacity-50"
      >
        {loadingPreset ? <Spinner /> : Icons.sparkle('size-4')}
        Load Demo Victim Service
      </button>
      {presetError && <p className="-mt-3 mb-4 text-xs text-rose-400">{presetError}</p>}

      <form onSubmit={submit} className="space-y-4">
        <fieldset disabled={busy} className="space-y-4">
          <div>
            <Label htmlFor="name">Service Name</Label>
            <input id="name" required maxLength={255} className={inputClass} placeholder="orders-service"
                   value={form.name} onChange={(e) => set('name', e.target.value)} />
          </div>
          <div>
            <Label htmlFor="baseUrl">Base URL</Label>
            <input id="baseUrl" type="url" required className={inputClass} placeholder="http://localhost:8081"
                   value={form.baseUrl} onChange={(e) => set('baseUrl', e.target.value)} />
          </div>
          <div>
            <Label htmlFor="openApiUrl" hint="default {base}/v3/api-docs">OpenAPI Spec URL</Label>
            <input id="openApiUrl" type="url" className={inputClass} placeholder="http://localhost:8081/v3/api-docs"
                   value={form.openApiUrl} onChange={(e) => set('openApiUrl', e.target.value)} />
          </div>
          <div>
            <Label htmlFor="actuatorUrl" hint="default {base}/actuator">Actuator URL</Label>
            <input id="actuatorUrl" type="url" className={inputClass} placeholder="http://localhost:8081/actuator"
                   value={form.actuatorUrl} onChange={(e) => set('actuatorUrl', e.target.value)} />
          </div>

          <div>
            <Label htmlFor="concurrency">Concurrency Level</Label>
            <select id="concurrency" className={inputClass} value={form.concurrencyLevel}
                    onChange={(e) => set('concurrencyLevel', Number(e.target.value))}>
              {CONCURRENCY_OPTIONS.map((n) => (
                <option key={n} value={n}>{n} threads</option>
              ))}
            </select>
          </div>

          <div role="radiogroup" aria-label="Attack Focus Mode">
            <p className="mb-1.5 text-xs font-medium text-slate-400">Attack Focus Mode</p>
            <div className="space-y-2">
              {FOCUS_MODES.map((m) => {
                const selected = form.focusMode === m.value
                return (
                  <label key={m.value}
                         className={`flex cursor-pointer gap-3 rounded-lg border px-3 py-2.5 transition ${
                           selected ? 'border-rose-500/60 bg-rose-500/10' : 'border-slate-800 hover:border-slate-700'}`}>
                    <input type="radio" name="focusMode" value={m.value} checked={selected}
                           onChange={() => set('focusMode', m.value)} className="mt-0.5 accent-rose-500" />
                    <span>
                      <span className="block text-sm font-medium text-slate-200">{m.label}</span>
                      <span className="block text-xs text-slate-500">{m.description}</span>
                      <span className="mt-0.5 block font-mono text-[10px] text-slate-600">{m.value}</span>
                    </span>
                  </label>
                )
              })}
            </div>
          </div>

          <div>
            <Label htmlFor="authHeader" hint="optional">Authorization Header</Label>
            <input id="authHeader" type="password" autoComplete="off" className={inputClass} placeholder="Bearer eyJ…"
                   value={form.authHeader} onChange={(e) => set('authHeader', e.target.value)} />
            <p className="mt-1 text-[11px] text-slate-600">Sent only with attack traffic. Never stored or logged.</p>
          </div>
        </fieldset>

        <button
          type="submit"
          disabled={busy}
          className="flex w-full items-center justify-center gap-2 rounded-lg bg-rose-600 px-4 py-3 text-sm font-bold
                     text-white shadow-lg shadow-rose-900/40 transition hover:bg-rose-500 disabled:cursor-not-allowed
                     disabled:bg-rose-900 disabled:text-rose-300"
        >
          {busy ? <Spinner /> : Icons.bolt('size-4')}
          {busy ? 'Simulation running…' : 'Launch AI Chaos Simulation'}
        </button>
      </form>
    </Panel>
  )
}
