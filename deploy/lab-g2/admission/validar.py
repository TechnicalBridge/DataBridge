"""Comprueba semántica HTTP en loopback con un upstream sintético."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import socket
import subprocess
from tempfile import TemporaryDirectory
from threading import Condition, Event, Thread
import time


def comprobar(nginx):
    received = []
    entered = Condition()
    release = Event()

    class Stub(BaseHTTPRequestHandler):
        def do_GET(self):
            with entered:
                received.append(self.path)
                entered.notify_all()
            if self.path == "/api/prueba":
                release.wait(8)
            status = 429 if self.path == "/api/cuota-java" else 204
            self.send_response(status)
            if status == 429:
                self.send_header("Retry-After", "3")
            self.end_headers()

        do_POST = do_GET

        def log_message(self, *args):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Stub) as upstream, TemporaryDirectory() as folder:
        t = Thread(target=upstream.serve_forever, daemon=True)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        conf = Path(__file__).with_name("nginx.conf.template").read_text(encoding="utf-8")
        conf = conf.replace("@PORTAL_PORT@", str(port)).replace("@STUB_PORT@", str(upstream.server_port))
        work = Path(folder)
        (work / "nginx.conf").write_text(conf, encoding="utf-8")
        (work / "logs").mkdir()
        (work / "temp").mkdir()
        env = {k: v for k, v in os.environ.items() if k.upper() in {"SYSTEMROOT", "WINDIR", "PATH", "TEMP", "TMP"}}
        args = [nginx, "-p", work.as_posix() + "/", "-c", "nginx.conf"]
        subprocess.run(args + ["-t"], cwd=work, env=env, check=True, timeout=10)
        process = subprocess.Popen(args, cwd=work, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        t.start()
        try:
            def request(path, method="GET"):
                conn = HTTPConnection("127.0.0.1", port, timeout=4)
                try:
                    conn.request(method, path)
                    response = conn.getresponse()
                    response.read()
                    return response.status, response.getheader("Retry-After")
                finally:
                    conn.close()

            for attempt in range(30):
                try:
                    assert request("/api/lista") == (204, None)
                    break
                except OSError:
                    if attempt == 29 or process.poll() is not None:
                        raise
                    time.sleep(0.1)
            statuses = [request("/api/auth/acceso", "POST") for _ in range(4)]
            assert statuses == [(204, None)] * 3 + [(429, None)]
            assert received.count("/api/auth/acceso") == 3
            assert request("/api/auth/refresh", "POST") == (204, None)
            assert request("/api/cuota-java") == (429, "3")
            with ThreadPoolExecutor(2) as pool:
                try:
                    inflight = [pool.submit(request, "/api/prueba") for _ in range(2)]
                    with entered:
                        assert entered.wait_for(lambda: received.count("/api/prueba") == 2, timeout=3)
                    assert request("/api/prueba") == (429, None)
                    assert received.count("/api/prueba") == 2
                finally:
                    release.set()
                assert [f.result() for f in inflight] == [(204, None)] * 2
            assert request("/api/prueba") == (204, None)
        finally:
            subprocess.run(args + ["-s", "stop"], cwd=work, env=env, timeout=10, capture_output=True)
            if process.poll() is None:
                process.wait(timeout=10)
            upstream.shutdown()
    return dict(syntax="PASS", tasa_y_rafaga="PASS", concurrencia_y_liberacion="PASS",
                rechazo_sin_upstream="PASS", renovacion_excluida="PASS", retry_after_upstream="PASS")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("nginx", type=lambda s: str(Path(s).resolve(strict=True)))
    print(json.dumps(comprobar(parser.parse_args().nginx)))


