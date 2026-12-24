# Ordre de travail — Phase 6, tranche T1 d'import-service (import JSON servi, tableau écrit par board-service)

```
Fonctionnalité : import-service T1 (POST /api/import/trello, POST /api/import/trello/check, commandes --import.trello et --import.verify) ; board-service : POST /internal/imports/trello
Spec : trello-import.md (SC-IMPORT-001 à 008, 016) ; phase-6-import-cadrage.md (§3, §5, §7 T1, §8, §12) ; présent document (SC-IMPORT-037 à 052)
Architecture : backend-hexagonal.md §13, I-ADR-1 à 8 (T0) et I-ADR-9 à 13 (T1)
Contrats : import-service.yaml, import-service.internal.yaml, board-service.internal.yaml (0.2.0, publiés à cette étape)
CI : docs/ci/requests/import-t1.md — Manuel
Service(s) : import-service, board-service, nginx (écoute 8088), init MariaDB ; Symfony, attachment, front : aucun changement
Branche : feat/import-t1 depuis origin/main f85026c
0. BackAli       — présent document, contrats, I-ADR, demande CI
1. BackTesteur   — lots TB et TI (§5), en parallèle : tests rouges, commits test(board) et test(import)
2. BackCodeur    — lots CB, CI1, CI2 (§5), en parallèle ; Manuel : lot INF
3. BackReviewer  — §8 ; boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli       — recette (§10), puis Paul — validation ; répétition et bascule (§9) par Manuel
```
Auteur : BackAli, 22/12/2026. **Statut : prêt**, sauf les modifications de tests existants du §6, qui attendent l'accord de Paul (D-TESTS).

## 1. Bilan de T0
| Sujet | État au 22/12 (`f85026c`) | Conséquence pour T1 |
|---|---|---|
| Analyseur, oracle, commande `TrelloImportCommand/v1` | livrés, parité prouvée | repris ; bornes et refus ajoutés (I-ADR-11) |
| Contrôleurs `/api/import/trello` et `/check` | livrés, testés en MockMvc seulement | à servir réellement |
| `SecurityConfig` | tout refusé en 404 ; `AuthenticatedUser` jamais posé ; CSRF par cookie (8499769) | un `POST` porteur d'un jeton serait refusé : à remplacer (I-ADR-9) |
| Clé publique JWT | chemin lu, clé **jamais chargée** | chargement et refus de démarrer |
| Client vers board | aucune borne, aucune idempotence, lecture 120 s | à durcir (I-ADR-11, I-ADR-10) |
| `/internal/imports/trello` | contrat publié, **rien de codé** dans board | lot CB |
| Écoute 8088 | ne relaie que le claim | nouvel emplacement (I-ADR-12) |
| Compte `board` | `SELECT` seul sur `trello_import_file` | droit `INSERT` à ajouter |
| Commandes en ligne | absentes | lot CI2 (I-ADR-13) |
| Mémoire | 1536 Mio mesurés **sans HTTP** | à remesurer (§7) |
| Sortie Internet | surcouche prévue « avant T2 » | **nécessaire dès T1** : `/check` appelle `api.trello.com` (question Q-T1-1) |

## 2. Critères d'entrée
1. Décisions du 22/12 : filtre JWT, chargement de la clé, 401, test de couverture ; bornes sur la commande et sur les checklists. Couverts par SC-IMPORT-037 à 040.
2. **Développement et fusion** : aucun prérequis de bascule, car tout reste dormant (`IMPORT_T1_UPSTREAM=api:80`, endpoint de board fermé sans secret).
3. **Bascule** : T5 de board basculée et conforme (cadrage §7), et critères du §9.
4. **PR voisines** : `feat/notification-t3` modifie `nginx.conf`, `NginxClaimListenerStaticTest`, `application.yml` de board et compose ; `feat/gateway-g0` modifie compose et `backend-hexagonal.md`. La première fusionnée impose un rebasage à l'autre ; le lot INF passe en dernier.

## 3. Interdits
- Aucun `.env` lu ni écrit ; aucune requête vers la pile de production (port 8080) ; aucun appel à Trello réel.
- Piles jetables `-p taskora-import-t1-<usage>` sous le verrou Docker, `down -v` à la fin.
- Aucun test existant modifié hors de la liste du §6 et après accord. Aucun affaiblissement d'assertion, aucun `@Disabled`.
- Aucun DDL sur `taskora`. Aucun appel réseau dans une transaction.
- Hors périmètre : `trello-files/**`, `abandon`, `file_claim`, attachment-service (T2).

## 4. Scénarios de T1
Chaque test porte l'identifiant du scénario dans son `@DisplayName`.

### 4.1 Scénarios existants à couvrir en T1
| Scénario | Priorité | Validation | Classes proposées |
|---|---|---|---|
| SC-IMPORT-001, 006 | critique, important | intégration, compat | `ApplyTrelloImportIT` (board), `T1MirrorCompatibilityTest` (import) |
| SC-IMPORT-002 | critique | intégration, compat | `TrelloImportNumberingIT` (board) |
| SC-IMPORT-003 | critique | API avec Tomcat réel | `ImportHttpIT` : 20 Mio + 1 octet → 400 et non 413, champ absent, JSON invalide |
| SC-IMPORT-004, 020 | critique | intégration | `TrelloImportAtomicityIT` (board), `BoardFailureIT` (import) |
| SC-IMPORT-005 | important | intégration, sécurité | `KnownUsersAdapterIT` (existant), miroir (question Q-T1-4) |
| SC-IMPORT-007 | important | API (Trello simulé) | `CheckHttpIT` : 200, 400, 422, 502, avec un vrai jeton Taskora |
| SC-IMPORT-008 | critique | sécurité | `ImportWebLogHygieneIT` : clé, jeton, secret, titre et nom de fichier absents des journaux |
| SC-IMPORT-016 | secondaire | intégration | `ImportCommandIT` |
| SC-IMPORT-019 | critique | compat | `T1MirrorCompatibilityTest`, `T1MirrorScopeTest` |
| SC-IMPORT-025 (partie T1) | important | intégration | `VerifyCommandIT` : V-I1, V-I3, V-I4, V-I7 |

### 4.2 Nouveaux scénarios

#### SC-IMPORT-037 — Jeton exigé sur chaque route servie (critique)
Étant donné les 2 routes de T1
Quand on les appelle sans jeton, en `Basic`, avec un `Bearer` vide, une signature altérée, une autre clé, un jeton expiré, puis un compte supprimé
Alors 401 au format Lexik (`{"code":401,"message":…}`, `WWW-Authenticate: Bearer`), identique à notification-service ; le corps n'est pas lu ; aucun appel à board ni à Trello
Et un test de couverture parcourt les routes **enregistrées par Spring MVC** et le contrat : une route servie sans authentification, ou absente du contrat, le fait échouer
Et tout autre chemin, dont `/internal/**` et `/api/boards/1/trello-files`, répond 404 JSON
Et sans clé publique lisible, le service refuse de démarrer
Validation : sécurité (`ImportAuthIT`, `ImportAuthCoverageIT`, `JwtKeyStartupIT`) — Acceptation : 100 % des routes

#### SC-IMPORT-038 — Jeton porteur, sans session ni cookie (critique)
Étant donné un jeton valide et aucun jeton CSRF
Quand on poste un export ou des identifiants
Alors la requête est traitée ; aucune réponse ne porte `Set-Cookie` ; un cookie seul (`XSRF-TOKEN`, `JSESSIONID`), sans en-tête `Authorization`, donne 401
Validation : sécurité (`ImportCsrfPostureIT`) — Acceptation : 0 cookie émis, 0 cookie accepté comme identité

#### SC-IMPORT-039 — Export dont l'analyse exploserait (critique)
Étant donné des exports de moins de 20 Mio : 5 000 001 jetons JSON ; 2 000 cartes de même `id` avec 2 000 éléments de checklist ; 200 001 éléments produits
Quand on les importe
Alors 400 (messages d'I-ADR-11), board jamais appelé, service toujours sain, export normal accepté ensuite
Et deux cartes de même `id` sous la borne reçoivent chacune toutes les checklists, comme PHP
Validation : unitaire, API — Acceptation : refus avant l'allocation des éléments (compteur contrôlé avant l'ajout)

#### SC-IMPORT-040 — Commande de plus de 64 Mio (critique)
Étant donné un petit export dont un nom de membre de 1 Mio est répété par 100 actions
Quand on l'importe
Alors 400, **aucune connexion** ouverte vers board, mémoire stable ; une commande d'exactement 64 Mio passe, 64 Mio + 1 octet est refusée
Et board refuse lui-même un corps de plus de 64 Mio (413), avec ou sans `Content-Length`
Validation : unitaire et intégration des deux côtés — Acceptation : bornes exactes

#### SC-IMPORT-041 — Un import à la fois (important)
Étant donné 10 envois simultanés de 20 Mio
Quand ils arrivent au service
Alors un seul est lu et analysé à la fois ; un envoi qui attend plus de 20 s reçoit 503 (message en Q-T1-2) ; `/check` reste servi ; `/tmp` ne dépasse pas 21 Mio ; la place est rendue après un succès, un refus ou une exception
Validation : intégration — Acceptation : aucun 500, aucune place perdue

#### SC-IMPORT-042 — board applique la commande à l'identique (critique)
Étant donné la commande de l'export de référence
Quand board la reçoit
Alors toutes les colonnes sont celles que Symfony écrit : `created_by_id` nul, `priority` `none`, `color` nul, position −1 des cartes archivées, `external_actor`, `data` en encodage PHP, fichiers `pending` ; dates écrites sans conversion ; liens internes réécrits
Validation : intégration contre l'oracle `t0-import.json`, compat — Acceptation : 0 écart

#### SC-IMPORT-043 — Transaction unique (critique)
Étant donné une panne provoquée après chacune des étapes d'écriture, puis un interblocage
Quand board applique la commande
Alors la panne ne laisse aucune ligne, y compris dans `board.import_receipt` et l'outbox ; l'interblocage est rejoué et donne un seul tableau
Validation : intégration — Acceptation : comptes de toutes les tables inchangés après la panne

#### SC-IMPORT-044 — Idempotence (critique)
Étant donné une clé d'idempotence et une commande déjà appliquée, ou en cours d'application
Quand la même requête est rejouée, y compris simultanément
Alors même `{boardId, cardLinks}` (200 au lieu de 201), un seul tableau ; même clé avec une autre commande → 409, rien d'écrit
Et si la réponse de board se perd (coupure, 502, 503, 504), import-service rejoue **une fois** avec la même clé et rend 201 à l'utilisateur
Validation : intégration des deux côtés, concurrence (20 répétitions) — Acceptation : 1 tableau

#### SC-IMPORT-045 — Droits et références revérifiés par board (critique)
Étant donné des commandes forgées : `ownerId` inconnu ; membre sans tableau commun avec l'importateur ; assigné, auteur ou déposant hors de l'importateur et de `memberIds` ; index hors bornes ; numéro en double ou supérieur à `cardSeq` ; `trelloId` en double ; champ inconnu ; `version` 2
Quand board les reçoit
Alors 400 `Le champ "<chemin>" est invalide.`, rien d'écrit, aucune valeur dans les journaux
Validation : sécurité — Acceptation : toute la table de cas

#### SC-IMPORT-046 — Numérotation après import (critique)
Étant donné l'export de SC-IMPORT-002 importé par board
Quand 10 cartes sont créées en parallèle par board, puis une par Symfony
Alors les numéros sont 250 à 260, sans doublon ; `card_seq` suit
Validation : concurrence, compat — Acceptation : aucune collision

#### SC-IMPORT-047 — Événements (important)
Étant donné un import avec 2 membres rapprochés
Quand il réussit
Alors l'outbox contient exactement un `BoardCreated` en `HELD` ; ni `MemberAdded`, ni `CommentPosted`, ni notification ; un rejeu n'ajoute rien
Validation : intégration — Acceptation : 1 ligne

#### SC-IMPORT-048 — Un secret par appelant (critique)
Étant donné les secrets d'identity, de Symfony et d'import
Quand on appelle `/internal/imports/trello` et `/internal/invitations/claim` avec chacun, sous forme normale et encodée (`/%69nternal/…`)
Alors chaque endpoint n'accepte que son secret (401 sinon, corps non lu) ; `/internal/imports/trello/1/abandon` → 404 avec le bon secret
Et si `INTERNAL_SECRET_IMPORT_TO_BOARD` est absent, court ou égal à un autre secret, board **démarre**, refuse tout appel d'import en 401 et journalise un `ERROR` sans valeur (absent : `INFO`)
Validation : sécurité — Acceptation : matrice complète

#### SC-IMPORT-049 — Adresse fixe `web:8088` (critique)
Étant donné nginx et des amonts factices
Quand on poste sur `/internal/imports/trello`
Alors l'écoute 8088 relaie à `board:8080`, quel que soit l'état des clés `BOARD_*` et `IMPORT_*` ; une autre méthode ou un chemin voisin → 404 ; 64 Mio passent, au-delà 413 ; board arrêté → 502 sans empêcher nginx de démarrer ; l'écoute 80 répond toujours 404
Validation : CI (`nginx-routing-import.sh`), statique (`NginxClaimListenerStaticTest`) — Acceptation : tous les cas

#### SC-IMPORT-050 — Mémoire avec HTTP (critique)
Voir §7. Validation : mesure [Manuel] — Acceptation : seuils du §7

#### SC-IMPORT-051 — Mode commande strict (important)
Étant donné `--import.trello` sans `--import.owner`, `--import.Trello`, `--import.verifi`, deux commandes à la fois, ou une base sans le schéma à jour
Quand on lance le jar
Alors code 1, message explicite sans secret, aucun serveur HTTP, **aucune migration Flyway** ; e-mail inconnu → `Aucun compte pour <e-mail>` ; fichier absent → `Fichier illisible : <chemin>`
Validation : intégration (JVM enfant) — Acceptation : codes et messages exacts

#### SC-IMPORT-052 — Routage de T1 dans les deux sens (critique)
Étant donné `IMPORT_T1_UPSTREAM=import:8080`, puis `api:80`
Quand on appelle les 6 routes d'import
Alors les 2 routes de T1 suivent la clé, les 4 de T2 restent sur Symfony ; un tableau importé par l'un est lu à l'identique par l'autre
Validation : compat (`ImportRoutingT1CompatTest`), répétition — Acceptation : 6/6 dans chaque sens

### 4.3 Miroir (SC-IMPORT-019)
- Le même export est envoyé à Symfony (`api:80`) et à import-service (`import:8080`), par deux comptes jumeaux qui ont les mêmes voisins.
- On compare le statut, le rapport et le tableau relu en base (toutes les tables d'IF2), ids et `now` normalisés, puis `GET /api/boards/{id}` et le détail d'une carte.
- Corpus : `reference`, `edge`, `numbering-248`, les cas d'EI2 et EI3, et un export de 5 000 cartes généré par le test.
- `INTENTIONAL_DIVERGENCES` : EI2, EI3, EI7, ID1, ID3 à ID8. `T1MirrorScopeTest` échoue si un cas n'est ni comparé ni rattaché à une divergence.

## 5. Lots à fichiers disjoints
| Lot | Qui | Fichiers | Dépend de |
|---|---|---|---|
| **TB** | BackTesteur | `services/board-service/src/test/**` ; squelettes de signatures dans les seuls fichiers **nouveaux** du lot CB | — |
| **TI** | BackTesteur | `services/import-service/src/test/**` ; squelettes dans les seuls fichiers **nouveaux** des lots CI1 et CI2 | — |
| **CB** | BackCodeur | `services/board-service/src/main/**`, dont `V3__create_import_receipt.sql` | TB |
| **CI1** | BackCodeur | import-service `src/main` : `adapter/in/web/**`, `adapter/json/**` (nouveau), `adapter/out/security/**`, `adapter/out/internal/**`, `adapter/out/persistence/JdbcUserDirectory.java`, `domain/**`, `application/**` **sauf** `Verify*`, `config/SecurityConfig`, `WebConfig`, `UseCaseConfig`, `JwtConfig`, `application.yml` ; `pom.xml` (Nimbus) | TI |
| **CI2** | BackCodeur | import-service `src/main` : `adapter/in/cli/**`, `application/**/Verify*`, `adapter/out/persistence/JdbcFileInvariants.java`, `config/CommandLineMode`, `CommandConfig`, `CommandFlywayStrategyConfig`, `ImportServiceApplication` | TI ; signatures `ExportJson` et `UserDirectoryPort` posées par TI, remplies par CI1 |
| **INF** | Manuel | `frontend/nginx.conf`, `frontend/docker/**`, `docker-compose*.yml`, `docker/mariadb/**`, `.env.example`, `.github/**` | contrats seulement ; fusion en dernier (§2.4) |
| **DOC** | BackAli | `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/import-t1.md` | — |

TB et TI partent ensemble, puis CB, CI1, CI2 et INF. L'intégration (miroir, mémoire, SC-IMPORT-052) attend tous les lots.
`NginxClaimListenerStaticTest` (lot TB) reste rouge jusqu'à INF : c'est attendu sur la branche.

### 5.1 Points imposés au lot CB
1. Chaîne de sécurité `@Order(0)` sur `/internal/imports/**`, avec son propre filtre et son propre rôle ; les deux chaînes actuelles ne changent pas. Propriétés dans une classe **nouvelle** `ImportEndpointProperties`, pas dans `BoardProperties`.
2. `ApplyTrelloImportUseCase` → `UnitOfWorkPort` → `TrelloImportWritePort` (JDBC). Lecture du corps **en flux** vers des `record`, sans tableau d'octets de 64 Mio.
3. Ordre d'écriture d'I-ADR-10 ; insertions groupées (500 lignes et 4 Mio au plus par lot) ; ids des cartes relus par `number`, des listes par `position`.
4. `CardLinkRewriter` et ses cas d'oracle copiés dans le domaine de board, avec mention d'origine.
5. Un import à la fois (attente 90 s, puis 503). Objectif : 5 000 cartes en moins de 30 s côté board.

## 6. Tests existants devenus faux par construction (accord de Paul requis)
| Test | Pourquoi | Modification proposée, sans retrait d'assertion |
|---|---|---|
| `NginxClaimListenerStaticTest#onlyClaimIsRelayed` | l'écoute 8088 relaie aussi l'import | ajouter `location = /internal/imports/trello` à la liste **exacte** (en plus de `/internal/notifications` si T3 de notification est fusionnée) |
| `TaskoraSchemaUntouchedIT#flywayOnlyInBoardSchema` (board) | nouvelle migration V3 | ajouter `import_receipt` et la version `3` aux listes exactes |
| `frontend/docker/tests/nginx-routing-import.sh`, cas (f) | `/internal/imports/trello` n'y est plus en 404 | le retirer de la boucle des 404 (les 3 autres chemins restent) et ajouter les contrôles de SC-IMPORT-049 |
| `.github/scripts/import-compose-check.sh`, §4 | le script exige que `board` ne change pas quand `INTERNAL_SECRET_IMPORT_TO_BOARD` varie, or board reçoit désormais ce secret | exception nommée pour le seul couple `board:INTERNAL_SECRET_IMPORT_TO_BOARD` ; contrôle exact de la variable sur `board` |
| Supports `ImportContextTestBase`, `Sentinels#baseEnv` (import) | la clé publique devient obligatoire au démarrage | ajout de `JWT_PUBLIC_KEY_PATH` vers une paire générée par le test |
| Support `BoardDatabase#reset` (board) | nouvelle table | vider aussi `board.import_receipt` |

Restent vrais, vérifiés : `BoardDbPrivilegesIT` (droit fermé par défaut), `BoardSecretsConfigTest` (nouveau secret facultatif), `InternalSecretPerCallerIT`, `ImportRoutingCompatTest` (les défauts restent `api:80` ; son contrôle sur 8088 vise `/internal/imports/files`), `ImportDbPrivilegesIT` (aucun droit nouveau pour `import`), `ImportControllerTest` (constructeurs et `BoardImportPort#apply` conservés).
Tout autre test rouge après le code : arrêt et demande écrite, jamais de modification.

## 7. Mesure de la mémoire avec HTTP (SC-IMPORT-050)
Pile jetable complète, images réelles, limites de compose, envoi par l'écoute 80 avec T1 commutée. Pour `import` et `board` : `memory.peak` du cgroup, nombre de redémarrages, code de sortie, durée.

| Cas | Charge |
|---|---|
| M1 | export réaliste de 20 Mio, environ 5 000 cartes, 10 imports de suite |
| M2 | 20 Mio de très petits objets, juste sous 5 000 000 jetons |
| M3 | juste sous 200 000 éléments produits |
| M4 | commande juste sous 64 Mio |
| M5 | 10 envois simultanés de 20 Mio, avec des lectures de tableaux sur board en parallèle |
| M6 | cas refusés de SC-IMPORT-039 et 040, 20 fois |

**Seuils** : aucun arrêt 137, aucun `OutOfMemoryError`, aucun redémarrage ; pic d'`import` ≤ 1 229 Mio (80 % de 1536) ; pic de `board` ≤ 690 Mio (90 % de 768) ; M1 < 60 s de bout en bout ; en M5, lectures de board sans 5xx.
**Si board dépasse** : `mem_limit` à 1024 Mio (mesure refaite), pas de baisse de la borne de 64 Mio. **Si import dépasse** : baisser d'abord le nombre de jetons admis. Toute valeur changée l'est dans I-ADR-6 ou I-ADR-11, compose et son contrôle ensemble.

## 8. Revue (BackReviewer)
- Intégrité : `git diff <sha des tests>..HEAD -- services/*/src/test` vide ; modifications du §6 comparées ligne à ligne à l'accord de Paul.
- Outils habituels des deux modules, OpenRewrite sans changement.
- Relecture ligne à ligne des deux `SecurityConfig`, du filtre JWT contre celui de notification et de l'ordre des chaînes de board.
- SQL lié, insertions groupées, ordre des verrous, absence d'entrée-sortie réseau en transaction, journaux sans donnée.
- Alerte « CSRF désactivé » (Sonar S4502, CodeQL) : écartée avec la justification d'I-ADR-9, jamais par une exclusion large.

## 9. Ordre de bascule
Chaque étape est réversible ; Symfony reste l'amont jusqu'à l'étape 7.

1. **Portes** : CI verte, revue sans bloquant, miroir et répétition réussis, T5 de board conforme, aucune autre tranche en surveillance.
2. **Variables**, posées **par l'utilisateur** : `IMPORT_DB_PASSWORD`, `INTERNAL_SECRET_IMPORT_TO_BOARD`, `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT` (32 caractères au moins, distincts), `BOARD_GRANT_TRELLO_IMPORT=on`.
3. **Base** : sauvegarde ; compte et schéma `import` ; `GRANT INSERT` additif sur `taskora.trello_import_file` pour `board` (variante B de G-T4-SQL, sans `REVOKE`). Piège connu : tout rejeu complet de `db-init` retire les droits facultatifs s'il ne reçoit pas `BOARD_GRANT_COMMENT_FILES=on` **et** `BOARD_GRANT_TRELLO_IMPORT=on`.
4. **board** recréé avec la nouvelle image (V3 appliquée, endpoint ouvert par le secret), contrôles `--board.verify` conformes. **Avant** `web`.
5. **web** recréé (emplacement 8088). Contrôle : `POST /internal/imports/trello` sans secret, depuis le réseau interne, → 401 de board.
6. **import** démarré avec la surcouche `import-egress` (Q-T1-1), sain ; `--import.verify=baseline` et `--board.verify=baseline`.
7. **Commutation** : `taskora-upstream set IMPORT_T1_UPSTREAM=import:8080`.
8. **Contrôles** : à T0+1 min, import de l'export de référence avec le compte de recette, `/check` mal formé → 400 ; à T+1 h et T+4 h, les deux `verify` en mode `check`, 0 × 5xx.

**Retour arrière** : `IMPORT_T1_UPSTREAM=api:80`, rien d'autre. Les tableaux créés sont ordinaires ; board, son droit et V3 restent en place (V3 est ignorée par l'image précédente).
**Répétition RB0–RB9** sur `-p taskora-import-rehearsal`, avec en plus : board arrêté pendant un import, réponse de board perdue, commutation pendant un import.

## 10. Critères de sortie
1. SC-IMPORT-001 à 004, 008, 019, 020, 037 à 040, 042 à 046, 048 à 050, 052 (critiques) verts ; importants et secondaire verts ou acceptés par écrit.
2. Miroir : 0 écart non nommé. Divergences = liste fermée d'I-ADR-7 et I-ADR-11.
3. `verify` complet vert pour import-service et board-service ; CI verte ; 0 test ignoré.
4. Revue sans bloquant ; intégrité des tests prouvée ; §6 conforme à l'accord.
5. Mesure du §7 dans les seuils, consignée dans I-ADR-6.
6. Fuite d'identifiants : 0 occurrence dans tous les journaux.

Conditions de **bascule**, pas de fusion : passes compat T1 en CI, répétition, T5 de board, réponses à Q-T1-1.

## 11. Questions métier
| Réf. | Question | Recommandation |
|---|---|---|
| **Q-T1-1** | Ouvrir la sortie Internet d'import-service dès T1 ? La surcouche était prévue « avant T2, avec accord ». Sans elle, `/check` répond toujours 502 après la bascule | **Oui**, avec la bascule de T1 : la liste blanche est dans le code et testée. Accord de l'utilisateur à demander. Sinon, il faudrait laisser `/check` sur Symfony |
| **Q-T1-2** | Message quand un autre import occupe le service | 503 `Un autre import est en cours. Réessayez dans une minute.` ; le front affiche déjà le message reçu |
| **Q-T1-3** | Limiter aussi la commande en ligne à 20 Mio ? Symfony ne la limitait pas | **Oui** : les bornes mémoire sont dimensionnées pour cette taille. Un export plus gros reste importable par la commande Symfony tant qu'elle existe |
| **Q-T1-4** | SC-IMPORT-005 : « Élodie Durand » n'est pas rapprochée de « elodie durand », car PHP translittère « É » en « 'E » | Garder la parité en T1 et corriger l'exemple du scénario ; améliorer le rapprochement après le retrait de Symfony |
| **Q-T1-5** | SC-IMPORT-002 annonce `nextCardNumber` = 249 ; depuis E14 c'est 250 | Corriger la spécification, pas le code |
| **Q-T1-6** | Accord sur les 6 modifications de tests du §6 | **Oui** : listes exactes allongées, aucune assertion retirée |

## Décisions de Paul (22/12/2026, par délégation)
- **Q-T1-1** : la surcouche de sortie Internet est livrée en T1. Son activation en production reste soumise à l'accord de l'utilisateur, avec la bascule.
- **Q-T1-2, Q-T1-3, Q-T1-5 = oui** (`nextCardNumber` = 250 dans SC-IMPORT-002).
- **Q-T1-4** : parité PHP conservée ; l'exemple de SC-IMPORT-005 est à corriger.
- **Q-T1-6 = oui** : modifications de tests du §6, en commit séparé, sans retrait d'assertion d'exigence.

## Décisions de Paul (23/12/2026, ambiguïtés relevées par le lot TB)
- **`Idempotency-Key` absent ou invalide** : 400 `Le champ "Idempotency-Key" est invalide.`, même forme que les autres refus.
- **Champ refusé** : pour un doublon, le chemin de l'une ou l'autre occurrence est admis ; pour un champ inconnu, son propre chemin (`cards[0].inconnu`).
- **Droit `INSERT` sur `trello_import_file` absent** : 500 `Erreur interne du serveur.`, rien d'écrit, `ERROR` sans donnée. Pas de 503 : import-service rejouerait pour rien. Test à ajouter avant le lot CB.
- **Secret d'import refusé au démarrage** : la ligne de journal nomme la variable, jamais sa valeur (`ERROR`, `INFO` si elle est absente).
- **ID5, 4 Mio par description ou commentaire** : contrôlé par import-service seul (lot TI). board ne le revérifie pas ; un dépassement y tombe sous la règle générale du 500, rien d'écrit.

## Décisions de Paul (23/12/2026, ambiguïtés relevées par le lot TI)
- **ID5, 4 Mio** : octets UTF-8 de la valeur envoyée à board, section des liens ajoutée comprise.
- **`--import.verify.baseline-file`** : nom d'option retenu.
- **V-I3, V-I4, V-I7** : `check` donne le code 2 en cas de hausse seulement ; le runbook de bascule exige 0 dans la référence.
- **Fichier de plus de 20 Mio en ligne de commande** : code 1, même message que la route HTTP.
- **`idShort` = 2147483647** : `nextCardNumber` déborderait l'`INT` → 400 d'ID5. Test à ajouter avant le lot CI1.
- **`Sentinels#baseEnv` non modifié** : accepté ; `ConfigurationGuardTest#valid` exige le chemin par défaut de la clé.

## Décisions de Paul (23/12/2026, après la revue de CB, CI1 et CI2)
- **B1, M1** : test rouge d'abord, puis correction. SC-IMPORT-039 vaut aussi pour le temps d'analyse ; SC-IMPORT-041 vaut pour tout multipart, quelle que soit la route ou la méthode (`/tmp` ≤ 21 Mio).
- **Compteur hors `INT` (`badges.comments`) et donnée d'activité trop imbriquée pour `json_valid`** : refus 400 d'ID5 par import-service, jamais 500.
- **Commande en ligne, réponse de board perdue** : code 1 et message disant que le tableau a peut-être été créé, à vérifier avant toute relance.
- **OpenRewrite** : ne pas ajouter `@Configuration` à `CommandConfig` ni à `CommandFlywayStrategyConfig` ; neutralisation ciblée et justifiée.
- **Passes compat T1** : écrites avant la fusion.

## Décisions de Paul (23/12/2026, après la contre-revue)
- **B1, seconde partie** : le coût d'un texte tronqué ne dépend que de la longueur gardée, jamais de celle du texte source (`PhpString`, `checklist()`, `externalName()`). Test borné en temps sur les deux chemins, avant la correction.
- **Commande en ligne, board injoignable à la connexion** : « peut-être créé » réservé aux cas où la requête est partie ; sinon, dire que rien n'a été envoyé.

## Décisions de Paul (23/12/2026, après la seconde contre-revue)
- **B3** : toute valeur imbriquée des données d'historique (clé ou élément) compte dans la borne des 200 000 éléments ; dépassement → 400 par import-service, sans appel à board. board applique la même borne pendant la lecture, avant l'allocation (400, rien d'écrit). Test rouge des deux côtés d'abord.
- **M2** : la clé de tri est calculée une fois par carte.
- **Exposants extrêmes dans `idList`, `old.name` entier hors `long`** : 400 d'ID5, jamais 500.

## Décision de Paul (23/12/2026, seuil de lecture de board)
- `TrelloImportCommandReaderBoundsTest.stoppedInsideOneActivity[4]` se contredit : 199 990 clés doivent être acceptées, ce qui impose de lire 2 288 770 octets, au-delà du seuil de 2 Mio. Seuil porté à 2,5 Mio par BackTesteur ; l'exigence (arrêt avant la fin du flux) ne change pas.
- **Mémoire de board en conteneur complet** : non prouvée par l'essai du codeur ; la mesure SC-IMPORT-050 (M3, M4 et le pire cas relevé, un nom de 9 M de « é » repris 3 fois) est exigée avant la fusion.

## Décisions de Paul (23/12/2026, troisième contre-revue)
- **M3** : les liens de pièces jointes d'une carte comptent dans la borne des 200 000 éléments de l'export, et l'export est refusé (400) dès que la longueur cumulée d'une description, liens compris, dépasse 4 Mio, avant toute jointure.
- **Mineur 1** : les éléments de `report.unmatched` comptent dans la même borne de 200 000.
- **Mineur 2** : import applique aux clés de `data` la longueur que board accepte ; au-delà, 400 `NOT_AN_EXPORT`, board jamais appelé.
- La mesure SC-IMPORT-050 reste exigée avant la fusion.

## Décision de Paul (23/12/2026, quatrième contre-revue)
- **M4, règle générale** : aucun élément d'export n'est retenu avant d'avoir été compté. Toute collection tirée de l'export (cartes, listes, actions, membres rapprochés ou non, étiquettes, checklists et leurs éléments, liens, valeurs d'historique) est refusée (400) dès l'élément qui dépasse la borne des 200 000, sans lire la suite.
- Un test paramétré couvre **chaque** collection de l'export, avec un élément piégé après la borne ; une collection ajoutée plus tard doit y entrer.
- SC-IMPORT-050 mesure en plus : membres rapprochés à noms longs (419 Mio hors Spring) et index de checklists.
- **Confirmé** : la borne vaut aussi pour les éléments jamais produits (cartes orphelines, actions ignorées, pièces écartées), chaque collection prise seule ; les membres rapprochés comptent dans la borne commune. `ExportBoundsTest.assigneeCounts` est à adapter par BackTesteur : 200 000 éléments, membre rapproché compris, acceptés ; un de plus, refusé.

## Décisions de Paul (23/12/2026, première mesure SC-IMPORT-050, `aff573a`)
- **Export refusé par MariaDB (500)** : les données sérialisées d'une activité sont limitées à **4 Mio d'UTF-8**, comme une description ou un commentaire (ID5) ; au-delà, 400 `NOT_AN_EXPORT` par import-service, board jamais appelé. `max_allowed_packet` n'est pas modifié. Tests rouges d'abord ; vérifier aussi que les lots d'insertion restent sous 16 Mio pour toute valeur admise.
- **M4 (board à 731 Mio pour un seuil de 690)** : la règle du §7 s'applique, `mem_limit` de board à **1024 Mio**, borne de 64 Mio inchangée, puis nouvelle mesure des cas isolés et cumulés. Sans effet en production avant un `docker compose up`.
- Pas de fusion de la PR #81 avant une mesure entièrement verte ; M1, M2, M5 et M6 du §7 sont mesurés en même temps.

## Décision de Paul (24/12/2026, deuxième mesure SC-IMPORT-050, `7875b8e`)
- Cas isolés tous verts. En cumulé, board atteint 929 puis 960 Mio pour un seuil de 921 : le tas suit la limite (75 % de 1024 = 768 Mio), donc relever `mem_limit` n'a pas ajouté de marge hors tas.
- **Tas de board ramené à 60 % (environ 614 Mio)**, `mem_limit` à 1024 Mio et seuil de 90 % inchangés. Le tas de 576 Mio suffisait à tous les cas de la première mesure. Mesure refaite, isolée et cumulée ; elle doit être verte sans tolérance nouvelle.

## Clôture d'import T1 (Paul, 24/12/2026)
- Revue finale acceptée, SC-IMPORT-050 verte sur `e85b477` (pics isolés : board 777, import 974 Mio ; cumulés : 826 et 1 008 ; seuils 921 et 1 229), PR #81 fusionnée (`880c3f9`). La bascule n'est pas faite.
- **Avant la bascule** : statut « hérité » de la mesure accordé seulement après un échec de seuil du même service ; `OutOfMemoryError` cherché aussi dans stderr ; cas d'une activité de 4 Mio en « é » (12 Mio stockés).
- **Déploiement de board** : compose (1024 Mio) et image (tas à 60 %) ensemble. Jamais la nouvelle image avec l'ancienne limite.
