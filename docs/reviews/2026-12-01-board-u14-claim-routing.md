# Revue BackReviewer : lot U14, adresse fixe du claim des invitations (01/12/2026)

Périmètre : `4d00007..314c67a` (branche `feat/board-t1-claim-routing`), boucle n° 1 sur 3.
Référentiel : ordre de travail T0–T1 §14 (avenant U14), `decisions.md` U12, U14 et U15, `board-migration.md` §5 à §9, `docs/ci/requests/backend.md` B7. Origine : [répétition du 01/12](2026-12-01-board-t1-rollback-rehearsal.md), écart B1.

| Commit | Auteur (rôle) | Objet |
|---|---|---|
| `8b6838b` | BackTesteur | tests U14-T1, T2 et T3 (un seul commit) |
| `51593f9` | Manuel | nginx, compose, `.env.example`, Dockerfile, `board-compat.yml`, `backend.yml`, propriété `compat.claim.url` |
| `6b7150a` | BackCodeur 1 | `InternalCaller`, PHPDoc du contrôleur, `.env.dist` (U14-C1) |
| `28a4eb2` | BackCodeur 2 | `CommandFlywayStrategyConfig` (U14-C2) |
| `314c67a` | BackTesteur | mise en forme des tests U14 |

## 1. Verdict

**ACCEPTÉ**, sans point bloquant. Résumé :
- Sécurité de l'écoute 8088, de l'écoute publique et d'`InternalCaller` conforme au §14 ; vérifiée sur une sonde jetable.
- Règle U14 respectée : la définition compose d'identity ne référence aucune variable de bascule, et `board-compat` ne recrée que `web`.
- Flyway passe en validation seule en mode commande ; le démarrage HTTP n'a pas changé.
- Intégrité des tests vérifiée : `314c67a` n'est que de la mise en forme ; l'assertion supplémentaire modifiée dans `CrossClaimCompatTest` découle mécaniquement de l'assertion autorisée et ne l'affaiblit pas.
- Toutes les suites lancées sont vertes.

Six points mineurs (§4), dont deux à traiter avant T2. Suite du circuit (§14.8) : CI verte, `board-compat` avec identity démarré compris, puis rejeu RB0–RB9.

## 2. Contrôles outillés
Maven dans `eclipse-temurin:25-jdk`, worktree entière montée, volume `.m2` jetable (supprimé), `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`. PHPUnit lancé comme `backend.yml`, dans le projet compose jetable `-p taskora-u14-review` : env-file vide, ports 127.0.0.1 libres, secrets éphémères `openssl rand` jamais affichés, `down -v --rmi local` exécuté. Aucun `.env` lu. Aucun autre projet Docker touché.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Spotless, Checkstyle, Checker Framework | `-pl board-service,identity-service -am clean -Pquality verify -DskipTests -DskipITs` | BUILD SUCCESS | 0 (Checkstyle : 0 violation) |
| OpenRewrite | `-pl board-service,identity-service rewrite:dryRun` | « would make no changes » | 0 |
| Tests et couverture (hors `compat`) | `-pl board-service,identity-service -am clean verify` | BUILD SUCCESS | 0. identity : 698 unitaires et 256 IT ; board : 244 unitaires et 459 IT. JaCoCo : « All coverage checks have been met » ×2 |
| dont U14 | `NginxClaimListenerStaticTest` 8/8, `CommandsDoNotMigrateIT` 3/3 | vert | 0 |
| ArchUnit | `HexagonalArchitectureTest` board 4 + 13, identity 1 + 10 | vert | 0 |
| PHPUnit complet | CI `backend-phpunit` reproduite | OK | **170/170**, 615 assertions |
| dont U14-T1 | `--filter InternalSecretPerCallerTest` | OK | 15/15 (U12 ×5, S1–S10), 68 assertions |
| actionlint | `rhysd/actionlint:1.7.7` sur `.github/workflows` | code 1 | 2 × SC2015 (niveau *info*), voir m4 |
| Sonar | non lancé | sans objet | Pas de SonarQube local hors projets interdits ; à lire en CI |
| Dependency-Check | non lancé | sans objet | Aucune dépendance ajoutée : `pom.xml` ne reçoit qu'une propriété |
| `compat` | non lancé (consigne) | CI et rejeu | `ClaimFixedAddressCompatTest` et `CrossClaimCompatTest` relus seulement |

Note de méthode : un premier `verify` lancé sans `clean` juste après `-Pquality` a fait échouer l'ArchUnit d'identity, parce qu'il réutilisait les classes annotées `@Pure` par le Checker Framework. C'est un artefact de ma séquence de commandes. Avec `clean verify`, la suite est verte, et le code d'identity n'est pas touché par le lot.

## 3. Points bloquants
Aucun.

### 3.1 Sécurité (vérifiée)
- **Écoute 8088** (`frontend/nginx.conf:225-254`) :
  - le bloc est conforme, à la lettre, au §14.5 ;
  - `docker-compose.yml:113-117` ne publie que le port 80 ; 8088 n'est publié que par `docker-compose.board-dev.yml:13-14`, sur `127.0.0.1` ;
  - `log_format claim_internal` (`nginx.conf:26`) ne journalise ni en-tête ni corps ;
  - aucune occurrence de `$http_x_internal_secret`, de `$request_body` ni de `proxy_set_header X-Internal-Secret`.
- **Écoute publique** : `location ^~ /internal/` (`nginx.conf:51`) précède toutes les `location ~`.
- **Sonde jetable** : image nginx du Dockerfile (même digest), gabarit du lot, amont factice ; réseau et conteneurs supprimés après la sonde.
  - `nginx -t` OK ;
  - `POST /internal/invitations/claim` est relayé ;
  - `POST`, `GET` et `DELETE` sur `/`, `/internal/notifications`, `/internal/invitations/claim/` et `/actuator/health` → 404 `{"error":"Ressource introuvable."}` ;
  - écoute 80 : `/internal/invitations/claim` et `/internal/notifications` → 404 JSON ;
  - un secret et un corps factices envoyés : 0 occurrence dans les journaux de `web`.
- **`InternalCaller`** (`backend/src/Service/InternalCaller.php:39-95`) :
  - candidats non vides ;
  - aucun candidat → ERROR qui nomme les deux variables ;
  - collisions refusées : candidat = `INTERNAL_SECRET_BOARD_TO_SYMFONY` (l. 50-55), deux candidats égaux (l. 56-59) ;
  - `hash_equals` évalué contre **chaque** candidat, sans sortie anticipée (`hash_equals(...) || $accepted`, l. 66-69) ;
  - `requireBoard` refuse aussi `INTERNAL_SECRET_IDENTITY_TO_BOARD` = `INTERNAL_SECRET_BOARD_TO_SYMFONY` (l. 87-90), si bien que `/internal/notifications` refuse toujours les deux secrets d'identity (S4 vert) ;
  - aucune valeur journalisée (S8, S9, S10 verts).
- **U12** : non régressé.
- **board-service** : `src/main` ne change que par `CommandFlywayStrategyConfig`. `InternalSecretFilter`, la chaîne `/internal/**` et le refus de démarrer sont inchangés : `INTERNAL_API_SECRET` est toujours refusé (F3 et `CrossClaimCompatTest`).
- **identity-service** : aucun fichier modifié.

### 3.2 Règle U14 (vérifiée)
- Le service `identity` (`docker-compose.yml:148-190`) ne référence que `IDENTITY_DB_PASSWORD`, `JWT_PASSPHRASE`, `DB_NAME`, `INTERNAL_API_SECRET`, `INVITATION_CLAIM_URL`, `INVITATION_CLAIM_SECRET` et `INTERNAL_SECRET_IDENTITY_TO_BOARD`. Aucune variable de bascule. Les défauts A4 sont exacts (l. 186-187).
- `board-compat.yml:72-103` :
  - `config --hash identity` doit rester identique pour `BOARD_T1_UPSTREAM=board:8080`, mais aussi pour `IDENTITY_UPSTREAM` et `IDENTITY_WRITE_FREEZE`, ce qui va au-delà de B7 ;
  - URL et empreintes SHA-256, repli compris, comparées sans affichage ;
  - 8088 non publié par `docker-compose.yml` seul.
- Passes 2 et 3 : `up -d --no-build --no-deps web` seul. Le gabarit rendu doit contenir `board:8080` 2 fois, puis 0 fois. `Id`, `StartedAt` et `RestartCount` d'identity sont comparés à la référence prise après le démarrage, avec `RestartCount` = 0.
- Le contrôle de fuite des journaux inclut `INTERNAL_SECRET_IDENTITY_TO_BOARD` et couvre `identity` et `web`.

### 3.3 Flyway (vérifié)
- Le bean `FlywayMigrationStrategy` n'est actif que si `board.verify` ou `board.outbox-drain` est présent. Il appelle `validateWithResult()` et lève une exception si la validation échoue, avec un message qui ne contient que le nombre d'écarts ; le code de sortie est alors 1.
- `CommandsDoNotMigrateIT` 3/3 : `flyway_schema_history` est inchangée et la sonde n'est pas appliquée.
- Le démarrage HTTP garde la migration Spring Boot : IT existantes vertes.
- Écart de détection : voir m2 (non bloquant).

## 4. Points mineurs

| # | Fichier:ligne | Constat | Correction attendue | À qui |
|---|---|---|---|---|
| m1 | `frontend/nginx.conf:237-248` | (a) La méthode HTTP n'est pas filtrée : `GET` et `DELETE /internal/invitations/claim` sont relayés. L'amont répond 401 sans secret, 405 sinon. Le §14.1 A1 dit « seul `POST` », alors que le bloc exact du §14.5 ne filtre pas. (b) `proxy_pass $claim_upstream` sans URI transmet l'URI **brute** du client. Sonde : `//internal//invitations/claim`, `/internal/notifications/../invitations/claim` et `/internal/notifications/..%2Finvitations/claim` atteignent la location exacte, puis l'amont tels quels. **Jugé acceptable pour T1** : les deux amonts sont déjà joignables directement sur les mêmes réseaux Docker, l'écoute 8088 n'étend donc pas la surface, et chaque endpoint interne exige son propre secret. | Durcissement, en même temps que le lot N2 (avant T2) : `limit_except POST { deny all; }` (ou 404 sur les autres méthodes), et `proxy_pass $claim_upstream/internal/invitations/claim;`, qui envoie l'URI normalisée. Le test statique exige aujourd'hui `proxy_pass` = `\$\w+` : BackTesteur doit d'abord adapter `NginxClaimListenerStaticTest`, avec l'accord de BackAli. Il faut aussi aligner le texte du §14.1 A1 sur le bloc retenu. | BackAli (décision et texte), Manuel, BackTesteur |
| m2 | `CommandFlywayStrategyConfig.java:49-54` contre `BoardServiceApplication.java:26-28` | `main` passe en mode commande sur le **préfixe** (`startsWith("--board.verify")`), alors que la stratégie exige la propriété **exacte** `board.verify` ou `board.outbox-drain`. Exemple : `--board.verify.baseline-file=…` seul, ou une option mal tapée (`--board.verifyy`), démarre sans serveur web, n'active pas la stratégie, **migre** le schéma, puis sort avec 0. Dans l'autre sens, une variable d'environnement `BOARD_VERIFY` sur un démarrage HTTP active la validation seule ; l'échec est alors fermé et visible. Les procédures du §8 passent toujours l'option exacte, et l'écart ne survient que sur une erreur de saisie : non bloquant pour le rejeu. | Un seul prédicat pour les deux. Par exemple, la condition lit les noms de la source `commandLineArgs` avec le même `startsWith`, ou `main` refuse (code 2) un préfixe sans option exacte. Ajouter un test du cas « préfixe seul » (BackTesteur). Avant T2. | BackAli (décision), BackTesteur, puis BackCodeur |
| m3 | `CrossClaimCompatTest.java:103-105` | **Deux** assertions changées au lieu d'**une**, et un seul commit de tests au lieu des trois du §14.3. La seconde, `json(board) == json(symfony)`, ne pouvait plus tenir puisque Symfony ne répond plus 401. Elle est remplacée par le corps exact de board-service (`{"error":"Accès interne refusé."}`), une égalité plus stricte : ni affaiblissement, ni changement de sens. Les refus de board-service (`INTERNAL_API_SECRET`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`) sont intacts. **Accepté.** | Aucune correction. À l'avenir, découper les commits comme l'exige l'ordre de travail, et signaler dans le message de commit toute assertion induite. | BackTesteur, BackAli (noter l'écart au §14.7) |
| m4 | `.github/workflows/board-compat.yml:90-92` et `:97-99` | actionlint renvoie le code 1 (shellcheck SC2015, *info*) sur `[ -n … ] && [ … ] \|\| fail`. La logique est juste (échec si l'un des deux tests est faux), mais un actionlint en CI échouerait. | `if [ -z … ] \|\| [ … != … ]; then fail …; fi`, ou `{ A && B; } \|\| fail`. | Manuel |
| m5 | `docs/contracts/openapi/identity-service.internal.yaml:11` ; `board-service.internal.yaml:10-11` | Des phrases antérieures restent : « Symfony n'accepte sur cet endpoint que `INTERNAL_API_SECRET` » et « identity-service pointe `INVITATION_CLAIM_URL` vers board-service ». La note U14 placée au-dessus prime, mais le contrat se contredit. | Réécrire ou barrer ces phrases. | BackAli |
| m6 | `docker-compose.yml:162-168` | identity dépend d'`api` (`service_healthy`, sans `restart: true`) : recréer `api` (§14.2, étape 1) ne recrée pas identity. Pas d'action : à garder ainsi. Ajouter `restart: true` casserait L5. | Rien, sinon un commentaire au besoin. | Manuel (information) |

## 5. Intégrité des tests
| Contrôle | Résultat |
|---|---|
| `git diff 314c67a..HEAD -- 'services/**/src/test/**' 'backend/tests/**'` | **vide** (HEAD = `314c67a`) |
| Commits de code (`51593f9`, `6b7150a`, `28a4eb2`) | Aucun fichier sous `src/test/**`, `backend/tests/**`, `phpunit.dist.xml` ni `.env.test` |
| `git diff 8b6838b..314c67a` sur les tests | `314c67a` seul : 3 fichiers, +45/−36 |
| `314c67a` relu ligne à ligne | Retours à la ligne google-java-format, `get(0)` → `getFirst()`, et `x.equals("lit")` → `"lit".equals(x)` (EqualsAvoidsNull) sur des valeurs jamais nulles. **Aucune assertion ne change de sens**, et chaque `@DisplayName` garde le même texte. |
| `8b6838b` hors nouveaux fichiers | `ApiTestCase` : la variable est ajoutée, vide par défaut (paramètre optionnel). `CrossClaimCompatTest` : voir m3. Aucun test existant de `InternalSecretPerCallerTest` n'est modifié (ajouts seuls). |
| Affaiblissements | Aucun `@Disabled`, aucune exclusion Surefire ou Failsafe, seuils JaCoCo inchangés. `pom.xml` : seulement `compat.claim.url`. `backend.yml` : `unset INTERNAL_SECRET_IDENTITY_TO_BOARD`, neutre, puisque `.env.test` ne définit pas cette variable et qu'`ApiTestCase` la pose lui-même. |
| Code de production conditionné aux tests | Aucun |

## 6. Suites
1. CI verte, `board-compat` compris (identity démarré, passes 2 et 3 sur `web` seul), puis rejeu RB0–RB9 sur une stack `taskora-rehearsal` neuve (§14.8, étapes 4 et 5).
2. m4 : de préférence avant la CI, si actionlint y est bloquant.
3. m1 et m2 : décision de BackAli, à traiter avant T2 (m1 avec le lot N2).
4. m5 : lors de la prochaine mise à jour des contrats.
