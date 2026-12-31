#!/usr/bin/env python3
"""SC-PROD-519 : mémoire de la pile de production sous des charges réelles, sur le petit serveur jetable de
petit-vps-check.sh (CI seulement, cgroup v2). Usage : memoire-check.py <dossier des exports Trello>

Relevé par conteneur, toutes les 0,3 s : mémoire que le noyau ne peut pas reprendre (anonyme, partagée et
noyau), pic du cgroup (cache de fichiers compris, indicatif), swap. Échec si : un arrêt OOM, un redémarrage,
un service malade, plus de 90 % de mem_limit non récupérable, ou une réponse inattendue.
Variables : SESSION (jeton), SUIVANTE (SHA à déployer), SLICE (cgroup commun). N'affiche aucun secret.
"""

import collections
import functools
import http.client
import io
import json
import os
import random
import secrets
import socket
import ssl
import struct
import subprocess
import sys
import threading
import time
import zipfile
import zlib

HOST = "taskora.exemple.test"
PROJECT = "taskora-ci-petit"
CADDY = "10.213.80.2"  # docker-compose.prod.yml
VISITORS = 40
MIB = 1024 * 1024
SERVICES = ("caddy", "web", "gateway", "identity", "board", "attachment", "notification", "import", "converter", "database")
SLICE = os.environ["SLICE"]
TLS = ssl._create_unverified_context()  # autorité locale de Caddy
AUTH = {"Authorization": "Bearer " + os.environ["SESSION"]}
problems = []


def run(*command, check=True):
    return subprocess.run(command, check=check, capture_output=True, text=True, errors="replace").stdout


def taskora(*arguments, tool="taskora.sh"):
    done = subprocess.run(["deploy/" + tool, *arguments], capture_output=True, text=True, errors="replace")
    if done.returncode:
        problems.append(f"{tool} {arguments[0]} : code {done.returncode}")
        print((done.stdout + done.stderr)[-3000:])
    return done.stdout


# ------------------------------------------------------------------ relevé


def counters(path):
    def read(name):
        with open(f"{path}/{name}", encoding="ascii") as f:
            return f.read()

    stat = {k: int(v) for k, v in (line.split() for line in read("memory.stat").splitlines())}
    events = {k: int(v) for k, v in (line.split() for line in read("memory.events").splitlines())}
    fixed = stat["anon"] + stat["shmem"] + stat.get("kernel", 0) - stat.get("slab_reclaimable", 0)
    return {
        "fixe": fixed,
        "pic": int(read("memory.peak")),
        "swap": int(read("memory.swap.current")),
        "oom": events.get("oom_kill", 0),
    }


class Sampler(threading.Thread):
    def __init__(self):
        super().__init__(daemon=True)
        self.lock = threading.Lock()
        self.phase = "repos"
        self.max = collections.defaultdict(lambda: collections.defaultdict(int))
        self.now = {}
        self.paths = {}

    def discover(self):
        rows = run("docker", "ps", "--format", '{{.ID}} {{.Label "com.docker.compose.service"}} {{.Label "com.docker.compose.oneoff"}} {{.Image}}', check=False)
        paths = {}
        for row in rows.splitlines():
            parts = row.split(" ")
            container, service, oneoff, image = parts[0], parts[1], parts[2], parts[-1]
            if "versitygw" in image or "seaweedfs" in image or image.startswith("registry"):
                continue
            name = service or image.split("/")[-1].split(":")[0].split("@")[0]
            if oneoff == "True":
                name += " (tâche)"
            elif not service:
                name += " (copies)"
            pid = run("docker", "inspect", "-f", "{{.State.Pid}}", container, check=False).strip()
            try:
                with open(f"/proc/{pid}/cgroup", encoding="ascii") as f:
                    paths[container] = (name, "/sys/fs/cgroup" + f.read().strip().split("::", 1)[1])
            except OSError:
                continue
        self.paths = paths

    def run(self):
        tick = 0
        while True:
            if tick % 5 == 0:
                self.discover()
            tick += 1
            self.read()
            time.sleep(0.3)

    def read(self):
        for name, path in [*self.paths.values(), ("TOTAL", SLICE)]:
            try:
                values = counters(path)
            except (OSError, ValueError, KeyError):
                continue
            with self.lock:
                self.now[name] = values
                for key, value in values.items():
                    for phase in (self.phase, "tout"):
                        cell = (phase, key)
                        self.max[name][cell] = max(self.max[name][cell], value)


# ------------------------------------------------------------------ requêtes


def from_address(address):
    """Connexion directe à Caddy depuis cette adresse : par le port publié, toutes se confondraient."""
    return lambda _, timeout, source: socket.create_connection((CADDY, 443), timeout, (address, 0))


def call(method, path, body=None, headers=None, timeout=600, discard=False, address=None):
    """Code et corps ; 0 si la connexion est coupée."""
    connection = http.client.HTTPSConnection(HOST, context=TLS, timeout=timeout)
    if address:
        connection._create_connection = from_address(address)
    try:
        if isinstance(body, (dict, list)):
            body, headers = json.dumps(body).encode(), {**(headers or {}), "Content-Type": "application/json"}
        connection.request(method, path, body=body, headers={**AUTH, **(headers or {})})
        response = connection.getresponse()
        if discard:
            size = 0
            while chunk := response.read(MIB):
                size += len(chunk)
            return response.status, size
        return response.status, response.read()
    except OSError as error:
        return 0, type(error).__name__.encode()
    finally:
        connection.close()


def expect(label, wanted, method, path, body=None, headers=None):
    status, content = call(method, path, body, headers)
    if status not in wanted:
        problems.append(f"{label} : HTTP {status}")
        print(f"  {label} : HTTP {status} {content[:200]!r}")
        return None
    return json.loads(content) if content else {}


def upload(path, name, content, mime="application/octet-stream"):
    """Envoi multipart sans tout recopier ; « content » : octets ou fichier."""
    boundary = "taskora" + secrets.token_hex(12)
    head = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\n'
        f"Content-Type: {mime}\r\n\r\n"
    ).encode()
    tail = f"\r\n--{boundary}--\r\n".encode()
    size = len(content) if isinstance(content, bytes) else os.fstat(content.fileno()).st_size

    def parts():
        yield head
        if isinstance(content, bytes):
            yield content
        else:
            while chunk := content.read(MIB):
                yield chunk
        yield tail

    headers = {
        "Content-Type": "multipart/form-data; boundary=" + boundary,
        "Content-Length": str(len(head) + size + len(tail)),
    }
    return call("POST", path, parts(), headers)


def together(jobs):
    """Lance toutes les fonctions en même temps et rend leurs résultats."""
    results = [None] * len(jobs)

    def work(i, job):
        try:
            results[i] = job()
        except Exception as error:  # noqa: BLE001 : rapporté comme un problème
            problems.append(f"charge interrompue : {type(error).__name__}")

    threads = [threading.Thread(target=work, args=pair) for pair in enumerate(jobs)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    return results


class Reader(threading.Thread):
    """Un utilisateur qui continue de lire pendant chaque charge : aucune erreur, délai relevé."""

    def __init__(self, paths):
        super().__init__(daemon=True)
        self.paths = paths
        self.codes = collections.Counter()
        self.slowest = 0.0
        self.pause = threading.Event()
        self.idle = threading.Event()

    def run(self):
        while True:
            if self.pause.is_set():
                self.idle.set()
                time.sleep(0.2)
                continue
            self.idle.clear()
            for path in self.paths:
                start = time.monotonic()
                status, _ = call("GET", path, timeout=120)
                self.codes[status] += 1
                self.slowest = max(self.slowest, time.monotonic() - start)
            time.sleep(0.5)


# ------------------------------------------------------------------ fichiers


def png(width, height):
    rows = b"".join(b"\0" + bytes([(y * 7) % 256]) * (width * 3) for y in range(64))
    packer, data = zlib.compressobj(6), b""
    for _ in range(height // 64):
        data += packer.compress(rows)
    data += packer.flush()

    def chunk(kind, content):
        return struct.pack(">I", len(content)) + kind + content + struct.pack(">I", zlib.crc32(kind + content))

    header = struct.pack(">IIBBBBB", width, height // 64 * 64, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", data) + chunk(b"IEND", b"")


def office(kind, main, content, extra=()):
    out = io.BytesIO()
    types = "".join(f'<Override PartName="/{n}" ContentType="{t}"/>' for n, t, _ in [(main, kind, ""), *extra])
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(
            "[Content_Types].xml",
            '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
            '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
            f'<Default Extension="xml" ContentType="application/xml"/>{types}</Types>',
        )
        z.writestr(
            "_rels/.rels",
            '<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
            '<Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" '
            f'Target="{main}"/></Relationships>',
        )
        z.writestr(main, content)
        for name, _, text in extra:
            z.writestr(name, text)
    return out.getvalue()


def docx(paragraphs):
    words = "projet livraison équipe carte tableau réunion planning budget validation client".split()
    source = random.Random(1)
    body = "".join(
        "<w:p><w:r><w:t>" + " ".join(source.choices(words, k=60)) + "</w:t></w:r></w:p>" for _ in range(paragraphs)
    )
    return office(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml",
        "word/document.xml",
        '<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
        f"<w:body>{body}</w:body></w:document>",
    )


# ------------------------------------------------------------------ charges


def prepare():
    board = expect("tableau", (201,), "POST", "/api/boards", {"title": "Mesure"})["id"]
    lists = [expect("liste", (201,), "POST", f"/api/boards/{board}/lists", {"title": f"L{i}"})["id"] for i in range(5)]
    card = expect("carte", (201,), "POST", f"/api/lists/{lists[0]}/cards", {"title": "Fichiers"})["id"]
    return board, lists, card


def visitors(board, lists):
    """40 personnes à la fois, 90 s : lectures et écritures. Une adresse chacune, sinon la limite par adresse de
    web (50 requêtes par seconde) refuserait cette charge, bien plus rapide que de vraies personnes."""
    addresses = [f"198.18.0.{i + 1}" for i in range(VISITORS)]  # plage réservée aux essais de charge
    for address in addresses:
        run("sudo", "ip", "address", "add", address + "/32", "dev", "lo")
    codes = collections.Counter()
    end = time.monotonic() + 90

    def visitor(i):
        source = random.Random(i)
        ask = functools.partial(call, address=addresses[i])
        while time.monotonic() < end:
            listed = source.choice(lists)
            status, content = ask("POST", f"/api/lists/{listed}/cards", {"title": f"Carte {i}"})
            codes[status] += 1
            if status == 201:
                card = json.loads(content)["id"]
                codes[ask("POST", f"/api/cards/{card}/comments", {"content": "Un commentaire"})[0]] += 1
            for path in ("/api/boards", f"/api/boards/{board}", f"/api/boards/{board}/cards", "/api/notifications", "/api/me", "/"):
                codes[ask("GET", path, discard=True)[0]] += 1

    together([lambda i=i: visitor(i) for i in range(VISITORS)])
    print(f"  réponses : {dict(codes)}")
    if set(codes) - {200, 201}:
        problems.append(f"visiteurs : {dict(codes)}")


def files(card):
    """Quatre envois de 100 Mo à la fois (ATTACHMENT_UPLOAD_CONCURRENCY), puis quatre téléchargements, deux fois."""
    path = "/tmp/taskora-cent-mo.bin"
    with open(path, "wb") as f:
        for _ in range(100):
            f.write(os.urandom(MIB))

    def send():
        with open(path, "rb") as f:
            return upload(f"/api/cards/{card}/attachments", "gros.bin", f)

    for _ in range(2):
        sent = together([send] * 4)
        if [r and r[0] for r in sent] != [201] * 4:
            problems.append(f"envois de 100 Mo : {[r and r[0] for r in sent]}")
            continue
        ids = [json.loads(r[1])["id"] for r in sent]
        got = together([lambda i=i: call("GET", f"/api/attachments/{i}/content", discard=True) for i in ids])
        if got != [(200, 100 * MIB)] * 4:
            problems.append(f"téléchargements de 100 Mo : {got}")
    os.remove(path)


def pictures(card):
    """Images de 60 millions de pixels, la limite des miniatures, avec leur miniature."""
    picture = png(8000, 7488)
    sent = together([lambda: upload(f"/api/cards/{card}/attachments", "photo.png", picture, "image/png")] * 4)
    if [r and r[0] for r in sent] != [201] * 4:
        problems.append(f"images : {[r and r[0] for r in sent]}")


def documents(card):
    """Trois longs documents convertis en PDF en même temps, deux fois."""
    mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    content = docx(6000)
    for _ in range(2):
        ids = []
        for _ in range(3):
            status, body = upload(f"/api/cards/{card}/attachments", "long.docx", content, mime)
            if status != 201:
                problems.append(f"document : HTTP {status}")
                return
            ids.append(json.loads(body)["id"])
        start = time.monotonic()
        done = together([lambda i=i: call("GET", f"/api/attachments/{i}/preview")[0] for i in ids])
        print(f"  conversions : {done}, {time.monotonic() - start:.0f} s")
        if done != [200] * 3:
            problems.append(f"conversions : {done}")


def imports(folder):
    """Exports à la limite de 20 Mio (import-memory.py) : réaliste, jetons, éléments, commande de 64 Mio, puis
    trois personnes à la fois (503 : attente de plus de 20 s, prévu par SC-IMPORT-041)."""
    boards = []

    def send(name):
        with open(f"{folder}/{name}.json", "rb") as f:
            start = time.monotonic()
            status, body = upload("/api/import/trello", "export.json", f, "application/json")
        print(f"  import {name} : HTTP {status}, {time.monotonic() - start:.0f} s")
        if status == 201:
            boards.append(json.loads(body)["boardId"])
        return status

    for name in ("M1", "M2", "M3", "M4", "M1"):
        if send(name) != 201:
            problems.append(f"import {name} refusé")
    codes = together([lambda: send("M1")] * 3)
    if 201 not in codes or set(codes) - {201, 503}:
        problems.append(f"imports simultanés : {codes}")
    return boards


def purge(boards):
    """Tableaux importés mis à la corbeille, vieillis de 40 jours, effacés par la purge planifiée."""
    for board in boards:
        expect("corbeille", (200, 204), "DELETE", f"/api/boards/{board}")
    ids = ",".join(str(int(b)) for b in boards)
    sql = lambda query: taskora(  # noqa: E731
        "compose", "exec", "-T", "database", "sh", "-c",
        f'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B taskora -e "{query}"',
    ).strip()  # fmt: skip
    sql(f"UPDATE board SET deleted_at = deleted_at - INTERVAL 40 DAY WHERE id IN ({ids})")
    end = time.monotonic() + 600
    while (left := sql(f"SELECT COUNT(*) FROM board WHERE id IN ({ids})")) != "0":
        if time.monotonic() > end or problems:
            problems.append(f"purge : {left} tableau(x) restant(s)")
            return
        time.sleep(3)


def released(sampler, card):
    """Sans activité, la mémoire d'une grosse charge est rendue : sinon la surveillance (90 %) alerterait sans fin
    sur un serveur de 4 Go. 2 700 Mio : 90 % de 3 900, moins 500 pour le système et 300 de marge. LibreOffice s'arrête, puis repart à la demande."""
    start = time.monotonic()
    while True:
        total, office = sampler.now["TOTAL"]["fixe"] // MIB, sampler.now["converter"]["fixe"] // MIB
        if total <= 2700 and office <= 60:
            break
        if time.monotonic() - start > 780:
            problems.append(f"mémoire non rendue : total {total} Mio, converter {office} Mio")
            break
        time.sleep(5)
    print(f"  mémoire rendue en {time.monotonic() - start:.0f} s : total {total} Mio, converter {office} Mio")
    status, body = upload(f"/api/cards/{card}/attachments", "court.docx", docx(20),
                          "application/vnd.openxmlformats-officedocument.wordprocessingml.document")  # fmt: skip
    if status != 201 or call("GET", f"/api/attachments/{json.loads(body)['id']}/preview")[0] != 200:
        problems.append("conversion après l'arrêt de LibreOffice")


def copies():
    taskora("envoyer", tool="sauvegarde.sh")
    taskora("verifier", tool="sauvegarde.sh")


def state():
    rows = {}
    for service in SERVICES:
        container = run("docker", "ps", "-aq", "--filter", f"label=com.docker.compose.project={PROJECT}",
                        "--filter", f"label=com.docker.compose.service={service}", "--filter", "label=com.docker.compose.oneoff=False").split()  # fmt: skip
        seen = json.loads(run("docker", "inspect", *container))[0]
        status = seen["State"]
        rows[service] = (
            seen["Id"],
            status["Status"],
            (status.get("Health") or {"Status": "healthy"})["Status"],
            str(seen["RestartCount"]),
            str(status["OOMKilled"]).lower(),
            seen["HostConfig"]["Memory"],
        )
    return rows


def verdict(before, after, phase, same=True):
    for service, (container, status, health, restarts, killed, _) in after.items():
        if (status, health, restarts, killed) != ("running", "healthy", "0", "false"):
            problems.append(f"{phase} : {service} {status} {health}, {restarts} redémarrage(s), OOMKilled {killed}")
        if same and container != before[service][0]:
            problems.append(f"{phase} : {service} recréé")


def table(sampler, limits, phases):
    lines = [
        "## SC-PROD-519 : mémoire du petit serveur (Mio)",
        "",
        "Mémoire non récupérable, au plus haut de chaque charge ; « cgroup » compte aussi le cache de fichiers.",
        "",
        "| Conteneur | limite | " + " | ".join(phases) + " | plus haut | cgroup | swap |",
        "|---|---|" + "---|" * (len(phases) + 3),
    ]
    for name in sorted(sampler.max, key=lambda n: (n == "TOTAL", "(" in n, n)):
        cells = sampler.max[name]
        limit = limits.get(name)
        row = [name, str(limit // MIB) if limit else ""]
        row += [str(cells[(p, "fixe")] // MIB) if (p, "fixe") in cells else "" for p in phases]
        row += [f"**{cells[('tout', 'fixe')] // MIB}**", str(cells[("tout", "pic")] // MIB), str(cells[("tout", "swap")] // MIB)]
        lines.append("| " + " | ".join(row) + " |")
        if cells[("tout", "oom")]:
            problems.append(f"{name} : arrêt OOM")
        if limit and cells[("tout", "fixe")] > limit * 9 // 10:
            problems.append(f"{name} : {cells[('tout', 'fixe')] // MIB} Mio, plus de 90 % de {limit // MIB}")
    return "\n".join(lines) + "\n"


def main(folder):
    before = state()
    limits = {service: row[5] for service, row in before.items()}
    sampler = Sampler()
    sampler.start()
    time.sleep(45)
    board, lists, card = prepare()
    reader = Reader(["/api/me", "/api/boards", f"/api/boards/{board}", "/api/notifications", "/"])
    reader.start()
    phases = ["repos"]
    boards = []

    def phase(name, job):
        phases.append(name)
        sampler.phase = name
        reader.slowest = 0.0
        start = time.monotonic()
        result = job()
        after = state()
        verdict(before, after, name)
        print(f"--- {name} : {time.monotonic() - start:.0f} s ; lecture la plus lente {reader.slowest:.1f} s ; "
              f"total {sampler.now['TOTAL']['fixe'] // MIB} Mio, swap {sampler.now['TOTAL']['swap'] // MIB} Mio")  # fmt: skip
        return result

    phase("visiteurs", lambda: visitors(board, lists))
    phase("fichiers", lambda: files(card))
    phase("images", lambda: pictures(card))
    phase("conversion", lambda: documents(card))
    boards = phase("imports", lambda: imports(folder))
    phase("purge", lambda: purge(boards))
    phase("retour au calme", lambda: released(sampler, card))
    phase("copies", copies)
    # Tous les services recréés à la fois : le site est coupé un moment, c'est attendu.
    reader.pause.set()
    reader.idle.wait()
    phases.append("déploiement")
    sampler.phase = "déploiement"
    start = time.monotonic()
    taskora("deploy", os.environ["SUIVANTE"])
    print(f"--- déploiement : {time.monotonic() - start:.0f} s")
    verdict(before, state(), "déploiement", same=False)
    reader.pause.clear()
    phases.append("après")
    sampler.phase = "après"
    time.sleep(45)

    print(f"lectures continues : {dict(reader.codes)}")
    if set(reader.codes) != {200}:
        problems.append(f"lectures continues : {dict(reader.codes)}")
    with open(SLICE + "/memory.pressure", encoding="ascii") as f:
        pressure = f.read()
    report = table(sampler, limits, phases) + f"\nAttente due à la mémoire :\n```\n{pressure}```\n"
    report += "\n".join(f"- ÉCHEC : {p}" for p in problems) + "\n"
    print(report)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            out.write(report)
    for text in problems:
        print(f"::error::{text}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    sys.stdout.reconfigure(line_buffering=True)
    main(sys.argv[1])
