# syntax=docker/dockerfile:1.7

FROM golang:1-bookworm AS daemon-builder
WORKDIR /src/daemon
COPY daemon/go.mod daemon/*.go ./
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/yuki-daemon .

FROM debian:bookworm-slim AS runtime-base
ENV DEBIAN_FRONTEND=noninteractive
ENV DISPLAY=:99

RUN apt-get update && apt-get install -y --no-install-recommends \
    chromium \
    tigervnc-standalone-server \
    tigervnc-common \
    dbus-x11 \
    xdotool \
    xclip \
    restic \
    python3 \
    python3-pip \
    jq \
    curl \
    ca-certificates \
    fonts-noto-cjk \
    fonts-noto-color-emoji \
    && rm -rf /var/lib/apt/lists/*

RUN useradd -m -s /bin/bash user \
    && mkdir -p /workspace /home/user/.vnc /home/user/.chrome-profile \
    && chown -R user:user /workspace /home/user

COPY browser/start-browser.sh /usr/local/bin/start-browser.sh
RUN chmod +x /usr/local/bin/start-browser.sh

USER user
WORKDIR /workspace
EXPOSE 6080
ENTRYPOINT ["/usr/local/bin/start-browser.sh"]

# Target: prebuilt (used by CI with runner-cached Go binary).
FROM runtime-base AS prebuilt
USER root
COPY yuki-daemon /usr/local/bin/yuki-daemon
RUN chmod +x /usr/local/bin/yuki-daemon
USER user

# Default final target: from-source build.
FROM runtime-base AS build
USER root
COPY --from=daemon-builder /out/yuki-daemon /usr/local/bin/yuki-daemon
USER user
