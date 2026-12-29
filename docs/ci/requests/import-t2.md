# Demande CI/CD backend — import-service, tranche T2 (BackAli → Manuel, 24/12/2026)

Ordre de travail : [phase-6-import-workorder-t2.md](../../specs/phase-6-import-workorder-t2.md) ; ADR I-ADR-14 à 17. **Rien n'est fait dans la PR de T2** : ces fichiers sont en cours de modification par un autre lot. Tout est nécessaire avant la bascule, rien avant la fusion.

## IT2-1. nginx, écoute 8088
Même forme que `= /internal/imports/trello` (POST seul, sinon 404 ; URI fixe ; amont constant par variable ; aucun rejeu).

| Emplacement | Amont | Corps | Délais |
|---|---|---|---|
| `= /internal/imports/files` | `attachment:8080` | `client_max_body_size 101m`, `proxy_request_buffering off` | connexion 2 s, corps, envoi et lecture 65 s |
| `~ ^/internal/imports/trello/(?<import_board_id>[0-9]+)/abandon$` | `board:8080`, URI reconstruite depuis la capture | 4m | connexion 2 s, envoi et lecture 50 s (import borne l'appel à 45 s) |

La gateway ne sert pas l'écoute 8088 : aucun changement demandé. À adapter avec l'accord de Paul : `nginx-routing-import.sh` (`/abandon` et `/internal/imports/files` n'y sont plus en 404), `NginxClaimListenerStaticTest` et `NginxImportListenerStaticTest` (listes exactes), `ImportRoutingCompatTest` et `ImportRoutingT1CompatTest` (chemins fermés de 8088).

## IT2-2. Compose et base
| Fichier | Changement |
|---|---|
| `docker-compose.yml`, `attachment` | `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT: ${INTERNAL_SECRET_IMPORT_TO_ATTACHMENT:-}` |
| `docker-compose.yml`, `database` et `db-init` | `ATTACHMENT_GRANT_TRELLO_FILES: ${ATTACHMENT_GRANT_TRELLO_FILES:-off}` |
| `10-taskora-init.sh` | `on` ou `off` contrôlé ; `on` → `GRANT SELECT (description, cover_attachment_id), UPDATE (description, cover_attachment_id, cover) ON taskora.card` et `GRANT SELECT (id, card_id, content), UPDATE (content) ON taskora.comment` pour `attachment`, colonnes vérifiées avant d'émettre |
| `.env.example` | `ATTACHMENT_GRANT_TRELLO_FILES=off` |
| `import-compose-check.sh` | exception nommée pour `attachment:INTERNAL_SECRET_IMPORT_TO_ATTACHMENT` |

`attachment_tmp` : 100 Mio de plus au pire. `/tmp` d'`import` : 210 Mio suffisent (un fichier de 100 Mio, un export de 20 Mio).

**Ordre** : `frontend/nginx.conf`, `docker-compose.yml` et `.env.example` sont pris par la PR #103 (gateway). IT2-1 et IT2-2 partent de `main` après sa fusion, dans une PR à part.

**Interdit** : `useBulkStmts=true` dans `IMPORT_DB_URL` (I-ADR-14 point 6). Le défaut du pilote convient.

## IT2-3. CI
- Jobs inchangés : les tests de T2 tournent dans `import-service`, `attachment-service` et `board-service` (`./mvnw -B -ntp -pl <service> -am verify`).
- Filtre `import_compat` : ajouter `services/attachment-service/src/main/`. Filtre `attachment_service` : `attachment-service[^/]*\.yaml` couvre déjà le contrat.
- Passe E de `import-compat`, après IT2-1 et IT2-2 : `IMPORT_T2_UPSTREAM=import:8080`, 6 routes, puis retour (SC-IMPORT-066). Le transfert réel n'y est pas jouable : le client refuse toute adresse privée, donc tout Trello simulé dans la pile. À décider pour la répétition : simulateur sur une adresse publique factice (réseau Docker en `198.41.0.0/24` par exemple, aucune sortie), plutôt qu'un réglage qui affaiblirait la liste blanche.

## IT2-4. Mesure de mémoire et répétition
4 transferts simultanés de fichiers de 100 Mio pendant un import de 20 Mio. Critère (décision de Paul du 28/12/2026, [decisions.md](../../specs/decisions.md)) :
- mémoire **anonyme** (`anon` de `memory.stat`) : `import` ≤ 1 229 Mio, `attachment` ≤ 921 Mio (90 % de sa limite). Relevée en continu, maximum gardé : une lecture toutes les 20 ms (plus le temps de lecture) ; l'intervalle réel le plus long est affiché ;
- `oom_kill` à 0 (`memory.events`), aucun code 137, aucun redémarrage ;
- relevé vide, illisible (même une seule lecture), interrompu, ou avec un trou de plus d'1 s : rouge ;
- `memory.peak` compte le cache de fichiers, que le noyau reprend : mesuré et affiché, sans juger.

Jugement : [memoire-import-t2.sh](../../ops/scripts/memoire-import-t2.sh), test à bouchons `test-memoire-import-t2.sh`. Répétition RB0–RB9 avec RB4 (retour arrière pendant une copie, SC-IMPORT-024) et RB5 (écritures croisées, SC-IMPORT-023).

## IT2-5. Ce que les tests de service prouvent déjà, et ce qui reste (27/12/2026)
| Scénario | Couvert en intégration, Symfony étant réécrit en SQL d'après le PHP | Reste, avec nginx ou compose |
|---|---|---|
| SC-IMPORT-066 | `TrelloRoutingStateIT` : même état lu que Symfony, chaque route dans sa seule tranche | commutation `import:8080` puis `api:80`, 6 routes dans chaque sens (passe E) |
| SC-IMPORT-023 | `TrelloCrossWritesIT`, `TrelloImportAfterSymfonyIT` : file commencée d'un côté et finie de l'autre | RB5 : pièces jointes, couvertures et liens comparés à un transfert entièrement Symfony |
| SC-IMPORT-024 | `TrelloSwitchDuringCopyIT` : Symfony finit ou abandonne le fichier en cours de copie | RB4 : commutation pendant que le front boucle, doublons ≤ 1 |

À mesurer pendant la répétition : la durée de « Laisser sur Trello » sur 1 200 fichiers. Une page de 500 fait 500 validations en base (0,14 à 0,26 s sur un Mac, plus sur un disque lent), pour une limite de 45 s. Au-delà d'environ 90 ms par validation, aucune page ne partirait.
