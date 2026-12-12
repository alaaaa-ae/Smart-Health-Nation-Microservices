# admin-ui (G1 account management, SUPER_ADMIN): built once, then served as static files by nginx.
# The VITE_* values are baked into the JavaScript at build time: pass them as build args
# (deploy-compose.g1-frontends.yml does, with the shared deployment plan's addresses).

FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# Public URL of the platform (api-gateway): login, tokens and the account API go there.
ARG VITE_GATEWAY_URL
# Login client of this app in ms-identite-ins.
ARG VITE_OIDC_CLIENT_ID=g1-admin
# space-selector-ui, for the "Choix de l'espace" link.
ARG VITE_SPACE_SELECTOR_URL
RUN test -n "$VITE_GATEWAY_URL" || { echo "build arg VITE_GATEWAY_URL is required" >&2; exit 1; }
RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
