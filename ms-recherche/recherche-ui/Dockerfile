# syntax=docker/dockerfile:1
# recherche-ui (G3 Health Data Hub) : frontend autonome servi par Nginx sur le port 80 (mappé sur 5177).
# Les variables VITE_* sont injectées au build (--build-arg).

FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .

ARG VITE_GATEWAY_URL=
ARG VITE_API_BASE_URL=
ARG VITE_OIDC_CLIENT_ID=recherche-ui
ARG VITE_CASTING_URL=/

RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
