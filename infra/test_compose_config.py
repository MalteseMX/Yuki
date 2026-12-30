import json
import os
from pathlib import Path
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[1]


class ProductionComposeTest(unittest.TestCase):
    def test_forwards_local_browser_settings_to_both_applications(self):
        browser_settings = {
            "YUKI_BROWSER_ENABLED": "true",
            "YUKI_BROWSER_MODE": "local",
            "YUKI_BROWSER_LOCAL_DAEMON_BASE_URL": "http://browser-sandbox:6080",
            "YUKI_BROWSER_LOCAL_TRAFFIC_TOKEN": "compose-test-traffic-token",
            "YUKI_BROWSER_LOCAL_VNC_PASSWORD": "testvnc9",
        }
        environment = {
            **os.environ,
            "POSTGRES_PASSWORD": "compose-test-postgres",
            "REDIS_PASSWORD": "compose-test-redis",
            "NEO4J_PASSWORD": "compose-test-neo4j",
            "CLICKHOUSE_PASSWORD": "compose-test-clickhouse",
            "RUSTFS_ACCESS_KEY": "compose-test-access-key",
            "RUSTFS_SECRET_KEY": "compose-test-secret-key",
            "RUSTFS_PUBLIC_ENDPOINT": "https://s3.example.com",
            "YUKI_JWT_SECRET": "compose-test-jwt-secret-0123456789abcdef",
            "YUKI_CREDENTIAL_KEY": "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
            "YUKI_CORS_ALLOWED_ORIGINS": "https://yuki.example.com",
            **browser_settings,
        }
        rendered = subprocess.check_output(
            [
                "docker", "compose", "--env-file", str(ROOT / ".env.example"),
                "-f", str(ROOT / "docker-compose.yaml"), "config", "--format", "json",
            ],
            cwd=ROOT,
            env=environment,
            text=True,
        )
        services = json.loads(rendered)["services"]
        for service in ("yuki-api", "yuki-worker"):
            for name, value in browser_settings.items():
                with self.subTest(service=service, setting=name):
                    self.assertEqual(services[service]["environment"].get(name), value)
