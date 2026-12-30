# syntax=docker/dockerfile:1.7

# ---------------------------------------------------------------------------
# Stage 1 (optional): Build executable Spring Boot fat JAR from repository root.
# Usage:
#   docker build -f backend/Dockerfile --build-arg SERVICE=api -t yuki-api:latest .
# ---------------------------------------------------------------------------
# The Maven gRPC code generator requires the glibc dynamic loader.
FROM maven:3.9-eclipse-temurin-21 AS builder
ARG SERVICE=api
WORKDIR /workspace

COPY proto/ proto/
COPY backend/ backend/

WORKDIR /workspace/backend
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -pl "${SERVICE}" -am package -DskipTests && \
    cp "${SERVICE}/target/yuki-${SERVICE}-"*.jar /workspace/app.jar

# ---------------------------------------------------------------------------
# Stage 2: Hardened non-root JRE runtime base shared by both `build` and `prebuilt`.
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime-base
RUN apk add --no-cache curl tzdata && \
    addgroup -S yuki && adduser -S -G yuki yuki
WORKDIR /app
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"
USER yuki

# ---------------------------------------------------------------------------
# Target: prebuilt (used by CI after Maven tests & packaging finish on runner).
# ---------------------------------------------------------------------------
FROM runtime-base AS prebuilt
ARG SERVICE=api
COPY --chown=yuki:yuki "yuki-${SERVICE}.jar" /app/app.jar
ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -jar /app/app.jar"]

# ---------------------------------------------------------------------------
# Default final target: from-source build.
# ---------------------------------------------------------------------------
FROM runtime-base AS build
COPY --from=builder --chown=yuki:yuki /workspace/app.jar /app/app.jar
ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -jar /app/app.jar"]
