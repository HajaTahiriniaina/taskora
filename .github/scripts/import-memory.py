#!/usr/bin/env python3
"""SC-IMPORT-050 : mémoire d'import-service et de board-service en conteneur complet (ordre de travail
phase 6 T1 §7 et décisions de Paul du 23/12/2026).

    import-memory.py generate <dossier>   écrit les exports synthétiques (jamais commités)
    import-memory.py measure  <dossier>   les envoie par l'écoute 80 à une pile compose JETABLE

« measure » exige PROJECT=taskora-ci-… (« taskora » est refusé), une pile démarrée avec les profils board
et import, IMPORT_T1_UPSTREAM=import:8080, et cgroup v2 : il est fait pour un runner GitHub. Aucune limite
mémoire n'est modifiée ici ; elles sont lues sur les conteneurs et comparées à docker-compose.yml.

Critère, par cas : code HTTP attendu, aucun redémarrage ni OOM, pics sous les seuils du §7, services sains
et export témoin réussi (201) ensuite. Deux passes : « isolée » (import et board redémarrés avant chaque
cas : pic propre au cas) puis « enchaînée » (tous les cas sans redémarrage : pic cumulé).
"""

import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

MIB = 1024 * 1024
MAX_UPLOAD = 20 * MIB
# Taille visée par les exports « pleins » : sous la limite de 20 Mio.
FULL = 19 * MIB + 800 * 1024
MAX_ELEMENTS = 200_000
# mem_limit de docker-compose.yml (production) et seuils de pic du §7.
LIMITS = {"import": 1536 * MIB, "board": 768 * MIB}
THRESHOLDS = {"import": 1229 * MIB, "board": 690 * MIB}
IMPORTER = "Mesure Importeur"
WITNESS = "temoin"
REFERENCE = "services/import-service/src/test/resources/php-oracle/exports/reference.json"
BASE_URL = "http://127.0.0.1:8080"


def dumps(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def hex_id(prefix, i):
    return f"67c2daa0{prefix}{i:015x}"


# ------------------------------------------------------------------ générateur


def m3():
    """199 990 éléments produits (borne : 200 000), fichier proche de 20 Mio."""
    cards_n, items_per_card, renames = 5_000, 20, 30_000
    me = hex_id("a", 0)
    members = [{"id": me, "fullName": IMPORTER}]
    members += [{"id": hex_id("a", i), "fullName": f"Inconnu {i}"} for i in range(1, 11)]
    labels = [{"id": hex_id("b", i), "name": f"Étiquette {i}", "color": "red"} for i in range(20)]
    lists = [{"id": hex_id("c", i), "name": f"Liste {i}", "pos": i} for i in range(10)]
    cards, checklists = [], []
    for i in range(cards_n):
        card = hex_id("d", i)
        cards.append(
            {
                "id": card,
                "idShort": i + 1,
                "idList": lists[i % 10]["id"],
                "name": f"Carte de mesure {i}",
                "pos": i,
                "idLabels": [labels[i % 20]["id"], labels[(i + 1) % 20]["id"]],
                "idMembers": [me],
                "attachments": [{"name": "Lien", "url": f"https://exemple.test/{i}/{j}"} for j in range(2)],
            }
        )
        checklists.append(
            {
                "idCard": card,
                "checkItems": [{"name": f"Élément {j}", "pos": j, "state": "complete"} for j in range(items_per_card)],
            }
        )
    # members, labels, lists, cartes, étiquettes de carte, assignés, liens, éléments, renommages.
    produced = len(members) + len(labels) + len(lists) + cards_n * (1 + 2 + 1 + 2 + items_per_card) + renames
    comments_n = MAX_ELEMENTS - 10 - produced

    def export(padding):
        actions = [
            {"type": "commentCard", "data": {"card": {"id": cards[i % cards_n]["id"]}, "text": f"{i} {padding}"}}
            for i in range(comments_n)
        ]
        actions += [
            {"type": "updateCard", "data": {"card": {"id": cards[i % cards_n]["id"], "name": "b"}, "old": {"name": "a"}}}
            for i in range(renames)
        ]
        return dumps(
            {
                "name": "Mesure M3",
                "members": members,
                "labels": labels,
                "lists": lists,
                "cards": cards,
                "checklists": checklists,
                "actions": actions,
            }
        )

    bare = len(export("").encode())
    return export("x" * ((FULL - bare) // comments_n))


def one_card(extra, card_extra=None):
    card = {"id": hex_id("d", 0), "idShort": 1, "idList": hex_id("c", 0), "name": "Carte"}
    card.update(card_extra or {})
    export = {"name": "Mesure", "lists": [{"id": hex_id("c", 0), "name": "Liste"}], "cards": [card]}
    export.update(extra)
    return export


def added_to_card(full_name, times):
    member = hex_id("a", 1)
    action = {"type": "addMemberToCard", "data": {"card": {"id": hex_id("d", 0)}, "idMember": member}}
    return [{"id": member, "fullName": full_name}], [action] * times


def m4():
    """Commande juste sous 64 Mio : nom de 1 M de « € » repris 22 fois et 99 000 objets d'historique."""
    members, actions = added_to_card("€" * 1_000_000, 22)
    actions.append(
        {
            "type": "updateCard",
            "data": {"card": {"id": hex_id("d", 0), "name": "b"}, "old": {"name": [{"a": 0}] * 99_000}},
        }
    )
    return dumps(one_card({"members": members, "actions": actions}))


def noms_9m():
    members, actions = added_to_card("é" * 9_000_000, 3)
    return dumps(one_card({"members": members, "actions": actions}))


def membres_longs():
    """199 990 membres rapprochés de l'importateur (espaces réduits), noms aussi longs que le fichier le permet."""
    count = MAX_ELEMENTS - 10

    def export(width):
        first, last = IMPORTER.split(" ")
        name = first + " " * width + last
        return dumps(one_card({"members": [{"id": f"m{i:06d}", "fullName": name} for i in range(count)]}))

    bare = len(export(1).encode())
    return export(1 + (FULL - bare) // count)


def index_checklists():
    """199 990 checklists d'idCard distincts : index le plus gros admis."""
    count = MAX_ELEMENTS - 10

    def export(width):
        lists = [{"idCard": f"{i:06d}" + "k" * width, "checkItems": [{}]} for i in range(count)]
        lists.append({"idCard": hex_id("d", 0), "checkItems": [{"name": "Élément"}]})
        return dumps(one_card({"checklists": lists}))

    bare = len(export(0).encode())
    return export((FULL - bare) // count)


def revue_m3():
    """Constat M3 de la revue : 1 200 000 liens sur une carte."""
    return dumps(one_card({}, {"attachments": [{"url": "x"}] * 1_200_000}))


def revue_m4():
    """Constat M4 de la revue : 1 249 990 cartes à idList 1e99."""
    cards = ",".join(['{"idList":1e99}'] * 1_249_990)
    return '{"name":"b","lists":[{"id":1e99}],"cards":[' + cards + "]}"


# nom, fabrique, codes HTTP admis
CASES = [
    ("M3", m3, (201,)),
    ("M4", m4, (201,)),
    ("noms-9M-x3", noms_9m, (201, 400)),
    ("membres-longs", membres_longs, (201,)),
    ("index-checklists", index_checklists, (201,)),
    ("revue-M3-liens", revue_m3, (400,)),
    ("revue-M4-cartes", revue_m4, (400,)),
]


def generate(folder):
    os.makedirs(folder, exist_ok=True)
    shutil.copyfile(REFERENCE, os.path.join(folder, WITNESS + ".json"))
    for name, build, _ in CASES:
        content = build().encode()
        if len(content) > MAX_UPLOAD:
            sys.exit(f"::error::{name} : export de {len(content)} octets, au-delà de 20 Mio")
        with open(os.path.join(folder, name + ".json"), "wb") as out:
            out.write(content)
        print(f"{name} : {len(content) / MIB:.1f} Mio")


# ------------------------------------------------------------------ mesure


def require_disposable_project():
    project = os.environ.get("PROJECT", "")
    if project == "taskora" or not project.startswith("taskora-ci-"):
        sys.exit("::error::PROJECT refusé : la mesure écrit, elle exige une pile jetable « taskora-ci-… ».")
    return project


def run(*command):
    return subprocess.run(command, check=True, capture_output=True, text=True, errors="replace").stdout


class Stack:
    def __init__(self, project):
        self.compose = [
            "docker", "compose", "--env-file", "/dev/null", "-p", project,
            "-f", "docker-compose.yml", "--profile", "board", "--profile", "import",
        ]  # fmt: skip
        self.ids = {}
        for service in ("import", "board", "web", "database"):
            container = run(*self.compose, "ps", "-q", service).strip()
            if not container:
                sys.exit(f"::error::conteneur {service} absent")
            label = self.inspect(container, '{{index .Config.Labels "com.docker.compose.project"}}')
            if label != project:
                sys.exit(f"::error::conteneur {service} hors du projet {project}")
            self.ids[service] = container

    @staticmethod
    def inspect(container, template):
        return run("docker", "inspect", "-f", template, container).strip()

    def restarts(self, service):
        return int(self.inspect(self.ids[service], "{{.RestartCount}}"))

    def cgroup(self, service):
        pid = self.inspect(self.ids[service], "{{.State.Pid}}")
        with open(f"/proc/{pid}/cgroup", encoding="ascii") as f:
            return "/sys/fs/cgroup" + f.read().strip().split("::", 1)[1]

    def wait_healthy(self, seconds):
        deadline = time.monotonic() + seconds
        while True:
            states = [self.inspect(self.ids[s], "{{.State.Health.Status}}") for s in ("import", "board")]
            if states == ["healthy", "healthy"]:
                return True
            if time.monotonic() >= deadline:
                return False
            time.sleep(2)

    def restart_services(self):
        run(*self.compose, "restart", "import", "board")
        # nginx garde les adresses des amonts 10 s (resolver valid=10s) : elles peuvent changer ici.
        time.sleep(11)
        if not self.wait_healthy(180):
            sys.exit("::error::import ou board pas « healthy » après redémarrage")


class Sampler(threading.Thread):
    """Relève les compteurs du cgroup : un redémarrage le recrée, le maximum vu est donc gardé ici."""

    def __init__(self, paths):
        super().__init__(daemon=True)
        self.paths = paths
        self.peak = dict.fromkeys(paths, 0)
        self.swap = dict.fromkeys(paths, 0)
        self.oom = dict.fromkeys(paths, 0)
        self.done = threading.Event()

    def read(self):
        for service, path in self.paths.items():
            try:
                with open(path + "/memory.peak", encoding="ascii") as f:
                    self.peak[service] = max(self.peak[service], int(f.read()))
                with open(path + "/memory.events", encoding="ascii") as f:
                    events = dict(line.split() for line in f)
                self.oom[service] = max(self.oom[service], int(events.get("oom_kill", 0)))
            except OSError:
                continue
            try:
                with open(path + "/memory.swap.peak", encoding="ascii") as f:
                    self.swap[service] = max(self.swap[service], int(f.read()))
            except OSError:
                pass

    def run(self):
        while not self.done.wait(0.2):
            self.read()

    def stop(self):
        self.done.set()
        self.join()
        self.read()


def request(method, path, body, headers, timeout):
    req = urllib.request.Request(BASE_URL + path, data=body, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as response:
            return response.status, response.headers, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.headers, error.read()
    except OSError as error:  # connexion coupée, délai dépassé : code 0
        print(f"  requête sans réponse : {type(error).__name__}")
        return 0, {}, b""


def authenticate():
    email = f"import-memoire-{secrets.token_hex(8)}@exemple.test"
    password = secrets.token_hex(24)
    print(f"::add-mask::{password}")
    headers = {"Content-Type": "application/json"}
    account = json.dumps({"name": IMPORTER, "email": email, "password": password}).encode()
    status, _, _ = request("POST", "/api/auth/register", account, headers, 60)
    if status >= 300 or status == 0:
        sys.exit(f"::error::inscription du compte de mesure : {status}")
    login = json.dumps({"email": email, "password": password}).encode()
    status, _, body = request("POST", "/api/auth/login", login, headers, 60)
    if status != 200:
        sys.exit(f"::error::connexion du compte de mesure : {status}")
    token = json.loads(body)["token"]
    print(f"::add-mask::{token}")
    return token


def upload(token, path):
    boundary = "taskora" + secrets.token_hex(16)
    with open(path, "rb") as f:
        content = f.read()
    body = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="export.json"\r\n'
        "Content-Type: application/json\r\n\r\n"
    ).encode() + content + f"\r\n--{boundary}--\r\n".encode()
    headers = {"Authorization": "Bearer " + token, "Content-Type": "multipart/form-data; boundary=" + boundary}
    start = time.monotonic()
    status, response_headers, response = request("POST", "/api/import/trello", body, headers, 600)
    elapsed = time.monotonic() - start
    message = ""
    if status == 201 and response_headers.get("X-Taskora-Backend") != "import":
        message = "201 non servi par import-service"
    elif status != 201:
        message = response[:200].decode("utf-8", "replace")
    return status, elapsed, message


def log_excerpt(stack, since):
    """Lignes d'erreur depuis le début du cas, tronquées ; aucune ligne portant un secret ou un jeton."""
    hidden = [
        value
        for name, value in os.environ.items()
        if value and re.search(r"SECRET|PASSWORD|PASSPHRASE", name)
    ]
    for service in ("import", "board", "database"):
        done = subprocess.run(
            ["docker", "logs", "--since", since, stack.ids[service]],
            capture_output=True, text=True, errors="replace", check=False,
        )  # fmt: skip
        lines = [
            line[:300]
            for line in (done.stdout + done.stderr).splitlines()
            if re.search(r"ERROR|OutOfMemory|Exception|\[Warning\]", line)
            and "eyJ" not in line
            and not any(value in line for value in hidden)
        ]
        for line in lines[:12]:
            print(f"  [{service}] {line}")


def measure_case(stack, token, folder, name, expected, isolated):
    if isolated:
        stack.restart_services()
    since = str(int(time.time()))
    before = {s: stack.restarts(s) for s in ("import", "board")}
    sampler = Sampler({s: stack.cgroup(s) for s in ("import", "board")})
    sampler.read()
    sampler.start()
    problems = []
    status, elapsed, message = upload(token, os.path.join(folder, name + ".json"))
    if status not in expected:
        problems.append(f"code {status}, attendu {' ou '.join(map(str, expected))}")
    elif status == 201 and message:
        problems.append(message)
    # Laisse à un arrêt de la JVM le temps de se voir (réponse rendue avant la fin du traitement).
    time.sleep(5)
    if not stack.wait_healthy(90):
        problems.append("service non sain après le cas")
    witness, _, witness_message = upload(token, os.path.join(folder, WITNESS + ".json"))
    if witness != 201 or witness_message:
        problems.append(f"témoin {witness} {witness_message}".strip())
    sampler.stop()
    restarts = {s: stack.restarts(s) - before[s] for s in ("import", "board")}
    logs = "".join(
        subprocess.run(
            ["docker", "logs", "--since", since, stack.ids[s]], capture_output=True, text=True,
            errors="replace", check=False,
        ).stdout  # fmt: skip
        for s in ("import", "board")
    )
    if "OutOfMemoryError" in logs:
        problems.append("OutOfMemoryError dans les journaux")
    for service in ("import", "board"):
        if restarts[service]:
            problems.append(f"{service} redémarré {restarts[service]} fois")
        if sampler.oom[service]:
            problems.append(f"{service} : oom_kill")
        if sampler.peak[service] == 0:
            problems.append(f"{service} : pic non relevé")
        if sampler.peak[service] > THRESHOLDS[service]:
            problems.append(f"{service} : pic au-delà de {THRESHOLDS[service] // MIB} Mio")
    result = {
        "case": name,
        "status": status,
        "seconds": elapsed,
        "witness": witness,
        "import": sampler.peak["import"] // MIB,
        "board": sampler.peak["board"] // MIB,
        "swap": (sampler.swap["import"] + sampler.swap["board"]) // MIB,
        "restarts": f"{restarts['import']}/{restarts['board']}",
        "problems": problems,
    }
    verdict = " ; ".join(problems) or "ok"
    print(
        f"{name} : HTTP {status} en {elapsed:.1f} s, pic import {result['import']} Mio, "
        f"pic board {result['board']} Mio, redémarrages {result['restarts']}, témoin {witness} : {verdict}"
    )
    if status != 201 and message:
        print(f"  réponse : {message}")
    if problems:
        print(f"::error::{name} : {verdict}")
        log_excerpt(stack, since)
    return result


def table(title, results):
    lines = [
        f"### {title}",
        "",
        "| Cas | HTTP | Durée (s) | Pic import (Mio) | Pic board (Mio) | Redémarrages i/b | Témoin | Verdict |",
        "|---|---|---|---|---|---|---|---|",
    ]
    for r in results:
        lines.append(
            f"| {r['case']} | {r['status']} | {r['seconds']:.1f} | {r['import']} | {r['board']} | "
            f"{r['restarts']} | {r['witness']} | {' ; '.join(r['problems']) or 'ok'} |"
        )
    return "\n".join(lines) + "\n"


def measure(folder):
    stack = Stack(require_disposable_project())
    for service, limit in LIMITS.items():
        actual = int(stack.inspect(stack.ids[service], "{{.HostConfig.Memory}}"))
        if actual != limit:
            sys.exit(f"::error::{service} : mem_limit {actual}, attendu {limit} (docker-compose.yml)")
    shown = run(*stack.compose, "exec", "-T", "web", "taskora-upstream", "show")
    if "IMPORT_T1_UPSTREAM=import:8080" not in shown.split():
        sys.exit("::error::IMPORT_T1_UPSTREAM n'est pas commuté sur import:8080")
    token = authenticate()
    reports = []
    for title, isolated in (("Passe isolée", True), ("Passe enchaînée (pics cumulés)", False)):
        print(f"--- {title}")
        if not isolated:
            stack.restart_services()
        cases = ([(WITNESS, (201,))] if isolated else []) + [(name, codes) for name, _, codes in CASES]
        results = [measure_case(stack, token, folder, name, codes, isolated) for name, codes in cases]
        reports.append((title, results))
    summary = "## SC-IMPORT-050 — mémoire (import 1536 Mio, board 768 Mio)\n\n"
    summary += "\n".join(table(title, results) for title, results in reports)
    swap = max(r["swap"] for _, results in reports for r in results)
    summary += f"\nSeuils : import 1229 Mio, board 690 Mio. Swap utilisé au plus : {swap} Mio.\n"
    print(summary)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            out.write(summary)
    if any(r["problems"] for _, results in reports for r in results):
        sys.exit(1)


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("generate", "measure"):
        sys.exit(__doc__)
    if sys.argv[1] == "generate":
        generate(sys.argv[2])
    else:
        sys.stdout.reconfigure(line_buffering=True)
        measure(sys.argv[2])
