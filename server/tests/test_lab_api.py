import json
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from lab_api import SCENARIOS, make_server, simulate


class FixtureTests(unittest.TestCase):
    def test_subjects(self):
        expected = {
            "strict": ("A", "A", "A"),
            "sticky-fixture": ("C", "C", "C"),
            "seamless-fixture": ("A", "A", "C"),
        }
        for scenario, subjects in expected.items():
            with self.subTest(scenario=scenario):
                result = simulate(scenario)
                self.assertEqual((result["authenticated_subject"],
                                  result["service_subject"],
                                  result["displayed_subject"]), subjects)
                self.assertTrue(result["synthetic"])
                self.assertEqual(result["schema_version"], 1)

    def test_invalid_scenario(self):
        with self.assertRaises(ValueError):
            simulate("real-provider")


class HttpTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.server = make_server("127.0.0.1", 0, Path(cls.tmp.name) / "runs.sqlite3")
        cls.host = f"http://127.0.0.1:{cls.server.server_address[1]}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=2)
        cls.server.lab_store.close()
        cls.tmp.cleanup()

    def req(self, route, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        headers = {"Content-Type": "application/json"} if body is not None else {}
        request = Request(self.host + route, data=body, headers=headers)
        try:
            with urlopen(request, timeout=4) as response:
                return response.status, json.load(response)
        except HTTPError as exc:
            return exc.code, json.load(exc)

    def test_health(self):
        code, data = self.req("/api/v1/health")
        self.assertEqual(code, 200)
        self.assertEqual(data["database_integrity"], "ok")
        self.assertTrue(data["synthetic"])

    def test_catalog(self):
        code, data = self.req("/api/v1/scenarios")
        self.assertEqual(code, 200)
        self.assertEqual(data["scenarios"], list(SCENARIOS))

    def test_run_all_scenarios_and_history(self):
        for scenario in SCENARIOS:
            with self.subTest(scenario=scenario):
                code, run = self.req("/api/v1/simulate", {"scenario": scenario})
                self.assertEqual(code, 200)
                self.assertEqual(run["scenario"], scenario)
                self.assertEqual(run["source"], "loopback-http-fixture")
        code, data = self.req("/api/v1/history?limit=3")
        self.assertEqual(code, 200)
        self.assertEqual(len(data["runs"]), 3)

    def test_forbidden_payloads(self):
        cases = [
            ({"scenario": "other"}, 400),
            ({"scenario": "strict", "authId": "bad"}, 400),
            ({"scenario": "strict", "token": "fake"}, 400),
            ({"scenario": ["strict"]}, 400),
        ]
        for body, expected in cases:
            with self.subTest(body=body):
                self.assertEqual(self.req("/api/v1/simulate", body)[0], expected)

    def test_unknown_paths(self):
        self.assertEqual(self.req("/api/v1/actual-auth")[0], 404)
        self.assertEqual(self.req("/api/v1/actual-auth", {"scenario": "strict"})[0], 404)

    def test_concurrent_runs(self):
        scenarios = list(SCENARIOS) * 10
        def submit(scenario):
            return self.req("/api/v1/simulate", {"scenario": scenario})
        with ThreadPoolExecutor(max_workers=8) as pool:
            results = list(pool.map(submit, scenarios))
        self.assertTrue(all(status == 200 for status, _ in results))
        self.assertEqual(len({run["run_id"] for _, run in results}), len(results))
        self.assertEqual(self.server.lab_store.integrity(), "ok")


if __name__ == "__main__":
    unittest.main(verbosity=2)
