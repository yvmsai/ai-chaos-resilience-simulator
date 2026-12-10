# syntax=docker/dockerfile:1
# Observability dashboard: Vite build -> static files served by nginx.

# ---- Stage 1: build static assets ----
FROM node:20-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# No VITE_API_BASE_URL here: the URL is injected at container start (see below).
RUN npm run build

# ---- Stage 2: nginx ----
FROM nginx:alpine
# Templates in /etc/nginx/templates are envsubst-ed into conf.d at startup.
ENV PORT=80 \
    NGINX_ENVSUBST_FILTER=^PORT$ \
    VITE_API_BASE_URL=http://localhost:8080
COPY docker/default.conf.template /etc/nginx/templates/default.conf.template
# Scripts in /docker-entrypoint.d run before nginx: this one writes /config.js.
COPY docker/40-runtime-config.sh /docker-entrypoint.d/40-runtime-config.sh
COPY --from=build /app/dist /usr/share/nginx/html
RUN rm -f /etc/nginx/conf.d/default.conf \
 && chmod +x /docker-entrypoint.d/40-runtime-config.sh
EXPOSE 80
HEALTHCHECK --interval=10s --timeout=3s --retries=3 \
  CMD wget -qO /dev/null "http://127.0.0.1:${PORT}/healthz" || exit 1
