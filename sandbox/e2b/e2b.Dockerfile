FROM ubuntu:26.04 AS daemon-builder
RUN apt-get update && apt-get install -y --no-install-recommends golang-go ca-certificates && rm -rf /var/lib/apt/lists/*
WORKDIR /src/daemon
COPY daemon/go.mod daemon/*.go ./
RUN CGO_ENABLED=0 go build -o /out/yuki-daemon .

FROM ubuntu:26.04
ENV DEBIAN_FRONTEND=noninteractive
ENV DISPLAY=:99

RUN apt-get update && apt-get install -y --no-install-recommends \
    tigervnc-standalone-server \
    tigervnc-common \
    openbox \
    xterm \
    dbus-x11 \
    xdotool \
    xclip \
    scrot \
    restic \
    curl \
    ca-certificates \
    fonts-noto-cjk \
    && rm -rf /var/lib/apt/lists/*

RUN useradd -m -s /bin/bash user && mkdir -p /workspace /home/user/.vnc && chown -R user:user /workspace /home/user

COPY --from=daemon-builder /out/yuki-daemon /usr/local/bin/yuki-daemon
COPY e2b/start-desktop.sh /usr/local/bin/start-desktop.sh
RUN chmod +x /usr/local/bin/start-desktop.sh

USER user
WORKDIR /workspace
EXPOSE 6080
ENTRYPOINT ["/usr/local/bin/start-desktop.sh"]
