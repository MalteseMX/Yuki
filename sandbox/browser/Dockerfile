# syntax=docker/dockerfile:1.7

FROM golang:1-bookworm AS daemon-builder
WORKDIR /src/daemon
COPY daemon/go.mod daemon/go.sum daemon/*.go ./
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/yuki-daemon .

FROM debian:bookworm-slim
ENV DEBIAN_FRONTEND=noninteractive
ENV DISPLAY=:99

RUN apt-get update && apt-get install -y --no-install-recommends \
    tini \
    chromium \
    tigervnc-standalone-server \
    tigervnc-common \
    tigervnc-tools \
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

COPY --from=daemon-builder /out/yuki-daemon /usr/local/bin/yuki-daemon
COPY browser/start-browser.sh /usr/local/bin/start-browser.sh
RUN chmod +x /usr/local/bin/start-browser.sh

USER user
WORKDIR /workspace
EXPOSE 6080
ENTRYPOINT ["/usr/bin/tini", "--", "/usr/local/bin/start-browser.sh"]
