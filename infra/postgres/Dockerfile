# syntax=docker/dockerfile:1.7

ARG PG_BIGM_VERSION=v1.2-20261118

FROM postgres:17 AS builder
ARG PG_BIGM_VERSION
RUN apt-get update && apt-get install -y --no-install-recommends \
    build-essential \
    ca-certificates \
    curl \
    libicu-dev \
    postgresql-server-dev-17 \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /tmp/pg_bigm
RUN curl -fsSL "https://github.com/pgbigm/pg_bigm/archive/refs/tags/${PG_BIGM_VERSION}.tar.gz" \
    | tar -xz --strip-components=1 \
    && make USE_PGXS=1 with_llvm=no \
    && make USE_PGXS=1 with_llvm=no install

FROM postgres:17
COPY --from=builder /usr/lib/postgresql/17/lib/pg_bigm.so /usr/lib/postgresql/17/lib/pg_bigm.so
COPY --from=builder /usr/share/postgresql/17/extension/pg_bigm* /usr/share/postgresql/17/extension/
