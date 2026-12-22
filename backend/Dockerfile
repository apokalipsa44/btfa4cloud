# syntax=docker/dockerfile:1

# --- build stage: compile the Spring Boot jar with the Maven wrapper ---
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Warm the Maven cache from the wrapper + POM before copying sources, so code
# changes do not re-download dependencies (go-offline is best-effort).
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -B -q -DskipTests dependency:go-offline || true

COPY src/ src/
RUN ./mvnw -B -q -DskipTests package

# --- runtime stage: slim JRE, non-root user ---
FROM eclipse-temurin:21-jre
WORKDIR /app

# Non-root runtime user. The database is PostgreSQL (RDS on AWS, the compose `postgres`
# service locally), so the container itself keeps no persistent state.
RUN groupadd --system --gid 1001 app \
 && useradd --system --uid 1001 --gid app app \
 && chown -R app:app /app

COPY --from=build /workspace/target/*.jar /app/app.jar
USER app

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
