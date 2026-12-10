# simulator-frontend

React + TypeScript + Vite + Tailwind CSS dashboard for the chaos simulator.

```bash
npm install
VITE_API_BASE_URL=http://localhost:8080 npm run dev   # http://localhost:5173
npm run build                                          # static files in dist/
```

| Variable | Default | Notes |
|---|---|---|
| `VITE_API_BASE_URL` | `http://localhost:8080` | simulator-backend origin; inlined at **build** time |
| `PORT` | `5173` | dev server port |

The backend must allow this origin via `ALLOWED_ORIGINS` (default `*`).

Panels: target & chaos config (left), live SSE battle feed and metrics (center),
Defender diagnosis and patch (right). Live progress comes from
`GET /api/chaos/stream/{runId}` through the browser's `EventSource`, see
`src/hooks/useChaosRun.ts`.
