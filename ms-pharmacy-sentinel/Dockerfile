FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 spring
COPY --from=build /workspace/target/ms-pharmacy-sentinel-0.1.0-SNAPSHOT.jar app.jar
USER 10001
EXPOSE 8004
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
