import { useMemo, useRef, useState } from 'react'
import { Icons } from './ui'

type LineKind = 'add' | 'del' | 'hunk' | 'file' | 'comment' | 'yaml-key' | 'plain'

const LINE_STYLES: Record<LineKind, string> = {
  add: 'bg-emerald-500/10 text-emerald-300',
  del: 'bg-rose-500/10 text-rose-300',
  hunk: 'text-violet-300',
  file: 'text-sky-300 font-semibold',
  comment: 'text-slate-500 italic',
  'yaml-key': 'text-amber-200',
  plain: 'text-slate-300',
}

/** Unified-diff aware line classification; enough styling for Java diffs and Resilience4j YAML. */
function classify(line: string): LineKind {
  if (line.startsWith('+++') || line.startsWith('---')) return 'file'
  if (line.startsWith('@@')) return 'hunk'
  if (line.startsWith('+')) return 'add'
  if (line.startsWith('-')) return 'del'
  if (/^\s*(#|\/\/)/.test(line)) return 'comment'
  if (/^\s*[\w.-]+:\s*\S*$/.test(line)) return 'yaml-key'
  return 'plain'
}

/** execCommand fallback: works where the async Clipboard API is missing or denied. */
function legacyCopy(text: string): boolean {
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.position = 'fixed'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  try {
    return document.execCommand('copy')
  } finally {
    area.remove()
  }
}

async function copyText(text: string): Promise<boolean> {
  // The Clipboard API needs a secure context (https / localhost) and can still be denied by
  // permissions policy (e.g. embedded browsers), so fall back instead of failing outright.
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text)
      return true
    } catch {
      /* denied: try the legacy path */
    }
  }
  return legacyCopy(text)
}

export function PatchViewer({ patch }: { patch: string }) {
  const [copied, setCopied] = useState<'idle' | 'ok' | 'error'>('idle')
  const lines = useMemo(() => patch.replace(/\n+$/, '').split('\n').map((l) => ({ l, kind: classify(l) })), [patch])

  const codeRef = useRef<HTMLElement>(null)

  async function copy() {
    const ok = await copyText(patch)
    setCopied(ok ? 'ok' : 'error')
    if (!ok && codeRef.current) {
      // Last resort: select the patch so the user can press Cmd/Ctrl+C.
      window.getSelection()?.selectAllChildren(codeRef.current)
    }
    setTimeout(() => setCopied('idle'), 2500)
  }

  return (
    <div className="overflow-hidden rounded-lg border border-slate-800 bg-slate-950">
      <div className="flex items-center justify-between border-b border-slate-800 bg-slate-900/80 px-3 py-2">
        <span className="font-mono text-[11px] text-slate-500">suggested.patch · {lines.length} lines</span>
        <button type="button" onClick={copy}
                className={`flex items-center gap-1.5 rounded-md border px-2.5 py-1 text-xs font-medium transition ${
                  copied === 'ok' ? 'border-emerald-500/50 text-emerald-300'
                    : copied === 'error' ? 'border-rose-500/50 text-rose-300'
                    : 'border-slate-700 text-slate-300 hover:border-slate-500 hover:text-white'}`}>
          {copied === 'ok' ? Icons.check('size-3.5') : Icons.copy('size-3.5')}
          {copied === 'ok' ? 'Copied!' : copied === 'error' ? 'Press ⌘/Ctrl+C' : 'Copy Patch'}
        </button>
      </div>
      <pre className="scroll-thin max-h-[60vh] overflow-auto py-2 font-mono text-[12px] leading-5">
        <code ref={codeRef}>
          {lines.map(({ l, kind }, i) => (
            <div key={i} className={`flex ${LINE_STYLES[kind]}`}>
              <span className="w-10 shrink-0 select-none pr-3 text-right text-slate-700">{i + 1}</span>
              <span className="whitespace-pre pr-4">{l || ' '}</span>
            </div>
          ))}
        </code>
      </pre>
    </div>
  )
}
