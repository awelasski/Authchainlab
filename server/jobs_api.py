"""Persistent synthetic job queue. Not connected to any provider."""
from __future__ import annotations

import json
import re
import sqlite3
import threading
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from uuid import uuid4

try:
    from lab_api import simulate
except ImportError:
    from server.lab_api import simulate

ALLOWED = {"strict", "sticky-fixture", "seamless-fixture"}
IDENTIFIER = re.compile(r"^TEST-[A-Za-z0-9_-]{1,24}$")
STATES = {"queued", "leased", "running", "retry", "completed", "failed", "cancelled"}
FINAL = {"completed", "failed", "cancelled"}
MAX_BODY = 4096

def stamp():
    return datetime.now(timezone.utc).isoformat()

def check_payload(payload):
    if not isinstance(payload, dict) or set(payload) - {"scenario", "title", "identifiers", "notes", "idempotency_key", "failure_mode"}:
        raise ValueError("invalid_fields")
    scenario = payload.get("scenario")
    ids = payload.get("identifiers")
    if scenario not in ALLOWED or not isinstance(ids, dict) or set(ids) != {"A", "B", "C"}:
        raise ValueError("invalid_scenario_or_identifiers")
    values = list(ids.values())
    if not all(isinstance(x, str) and IDENTIFIER.fullmatch(x) for x in values) or len(set(values)) != 3:
        raise ValueError("invalid_test_identifier")
    title, notes = payload.get("title", ""), payload.get("notes", "")
    key, failure = payload.get("idempotency_key", ""), payload.get("failure_mode", "none")
    if not isinstance(title, str) or not 1 <= len(title.strip()) <= 64:
        raise ValueError("invalid_title")
    if not isinstance(notes, str) or len(notes) > 160:
        raise ValueError("invalid_notes")
    if not isinstance(key, str) or len(key) > 64 or (key and not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", key)):
        raise ValueError("invalid_idempotency_key")
    if failure not in ("none", "transient-once", "terminal"):
        raise ValueError("invalid_failure_mode")
    return {"scenario": scenario, "title": title.strip(), "identifiers": dict(ids),
            "notes": notes, "idempotency_key": key, "failure_mode": failure}

class JobStore:
    def __init__(self, path=":memory:"):
        self.lock = threading.RLock()
        self.db = sqlite3.connect(str(path), check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        with self.lock, self.db:
            self.db.execute("""CREATE TABLE IF NOT EXISTS jobs(
              id TEXT PRIMARY KEY, status TEXT NOT NULL, payload TEXT NOT NULL,
              idempotency_key TEXT UNIQUE, created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
              attempts INTEGER NOT NULL DEFAULT 0, max_attempts INTEGER NOT NULL DEFAULT 2,
              next_at REAL NOT NULL DEFAULT 0, result_json TEXT, error TEXT, cancel_requested INTEGER DEFAULT 0
            )""")
            self.db.execute("""CREATE TABLE IF NOT EXISTS events(
              id INTEGER PRIMARY KEY AUTOINCREMENT, job_id TEXT NOT NULL, at TEXT NOT NULL,
              status TEXT NOT NULL, detail TEXT NOT NULL
            )""")
            # A process cannot continue a vanished worker's in-memory operation.
            self.db.execute("UPDATE jobs SET status='retry',next_at=0, updated_at=? WHERE status IN ('leased','running')", (stamp(),))

    def _event(self, jid, status, detail):
        self.db.execute("INSERT INTO events(job_id,at,status,detail) VALUES (?,?,?,?)",
                        (jid, stamp(), status, detail))

    def _view(self, row):
        r=dict(row)
        r["payload"]=json.loads(r["payload"])
        r["result"]=json.loads(r.pop("result_json")) if r["result_json"] else None
        r["cancel_requested"]=bool(r["cancel_requested"])
        r["events"]=[dict(v) for v in self.db.execute(
            "SELECT at,status,detail FROM events WHERE job_id=? ORDER BY id", (r["id"],)).fetchall()]
        return r

    def add(self,payload):
        p=check_payload(payload)
        with self.lock, self.db:
            key=p["idempotency_key"] or None
            if key:
                row=self.db.execute("SELECT * FROM jobs WHERE idempotency_key=?", (key,)).fetchone()
                if row:
                    if json.loads(row["payload"]) != p:
                        raise ValueError("idempotency_conflict")
                    return self._view(row), False
            jid=str(uuid4())
            now=stamp()
            self.db.execute("INSERT INTO jobs(id,status,payload,idempotency_key,created_at,updated_at) VALUES(?,?,?,?,?,?)",
                            (jid,"queued",json.dumps(p,ensure_ascii=False),key,now,now))
            self._event(jid,"queued","Задание создано")
            return self.get(jid),True

    def get(self,jid):
        with self.lock:
            row=self.db.execute("SELECT * FROM jobs WHERE id=?", (jid,)).fetchone()
            return self._view(row) if row else None

    def list(self,limit=50):
        with self.lock:
            rows=self.db.execute("SELECT * FROM jobs ORDER BY created_at DESC,rowid DESC LIMIT ?",(max(1,min(100,limit)),)).fetchall()
            return [self._view(r) for r in rows]

    def cancel(self,jid):
        with self.lock,self.db:
            row=self.db.execute("SELECT status FROM jobs WHERE id=?", (jid,)).fetchone()
            if not row:return None
            if row["status"] in FINAL:return self.get(jid)
            if row["status"] in ("queued","retry"):
                self.db.execute("UPDATE jobs SET status='cancelled',cancel_requested=1,updated_at=? WHERE id=?", (stamp(),jid))
                self._event(jid,"cancelled","Отменено до запуска")
            else:
                self.db.execute("UPDATE jobs SET cancel_requested=1,updated_at=? WHERE id=?",(stamp(),jid))
                self._event(jid,"running","Запрошена отмена")
            return self.get(jid)

    def step(self):
        with self.lock,self.db:
            row=self.db.execute("""SELECT * FROM jobs WHERE status IN ('queued','retry') AND next_at <= ?
                                  ORDER BY created_at,rowid LIMIT 1""",(time.time(),)).fetchone()
            if not row:return None
            jid=row["id"]
            updated=self.db.execute("UPDATE jobs SET status='leased',updated_at=? WHERE id=? AND status IN ('queued','retry')",
                                    (stamp(),jid))
            if not updated.rowcount:return None
            self._event(jid,"leased","Исполнитель получил задачу")
            return jid

    def process(self,jid, pause=0):
        with self.lock,self.db:
            row=self.db.execute("SELECT * FROM jobs WHERE id=?",(jid,)).fetchone()
            if not row or row["status"]!="leased":return
            if row["cancel_requested"]:
                self._final(jid,"cancelled",None,"cancel_requested")
                return
            attempts=row["attempts"]+1
            self.db.execute("UPDATE jobs SET status='running', attempts=?, updated_at=? WHERE id=?",
                            (attempts,stamp(),jid))
            self._event(jid,"running",f"Синтетическая попытка {attempts}")
            payload=json.loads(row["payload"])
        if pause:time.sleep(pause)
        with self.lock,self.db:
            current=self.db.execute("SELECT * FROM jobs WHERE id=?",(jid,)).fetchone()
            if current["cancel_requested"]:
                self._final(jid,"cancelled",None,"cancel_requested")
            elif payload["failure_mode"]=="terminal":
                self._final(jid,"failed",None,"synthetic_terminal")
            elif payload["failure_mode"]=="transient-once" and attempts==1:
                if attempts < current["max_attempts"]:
                    self.db.execute("UPDATE jobs SET status='retry',next_at=?,error=?,updated_at=? WHERE id=?",
                                    (time.time(), "synthetic_transient",stamp(),jid))
                    self._event(jid,"retry","Повтор после синтетического временного сбоя")
                else:self._final(jid,"failed",None,"retry_exhausted")
            else:
                result=simulate(payload["scenario"])
                ids=payload["identifiers"]
                for name,key in (("authenticated_label","authenticated_subject"),("service_label","service_subject"),("displayed_label","displayed_subject")):
                    result[name]=ids[result[key]]
                result["manual_demo"]={"title":payload["title"],"notes":payload["notes"],"identifiers":dict(ids)}
                self._final(jid,"completed",result,None)

    def _final(self,jid,status,result,error):
        self.db.execute("""UPDATE jobs SET status=?,result_json=?,error=?,updated_at=? WHERE id=?""",
                        (status,json.dumps(result,ensure_ascii=False) if result is not None else None,error,stamp(),jid))
        self._event(jid,status,"Готово" if status=="completed" else (error or status))

    def work_once(self,pause=0):
        jid=self.step()
        if not jid:return False
        self.process(jid,pause)
        return True

    def close(self):
        with self.lock:self.db.close()

class JobRunner:
    def __init__(self,store,poll_interval=.03):
        self.store=store;self.interval=poll_interval;self.stop=threading.Event()
        self.thread=threading.Thread(target=self.loop,name="synthetic-job-worker",daemon=True)
    def start(self):
        self.thread.start()
    def loop(self):
        while not self.stop.is_set():
            if not self.store.work_once(): self.stop.wait(self.interval)
    def close(self):
        self.stop.set()
        if self.thread.ident is not None:
            self.thread.join(timeout=5)

def handler_for(store):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*_):pass
        def send_json(self,status,obj):
            body=json.dumps(obj,ensure_ascii=False).encode()
            self.send_response(status)
            self.send_header("Content-Type","application/json; charset=utf-8")
            self.send_header("Content-Length",str(len(body)))
            self.send_header("Cache-Control","no-store")
            self.end_headers()
            self.wfile.write(body)
        def do_GET(self):
            u=urlsplit(self.path)
            if u.path=="/api/v2/jobs":
                try:limit=int(parse_qs(u.query).get("limit",["50"])[0])
                except ValueError:return self.send_json(400,{"error":"bad_limit"})
                return self.send_json(200,{"synthetic":True,"jobs":store.list(limit)})
            if u.path.startswith("/api/v2/jobs/"):
                job=store.get(u.path[len("/api/v2/jobs/"):])
                return self.send_json(200,job) if job else self.send_json(404,{"error":"not_found"})
            return self.send_json(404,{"error":"not_found"})
        def do_POST(self):
            u=urlsplit(self.path).path
            if u.endswith("/cancel") and u.startswith("/api/v2/jobs/"):
                jid=u[len("/api/v2/jobs/"):-len("/cancel")].rstrip("/")
                result=store.cancel(jid)
                return self.send_json(200,result) if result else self.send_json(404,{"error":"not_found"})
            if u!="/api/v2/jobs":return self.send_json(404,{"error":"not_found"})
            try:
                size=int(self.headers.get("Content-Length","0"))
                if size<1 or size>MAX_BODY:return self.send_json(413,{"error":"size_invalid"})
                payload=json.loads(self.rfile.read(size))
                job,created=store.add(payload)
            except (ValueError,TypeError,KeyError,json.JSONDecodeError) as e:
                return self.send_json(400,{"error":str(e)})
            self.send_json(201 if created else 200,job)
    return Handler

def make_server(host="127.0.0.1",port=8770,database="synthetic_jobs.sqlite3",start_worker=True):
    store=JobStore(database)
    server=ThreadingHTTPServer((host,port),handler_for(store))
    server.daemon_threads=True
    server.lab_store=store
    server.lab_runner=JobRunner(store)
    if start_worker:server.lab_runner.start()
    return server

if __name__=="__main__":
    import argparse
    p=argparse.ArgumentParser()
    p.add_argument("--host",default="127.0.0.1")
    p.add_argument("--port",type=int,default=8770)
    p.add_argument("--database",default="synthetic_jobs.sqlite3")
    a=p.parse_args()
    srv=make_server(a.host,a.port,a.database)
    print("Synthetic job API running on",srv.server_address)
    try:srv.serve_forever()
    finally:
        srv.shutdown();srv.server_close()
        srv.lab_runner.close();srv.lab_store.close()
