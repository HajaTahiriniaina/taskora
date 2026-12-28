#!/usr/bin/env python3
"""SC-IMPORT-050 : mémoire d'import-service et de board-service en conteneur complet (ordre de travail
phase 6 T1 §7 et décisions de Paul du 23/12/2026).

    import-memory.py generate <dossier>   écrit les exports synthétiques (jamais commités)
    import-memory.py measure  <dossier>   les envoie par l'écoute 80 à une pile compose JETABLE

« measure » exige PROJECT=taskora-ci-… (« taskora » est refusé), une pile démarrée avec les profils board
et import, IMPORT_T1_UPSTREAM=import:8080, et cgroup v2 : il est fait pour un runner GitHub. Aucune limite
mémoire n'est modifiée ici ; elles sont lues sur les conteneurs et comparées à docker-compose.yml.

Critère, par cas : codes HTTP attendus, aucun redémarrage ni OOM, pics sous les seuils du §7, services sains
et export témoin réussi (201) ensuite. M1 : chaque envoi en moins de 60 s. M5 : lectures de board sans 5xx.

Deux passes : « isolée » (import et board redémarrés avant chaque cas) puis « enchaînée » (tous les cas sans
redémarrage). memory.peak ne redescend jamais et une JVM rend peu de mémoire : en passe enchaînée, un pic au
départ d'un cas est celui d'un cas précédent. Le seuil y échoue donc le cas qui le franchit ou qui relève
encore le pic ; un cas qui laisse inchangé un pic déjà au-delà du seuil est noté « hérité » seulement si un cas
précédent de la passe a échoué sur le seuil du même service (un pic déjà trop haut sans cas fautif, par exemple
dès le démarrage, reste un échec). « Hérité » ne prouve rien sur le cas : c'est la passe isolée, sans aucune
tolérance, qui juge chaque cas seul.
"""

import collections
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
MAX_TOKENS = 5_000_000
# mem_limit de docker-compose.yml (production) et seuils de pic du §7 (board : 90 % de sa limite).
LIMITS = {"import": 1536 * MIB, "board": 1024 * MIB}
THRESHOLDS = {"import": 1229 * MIB, "board": LIMITS["board"] * 9 // 10}
IMPORTER = "Mesure Importeur"
WITNESS = "temoin"
REFERENCE = "services/import-service/src/test/resources/php-oracle/exports/reference.json"
BASE_URL = "http://127.0.0.1:8080"


def dumps(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def hex_id(prefix, i):
    return f"67c2daa0{prefix}{i:015x}"


# ------------------------------------------------------------------ générateur


def m1():
    """Export réaliste d'environ 20 Mio : 5 000 cartes avec descriptions, commentaires et historique."""
    cards_n, comments_per_card = 5_000, 4
    me = hex_id("a", 0)
    members = [{"id": me, "fullName": IMPORTER}]
    members += [{"id": hex_id("a", i), "fullName": f"Membre Externe {i}"} for i in range(1, 9)]
    labels = [{"id": hex_id("b", i), "name": f"Étiquette {i}", "color": "blue"} for i in range(12)]
    lists = [{"id": hex_id("c", i), "name": f"Liste {i}", "pos": i} for i in range(10)]

    def export(width):
        text = ("Point à vérifier avec l'équipe avant la livraison. " * (width // 40 + 1))[:width]
        cards, checklists, actions = [], [], []
        for i in range(cards_n):
            card = hex_id("d", i)
            cards.append(
                {
                    "id": card,
                    "idShort": i + 1,
                    "idList": lists[i % 10]["id"],
                    "name": f"Préparer la livraison du lot {i}",
                    "desc": text,
                    "pos": i,
                    "due": "2026-12-31T12:00:00.000Z",
                    "idLabels": [labels[i % 12]["id"], labels[(i + 5) % 12]["id"]],
                    "idMembers": [me],
                    "badges": {"comments": comments_per_card},
                    "attachments": [{"name": "Dossier", "url": f"https://exemple.test/dossiers/{i}"}],
                }
            )
            checklists.append(
                {
                    "idCard": card,
                    "checkItems": [{"name": f"Étape {j}", "pos": j, "state": "incomplete"} for j in range(5)],
                }
            )
            common = {"date": "2026-11-02T09:30:00.000Z", "idMemberCreator": members[i % 9]["id"]}
            actions.append({"type": "createCard", "data": {"card": {"id": card}, "list": {"name": "Liste"}}, **common})
            moved = {"card": {"id": card}, "listBefore": {"name": "À faire"}, "listAfter": {"name": "En cours"}}
            actions.append({"type": "updateCard", "data": moved, **common})
            actions += [
                {"type": "commentCard", "data": {"card": {"id": card}, "text": text[: width // 3]}, **common}
                for _ in range(comments_per_card)
            ]
        return dumps(
            {
                "name": "Mesure M1",
                "members": members,
                "labels": labels,
                "lists": lists,
                "cards": cards,
                "checklists": checklists,
                "actions": actions,
            }
        )

    # La taille croît presque linéairement avec la largeur : deux essais, puis ajustement sous FULL.
    low, high = len(export(100).encode()), len(export(1_000).encode())
    width = 100 + int((FULL - low) * 900 / (high - low))
    content = export(width)
    while len(content.encode()) > FULL:
        width -= 5
        content = export(width)
    return content


def m2():
    """Très petits objets, juste sous 5 000 000 jetons (4 par objet), fichier proche de 20 Mio."""
    count = (MAX_TOKENS - 100) // 4
    pad = "x" * (FULL // count - len('{"a":""},'))
    return dumps(one_card({"x": [{"a": pad}] * count}))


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


def activites_4m():
    """15 activités juste sous 4 Mio chacune (ID5), commande sous 64 Mio ; nom en ASCII : même taille
    quel que soit l'encodage des données d'activité."""
    members, actions = added_to_card("x" * (4 * MIB - 1024), 15)
    return dumps(one_card({"members": members, "actions": actions}))


def activite_4m_accents():
    """Une activité juste sous 4 Mio d'UTF-8 faite de « é » : l'encodage PHP des données (\\u00e9, 6 octets par
    lettre) en stocke environ 12 Mio."""
    members, actions = added_to_card("é" * ((4 * MIB - 1024) // 2), 1)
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


def revue_m3_nombres():
    """Autre reproduction du constat M3 : 1 250 000 liens dont l'adresse est un nombre à exposant."""
    links = ",".join(['{"url":1e99}'] * 1_250_000)
    card = '{"id":"c","idShort":1,"idList":"l","name":"Carte","attachments":[' + links + "]}"
    return '{"name":"b","lists":[{"id":"l"}],"cards":[' + card + "]}"


def jetons_de_trop():
    """SC-IMPORT-039 : plus de 5 000 000 jetons."""
    return dumps(one_card({"x": [1] * MAX_TOKENS}))


def cartes_meme_id():
    """SC-IMPORT-039 : 2 000 cartes de même id qui partagent 2 000 éléments de checklist."""
    export = one_card({"checklists": [{"idCard": hex_id("d", 0), "checkItems": [{"name": "e"}] * 2_000}]})
    export["cards"] = export["cards"] * 2_000
    return dumps(export)


def elements_de_trop():
    """SC-IMPORT-039 : 200 001 éléments produits (liste, carte et 199 999 éléments de checklist)."""
    items = [{"name": "e"}] * (MAX_ELEMENTS - 1)
    return dumps(one_card({"checklists": [{"idCard": hex_id("d", 0), "checkItems": items}]}))


def commande_de_trop():
    """SC-IMPORT-040 : nom de 1 Mio repris par 100 actions, commande de plus de 64 Mio."""
    members, actions = added_to_card("x" * MIB, 100)
    return dumps(one_card({"members": members, "actions": actions}))


# Exports refusés de M6 (§7 et revue M3), envoyés M6_ROUNDS fois de suite.
M6 = {
    "M6-jetons": jetons_de_trop,
    "M6-cartes-meme-id": cartes_meme_id,
    "M6-elements": elements_de_trop,
    "M6-commande": commande_de_trop,
    "revue-M3-liens": revue_m3,
    "revue-M3-liens-nombres": revue_m3_nombres,
}
M6_ROUNDS = 20

EXPORTS = {
    "M1": m1,
    "M2": m2,
    "M3": m3,
    "M4": m4,
    "noms-9M-x3": noms_9m,
    "activites-4M": activites_4m,
    "activite-4M-accents": activite_4m_accents,
    "membres-longs": membres_longs,
    "index-checklists": index_checklists,
    "revue-M4-cartes": revue_m4,
    **M6,
}


def serie(name, codes, files, **extra):
    return {"name": name, "codes": codes, "files": files, **extra}


CASES = [
    serie("M1", (201,), ["M1"] * 10, max_seconds=60),
    serie("M2", (201,), ["M2"]),
    serie("M3", (201,), ["M3"]),
    serie("M4", (201,), ["M4"]),
    # 503 : un envoi qui attend la place plus de 20 s (SC-IMPORT-041).
    serie("M5", (201, 503), ["M1"] * 10, parallel=True),
    serie("M6", (400,), list(M6) * M6_ROUNDS),
    serie("noms-9M-x3", (400,), ["noms-9M-x3"]),
    serie("activites-4M", (201,), ["activites-4M"]),
    serie("activite-4M-accents", (201,), ["activite-4M-accents"]),
    serie("membres-longs", (201,), ["membres-longs"]),
    serie("index-checklists", (201,), ["index-checklists"]),
    serie("revue-M3-liens", (400,), ["revue-M3-liens"]),
    serie("revue-M4-cartes", (400,), ["revue-M4-cartes"]),
]


def generate(folder):
    os.makedirs(folder, exist_ok=True)
    shutil.copyfile(REFERENCE, os.path.join(folder, WITNESS + ".json"))
    for name, build in EXPORTS.items():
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
    message, board = "", None
    if status == 201 and response_headers.get("X-Taskora-Backend") != "import":
        message = "201 non servi par import-service"
    elif status == 201:
        board = json.loads(response)["boardId"]
    else:
        message = response[:200].decode("utf-8", "replace")
    return status, elapsed, message, board


class Reader(threading.Thread):
    """M5 : lit un grand tableau sur board-service (T1 et T2 commutées) tant que les envois durent."""

    def __init__(self, token, board):
        super().__init__(daemon=True)
        self.headers = {"Authorization": "Bearer " + token}
        self.paths = ["/api/boards", f"/api/boards/{board}", f"/api/boards/{board}/cards"]
        self.statuses = collections.Counter()
        self.elsewhere = 0
        self.done = threading.Event()

    def run(self):
        while not self.done.is_set():
            for path in self.paths:
                status, headers, _ = request("GET", path, None, self.headers, 60)
                self.statuses[status] += 1
                if status == 200 and headers.get("X-Taskora-Backend") != "board":
                    self.elsewhere += 1
            self.done.wait(0.2)


def send(token, folder, case):
    """Envois d'un cas : un à la fois, ou tous ensemble avec des lectures de board (M5)."""
    path = lambda name: os.path.join(folder, name + ".json")  # noqa: E731
    problems = []
    if not case.get("parallel"):
        replies = [upload(token, path(name)) for name in case["files"]]
    else:
        status, _, message, board = upload(token, path(case["files"][0]))
        if status != 201 or message:
            return [(status, 0.0, message, None)], [f"tableau à lire non importé : {status} {message}".strip()]
        readers = [Reader(token, board) for _ in range(2)]
        replies = [None] * len(case["files"])

        def post(i, name):
            replies[i] = upload(token, path(name))

        threads = [threading.Thread(target=post, args=(i, name)) for i, name in enumerate(case["files"])]
        for thread in readers + threads:
            thread.start()
        for thread in threads:
            thread.join()
        for reader in readers:
            reader.done.set()
        for reader in readers:
            reader.join()
        reads = sum((r.statuses for r in readers), collections.Counter())
        print(f"  lectures de board (code : nombre) : {dict(reads)}")
        if set(reads) != {200}:
            problems.append(f"lectures de board en échec : {dict(reads)}")
        if any(r.elsewhere for r in readers):
            problems.append("lectures non servies par board-service")
        replies = [r or (0, 0.0, "envoi interrompu", None) for r in replies]
        if 201 not in [r[0] for r in replies]:
            problems.append("aucun envoi simultané réussi")
    shown = set()
    for name, (status, elapsed, message, _) in zip(case["files"], replies):
        if status not in case["codes"]:
            expected = " ou ".join(map(str, case["codes"]))
            problems.append(f"{name} : code {status}, attendu {expected}")
            if (name, status) not in shown:
                shown.add((name, status))
                print(f"  réponse à {name} : {status} {message}")
        elif status == 201 and message:
            problems.append(message)
        elif status == 503 and "Un autre import" not in message:
            problems.append(f"503 inattendu : {message}")
        if elapsed >= case.get("max_seconds", float("inf")):
            problems.append(f"{name} : {elapsed:.1f} s, limite {case['max_seconds']} s")
    return replies, list(dict.fromkeys(problems))


def log_excerpt(stack, since):
    """Lignes d'erreur depuis le début du cas, tronquées ; aucune ligne portant un secret ou un jeton."""
    hidden = [
        value
        for name, value in os.environ.items()
        if value and re.search(r"SECRET|PASSWORD|PASSPHRASE", name)
    ]
    for service in ("import", "board", "database"):
        _, output = container_logs(stack.ids[service], since)
        lines = [
            line[:300]
            for line in output.splitlines()
            if re.search(r"ERROR|OutOfMemory|Exception|\[Warning\]", line)
            and "eyJ" not in line
            and not any(value in line for value in hidden)
        ]
        for line in lines[:12]:
            print(f"  [{service}] {line}")


def threshold_verdict(isolated, start_peak, peak, service, failed):
    """Verdict de seuil d'un service pour un cas : None, ("probleme", texte) ou ("herite", texte). « failed »
    garde, pour la passe en cours, les services dont un cas a déjà échoué sur le seuil."""
    if peak <= THRESHOLDS[service]:
        return None
    excess = f"{service} : pic au-delà de {THRESHOLDS[service] // MIB} Mio"
    # Isolée : toujours un échec. Enchaînée : hérité seulement après un échec de seuil du même service dans la
    # passe, et si le cas n'a pas relevé le pic.
    if not isolated and service in failed and peak <= start_peak:
        return "herite", excess
    failed.add(service)
    return "probleme", excess


def container_logs(container, since):
    """Journaux d'un conteneur, sortie standard ET erreur (docker logs les rend séparément)."""
    done = subprocess.run(
        ["docker", "logs", "--since", since, container],
        capture_output=True, text=True, errors="replace", check=False,
    )  # fmt: skip
    return done.returncode, done.stdout + done.stderr


def measure_case(stack, token, folder, case, isolated, failed):
    if isolated:
        stack.restart_services()
    name = case["name"]
    since = str(int(time.time()))
    before = {s: stack.restarts(s) for s in ("import", "board")}
    sampler = Sampler({s: stack.cgroup(s) for s in ("import", "board")})
    sampler.read()
    # Pic déjà atteint au départ (démarrage, ou cas précédents en passe enchaînée).
    start_peak = dict(sampler.peak)
    sampler.start()
    replies, problems = send(token, folder, case)
    # Laisse à un arrêt de la JVM le temps de se voir (réponse rendue avant la fin du traitement).
    time.sleep(5)
    if not stack.wait_healthy(90):
        problems.append("service non sain après le cas")
    witness, _, witness_message, _ = upload(token, os.path.join(folder, WITNESS + ".json"))
    if witness != 201 or witness_message:
        problems.append(f"témoin {witness} {witness_message}".strip())
    sampler.stop()
    restarts = {s: stack.restarts(s) - before[s] for s in ("import", "board")}
    for service in ("import", "board"):
        code, output = container_logs(stack.ids[service], since)
        if code != 0:
            problems.append(f"{service} : journaux illisibles")
        # Nom complet : la JVM écrit aussi « Picked up JAVA_TOOL_OPTIONS: … +ExitOnOutOfMemoryError » au démarrage.
        if "java.lang.OutOfMemoryError" in output:
            problems.append(f"{service} : OutOfMemoryError dans les journaux")
    inherited = []
    for service in ("import", "board"):
        if restarts[service]:
            problems.append(f"{service} redémarré {restarts[service]} fois")
        if sampler.oom[service]:
            problems.append(f"{service} : oom_kill")
        if sampler.peak[service] == 0:
            problems.append(f"{service} : pic non relevé")
        verdict = threshold_verdict(isolated, start_peak[service], sampler.peak[service], service, failed)
        if verdict:
            (problems if verdict[0] == "probleme" else inherited).append(verdict[1])
    statuses = collections.Counter(r[0] for r in replies)
    status = ", ".join(f"{code}×{n}" if len(replies) > 1 else str(code) for code, n in sorted(statuses.items()))
    elapsed = max(r[1] for r in replies)
    result = {
        "case": name,
        "status": status,
        "seconds": elapsed,
        "import_start": start_peak["import"] // MIB,
        "board_start": start_peak["board"] // MIB,
        "inherited": inherited,
        "witness": witness,
        "import": sampler.peak["import"] // MIB,
        "board": sampler.peak["board"] // MIB,
        "swap": (sampler.swap["import"] + sampler.swap["board"]) // MIB,
        "restarts": f"{restarts['import']}/{restarts['board']}",
        "problems": problems,
    }
    verdict = describe(result)
    print(
        f"{name} : HTTP {status}, au plus {elapsed:.1f} s, pic import {result['import']} Mio "
        f"(au départ {result['import_start']}), pic board {result['board']} Mio "
        f"(au départ {result['board_start']}), redémarrages {result['restarts']}, témoin {witness} : {verdict}"
    )
    if problems:
        print(f"::error::{name} : {verdict}")
        log_excerpt(stack, since)
    return result


def describe(result):
    notes = result["problems"] + [f"hérité, non imputé à ce cas : {x}" for x in result["inherited"]]
    return " ; ".join(notes) or "ok"


def table(title, results):
    lines = [
        f"### {title}",
        "",
        "| Cas | HTTP | Durée max (s) | Pic import : départ → fin (Mio) | Pic board : départ → fin (Mio) "
        "| Redémarrages i/b | Témoin | Verdict |",
        "|---|---|---|---|---|---|---|---|",
    ]
    for r in results:
        lines.append(
            f"| {r['case']} | {r['status']} | {r['seconds']:.1f} | {r['import_start']} → {r['import']} | "
            f"{r['board_start']} → {r['board']} | {r['restarts']} | {r['witness']} | {describe(r)} |"
        )
    return "\n".join(lines) + "\n"


def measure(folder):
    stack = Stack(require_disposable_project())
    for service, limit in LIMITS.items():
        actual = int(stack.inspect(stack.ids[service], "{{.HostConfig.Memory}}"))
        if actual != limit:
            sys.exit(f"::error::{service} : mem_limit {actual}, attendu {limit} (docker-compose.yml)")
    shown = run(*stack.compose, "exec", "-T", "web", "taskora-upstream", "show")
    for wanted in ("IMPORT_T1_UPSTREAM=import:8080", "BOARD_T1_UPSTREAM=board:8080", "BOARD_T2_UPSTREAM=board:8080"):
        if wanted not in shown.split():
            sys.exit(f"::error::amont non commuté : {wanted} attendu")
    token = authenticate()
    reports = []
    for title, isolated in (("Passe isolée", True), ("Passe enchaînée (pics cumulés)", False)):
        print(f"--- {title}")
        if not isolated:
            stack.restart_services()
        cases = ([serie(WITNESS, (201,), [WITNESS])] if isolated else []) + CASES
        failed = set()
        results = [measure_case(stack, token, folder, case, isolated, failed) for case in cases]
        reports.append((title, results))
    summary = f"## SC-IMPORT-050 — mémoire (import {LIMITS['import'] // MIB} Mio, board {LIMITS['board'] // MIB} Mio)\n\n"
    summary += "\n".join(table(title, results) for title, results in reports)
    swap = max(r["swap"] for _, results in reports for r in results)
    summary += (
        f"\nSeuils : import {THRESHOLDS['import'] // MIB} Mio, board {THRESHOLDS['board'] // MIB} Mio. "
        f"Swap utilisé au plus : {swap} Mio.\n"
    )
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
