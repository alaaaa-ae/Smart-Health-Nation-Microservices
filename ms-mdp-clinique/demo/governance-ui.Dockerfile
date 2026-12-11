# G4's governance screens (S1 and S2), their sources unchanged. They have no Dockerfile of their own: built
# like S3's front, with the filming addresses, and served by nginx (governance-ui.nginx.conf).
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
ENV VITE_G1_ISSUER=http://localhost:8080 \
    VITE_G1_CLIENT_ID=g1-portal
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
