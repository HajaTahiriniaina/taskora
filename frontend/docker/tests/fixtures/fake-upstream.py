"""Amont factice des scripts de routage : répond son nom (variable NAME).

Chemin quelconque ; la chaîne de requête choisit le comportement :
  delai=N    attend N secondes avant de répondre ;
  taille=N   répond N octets nuls, à 200 Kio/s.
Le corps reçu est lu en entier ; sa longueur est renvoyée dans X-Body-Length. Chaque requête écrit
« MÉTHODE URI » sur la sortie standard, dès la réception des en-têtes.
"""

import os
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

NAME = os.environ["NAME"]
CHUNK = 20 * 1024


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def answer(self):
        print(self.command, self.path, flush=True)
        query = parse_qs(urlsplit(self.path).query)
        remaining = int(self.headers.get("Content-Length") or 0)
        received = 0
        while remaining:
            block = self.rfile.read(min(remaining, 65536))
            if not block:
                break
            received += len(block)
            remaining -= len(block)
        time.sleep(float(query.get("delai", ["0"])[0]))
        size = int(query.get("taille", ["0"])[0])
        body = NAME.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(size or len(body)))
        self.send_header("X-Amont", NAME)
        self.send_header("X-Body-Length", str(received))
        self.end_headers()
        if self.command == "HEAD":
            return
        if not size:
            self.wfile.write(body)
            return
        while size:
            block = min(size, CHUNK)
            self.wfile.write(bytes(block))
            size -= block
            time.sleep(0.1)

    do_GET = do_HEAD = do_POST = do_PUT = do_PATCH = do_DELETE = answer


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128


Server(("0.0.0.0", int(os.environ.get("PORT", "80"))), Handler).serve_forever()
