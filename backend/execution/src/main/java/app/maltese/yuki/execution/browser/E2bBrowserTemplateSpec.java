package app.maltese.yuki.execution.browser;

import app.maltese.yuki.common.net.OutboundUrlGuard;

import java.util.List;

/**
 * Canonical E2B Build System 2.0 specification for Yuki's browser sandbox template.
 *
 * <p>By default, builds directly from {@code debian:bookworm-slim} using E2B cloud build steps
 * (installing Chromium, TigerVNC, Restic, CJK fonts, and downloading the static {@code yuki-daemon}
 * binary from GitHub Releases) so zero container image storage is consumed on GHCR.
 * Administrators may optionally specify a prebuilt {@code sourceImage} to skip {@code apt-get} steps.
 */
public final class E2bBrowserTemplateSpec {

    public static final String DEFAULT_BASE_IMAGE = "debian:bookworm-slim";
    public static final String DEFAULT_DAEMON_DOWNLOAD_URL =
            "https://github.com/MalteseMX/Yuki/releases/download/sandbox-daemon/yuki-daemon-linux-amd64";
    public static final String START_CMD = "/usr/local/bin/start-browser.sh";
    public static final String READY_CMD = "curl -sf http://127.0.0.1:6080/healthz";
    public static final int DEFAULT_CPU_COUNT = 2;
    public static final int DEFAULT_MEMORY_MB = 2048;

    private static final String START_BROWSER_SCRIPT = """
            #!/usr/bin/env bash
            set -euo pipefail

            export DISPLAY="${DISPLAY:-:99}"
            if [[ -z "${YUKI_VNC_PASSWORD:-}" ]]; then
              VNC_PASS="$(head -c 512 /dev/urandom | LC_ALL=C tr -dc 'A-Za-z0-9' | cut -c1-8)"
            else
              VNC_PASS="${YUKI_VNC_PASSWORD}"
            fi
            CDP_PORT="${YUKI_CDP_PORT:-9222}"
            SCREEN_W="${YUKI_SCREEN_WIDTH:-1440}"
            SCREEN_H="${YUKI_SCREEN_HEIGHT:-900}"
            PROFILE_DIR="${YUKI_CHROME_PROFILE_DIR:-${HOME}/.chrome-profile}"

            mkdir -p "${HOME}/.vnc" "${PROFILE_DIR}" /workspace /workspace/downloads
            VNC_PASSWD_BIN="$(command -v vncpasswd || command -v tigervncpasswd || true)"
            if [[ -z "${VNC_PASSWD_BIN}" ]]; then
              echo "missing vncpasswd/tigervncpasswd" >&2
              exit 127
            fi
            printf '%s\\n' "${VNC_PASS}" | "${VNC_PASSWD_BIN}" -f > "${HOME}/.vnc/passwd"
            chmod 600 "${HOME}/.vnc/passwd"

            Xvnc "${DISPLAY}" \\
              -rfbport 5900 \\
              -localhost \\
              -geometry "${SCREEN_W}x${SCREEN_H}" \\
              -depth 24 \\
              -SecurityTypes VncAuth \\
              -PasswordFile "${HOME}/.vnc/passwd" \\
              -AcceptSetDesktopSize=1 &

            DISP_NUM="${DISPLAY#:}"
            DISP_NUM="${DISP_NUM%%.*}"
            for _ in $(seq 1 50); do
              if [[ -S "/tmp/.X11-unix/X${DISP_NUM}" ]]; then
                break
              fi
              sleep 0.1
            done

            exec /usr/local/bin/yuki-daemon \\
              --listen ":6080" \\
              --vnc "127.0.0.1:5900" \\
              --cdp "http://127.0.0.1:${CDP_PORT}" \\
              --display "${DISPLAY}" \\
              --workspace "/workspace" \\
              --manage-chromium \\
              --chrome-profile "${PROFILE_DIR}" \\
              --screen-width "${SCREEN_W}" \\
              --screen-height "${SCREEN_H}"
            """;

    public record BuildDefinition(
            String fromImage,
            List<E2bHttpClient.TemplateBuildStep> steps,
            String startCmd,
            String readyCmd
    ) {
    }

    private E2bBrowserTemplateSpec() {
    }

    public static BuildDefinition buildDefinition(String customSourceImage, String daemonDownloadUrl) {
        String sourceImg = customSourceImage == null ? "" : customSourceImage.trim();
        if (!sourceImg.isEmpty()) {
            return new BuildDefinition(sourceImg, List.of(), START_CMD, READY_CMD);
        }

        String rawUrl = (daemonDownloadUrl == null || daemonDownloadUrl.isBlank())
                ? DEFAULT_DAEMON_DOWNLOAD_URL
                : daemonDownloadUrl.trim();
        OutboundUrlGuard.validateHttpUri(rawUrl, true);
        String escapedUrl = rawUrl.replace("'", "'\\''");

        String installPackagesCmd =
                "apt-get update && apt-get install -y --no-install-recommends "
                        + "tini chromium tigervnc-standalone-server tigervnc-common tigervnc-tools dbus-x11 "
                        + "xdotool xclip restic python3 python3-pip jq curl ca-certificates "
                        + "fonts-noto-cjk fonts-noto-color-emoji "
                        + "&& rm -rf /var/lib/apt/lists/*";

        String setupUserCmd =
                "(id -u user >/dev/null 2>&1 || useradd -m -s /bin/bash user) "
                        + "&& mkdir -p /workspace /workspace/downloads /home/user/.vnc /home/user/.chrome-profile "
                        + "&& chown -R user:user /workspace /home/user";

        String downloadDaemonCmd =
                "curl -fsSL --retry 3 '" + escapedUrl + "' -o /usr/local/bin/yuki-daemon "
                        + "&& chmod 0755 /usr/local/bin/yuki-daemon";

        String writeStartScriptCmd =
                "cat <<'YUKI_START_EOF' > /usr/local/bin/start-browser.sh\n"
                        + START_BROWSER_SCRIPT
                        + "YUKI_START_EOF\nchmod 0755 /usr/local/bin/start-browser.sh";

        List<E2bHttpClient.TemplateBuildStep> steps = List.of(
                new E2bHttpClient.TemplateBuildStep("USER", List.of("root"), false),
                new E2bHttpClient.TemplateBuildStep("ENV", List.of("DEBIAN_FRONTEND", "noninteractive"), false),
                new E2bHttpClient.TemplateBuildStep("ENV", List.of("DISPLAY", ":99"), false),
                new E2bHttpClient.TemplateBuildStep("RUN", List.of(installPackagesCmd), false),
                new E2bHttpClient.TemplateBuildStep("RUN", List.of(setupUserCmd), false),
                new E2bHttpClient.TemplateBuildStep("RUN", List.of(downloadDaemonCmd), false),
                new E2bHttpClient.TemplateBuildStep("RUN", List.of(writeStartScriptCmd), false),
                new E2bHttpClient.TemplateBuildStep("USER", List.of("user"), false),
                new E2bHttpClient.TemplateBuildStep("WORKDIR", List.of("/workspace"), false));

        return new BuildDefinition(DEFAULT_BASE_IMAGE, steps, START_CMD, READY_CMD);
    }
}
