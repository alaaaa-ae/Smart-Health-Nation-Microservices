# S1 (ms-ai-grc), their sources unchanged. Their own Dockerfile runs ./mvnw, which a Windows checkout gives
# CRLF line endings that Linux cannot execute; this one calls Maven directly, on the same base images.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/ms-ai-grc-*.jar app.jar
EXPOSE 8009
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
