#!/usr/bin/env python3
"""Safe offline-only laboratory API. Never talks to telecom services."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import sqlite3
from pathlib import Path
from threading import RLock
from uuid import uuid4
from urllib.parse import urlsplit, parse_qs

SCENARIOS = ("strict", "sticky-fixture", "seamless-fixture")
MAX_REQUEST = 8192


def simulate(scenario: str) -> dict:
    """Simulate only hypothetical, fictional user A, contact B, and account C."""
    if scenario not in SCENARIOS:
        raise ValueError("unknown_scenario")
    events = [
        {"phase": "start", "detail": "Синтетическая транзакция A", "http_status_model": 200},
        {"phase": "challenge", "detail": "Синтетическое подтверждение A; контакт B", "http_status_model": 200},
    ]
    if scenario == "strict":
        events.extend([
            {"phase": "identity-change", "detail": "Смена A на C отклонена", "http_status_model": 409},
            {"phase": "proof", "detail": "A остаётся подтверждённым субъектом", "http_status_model": 200},
        ])
        authenticated, service, shown = "A", "A", "A"
    elif scenario == "sticky-fixture":
        events.extend([
            {"phase": "identity-change", "detail": "Модель сохраняет старую транзакцию", "http_status_model": 200},
            {"phase": "proof", "detail": "Сервисная сессия принадлежит C", "http_status_model": 200},
        ])
        authenticated, service, shown = "C", "C", "C"
    else:
        events.extend([
            {"phase": "proof", "detail": "Транзакция аутентифицировала A", "http_status_model": 200},
            {"phase": "sso", "detail": "UI отображает существующую сессию C", "http_status_model": 200},
        ])
        authenticated, service, shown = "A", "A", "C"
    return {
        "schema_version": 1,
        "synthetic": True,
        "source": "loopback-http-fixture",
        "run_id": str(uuid4()),
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "scenario": scenario,
        "authenticated_subject": authenticated,
        "service_subject": service,
        "displayed_subject": shown,
        "events": events,
    }


class Store:
    def __init__(self, path: str | Path):
        self.lock = RLock()
        self.conn = sqlite3.connect(str(path), check_same_thread=False)
        with self.lock, self.conn:
            self.conn.execute("""CREATE TABLE IF NOT EXISTS runs (
              run_id TEXT PRIMARY KEY, scenario TEXT NOT NULL,
              created_at TEXT NOT NULL, result_json TEXT NOT NULL
            )""")

    def save(self, result: dict):
        with self.lock, self.conn:
            self.conn.execute("INSERT INTO runs VALUES (?, ?, ?, ?)", (
                result["run_id"], result["scenario"], result["timestamp"],
                json.dumps(result, ensure_ascii=False)))

    def list(self, limit: int = 50) -> list[dict]:
        with self.lock:
            rows = self.conn.execute("""SELECT result_json FROM runs
              ORDER BY created_at DESC, rowid DESC LIMIT ?""", (max(1, min(100, limit)),)).fetchall()
        return [json.loads(row[0]) for row in rows]

    def integrity(self) -> str:
        with self.lock:
            return self.conn.execute("PRAGMA integrity_check").fetchone()[0]

    def close(self):
        with self.lock:
            self.conn.close()


def make_handler(store: Store):
    class Handler(BaseHTTPRequestHandler):
        server_version = "AuthChainLab/1.0"

        def log_message(self, fmt, *args):
            # Never logs request body, cookies or auth secrets.
            return

        def response(self, status: int, payload: object):
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            parsed = urlsplit(self.path)
            if parsed.path == "/api/v1/health":
                return self.response(200, {"name": "AuthChain Mobile Lab", "schema_version": 1,
                                           "synthetic": True, "database_integrity": store.integrity()})
            if parsed.path == "/api/v1/scenarios":
                return self.response(200, {"scenarios": list(SCENARIOS), "synthetic": True})
            if parsed.path == "/api/v1/history":
                try: limit = int(parse_qs(parsed.query).get("limit", ["50"])[0])
                except ValueError: return self.response(400, {"error": "invalid_limit"})
                return self.response(200, {"synthetic": True, "runs": store.list(limit)})
            return self.response(404, {"error": "not_found"})

        def do_POST(self):
            if urlsplit(self.path).path != "/api/v1/simulate":
                return self.response(404, {"error": "not_found"})
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if not 0 < size <= MAX_REQUEST:
                    return self.response(413, {"error": "size_invalid"})
                payload = json.loads(self.rfile.read(size))
                if not isinstance(payload, dict) or set(payload) != {"scenario"}:
                    return self.response(400, {"error": "only_scenario_allowed"})
                result = simulate(payload["scenario"])
            except (ValueError, TypeError, KeyError, json.JSONDecodeError):
                return self.response(400, {"error": "bad_request"})
            store.save(result)
            return self.response(200, result)
    return Handler


def make_server(host: str = "127.0.0.1", port: int = 8765,
                database: str | Path = "runs.sqlite3"):
    store = Store(database)
    server = ThreadingHTTPServer((host, port), make_handler(store))
    server.daemon_threads = True
    server.lab_store = store
    return server


def main():
    parser = argparse.ArgumentParser(description="Local synthetic AuthChain test API")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--database", default="runs.sqlite3")
    args = parser.parse_args()
    server = make_server(args.host, args.port, args.database)
    print(f"Synthetic API: http://{server.server_address[0]}:{server.server_address[1]}")
    try: server.serve_forever()
    except KeyboardInterrupt: pass
    finally:
        server.shutdown()
        server.server_close()
        server.lab_store.close()


if __name__ == "__main__":
    main()
