# syntax=docker/dockerfile:1
# ms-recherche (G3 Health Data Hub) : projets de recherche, comité, cohortes, extractions, registres.
# Backend Spring Boot + frontend recherche-ui (React/Vite) servis sur un seul port (8007).
# Build : docker build -t smart-health/ms-recherche:latest .

# ---- 1. Build du frontend recherche-ui (Vite → dist/) ----
FROM node:22-alpine AS ui
WORKDIR /ui
COPY recherche-ui/package.json recherche-ui/package-lock.json ./
RUN npm ci
COPY recherche-ui/ .
ARG VITE_GATEWAY_URL=
ARG VITE_API_BASE_URL=
ARG VITE_OIDC_CLIENT_ID=recherche-ui
ARG VITE_CASTING_URL=/
RUN npm run build

# ---- 2. Build du jar Spring Boot (frontend embarqué) ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
# SPA embarquée : le bundle Vite est servi en statique par Spring sous /assets.
COPY --from=ui /ui/dist ./src/main/resources/static
RUN mvn -B -q -DskipTests package && cp target/ms-recherche-*.jar app.jar

# ---- 3. Image d'exécution : JRE seul, utilisateur non root ----
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
COPY --from=build --chown=app:app /build/app.jar app.jar
USER app

ENV TZ=UTC \
    SERVER_PORT=8007 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8007

HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
    CMD wget -qO- "http://127.0.0.1:${SERVER_PORT}/actuator/health/liveness" > /dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
