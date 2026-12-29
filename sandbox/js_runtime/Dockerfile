# syntax=docker/dockerfile:1.7

# Build from repository root:
#   docker build -f sandbox/js_runtime/Dockerfile -t yuki-js-runtime:latest .
FROM rust:1-bookworm AS builder
WORKDIR /workspace

COPY proto/ proto/
COPY sandbox/js_runtime/ sandbox/js_runtime/

WORKDIR /workspace/sandbox/js_runtime
RUN --mount=type=cache,target=/usr/local/cargo/registry \
    --mount=type=cache,target=/workspace/sandbox/js_runtime/target \
    cargo build --release --locked && \
    cp target/release/js_runtime /workspace/js_runtime

# ubuntu:24.04 (glibc 2.39) matches ubuntu-24.04 CI runners for `prebuilt`
# and is backwards-compatible with rust:1-bookworm (glibc 2.36) for `build`.
FROM ubuntu:24.04 AS runtime-base
RUN apt-get update && \
    apt-get install -y --no-install-recommends ca-certificates && \
    rm -rf /var/lib/apt/lists/* && \
    groupadd -r yuki && useradd -r -g yuki -s /usr/sbin/nologin yuki
WORKDIR /app
ENV YUKI_JS_RUNTIME_ADDR="0.0.0.0:50055"
EXPOSE 50055
ENTRYPOINT ["/usr/local/bin/js_runtime"]

# Target: prebuilt (used by CI on ubuntu-24.04 with runner-cached cargo binary).
FROM runtime-base AS prebuilt
COPY --chown=yuki:yuki js_runtime /usr/local/bin/js_runtime
RUN chmod 0755 /usr/local/bin/js_runtime
USER yuki

# Default final target: from-source build.
FROM runtime-base AS build
COPY --from=builder --chown=yuki:yuki /workspace/js_runtime /usr/local/bin/js_runtime
RUN chmod 0755 /usr/local/bin/js_runtime
USER yuki
