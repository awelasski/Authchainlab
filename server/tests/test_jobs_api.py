import json
import tempfile
import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from jobs_api import JobStore, make_server

def payload(scenario="strict", **kwargs):
    data = dict(scenario=scenario, title="Executive synthetic demo",
                identifiers={"A":"TEST-ALPHA","B":"TEST-CONTACT","C":"TEST-CHARLIE"},
                notes="No live credentials")
    data.update(kwargs)
    return data

class QueueTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.file=Path(self.temp.name)/"jobs.db"
        self.store=JobStore(self.file)
    def tearDown(self):
        self.store.close();self.temp.cleanup()

    def test_lifecycle_and_labels(self):
        j,created=self.store.add(payload("sticky-fixture"))
        self.assertTrue(created);self.assertEqual(j["status"],"queued")
        self.assertTrue(self.store.work_once())
        done=self.store.get(j["id"])
        self.assertEqual(done["status"],"completed")
        self.assertEqual(done["result"]["authenticated_label"],"TEST-CHARLIE")
        self.assertEqual([e["status"] for e in done["events"]],
                         ["queued","leased","running","completed"])

    def test_ssorender_not_server_subject(self):
        j,_=self.store.add(payload("seamless-fixture"));self.store.work_once()
        result=self.store.get(j["id"])["result"]
        self.assertEqual(result["authenticated_label"],"TEST-ALPHA")
        self.assertEqual(result["displayed_label"],"TEST-CHARLIE")

    def test_deduplicate_idempotency(self):
        j,_=self.store.add(payload(idempotency_key="same-001"))
        again,created=self.store.add(payload(idempotency_key="same-001"))
        self.assertFalse(created);self.assertEqual(j["id"],again["id"])
        with self.assertRaisesRegex(ValueError,"idempotency_conflict"):
            self.store.add(payload("seamless-fixture",idempotency_key="same-001"))

    def test_cancel_before_run(self):
        j,_=self.store.add(payload())
        cancel=self.store.cancel(j["id"]);self.assertEqual(cancel["status"],"cancelled")
        self.assertFalse(self.store.work_once())
        self.assertIsNone(self.store.get(j["id"])["result"])

    def test_cancel_while_running(self):
        j,_=self.store.add(payload())
        def work():self.store.work_once(pause=.09)
        th=threading.Thread(target=work);th.start()
        deadline=time.monotonic()+1
        while self.store.get(j["id"])["status"]!="running" and time.monotonic()<deadline:
            time.sleep(.005)
        self.store.cancel(j["id"]);th.join(2)
        self.assertEqual(self.store.get(j["id"])["status"],"cancelled")

    def test_retry_bounded(self):
        j,_=self.store.add(payload(failure_mode="transient-once"))
        self.assertTrue(self.store.work_once())
        self.assertEqual(self.store.get(j["id"])["status"],"retry")
        self.assertTrue(self.store.work_once())
        done=self.store.get(j["id"])
        self.assertEqual(done["status"],"completed")
        self.assertEqual(done["attempts"],2)

    def test_terminal_failure(self):
        j,_=self.store.add(payload(failure_mode="terminal"))
        self.store.work_once()
        self.assertEqual(self.store.get(j["id"])["status"],"failed")
        self.assertFalse(self.store.work_once())

    def test_recover_leased_after_restart(self):
        j,_=self.store.add(payload())
        self.assertEqual(self.store.step(),j["id"])
        self.store.close()
        self.store=JobStore(self.file)
        self.assertEqual(self.store.get(j["id"])["status"],"retry")
        self.store.work_once()
        self.assertEqual(self.store.get(j["id"])["status"],"completed")

    def test_invalid_payload(self):
        bad=[
            payload(identifiers={"A":"79990000000","B":"TEST-CONTACT","C":"TEST-CHARLIE"}),
            payload(identifiers={"A":"TEST-X","B":"TEST-X","C":"TEST-Z"}),
            payload(failure_mode="live"),
            payload(title=""),
            payload(secret="password"),
        ]
        for p in bad:
            with self.subTest(p=p),self.assertRaises(ValueError):
                self.store.add(p)

    def test_concurrent_add_unique_ids(self):
        with ThreadPoolExecutor(max_workers=8) as pool:
            ids=list(pool.map(lambda i:self.store.add(payload(title=f"Task {i}"))[0]["id"],range(30)))
        self.assertEqual(len(set(ids)),30)
        self.assertEqual(len(self.store.list(100)),30)

class HttpTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory()
        cls.server=make_server("127.0.0.1",0,Path(cls.temp.name)/"http.db",start_worker=False)
        cls.thread=threading.Thread(target=cls.server.serve_forever,daemon=True)
        cls.thread.start()
        cls.base=f"http://127.0.0.1:{cls.server.server_address[1]}"
    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown();cls.server.server_close();cls.thread.join(2)
        cls.server.lab_runner.close();cls.server.lab_store.close();cls.temp.cleanup()
    def call(self,path,body=None):
        data=json.dumps(body).encode() if body is not None else None
        req=Request(self.base+path,data=data,headers={"Content-Type":"application/json"} if data else {})
        try:
            with urlopen(req,timeout=4) as r:return r.status,json.load(r)
        except HTTPError as e:return e.code,json.load(e)
    def test_create_list_cancel(self):
        code,j=self.call("/api/v2/jobs",payload())
        self.assertEqual(code,201)
        code,arr=self.call("/api/v2/jobs?limit=20")
        self.assertEqual(code,200)
        self.assertIn(j["id"],[item["id"] for item in arr["jobs"]])
        code,c=self.call(f"/api/v2/jobs/{j['id']}/cancel",{})
        self.assertEqual(code,200);self.assertEqual(c["status"],"cancelled")
    def test_unknown_and_reject(self):
        self.assertEqual(self.call("/api/v2/jobs/no-such-id")[0],404)
        self.assertEqual(self.call("/api/v2/jobs",{"scenario":"real"})[0],400)

if __name__=="__main__":unittest.main()
