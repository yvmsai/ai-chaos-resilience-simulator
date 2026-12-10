# syntax=docker/dockerfile:1
# Deliberately flawed Spring Boot service attacked by the simulator

# ---- Stage 1: build the fat jar with the Maven wrapper on a full JDK ----
# $BUILDPLATFORM: compile natively even when targeting another CPU; a jar is portable.
FROM --platform=$BUILDPLATFORM eclipse-temurin:17-jdk AS build
WORKDIR /workspace

# Dependencies first: this layer is cached until pom.xml changes, so code-only
# edits don't re-download the dependency tree.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
# Tests run in CI / `./mvnw verify`; skip them here to keep image builds fast.
RUN ./mvnw -B -q package -DskipTests \
 && cp target/*.jar app.jar

# ---- Stage 2: minimal JRE runtime ----
# Note: the 17-jre-alpine tag is published for linux/amd64 only (cloud hosts are amd64).
# On Apple Silicon build/run with --platform linux/amd64 (docker-compose.yml does this).
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# Run as an unprivileged user.
RUN addgroup -S app && adduser -S app -G app
COPY --from=build --chown=app:app /workspace/app.jar app.jar
USER app

# Size the heap from the container's memory limit, not the host's RAM.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8081

# Port resolution mirrors application.yml (SERVER_PORT, then the platform's PORT).
# Actuator answers 503 when DOWN, so busybox wget's exit code is the health verdict.
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD wget -qO /dev/null "http://127.0.0.1:${MANAGEMENT_PORT:-${SERVER_PORT:-${PORT:-8081}}}/actuator/health" || exit 1

# exec: the JVM becomes PID 1 and receives SIGTERM for graceful shutdown.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
