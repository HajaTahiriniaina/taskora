# notification-service, tranche T0 — rapport d'infrastructure (Manuel, 14/12/2026)

Références : [demande CI/CD](../ci/requests/backend.md) NT3, NT5, NT7 et NT8 ; architecture N-ADR-5 et N-ADR-7 ; [revue boucle 1](2026-12-14-notification-t0.md) §9.

Mesures de l'étape 4 faites sur le commit `4e19ab8`, avec le projet jetable `taskora-notif-t0-compat` et des secrets factices (aucun `.env` lu). La pile n'a pas été relancée pour ce rapport.

## 1. Résultats de l'étape 4

| Contrôle | Résultat |
|---|---|
| SC-NOTIF-008 (**critique**), `NotificationRoutingCompatTest` | 4 tests exécutés, 0 échec, 0 erreur, 0 ignoré (`BUILD SUCCESS`, 15:24:58 UTC) |
| `taskora-upstream show` | `NOTIFICATION_T1..T3_UPSTREAM=api:80` ; clés `BOARD_*` et `ATTACHMENT_*` à `api:80` ; `IDENTITY_UPSTREAM=api:80` (pile neuve) |
| Valeurs hors liste | refusées sans écriture ni rechargement (`notification:9999`, `attachment:8080` et `board:8080` sur une clé `NOTIFICATION_*`, `notification:8080` sur une clé d'un autre service, `NOTIFICATION_T4_UPSTREAM`) |
| `taskora-upstream-migration.sh`, cas (j) et (k) | réussis, comme l'ensemble (a) à (k) |
| SC-NOTIF-019, inspection du conteneur | conforme à la configuration attendue (voir la réserve ci-dessous) |
| SC-NOTIF-009, empreinte du schéma `taskora` avant et après | identique : `d62ff8a5077b840f57b1e80867b357046b31be0b99312c36b7cc9ea63b0511e7` |
| Trivy sur l'image | 0 HIGH/CRITICAL |
| Démarrage à froid / `healthy` | 14,3 s / 16,8 s (critère : moins de 30 s) |
| Mémoire au démarrage / pic après 8 000 requêtes | 215 Mio / 320 Mio ; pic + 30 % = 416 Mio, sous la limite de 512 Mio (N-ADR-7) |
| Nettoyage | aucun conteneur, volume ni réseau du projet jetable ne reste ; conteneurs de la pile `taskora` en service inchangés (`Id`, `StartedAt`, `RestartCount`) |

Réserve sur SC-NOTIF-019 : la sortie brute de `docker inspect` n'a pas été conservée dans un fichier. La configuration résolue (uid 10004, lecture seule, `cap_drop: ALL`, `no-new-privileges`, réseaux) reste contrôlée à chaque PR par `notification-compose-check`.

**Incident.** Le verrou Docker n'a pas été tenu pendant la construction de l'image et le passage de Trivy : le `trap EXIT` était posé dans une fonction zsh, qui le déclenche dès son retour et libère donc le verrou aussitôt pris. Ces deux opérations ont pu s'exécuter en même temps qu'une autre activité Docker. Correction retenue : toute séquence sous verrou passe par `bash -c`, avec le `trap` posé au niveau du script.

## 2. Swap (NT8 point 1)

- `docker-compose.yml` : `memswap_limit: 512m` sur `notification`, égal à `mem_limit`.
- `notification-compose-check.sh` : nouveau contrôle `memswap_limit == mem_limit`, sans surcouche, avec `notification-dev`, avec `notification-egress` et sur la configuration de `notification-compat`.
- Vérifié en local : 150 contrôles, 0 échec ; sur une copie privée de `memswap_limit`, les 4 nouveaux contrôles échouent ; `shellcheck` sans remarque.
- La mesure de la section 1 a été faite **avant** ce réglage (swap alors permis). Le pic de 320 Mio reste sous la limite ; à remesurer en T3, comme prévu par N-ADR-7.
- identity, board et attachment : non modifiés (proposition non exigée en T0).

## 3. Réponses à NT7

Le point (c) est déjà consigné dans la demande CI/CD ; le point (b) n'appelle aucune action.

### (a) Réseau de sortie : `push_egress` dédié

- Réseau non interne `push_egress`, déclaré seulement dans `docker-compose.notification-egress.yml` ; `notification` y est attaché en plus de `backend`, et lui seul.
- `default` est écarté : d'autres conteneurs y sont attachés, le service y gagnerait des voisins sans besoin.
- La surcouche est préparée mais **non utilisée en T0**, ni en CI ni dans la pile `taskora`. Son activation en T2 demande l'accord de l'utilisateur.
- Limite : Docker Compose ne filtre pas les destinations. Un réseau bridge non interne donne accès à Internet, et potentiellement à l'hôte et au réseau local ; la restriction repose sur le service (liste blanche et filtre d'adresses, N-ADR-5).
- La surcouche `notification-dev` attache `default` pour publier le port : écart déjà accepté (NT3 point 2), à réexaminer en T2.

### (d) Partage du verrou Docker avec la répétition de T2 de board

- Un seul verrou pour la machine : le répertoire `docker-build.lock` du scratchpad de la session, pris par `mkdir` et libéré par `trap`.
- Il couvre les constructions d'images, Trivy, la génération de l'oracle, les passes `compat` locales et la répétition de T2 de board. Une seule de ces activités à la fois.
- La répétition de T2 garde le verrou pendant toute sa fenêtre ; les autres attendent, sans le retirer.
- Limite : le chemin dépend de la session. Une autre session doit recevoir le même chemin dans sa consigne, sinon le verrou ne la protège pas.

### (e) Port 8085 et uid 10004

- 8085 : aucune écoute sur la machine au 14/12/2026 ; seul `docker-compose.notification-dev.yml` l'utilise, sur `127.0.0.1` par défaut (`NOTIFICATION_PORT` permet d'en changer).
- 10004 : utilisé par la seule image notification (identity et board : 10001 ; attachment : 10003).

## 4. Reste à vérifier

- Job `notification-security` (Dependency-Check) : à constater en CI après le push.
- `notification-compose-check` avec le nouveau contrôle : à constater en CI après le push.
