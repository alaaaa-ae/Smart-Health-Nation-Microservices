# space-selector-ui: built once, then served as static files by nginx (no Node at run time).
# The VITE_* values are baked into the JavaScript at build time: pass them as build args
# (deploy-compose.g1-frontends.yml does, with the shared deployment plan's addresses).

FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# Public URL of the platform (api-gateway): login, token and logout go there.
ARG VITE_GATEWAY_URL
# Login client of the G1 frontends in ms-identite-ins.
ARG VITE_OIDC_CLIENT_ID=g1-portal
# Where the "Inspecteur AMO" tile opens g1-portal-ui.
ARG VITE_G1_PORTAL_URL
# Other groups' frontends (plain links on the selector). Empty: the shared deployment plan's addresses.
ARG VITE_PHARMACY_SENTINEL_URL
ARG VITE_SUPERVISION_URL
ARG VITE_MACERT_SOC_URL
ARG VITE_MDP_PORTAL_URL
ARG VITE_G5_PORTAL_URL
# G3 recherche-ui (Chercheur / Comité tiles, plain links). Empty: http://172.16.1.223:5177.
ARG VITE_RECHERCHE_UI_URL
# G1 admin-ui (SUPER_ADMIN "Gestion des comptes" tile, plain link). Empty: http://172.16.1.221:5178.
ARG VITE_G1_ADMIN_URL
RUN test -n "$VITE_GATEWAY_URL" || { echo "build arg VITE_GATEWAY_URL is required" >&2; exit 1; }
RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
