# syntax=docker/dockerfile:1
# supervision-dashboard (G3 Health Data Hub) : tableau de bord de supervision
# (React 19 + Vite) servi par Nginx sur le port 80.
#
# Les variables VITE_* sont injectées au build (--build-arg) : Vite les fige
# dans le bundle, elles ne peuvent pas être changées au démarrage du conteneur.
# Pour en modifier une, il faut reconstruire l'image.

FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .

# Chemin RELATIF : le navigateur appelle /api/v1/entrepot sur le port du
# dashboard, et Nginx relaie vers ms-entrepot-omop (voir nginx.conf).
ARG VITE_API_BASE_URL=/api/v1/entrepot
ARG VITE_DEMO_MODE=false
ARG VITE_GATEWAY_URL=http://localhost:8080
ARG VITE_OIDC_CLIENT_ID=supervision-dashboard

RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
