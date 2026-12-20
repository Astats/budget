# Edge image: the built SPA served by Caddy (AD14). Build context: the repository root.
#   docker build -f infra/docker/web.Dockerfile -t budget-web .

# ---- 1. Build the SPA (types are generated from api/openapi.yaml during the build) -------------
FROM node:24.24.0-alpine@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f AS build
RUN npm install --global --no-fund --no-audit pnpm@12.29.0
WORKDIR /src
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
COPY frontend/package.json frontend/
RUN --mount=type=cache,target=/root/.local/share/pnpm/store \
    pnpm install --frozen-lockfile --filter frontend
COPY api/openapi.yaml api/
COPY frontend frontend
RUN pnpm --filter frontend build

# ---- 2. Serve it -----------------------------------------------------------------------------
FROM caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0
# The binary carries a file capability (bind ports < 1024). We listen on 8443 and run with all
# capabilities dropped, where a binary that asks for one cannot even start: remove it.
RUN apk add --no-cache --virtual .setcap libcap-utils \
 && setcap -r /usr/bin/caddy \
 && apk del .setcap \
 && mkdir -p /data /config \
 && chown -R 65532:65532 /data /config
COPY infra/docker/caddy/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/frontend/dist /srv
USER 65532:65532
EXPOSE 8443
