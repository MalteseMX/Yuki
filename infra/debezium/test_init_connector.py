"""Regression tests for the production connector initializer."""

import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import unittest
from unittest.mock import patch
import urllib.error


MODULE_PATH = Path(__file__).with_name("init-connector.py")
SPEC = importlib.util.spec_from_file_location("init_connector", MODULE_PATH)
INIT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(INIT)


class Response(io.BytesIO):
    status = 200


class ConnectorInitTest(unittest.TestCase):
    def run_initializer(self, registration_result):
        output = io.StringIO()
        environment = {
            "POSTGRES_PASSWORD": "test-password-must-stay-private",
            "DEBEZIUM_CONFIG_PATH": str(MODULE_PATH.with_name("outbox-connector.json")),
        }
        with patch.dict(os.environ, environment, clear=True), \
                patch.object(INIT.urllib.request, "urlopen", side_effect=[
                    Response(b"[]"), registration_result,
                ]) as request, \
                contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            result = INIT.main()
        config = json.loads(request.call_args.args[0].data)
        self.assertEqual(config["database.password"], environment["POSTGRES_PASSWORD"])
        self.assertNotIn(environment["POSTGRES_PASSWORD"], output.getvalue())
        return result, output.getvalue()

    def test_success_response_does_not_disclose_connector_credentials(self):
        result, output = self.run_initializer(Response(
            b'{"config":{"database.password":"test-password-must-stay-private"}}'
        ))
        self.assertEqual(result, 0)
        self.assertIn("registered (HTTP 200)", output)

    def test_error_response_does_not_disclose_connector_credentials(self):
        result, output = self.run_initializer(urllib.error.HTTPError(
            "http://debezium:8083", 400, "Bad Request", {},
            io.BytesIO(b'{"database.password":"test-password-must-stay-private"}'),
        ))
        self.assertEqual(result, 1)
        self.assertIn("HTTP 400", output)


if __name__ == "__main__":
    unittest.main()
