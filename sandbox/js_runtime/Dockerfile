# syntax=docker/dockerfile:1.7

# Build from repository root:
#   docker build -f sandbox/js_runtime/Dockerfile -t yuki-js-runtime:latest .
FROM rust:1.86-bookworm AS builder
WORKDIR /workspace

COPY proto/ proto/
COPY sandbox/js_runtime/ sandbox/js_runtime/

WORKDIR /workspace/sandbox/js_runtime
RUN --mount=type=cache,target=/usr/local/cargo/registry \
    --mount=type=cache,target=/workspace/sandbox/js_runtime/target \
    cargo build --release --locked && \
    cp target/release/js_runtime /workspace/js_runtime

FROM debian:bookworm-slim AS runtime
RUN apt-get update && \
    apt-get install -y --no-install-recommends ca-certificates && \
    rm -rf /var/lib/apt/lists/* && \
    groupadd -r yuki && useradd -r -g yuki -s /usr/sbin/nologin yuki
WORKDIR /app
COPY --from=builder --chown=yuki:yuki /workspace/js_runtime /usr/local/bin/js_runtime
USER yuki
ENV JS_RUNTIME_ADDR="0.0.0.0:50055"
EXPOSE 50055
ENTRYPOINT ["/usr/local/bin/js_runtime"]
