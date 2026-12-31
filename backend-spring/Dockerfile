# syntax=docker/dockerfile:1
# PR-3.1 (PRA-004): Parameterized multi-stage Dockerfile for SAMANVAY AI Java 21 Spring Boot services.
# Build from the repository root:
#   docker build -f backend-spring/Dockerfile --build-arg MODULE=<service> --build-arg PORT=<port> -t samanvay/<service>:local .
#
# Supported MODULE values (runnable Spring Boot services):
#   api-gateway (3001), orchestrator-service (8081), gov-connector-service (8082),
#   document-service (8083), rag-service (8084), voice-service (8085), admin-service (8086),
#   aadhaar-service (8091), pan-service (8092), voter-id-service (8093)

FROM maven:3.9.9-eclipse-temurin-21-alpine AS build

ARG MODULE
ARG PORT

# Fail fast if MODULE is missing, not a supported runnable service, or PORT is invalid.
RUN case "${MODULE}" in \
      api-gateway|orchestrator-service|gov-connector-service|document-service|rag-service|voice-service|admin-service|aadhaar-service|pan-service|voter-id-service) ;; \
      *) echo "ERROR: Invalid or unsupported MODULE='${MODULE}'" >&2; exit 1 ;; \
    esac \
 && case "${PORT}" in \
      ''|*[!0-9]*) echo "ERROR: PORT must be a numeric TCP port (got '${PORT}')" >&2; exit 1 ;; \
    esac \
 && test "${PORT}" -ge 1 -a "${PORT}" -le 65535

WORKDIR /build/backend-spring

# Copy Maven reactor descriptors first to maximize dependency layer caching.
COPY backend-spring/pom.xml ./pom.xml
COPY backend-spring/samanvay-common/pom.xml ./samanvay-common/pom.xml
COPY backend-spring/api-gateway/pom.xml ./api-gateway/pom.xml
COPY backend-spring/orchestrator-service/pom.xml ./orchestrator-service/pom.xml
COPY backend-spring/gov-connector-service/pom.xml ./gov-connector-service/pom.xml
COPY backend-spring/document-service/pom.xml ./document-service/pom.xml
COPY backend-spring/rag-service/pom.xml ./rag-service/pom.xml
COPY backend-spring/voice-service/pom.xml ./voice-service/pom.xml
COPY backend-spring/admin-service/pom.xml ./admin-service/pom.xml
COPY backend-spring/aadhaar-service/pom.xml ./aadhaar-service/pom.xml
COPY backend-spring/pan-service/pom.xml ./pan-service/pom.xml
COPY backend-spring/voter-id-service/pom.xml ./voter-id-service/pom.xml

# Pre-fetch external dependencies for the target module and its reactor dependencies.
# Exclude internal reactor artifacts (ai.samanvay) because sources are copied in the next step.
RUN mvn -B -pl "${MODULE}" -am dependency:go-offline -DexcludeGroupIds=ai.samanvay

# Copy only the shared library source and the selected service source tree.
COPY backend-spring/samanvay-common/src ./samanvay-common/src
COPY backend-spring/${MODULE}/src ./${MODULE}/src

# Package only the target module (and samanvay-common reactor dependency).
# Tests execute in CI workflows; keep container builds deterministic and fast.
RUN mvn -B -pl "${MODULE}" -am package -DskipTests \
 && mkdir -p /out \
 && JAR_COUNT=$(find "${MODULE}/target" -maxdepth 1 -type f -name "${MODULE}-*.jar" ! -name "*.original" ! -name "*-sources.jar" ! -name "*-javadoc.jar" | wc -l) \
 && test "${JAR_COUNT}" -eq 1 \
 && JAR_FILE=$(find "${MODULE}/target" -maxdepth 1 -type f -name "${MODULE}-*.jar" ! -name "*.original" ! -name "*-sources.jar" ! -name "*-javadoc.jar") \
 && cp "${JAR_FILE}" /out/app.jar


# Runtime base pinned to a current verified Eclipse Temurin Java 21 Alpine JRE patch tag.
# Pin with @sha256:<digest> once verified via Docker/CI registry pull (never invent a digest).
FROM eclipse-temurin:21.0.13_9-jre-alpine AS runtime

ARG MODULE
ARG PORT

LABEL org.opencontainers.image.title="samanvay-${MODULE}" \
      org.opencontainers.image.description="SAMANVAY AI ${MODULE} (Spring Boot 3.4.2 / Java 21)" \
      org.opencontainers.image.vendor="SAMANVAY AI"

# Create dedicated non-root runtime user and group (UID/GID 10001).
RUN addgroup -g 10001 -S samanvay \
 && adduser -u 10001 -S -G samanvay -H -s /sbin/nologin samanvay

WORKDIR /app

# Copy only the packaged executable JAR owned by the non-root user.
COPY --from=build --chown=10001:10001 /out/app.jar /app/app.jar

# Bind configuration is driven by environment variables (no secrets or dev defaults embedded).
# Port contract:
#   - Build-time ARG PORT sets the default listening port and EXPOSE metadata.
#   - Runtime overrides MUST use SERVER_PORT (authoritative for both Spring Boot and HEALTHCHECK).
# JVM flags:
#   - To pass extra JVM flags safely without a shell wrapper, set JDK_JAVA_OPTIONS (or JAVA_TOOL_OPTIONS)
#     directly at runtime; the Java 21 launcher parses them natively while keeping java as PID 1.
# Non-production storage note:
#   - User samanvay has no home directory (-H). If running orchestrator-service in non-prod LOCAL_PRIVATE
#     mode, mount a writable directory and set VAULT_STORAGE_DIR (production requires S3 per PR-2.1).
ENV SERVER_PORT=${PORT} \
    JDK_JAVA_OPTIONS=""

USER 10001:10001

EXPOSE ${PORT}

# Process liveness check against each service's existing /actuator/health controller stub.
# NOTE: These endpoints are NOT yet Spring Boot Actuator readiness probes and do not verify
# PostgreSQL, ClamAV, or S3 connectivity (deferred to PRA-005).
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD wget -qO- "http://127.0.0.1:${SERVER_PORT}/actuator/health" >/dev/null 2>&1 || exit 1

# Exec-form entrypoint ensures java runs as PID 1 and receives SIGTERM directly for graceful shutdown.
# Linux OpenJDK 21 enables container cgroup awareness by default; MaxRAMPercentage caps heap within limits.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
