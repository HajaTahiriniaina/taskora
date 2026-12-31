"""Amont factice des scripts de routage : répond son nom (variable NAME).

Chemin quelconque ; la chaîne de requête choisit le comportement :
  delai=N    attend N secondes avant de répondre ;
  taille=N   répond N octets nuls, à 200 Kio/s, ou sans attendre avec « rapide=1 ».
Le corps reçu est lu en entier ; sa longueur est renvoyée dans X-Body-Length. Chaque requête écrit
« MÉTHODE URI » sur la sortie standard, dès la réception des en-têtes.
Avec la variable JETON, /api/me répond comme identity à travers la gateway : 200 pour « Bearer <JETON> »,
sinon 401 ; l'origine de l'application mobile y reçoit ses en-têtes CORS.
"""

import os
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

NAME = os.environ["NAME"]
CHUNK = 20 * 1024
TOKEN = os.environ.get("JETON", "")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def answer(self):
        print(self.command, self.path, flush=True)
        if TOKEN and self.path == "/api/me":
            self.answer_me()
            return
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
            if "rapide" not in query:
                time.sleep(0.1)

    def answer_me(self):
        accepted = self.headers.get("Authorization") == "Bearer " + TOKEN
        body = b'{"id":1}' if accepted else b'{"code":401,"message":"Invalid JWT Token"}'
        self.send_response(200 if accepted else 401)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        if not accepted:
            self.send_header("WWW-Authenticate", "Bearer")
        if self.headers.get("Origin") == "https://localhost":
            self.send_header("Access-Control-Allow-Origin", "https://localhost")
        self.end_headers()
        self.wfile.write(body)

    do_GET = do_HEAD = do_POST = do_PUT = do_PATCH = do_DELETE = answer


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128


Server(("0.0.0.0", int(os.environ.get("PORT", "80"))), Handler).serve_forever()
