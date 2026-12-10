#!/bin/sh
# Runs from the nginx image's /docker-entrypoint.d before nginx starts.
# Writes /config.js so one built image can point at any backend: Vite inlines
# import.meta.env at build time, but window.__APP_CONFIG__ is read at page load.
set -eu

API_BASE_URL="${VITE_API_BASE_URL:-http://localhost:8080}"

# Accept only an http(s) origin/path; refuse quotes, backslashes or spaces that could
# break out of the JS string literal below.
case "$API_BASE_URL" in
  http://*|https://*) ;;
  *) echo "VITE_API_BASE_URL must start with http:// or https:// (got '$API_BASE_URL')" >&2; exit 1 ;;
esac
case "$API_BASE_URL" in
  *[\"\'\\\<\>\ ]*) echo "VITE_API_BASE_URL contains invalid characters" >&2; exit 1 ;;
esac

cat > /usr/share/nginx/html/config.js <<JS
window.__APP_CONFIG__ = { apiBaseUrl: "${API_BASE_URL}" }
JS
echo "runtime-config: apiBaseUrl=${API_BASE_URL}"
