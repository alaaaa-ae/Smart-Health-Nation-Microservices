# Pharmacy Sentinel Network

Spring Boot API and React web application for the Pharmacy Sentinel Network. This repository directory is owned by the pharmacy service team.

## Stack

- Java 21, Spring Boot 3.5, Spring Cloud Netflix Eureka Client
- React 18 and Vite
- Docker Compose for the service-local development environment

The Spring Boot and Spring Cloud versions follow the existing `service-registry` project. The pharmacy API registers with that Eureka server as `ms-pharmacy-sentinel`.

## Run with Docker Compose

Start the existing Eureka server separately on port 8761, then from this directory run:

```sh
cp .env.example .env
docker compose up --build
```

- Web interface: <http://localhost:5173>
- Pharmacy API: <http://localhost:8004>
- API health: <http://localhost:8004/actuator/health>
- Eureka dashboard: <http://localhost:8761>

The local Compose file points the API at `host.docker.internal:8761`. Adjust `EUREKA_URL` and `EUREKA_INSTANCE_HOSTNAME` in `.env` when using a different registry address or deployment network. `MS_PHARMACY_SENTINEL_PORT` and `PHARMACY_WEB_PORT` can override the published ports.

To run without Eureka during isolated UI or API development, set `EUREKA_CLIENT_ENABLED=false` in `.env`.

## Run the API locally

With Java 21 and Maven installed:

```sh
mvn spring-boot:run
```

The API listens on port 8004 by default. Set `EUREKA_URL` to your registry URL if it is not at `http://localhost:8761/eureka/`.

## Current scope

This is an infrastructure scaffold only: it adds service startup, health information, Eureka registration, a React shell, and container packaging. Pharmacy workflows and external API contracts are intentionally not assumed here.
