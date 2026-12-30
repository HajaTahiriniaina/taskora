# Ordre de travail — Phase 7, tranche G1 (gateway en coupure)

```
Fonctionnalité : gateway G1 (tout /api/** passe par la gateway, sur commande ; retour arrière en une commande)
Spec : phase-7-gateway-cadrage.md (§3, §4, §7, §8, §10) ; présent document (SC-GW-014 à 029)
Architecture : backend-hexagonal.md §14, G-ADR-1 à 9 (G0) et G-ADR-10 à 16 (G1)
Contrat : docs/contracts/openapi/gateway.yaml (0.2.0-g1)
CI : docs/ci/requests/gateway-g1.md — Manuel
Service(s) : gateway, nginx de web, taskora-upstream, compose ; identity, board, attachment, notification, import, Symfony : aucun code
Branche : feat/gateway-g1 depuis origin/main 29db8a7
0. BackAli       — présent document, ADR, contrat, demande CI
1. BackTesteur   — lots GT1 et GT2 (§5) : tests rouges, commits test(gateway) et test(board)
2. BackCodeur    — lots GC1 et GC2 (§5) ; Manuel : lots INF et CI
3. BackReviewer  — §7 ; boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli       — recette (§9), puis Paul — validation ; répétition et mise en service (§8) par Manuel
```
Auteur : BackAli, 23/12/2026. **Statut : prêt**, sauf les modifications de tests existants du §6, qui attendent l'accord de Paul (P-G1-1).

## 1. Bilan de G0
| Sujet | État (`29db8a7`) | Conséquence pour G1 |
|---|---|---|
| Table de routage, 401 Lexik, en-têtes supprimés, erreurs 502/503/504 | livrés, parité nginx prouvée par test | repris tels quels |
| Fichier d'amonts relu à chaud (2 s) | livré, volume `web_upstreams` monté en lecture seule | source unique, déjà en place |
| Fichier illisible **au démarrage** | la gateway se dit `UP` et envoie tout à `api:80` | inacceptable en coupure : des tranches basculées repartiraient sur Symfony sans alerte (G-ADR-12) |
| Routes d'import | envoyées à l'amont par défaut, clés `IMPORT_*` ignorées | T1 d'import serait annulée en silence : familles à ajouter (SC-GW-018) |
| POST `chunked` à bloc invalide | l'amont reçoit une requête **complète au corps vide** | une action sans corps (archiver, restaurer) serait exécutée : SC-GW-016, bloquant |
| Connexions vers les amonts | réutilisées ; Reactor Netty 1.4.0 rejoue une fois après une coupure (constaté dans le code de la bibliothèque) | risque de 502 et de double écriture, absent avec nginx (G-ADR-13) |
| E9 | propriétés liées, aucun filtre | lot GC2 |
| Mémoire | 512 Mio provisoires, tas à 75 % : tas et tampons directs peuvent dépasser la limite ensemble | à borner et mesurer (SC-GW-022) |
| Clé `API_GATEWAY_UPSTREAM` | absente | lot INF |
| Non exécuté en G0 | profil compose, relecture depuis le vrai volume, vrais services | passes compat de G1 |

Points mineurs de la revue de G0 repris ici : 3 (IP de confiance, G-ADR-14), 8 (texte `jwt_keys`, corrigé dans G-ADR-9). Restent ouverts, inaccessibles derrière nginx : 6 et 7.

## 2. Critères d'entrée
**Développement et fusion : possibles tout de suite.** Tout reste dormant (`API_GATEWAY_UPSTREAM=legacy`, profil compose non activé). Une seule contrainte : le lot INF se rebase **après** la fusion des PR #81 (import T1) et #82 (attachment T4), qui modifient `nginx.conf` et `NginxClaimListenerStaticTest`.

**Mise en service : tous les points suivants.**
1. T5 de board, T4 d'attachment et T3 de notification basculées et conformes ; aucune tranche en surveillance (cadrage §7, D-NOTIF-9). Import n'est pas un prérequis.
2. SC-GW-016 vert ; tous les scénarios critiques validés ; miroir sans écart non nommé ; e2e complète verte à travers la gateway.
3. Latence (SC-GW-023) et mémoire (SC-GW-022) dans les seuils ; répétition RB0–RB9 conforme.
4. Accord de l'utilisateur (§10.2).

### 2.1 Écoute interne 8088 : la gateway n'est pas concernée
Les emplacements en cours d'ajout (`/internal/imports/trello` sur `feat/import-t1` ; `/internal/storage/inspect`, `/internal/storage/release` et `/internal/attachments/<id>/thumbnail` sur `feat/attachment-t4`) servent des appels **de service à service**, sur une autre écoute de `web`.
- Ils gardent leur amont direct (`$upstream_board_t1`, `$upstream_attachment_t4`, `$upstream_notification_t3`, `board:8080`), quelle que soit la valeur de `API_GATEWAY_UPSTREAM`. La gateway ne route jamais `/internal/**` (SC-GW-006).
- Conséquence utile : gateway arrêtée, le claim, les notifications, le stockage et l'import interne continuent.
- Seul effet : un conflit textuel dans `nginx.conf` et `NginxClaimListenerStaticTest`, réglé par l'ordre de fusion ci-dessus.
- `/uploads/**` ne passe pas non plus par la gateway (DP-GW-1).

## 3. Interdits
- Aucun `.env` lu ni écrit ; aucune requête vers la pile de production (port 8080).
- Piles jetables `-p taskora-gw-<usage>` sous le verrou Docker, `down -v` à la fin.
- Aucun test existant modifié hors du §6 et après accord ; aucun affaiblissement, aucun `@Disabled`.
- Aucun repli automatique de la gateway vers les amonts directs.
- Hors périmètre : borne de 2 Mio (G2), retrait des expressions de tranche (G2), émission de `kid` et rotation de clé, code des autres services.

## 4. Scénarios de G1
Chaque test porte l'identifiant du scénario dans son `@DisplayName` ; les scripts l'écrivent dans leur sortie.

### 4.1 Scénarios du cadrage à couvrir en G1
| Scénario | Priorité | Validation en G1 | Emplacement proposé |
|---|---|---|---|
| SC-GW-001 | critique | intégration (existant, étendu à import), compat | `RoutingTableNginxParityTest`, `GatewayRoutingCompatTest` |
| SC-GW-002 | critique | compat : miroir complet avec et sans gateway | `GatewayMirrorCompatTest`, `GatewayMirrorScopeTest` |
| SC-GW-003, 005, 006 | critique | déjà verts ; rejoués à travers `web` | `GatewayRoutingCompatTest` |
| SC-GW-007 | important | unitaire (horloge injectée), API | `LoginLimiterTest`, `LoginLimitFilterTest` |
| SC-GW-009, 011 | important | déjà verts ; 011 étendu au 429 | `LoginLimitLogHygieneTest` |
| SC-GW-010 | critique | répétition | RB0–RB9 (§8.2) |
| SC-GW-012 | critique | e2e | job `gateway-e2e` |
| SC-GW-013 | secondaire | partie « avec ou sans `kid` » seulement (P-G1-2) | `KidHeaderToleratedTest` |

### 4.2 Nouveaux scénarios

#### SC-GW-014 — Commutation dans nginx, dans les deux sens (critique)
Étant donné des amonts factices et chaque clé de tranche commutée vers son service
Quand `API_GATEWAY_UPSTREAM` vaut `legacy`, puis `gateway:8080`, puis `legacy`
Alors en `legacy`, chaque route va à l'amont de sa tranche, comme avant G1 ; en `gateway:8080`, **toutes** les routes `/api/**` vont à la gateway, y compris `/content` en POST et les routes par défaut
Et dans les deux états : `/uploads/`, le statique, l'écoute 80 `/internal/` (404) et l'écoute 8088 ne changent pas ; ~~le gel `IDENTITY_WRITE_FREEZE` répond 503~~ (retiré, D-RESTES-MIGRATION) ; les limites de corps restent 64 Kio (413 JSON), 21 Mio (import T1) et 105 Mio ; l'URI brute (`%2F`, `[`, chaîne de requête) arrive inchangée
Validation : CI (`nginx-routing-gateway.sh`), statique (`NginxClaimListenerStaticTest`) — Acceptation : les 15 emplacements relayés, dans chaque état

#### SC-GW-015 — Clés de `taskora-upstream` (critique)
Étant donné la liste fermée étendue à `API_GATEWAY_UPSTREAM` (`legacy` | `gateway:8080`) et `GATEWAY_LOGIN_LIMIT` (`off` | `on`)
Quand on lit, migre ou commute
Alors un fichier antérieur est migré avec `legacy` et `off`, jamais depuis l'environnement ; toute autre valeur est refusée sans écriture ni rechargement
Et `set API_GATEWAY_UPSTREAM=gateway:8080` est **refusé** si `http://gateway:8080/actuator/health` ne répond pas `UP` en 3 s ; `legacy` est toujours accepté, gateway arrêtée ou non
Validation : CI (`taskora-upstream-migration.sh`, `nginx-routing-gateway.sh`) — Acceptation : tous les cas

#### SC-GW-016 — Un corps mal formé n'atteint jamais l'amont comme requête complète (critique, bloquant)
Étant donné un POST `chunked` dont une taille de bloc est invalide : dès le premier bloc, ou après 5 octets, ou après 1 Mio ; un bloc plus court qu'annoncé ; une connexion fermée avant le bloc final ; un corps plus court que `Content-Length`
Quand la gateway le reçoit, sur une route publique et sur une route protégée, avec et sans corps attendu (`/api/cards/1/archive`)
Alors l'amont ne reçoit **aucune requête complète** : soit aucune connexion, soit une requête coupée avant sa fin (ni bloc final, ni `Content-Length: 0`)
Et le client reçoit 400 si la réponse n'a pas commencé, sinon la connexion est fermée ; la requête suivante est servie normalement
Validation : intégration (amont brut `RawUpstream`, qui note si la requête s'est terminée) — Acceptation : 0 requête complète sur toute la table
Remarque : nginx lit tout le corps avant de relayer (réglage par défaut) et devrait donc répondre 400 lui-même. À confirmer dans SC-GW-014 ; cela ne dispense pas de la correction.

#### SC-GW-017 — Cadrage ambigu refusé (critique, sécurité)
Étant donné `Content-Length` et `Transfer-Encoding` ensemble, deux `Content-Length` différents, un `Content-Length` négatif ou non numérique, `Transfer-Encoding: xchunked`, une seconde requête cachée dans le corps
Quand la gateway les reçoit
Alors 400 ou connexion fermée ; l'amont ne voit jamais plus d'une requête par requête acceptée
Validation : sécurité (requêtes brutes) — Acceptation : 0 requête cachée relayée

#### SC-GW-018 — Familles d'import (critique)
> Révisé le 30/12/2026 (D-AMONTS-FIXES) : l'import est une seule famille, à adresse fixe.

Étant donné `IMPORT_T1_UPSTREAM` et `IMPORT_T2_UPSTREAM` commutées séparément
Quand on appelle les 6 routes d'import et leurs voisines (`/api/import`, `/api/import/trello/`, `/api/boards/1/trello-files/x`)
Alors `^/api/import/trello(/check)?$` suit T1, `^/api/boards/[^/]+/trello-files(?:/(?:transfer|retry))?$` suit T2, les voisines restent sur l'amont par défaut
Validation : intégration (oracle nginx), compat — Acceptation : 100 % du corpus généré

#### SC-GW-019 — Fichier d'amonts illisible (critique)
> Révisé le 30/12/2026 (D-AMONTS-FIXES) : seule la ligne de `GATEWAY_LOGIN_LIMIT` compte ; les adresses ne viennent plus du fichier.

Étant donné un fichier absent, sans droit de lecture, vide ou sans aucune ligne reconnue **au démarrage**
Quand la gateway démarre
Alors `/actuator/health` répond 503, toute route `/api/**` reçoit 503 `{"error":"Erreur interne du serveur."}`, aucun amont n'est appelé ; dès que le fichier devient lisible, la gateway passe `UP` sans redémarrage
Et si le fichier devient illisible **après** une lecture réussie : les dernières valeurs sont gardées, la santé reste `UP`, un `WARN` est écrit
Et une clé connue absente d'un fichier lisible vaut `api:80` (valeur que donne la migration de `web`), avec un `WARN` qui nomme la clé
Validation : intégration — Acceptation : jamais d'envoi à `api:80` sans fichier lu

#### SC-GW-020 — Gateway arrêtée ou bloquée (critique)
Étant donné `API_GATEWAY_UPSTREAM=gateway:8080` et la gateway arrêtée
Quand on appelle `/api/**`, `/uploads/**`, la page d'accueil et l'écoute 8088, puis qu'on redémarre `web`
Alors `/api/**` répond 502 ou 504 de nginx en 10 s au plus, sans repli ni rejeu (P-G1-7 ; 504 seulement tant que nginx vise l'adresse en cache d'un conteneur retiré) ; le reste est servi ; `web` redémarre ; `set API_GATEWAY_UPSTREAM=legacy` rétablit tout en moins de 5 s
Validation : CI (`nginx-routing-gateway.sh`), répétition — Acceptation : 100 % des cas

#### SC-GW-021 — Une requête, une exécution (critique)
Étant donné un amont qui ferme la connexion après avoir lu un POST sans répondre, un amont qui ferme ses connexions inactives, un service recréé avec une autre adresse IP
Quand des requêtes passent
Alors le POST est reçu **une seule fois** et donne 502 ; aucune requête n'échoue à cause d'une ancienne connexion ; le service recréé est joint en 15 s au plus
Validation : intégration (deux premiers cas), répétition (recréation) — Acceptation : 0 doublon

#### SC-GW-022 — Gros transferts et mémoire (critique)
Étant donné l'image réelle avec ses limites de compose
Quand 10 envois et 10 téléchargements de 100 Mio passent en même temps à travers `web`, pendant des lectures sur les quatre services, 10 fois de suite
Alors octets identiques, aucun arrêt 137, aucun `OutOfMemoryError`, aucun redémarrage ; pic du cgroup ≤ 80 % de `mem_limit` ; lectures sans 5xx ; un envoi lent de plus de 60 s et une réponse d'aperçu de 240 s aboutissent
Validation : intégration (existant, `LargeBodyStreamingTest`), mesure [Manuel] — Acceptation : seuils ci-dessus ; `mem_limit` = 1,3 × pic, arrondi aux 64 Mio supérieurs

#### SC-GW-023 — Latence (critique, NF-GW-1)
Étant donné la même pile jetable, chauffée par 500 requêtes par route
Quand on joue des séries alternées sans, avec, avec, sans gateway : 1 000 requêtes par série, une route de lecture par service, deux tours
Alors l'écart est ≤ 5 ms en p95 et ≤ 15 ms en p99, lu dans `rt=` du journal de nginx
Validation : mesure [Manuel] — Acceptation : chaque route des deux tours

#### SC-GW-024 — Abandon du client (important)
Étant donné un client qui coupe au milieu d'un envoi, puis au milieu d'un téléchargement de 100 Mio
Alors la gateway ferme la connexion vers l'amont en 5 s au plus ; après 200 abandons, ni connexion ni mémoire perdue ; l'envoi coupé n'est jamais vu comme complet
Validation : intégration

#### SC-GW-025 — Interrupteur E9 à chaud (critique)
Étant donné la gateway en coupure, limite autorisée par la configuration
Quand `GATEWAY_LOGIN_LIMIT` vaut `off`, puis `on`, puis `off`
Alors en `off`, 15 échecs donnent 15 fois 401 et **le corps n'est jamais lu** par la gateway ; en `on`, SC-GW-007 s'applique ; le retour à `off` agit en 5 s au plus et vide les compteurs ; aucun redémarrage
Validation : intégration

#### SC-GW-026 — E9 ne se contourne pas et ne déborde pas (critique, sécurité)
Étant donné la limite active
Quand on envoie 50 tentatives simultanées pour un même e-mail ; des variantes d'un e-mail (casse, espaces, `Élodie@…`, formes décomposées, caractères de contrôle ou ignorés en base) ; un `X-Real-IP` ou `X-Forwarded-For` ajouté par le client à travers `web` ; 200 000 e-mails différents ; un corps non JSON ou de plus de 64 Kio
Alors au plus 10 tentatives atteignent identity pour un même compteur ; l'IP comptée est celle que voit nginx ; une tentative dont la gateway ne peut pas lire l'e-mail (JSON refusé, trop profond, nom ou nombre trop long, encodage illisible, champ absent ou d'un autre type, corps vide ou au-delà de la taille lue) est relayée à l'identique et compte dans le compteur commun, comme un e-mail non ASCII
Et un e-mail en ASCII imprimable a sa propre clé (casse et espaces normalisés) ; tout e-mail contenant un autre caractère, dont `Élodie@…`, compte dans un seul compteur commun ; un même compte peut donc recevoir au pire 20 essais par 15 min (10 sur sa clé, 10 sur le compteur commun)
Et un succès ne vide jamais le compteur commun
Et la mémoire reste bornée (50 000 compteurs) ; un compteur au seuil n'est jamais évincé avant la fin de sa fenêtre ; si tous les compteurs sont au seuil, une nouvelle tentative est refusée en 429, avec `Retry-After` jusqu'à la première expiration
Et seuls les 401 comptent comme échecs, jamais 400, 413 ou 5xx
Validation : unitaire, concurrence (20 répétitions), sécurité

#### SC-GW-027 — Arrêt propre (important)
Étant donné un envoi de 100 Mio et une lecture en cours
Quand la gateway est arrêtée ou `web` rechargé
Alors les requêtes commencées se terminent (30 s au plus), les nouvelles sont refusées ; aucune écriture n'est exécutée deux fois
Validation : répétition

#### SC-GW-028 — Amonts effectifs visibles (important)
> Révisé le 30/12/2026 (D-AMONTS-FIXES) : sans objet, les adresses étant fixes ; la relecture à chaud reste prouvée sur `GATEWAY_LOGIN_LIMIT`.

Étant donné une commutation de tranche alors que la gateway est en coupure
Quand le fichier change
Alors la gateway applique la valeur en 5 s au plus et écrit une ligne `INFO` par clé changée (`clé ancienne → nouvelle`), uniquement pour des valeurs valides
Validation : intégration — Acceptation : la ligne sert de preuve dans les runbooks de bascule restants

#### SC-GW-029 — Liste fermée des écarts (critique)
Le miroir compare, pour le corpus compat de chaque service, statut, corps et en-têtes utiles avec et sans gateway. `GatewayMirrorScopeTest` échoue si un cas n'est ni comparé ni rattaché à un écart nommé :

| Écart | Sans gateway | Avec gateway |
|---|---|---|
| **GD-1** | appel **sans jeton valide** vers une route inconnue, une méthode non servie ou un corps refusé : 404, 405, 400 ou 413 du service | 401 Lexik (le jeton est jugé d'abord) |
| **GD-2** | service arrêté ou trop lent : page HTML 502 ou 504 de nginx | même statut, JSON `{"error":"Erreur interne du serveur."}` |
| **GD-3** | caractères `\`, `^`, `"`, `<`, `>` ou accent grave dans le chemin : relayés | 400 (déjà accepté pour `\` et `^` le 22/12) |
| **GD-4** | chemin brut qui ne commence pas par `/api/` (`//api/boards`, `/x/../api/boards`) : relayé | 404 |
| **GD-5** | 401 d'une route protégée servie par attachment ou par Symfony (tranche en `legacy`, amont par défaut) : sans `X-Content-Type-Options` | même 401, avec `X-Content-Type-Options: nosniff`, posé par la gateway comme par identity, board, notification et import. Les routes publiques, relayées, ne changent pas (P-G1-8) |

Aucun de ces écarts n'est atteint par l'application avec un jeton valide.
Validation : compat

## 5. Lots à fichiers disjoints
| Lot | Qui | Fichiers | Dépend de |
|---|---|---|---|
| **GT1** | BackTesteur | `services/gateway/src/test/**` ; squelettes de signatures dans les seuls fichiers **nouveaux** de GC1 et GC2 | — |
| **GT2** | BackTesteur | `services/board-service/src/test/java/com/taskora/board/config/NginxClaimListenerStaticTest.java` | PR #81 et #82 fusionnées |
| **GC1** (relais) | BackCodeur | `services/gateway/src/main` : `domain/routing/**`, `application/**` **sauf** `*LoginLimit*`, `adapter/out/**`, `adapter/in/web/**` **sauf** `LoginLimit*`, `config/GatewayConfig.java`, `application.yml` (toutes les clés de G-ADR-10 à 14, y compris celles d'E9) ; `pom.xml` | GT1 |
| **GC2** (E9) | BackCodeur | `services/gateway/src/main` : `domain/loginlimit/**`, `application/**/*LoginLimit*`, `adapter/in/web/LoginLimit*`, `config/LoginLimit*` | GT1 ; port `LoginLimitSwitchPort` posé par GT1, rempli par GC1 |
| **INF** | Manuel | `frontend/nginx.conf`, `frontend/Dockerfile`, `frontend/docker/**`, `docker-compose.yml`, `.env.example`, `services/gateway/Dockerfile`, `.github/scripts/**` | PR #81 et #82 fusionnées |
| **CI** | Manuel | `.github/workflows/**`, `docker/compat-runner/gateway-*` | INF, GT1 |
| **DOC** | BackAli | `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/gateway-g1.md`, présent document | — |

GT1 part tout de suite, puis GC1 et GC2 en parallèle. GT2, INF et CI suivent les deux PR. Le miroir, les mesures et l'e2e attendent tous les lots.
Hors lots, à demander à FrontPierre avant d'activer E9 : `login.component.ts` affiche aujourd'hui un message générique sur 429. Il doit afficher le message reçu.

## 6. Tests existants devenus faux par construction (accord de Paul requis, P-G1-1)
| Test | Pourquoi | Modification proposée, sans retrait d'assertion |
|---|---|---|
| `NginxRoutingOracle` (support) | les emplacements passent par des `map` ; import a ses familles | résoudre `$route_…` par la branche `legacy` de sa `map` ; `upstream_import_tN` → `IMPORT_TN_UPSTREAM` |
| `NginxRoutingOracleTest#corpusCoversEveryFamily` | deux familles de plus | ajouter `IMPORT_T1_UPSTREAM` et `IMPORT_T2_UPSTREAM` à la liste **exacte** |
| `NginxRoutingOracleTest#importRoutesStayOnDefaultUpstreamAndInCorpus` | import a un amont | attendre T1 ou T2 au lieu du défaut ; le contrôle du corpus reste |
| `RoutingTableNginxParityTest#namedLimitsStayOnDefaultUpstream` | `/api/import/trello` suit T1 | le retirer de cette liste, l'attendre sur T1 dans un nouveau test |
| `GatewayFixture` (support) | clés d'import désormais lues | les ajouter à `KEYS`, retirer les deux lignes écrites à part |
| `NginxClaimListenerStaticTest#slicesRelayThroughIncludedVariables`, `#identityRelaysThroughIncludedVariable`, `#upstreamVariableCounts` | la variable d'amont est lue dans une `map` | exiger `http://$route_board_tN` ou `http://$route_identity` **et** la `map` exacte (`default $upstream_api_gateway; legacy $upstream_…`) ; `$upstream_identity` compté 1 fois au lieu de 2 |
| `frontend/docker/tests/taskora-upstream-migration.sh`, cas (a) | deux clés de plus | allonger l'attendu exact de `API_GATEWAY_UPSTREAM=legacy GATEWAY_LOGIN_LIMIT=off` |
| job `gateway-image`, étape de démarrage | sans fichier d'amonts, la gateway n'est plus `UP` | monter un fichier de test ; ajouter le cas inverse (sans fichier : jamais `UP`) |

Restent vrais, à vérifier par les lots : `LoginLimitSwitchTest` et `LoginLimitSwitchEnabledNoOpTest` (la limite exige aussi la clé du fichier, absente de leur fixture : G-ADR-14), `UpstreamsFileHotReloadTest`, `UpstreamFailureTest`, `GatewayJwtFilterTest`, `nginx-routing-import.sh`, `nginx-routing-attachment-notification.sh`, `FileTrashPurgeSwitchTest`.
Tout autre test rouge après le code : arrêt et demande écrite, jamais de modification.

## 7. Revue (BackReviewer)
- Intégrité : `git diff <sha des tests>..HEAD -- services/*/src/test` vide ; modifications du §6 comparées ligne à ligne à l'accord.
- Outils habituels sur `security-jwt` et `gateway` ; OpenRewrite sans changement ; Trivy et Dependency-Check.
- Relecture ligne à ligne : traitement des corps mal formés, absence de rejeu, lecture du corps limitée à `POST /api/auth/login` quand la limite est active, `nginx.conf` (aucun emplacement oublié, 8088 intacte), refus de `taskora-upstream`.
- Sondes brutes sur `127.0.0.1`, jamais sur la pile de production ; journaux sans e-mail, IP complète, jeton ni chaîne de requête.
- Rapport : `docs/reviews/<date>-gateway-g1.md`.

## 8. Mise en service
### 8.1 Préparation, sans effet sur les utilisateurs sauf l'étape 3
1. **Portes** : §2, pré-contrôle vert, verrou Docker.
2. **gateway** démarrée, non routée : `docker compose --profile gateway up -d --no-deps gateway`. Attendre `healthy`, contrôler la ligne des amonts effectifs contre `taskora-upstream show`.
3. **web** recréé avec la nouvelle image (courte coupure de tout le site). Avant : copier `upstreams.conf` en `upstreams.conf.avant-g1` dans le volume. Après : `show` donne `API_GATEWAY_UPSTREAM=legacy`, `GATEWAY_LOGIN_LIMIT=off`, toutes les autres valeurs inchangées.
4. Relever les 401 anonymes d'une route par famille (référence, octets compris) et le `verify` de référence de chaque service en marche.

### 8.2 Répétition (pile jetable `taskora-gw-rehearsal`)
RB0–RB9 du cadrage §8, avec en plus : gateway arrêtée en coupure puis retour ; `web` redémarré gateway arrêtée ; `board` recréé avec une autre IP ; commutation pendant un envoi de 100 Mio ; commutation d'une tranche pendant la coupure ; fichier d'amonts illisible au démarrage ; activation puis arrêt d'E9.
Seuils : 0 × 5xx et ≤ 5 sondes sans réponse par route à chaque commutation.

### 8.3 Commutation
1. `docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080`, puis `show`.
2. À T0+1 min : 401 anonymes identiques à la référence ; un parcours de recette par famille ; un envoi et un téléchargement de fichier ; journal de la gateway sans `ERROR`, chaque famille sur l'amont attendu.
3. Surveillance selon la règle retenue (U-G1-1) : `verify=check` de chaque service, 0 × 5xx émis par la gateway, mémoire stable, essai de l'utilisateur.

**Arrêt** : un 502, 503 ou 504 émis par la gateway sans service arrêté, un invariant en hausse, un redémarrage de la gateway, une perte de réponse, un écart non nommé.

### 8.4 Retour arrière
`docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy`. Rien d'autre : aucune donnée, aucun service recréé, les clés de tranche gardent leur valeur. La commande marche gateway arrêtée.
- Toute mise à jour de la gateway suit le même chemin : `legacy`, recréation, `UP`, `gateway:8080`.
- Retour à l'**ancienne image** de `web` (à éviter) : elle refuse un fichier à clés inconnues. Repasser en `legacy`, puis remettre `upstreams.conf.avant-g1`, seulement si aucune tranche n'a changé depuis. Sinon, retirer du fichier les seules lignes que l'ancienne image ne connaît pas : `$upstream_api_gateway` et `$gateway_login_limit`, plus `$upstream_import_t1` et `$upstream_import_t2` pour une image d'avant import (`a2b018a`). **Jamais `init --from-env`** : il remplacerait les amonts en service par ceux de l'environnement. Pour une image d'avant import, `IMPORT_T1` et `IMPORT_T2` doivent d'abord être à `api:80`. Commande, juste avant de remettre l'ancienne image (la nouvelle image, si elle redémarre entre-temps, rajoute les lignes : recommencer alors) :
  ```
  docker compose run --rm --no-deps -T --entrypoint sh web -c '
    cd /etc/nginx/taskora-upstreams && cp -p upstreams.conf upstreams.conf.avant-retour &&
    sed -i -e "/upstream_import_t[12] /d" -e "/upstream_api_gateway /d" -e "/gateway_login_limit /d" upstreams.conf && cat upstreams.conf'
  ```
  Pour une image qui connaît import, omettre la première expression. Attendu : les lignes restantes sont inchangées ; l'ancienne image démarre et son `show` rend les valeurs d'avant.

### 8.5 E9, dans un second temps
Commutation séparée, jamais le même jour que 8.3 : contrôler que nginx voit des IP distinctes (U-G1-3), front prêt pour le 429, puis `set GATEWAY_LOGIN_LIMIT=on`. Arrêt immédiat par `off`.

## 9. Critères de sortie
**Fusion** : SC-GW-014 à 021, 025, 026 et 029 (critiques) verts ; importants verts ou acceptés par écrit ; `verify` complet vert ; CI verte, 0 test ignoré ; revue sans bloquant ; intégrité des tests prouvée ; tout dormant par défaut.
**Mise en service** : §2, plus SC-GW-002, 010, 012, 022, 023 ; valeurs mesurées reportées dans G-ADR-15 et compose ensemble.
**Fin de G1** : surveillance conforme, retour arrière essayé au moins une fois en répétition, `traceability.md` à jour (Paul). E9 peut rester sur `off` sans bloquer G2.

## 10. Questions
### 10.1 Paul peut trancher
| Réf. | Question | Recommandation |
|---|---|---|
| **P-G1-1** | Accord sur les modifications de tests du §6 | **Oui** : attendus exacts déplacés ou allongés, aucune exigence retirée |
| **P-G1-2** | JWKS : livrer l'endpoint d'identity en G1 ? | **Non, le reporter avec la rotation de clé.** Sans `kid` émis ni rotation, il ne sert à rien, impose de recréer identity et rend le démarrage de la gateway dépendant d'elle. G1 prouve seulement qu'un jeton avec ou sans `kid` est accepté (G-ADR-16) |
| **P-G1-3** | Accepter la liste d'écarts GD-1 à GD-4 ? | **Oui.** Laisser passer les jetons invalides supprimerait GD-1 mais contredirait SC-GW-003 |
| **P-G1-4** | Repli automatique vers les amonts directs si la gateway tombe ? | **Non** : il masquerait la panne et pourrait rejouer des écritures. Une commande suffit |
| **P-G1-5** | Une connexion par requête vers les amonts, sans réutilisation ? | **Oui**, comme nginx aujourd'hui ; à revoir si SC-GW-023 dépasse les seuils (G-ADR-13) |
| **P-G1-6** | Limiter l'inscription à 20 par IP et par heure (cadrage §4) en G1 ? | **Non, reporter** : aucun scénario ne la décrit et elle dépend de la fiabilité de l'IP |

### 10.2 Pour l'utilisateur
| Réf. | Question | Recommandation |
|---|---|---|
| **U-G1-1** | Accord pour la mise en service, et durée de surveillance ? La règle « 1 h et un essai » a été donnée pour board T3 à T5 ; ici toute l'API change de chemin | Même règle : **1 h d'éveil et un essai**, car le retour tient en une commande |
| **U-G1-2** | Ajouter le profil `gateway` au démarrage habituel de la pile (`COMPOSE_PROFILES` dans `.env`, que les agents ne lisent pas) ? Sans lui, un `down` puis `up` laisserait toute l'API en 502 | **Oui**, juste avant la commutation |
| **U-G1-3** | E9 bloque la connexion 15 min après 10 échecs. Par e-mail, un tiers peut bloquer un compte. Par IP, tous les utilisateurs d'un même réseau partagent le compteur, et Docker sur Mac peut présenter tout le monde sous **une seule IP** | Activer **par e-mail à 10** ; laisser le compteur par IP **coupé** jusqu'à vérification des IP, puis 50 plutôt que 10. Cela révise la valeur retenue en Q-GW-1 |

## Décisions de Paul (23/12/2026)
- **P-G1-1 = oui** : les modifications du §6, en commit séparé, sans retrait d'exigence.
- **P-G1-2 = non** (JWKS reporté avec la rotation de clé) ; **P-G1-3 = oui** (GD-1 à GD-4) ; **P-G1-4 = non** ; **P-G1-5 = oui** ; **P-G1-6 = reporter**.
- **U-G1-1 à U-G1-3** : à l'utilisateur, avant la mise en service. Aucune ne bloque le développement ; le compteur par IP est livré coupé.

## Décisions du 23/12/2026, après la revue de GC1 et GC2
- **U-G1-1 (utilisateur)** : 1 h d'éveil et un essai. **U-G1-3 (utilisateur)** : 10 échecs par e-mail, 15 min ; compteur par IP coupé.
- **`f7d9e54` (Paul)** : corrections des supports et des ports de test autorisées, sans retrait d'exigence.
- **B1, E9 contourné par des caractères ignorés ou équivalents en base (Paul)** : la gateway ne reproduit pas la collation. Tout e-mail contenant un caractère hors ASCII imprimable compte dans **un seul compteur commun** ; un e-mail ASCII garde sa clé (casse et espaces normalisés). Condition à vérifier d'abord : l'inscription refuse les e-mails non ASCII ; sinon, revenir vers Paul.
- **Amont hors format à la première lecture** : même traitement qu'un fichier illisible (503), jamais `api:80` par défaut.
- **Éviction par 50 000 e-mails** : un compteur au seuil n'est jamais évincé avant la fin de sa fenêtre ; la clé est calculée hors verrou.
- **Pipelining, en-têtes ajoutés, pile journalisée à chaque abandon** : acceptés pour la fusion, à reprendre avant la mise en service.

## Décisions de Paul (23/12/2026, après les tests rouges E9)
- **SC-GW-026 réécrit** : un e-mail ASCII a sa clé (casse et espaces normalisés) ; tous les e-mails non ASCII partagent un compteur, dont celui d'`Élodie@`. `LoginLimiterTest.equivalentEmailsShareACounter` et `memoryIsBounded` sont à adapter par BackTesteur, à exigence égale.
- **Conséquence acceptée** : au pire 20 essais par 15 min sur un même compte (10 sur sa clé, 10 sur le compteur commun).
- **Un succès ne vide jamais le compteur commun.**
- **Compteurs tous au seuil** : nouvelle tentative refusée en 429, `Retry-After` jusqu'à la première expiration.
- **Ligne d'amont à la syntaxe cassée** : si une ligne cite une clé connue sans être lisible, le fichier est invalide (503 à la première lecture, dernières valeurs gardées ensuite). Seule une clé réellement absente prend sa valeur par défaut.

## Décision de Paul (23/12/2026, contre-revue GC2)
- **B2** : une tentative de connexion dont la gateway ne peut pas lire l'e-mail (JSON refusé, trop profond, nom ou nombre trop long, champ absent ou d'un autre type) compte dans le **compteur commun**, comme un e-mail non ASCII ; seuls les 401 comptent. La gateway n'a donc plus à lire le corps exactement comme l'amont. La phrase contraire de SC-GW-026 est remplacée.
- Un corps au-delà de la taille lue par la gateway suit la même règle, jamais « relayé sans compter ».

## Clôture de GT1, GC1 et GC2 (Paul, 23/12/2026)
- Contre-revue B2 acceptée (`eecddab`), CI de la PR #89 verte avec le job d'image corrigé (`2dc6a9b`). Fusion autorisée ; elle ne vaut pas mise en service.
- **Avant la mise en service** (lots GT2 et INF) : pipelining, en-têtes ajoutés et pile journalisée par coupure ; libellé unique au journal pour le compteur commun ; `-Dio.netty.transport.noNative=true` dans `JAVA_TOOL_OPTIONS` ; ne jamais relayer `/index.php/…`.

## Ordre de reprise du 24/12/2026 (BackAli, branche `feat/gateway-inf`)
PR #81, #82 et #89 fusionnées : les lots GT2, INF et CI sont ouverts. Tout reste dormant (`legacy`, profil non activé). Tests commités avant le code, par étape.

### R1. Points à reprendre avant la mise en service
| Point | Exigence | Scénario |
|---|---|---|
| Requêtes en pipeline | Une requête mal formée qui suit des requêtes valides sur la même connexion ne coupe jamais leurs réponses : chacune est reçue entière et dans l'ordre, puis la requête fautive reçoit 400 (corps vide) et la connexion est fermée. La requête fautive n'atteint jamais l'amont complète (SC-GW-016) ; chaque requête valide y est vue une seule fois. Si une réponse en attente ne vient jamais, les délais existants s'appliquent, sans attente infinie | SC-GW-016, 017, 021 |
| En-têtes ajoutés | `User-Agent` et `Accept` absents de la requête du client restent absents vers l'amont ; présents, ils passent à l'identique. `X-Forwarded-For` **reste** allongé de l'adresse du pair : `ResponseTransparencyTest#forwardedChainFromNginxIsPreserved` l'exige, aucun service ne lit cet en-tête, et ce test n'est pas au §6 | SC-GW-002 |
| Pile journalisée | Un abandon du client ou une coupure de l'amont n'écrit aucune pile d'exception ; une ligne courte au plus par échange, sans chaîne de requête. Une erreur inattendue reste visible, sans secret | SC-GW-011, 024 |
| Libellé du compteur commun | 429 d'un e-mail illisible et d'un e-mail non ASCII : `email=#commun` dans les deux cas | SC-GW-011, 026 |
| Transport | `-Dio.netty.transport.noNative=true` dans `JAVA_TOOL_OPTIONS` de l'image, avec `MaxRAMPercentage=40` et `-XX:MaxDirectMemorySize=128m` (G-ADR-15) ; aucune bibliothèque native extraite dans `/tmp` | SC-GW-022 |

### R2. Précisions du lot INF
- `nginx.conf` : une `map $route_…` par cible, exactement deux lignes (`default $upstream_api_gateway; legacy <amont actuel>;`). Aucun emplacement `/index.php`, aucun relais de `/internal/**` vers la gateway, écoute 8088 et `/uploads/` inchangées.
- `legacy` : mêmes amonts, en-têtes, limites et délais qu'avant. Preuve : les scripts `nginx-routing-*.sh` et `nginx-public-log.sh` existants passent **sans modification**.
- `taskora-upstream` : le contrôle de santé ne vaut que pour un passage à `gateway:8080`, avant toute écriture.
- La clé `GATEWAY_LOGIN_LIMIT` est livrée à `off` ; compose n'accorde que l'autorisation.

### R3. Validations à travers la pile (CI GitHub seulement)
`gateway-compat` (passes A à D), `gateway-e2e`, mesures SC-GW-022 et 023. SC-GW-010 est joué en CI par la passe de retour (A puis B puis D, données écrites avant et relues après) ; la répétition RB0 à RB9 reste à faire et le ferme.
Les mesures sur un exécuteur GitHub servent de référence pour l'écart avec et sans gateway ; les valeurs absolues seront relevées à nouveau en répétition.

### R4. Questions pour Paul (27/12/2026)
| Réf. | Question | Recommandation |
|---|---|---|
| **P-G1-7** | SC-GW-020 : dans les 10 s qui suivent l'arrêt de la gateway, nginx vise encore l'adresse en cache et la requête attend plus de 10 s (run 52119741625) ; ensuite, 502 immédiat. La borne de 10 s vient du test, le scénario ne demande qu'un 502 ; la réponse finale dans cette fenêtre n'est pas mesurée (nginx coupe à 60 s par défaut). Le même délai doit exister aujourd'hui pour tout service arrêté (déduit, non mesuré) ; `/uploads/` n'est pas concerné par la proposition. `proxy_connect_timeout` n'accepte pas de variable : le borner change aussi `legacy`, et nginx répond alors 504 et non 502 | **Oui** : `proxy_connect_timeout 5s` sur les 15 emplacements, et SC-GW-020 accepte 502 ou 504 en 10 s au plus. Seul effet en `legacy` : un service injoignable échoue plus vite. En attendant, le test reste rouge |
| **P-G1-8** | Les 401 de la gateway portent `X-Content-Type-Options: nosniff`, comme identity, board, notification et import. Ceux d'attachment (`SecurityConfig` sans en-têtes) et de Symfony ne l'ont pas : l'en-tête s'ajoute donc sur leurs routes protégées | **Oui**, écart nommé GD-5 : un en-tête de protection en plus, sans effet pour l'application |

**Décisions de Paul (27/12/2026)** : P-G1-7 = oui, P-G1-8 = oui (GD-5, §7 SC-GW-029). `mem_limit` reste à 512 Mio jusqu'à la répétition.

Limite connue : une gateway **bloquée** (processus figé) accepte encore les connexions ; `/api/**` attend alors jusqu'au délai de lecture (300 s). SC-GW-020 n'exige dans ce cas que le reste servi et le retour à `legacy` en moins de 5 s.

### R5. Effets sur la production sans gateway (image `web` déployée en `legacy`)
| Changement | Effet attendu | Preuve exigée |
|---|---|---|
| `api` résolu à la requête (G-ADR-10) | `web` démarre sans `api` (502 sur l'API, page d'accueil servie) ; `api` recréé avec une autre adresse est retrouvé sans rechargement | CI, `nginx-routing-legacy.sh` |
| `proxy_connect_timeout 5s` | un amont arrêté donne 504 (adresse encore en cache) puis 502, en 10 s au plus ; un amont lent à **répondre** garde ses 300 s | idem |
| `set` attend les anciens workers | une requête longue n'est ni coupée ni attendue ; aucun ancien amont après le retour de `set` | idem |
| Import Trello limité à 21 Mio par nginx (déjà sur `main`, I-ADR-6) | au-delà, 413 HTML de nginx au lieu du 400 JSON de Symfony ; le front affiche son message générique | lecture, `nginx-routing-import.sh` |
| Fichier d'amonts de `a2b018a` (15 clés) | repris tel quel, quatre clés ajoutées (`IMPORT_*` à `api:80`, `legacy`, `off`), environnement ignoré ; aucune valeur existante ne revient à `api:80` | CI, `taskora-upstream-migration.sh`, fichier écrit par le script de `a2b018a` lui-même |

Déploiement de `web` : étiqueter l'image en service (`docker tag taskora-web:latest taskora-web:avant-g1`), construire la nouvelle (`docker compose build web`), copier `upstreams.conf` dans le volume, relever `show`, puis recréer avec `docker compose up -d --no-deps --no-build web`. Sans `--no-deps`, compose peut recréer `api` et `database`, dont la configuration a changé depuis `a2b018a`. Après : `show` rend les 15 valeurs relevées, plus les quatre clés ajoutées.
