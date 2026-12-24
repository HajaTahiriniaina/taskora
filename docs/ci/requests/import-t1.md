# Demande CI/CD backend — import-service, tranche T1 (BackAli → Manuel, 22/12/2026)

Ordre de travail : [phase-6-import-workorder-t1.md](../../specs/phase-6-import-workorder-t1.md) ; ADR I-ADR-9 à 13 ; base : [import-t0.md](import-t0.md). Avis de Manuel attendu sur les délais nginx et les seuils mémoire.

## IT1-1. Jobs inchangés
`import-service`, `import-quality`, `import-security`, `board-service`, `board-quality` et `board-security` gardent leurs commandes : les tests unitaires et d'intégration de T1 y tournent déjà (`cd services && ./mvnw -B -ntp -pl import-service -am verify`, puis `-pl board-service`). Trello et board y sont simulés.

## IT1-2. Filtres de chemins
`import_compat` : ajouter `services/board-service/src/main/` et `docs/contracts/openapi/board-service\.internal\.yaml$`, car le miroir de T1 dépend du code de board.

## IT1-3. Infrastructure (lot INF)
| Fichier | Changement |
|---|---|
| `frontend/nginx.conf` | `location = /internal/imports/trello` sur l'écoute 8088, exactement I-ADR-12 points 1 à 3 |
| `docker-compose.yml`, `board` | `INTERNAL_SECRET_IMPORT_TO_BOARD: ${INTERNAL_SECRET_IMPORT_TO_BOARD:-}` ; rien d'autre |
| `docker-compose.yml`, `database` et `db-init` | `BOARD_GRANT_TRELLO_IMPORT: ${BOARD_GRANT_TRELLO_IMPORT:-off}` |
| `docker/mariadb/initdb.d/10-taskora-init.sh` | valeur `on` ou `off` contrôlée ; `on` → `GRANT INSERT ON taskora.trello_import_file TO 'board'@'%'` ; défaut : droits actuels exacts |
| `docker-compose.import-egress.yml` | commentaire : utilisée à partir de T1 (Q-T1-1) |
| `.env.example` | `BOARD_GRANT_TRELLO_IMPORT=off` |

## IT1-4. Scripts à adapter (après accord de Paul, ordre de travail §6)
- `import-compose-check.sh` : exception pour le seul couple `board:INTERNAL_SECRET_IMPORT_TO_BOARD` ; `board` reçoit ce secret mais aucun autre `IMPORT_*` ; `BOARD_GRANT_TRELLO_IMPORT` vaut `off` par défaut.
- `nginx-routing-import.sh`, cas (f) : SC-IMPORT-049 (relais à `board` quel que soit l'état des clés, autres méthodes et chemins voisins en 404, 64 Mio acceptés et 64 Mio + 1 octet en 413, board absent → 502 et nginx démarre).

## IT1-5. Passes T1 de `import-compat`
Pile jetable `-p taskora-ci-import-t1`, profils `board` et `import`, `BOARD_GRANT_TRELLO_IMPORT=on`, secrets générés par le job et masqués, `import-egress` **jamais** attaché.

| Passe | État | Contenu |
|---|---|---|
| A | tout à `api:80` | passes T0 inchangées, puis `./mvnw -B -ntp -pl import-service -Pcompat verify -DskipITs -Dtest=T1MirrorCompatibilityTest,T1MirrorScopeTest` (amonts appelés directement) |
| B | `IMPORT_T1_UPSTREAM=import:8080` | `ImportRoutingT1CompatTest` |
| C | retour à `api:80` | `ImportRoutingCompatTest` complet |
| D | commandes | `--import.trello` par `docker compose run --rm --no-deps -T` sur l'export de référence → code 0 ; e-mail inconnu → 1 ; `--import.verify=baseline` puis `check` → 0 ; `--board.verify` conforme après les imports |

Gardes : 0 test ignoré, rapport de cette exécution, droits de `board` = droits actuels + `INSERT trello_import_file` et rien d'autre, contrôle de fuite étendu aux journaux de `board` et de `web`.

## IT1-6. Mesure mémoire (SC-IMPORT-050)
Hors PR, lancement manuel sur pile jetable : cas M1 à M6 et seuils de l'ordre de travail §7. Relever `memory.peak`, redémarrages, codes de sortie et durées, sans contenu d'export. Exports synthétiques générés par un script versionné. Résultat à BackAli, qui met à jour I-ADR-6.

## IT1-7. Porte et bascule
- `ci-gate` inchangé. Les passes T1 et la mesure sont des conditions de **bascule**, pas de fusion.
- Répétition RB0–RB9 et ordre de bascule : ordre de travail §9. `board` avant `web`, `web` avant `import`.
