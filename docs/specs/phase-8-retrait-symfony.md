# Phase 8 — Retrait de Symfony (G2 puis G3)

Auteur : BackAli, 29/12/2026. Statut : **validé par Paul le 29/12/2026** (réponses au §7). Base : `origin/main` à `831a1c3`.
Références : [phase-7-gateway-cadrage.md](phase-7-gateway-cadrage.md) §6 et §7 ; [decisions.md](decisions.md) (U21, P-T3-1, D-TK1-1, Q-GW-2).

**Décision de l'utilisateur (29/12)** : Symfony n'est pas conservé, les délais de conservation tombent. Restent : étiquette git avant le retrait, répétition en CI, sauvegarde de la base avant le geste.
**Hors périmètre** : F4 (déplacement des tables `taskora.*`), rotation des clés JWT. **Aucun volume ni aucune table supprimé.**

État de production (relevé transmis le 29/12 à 11:46 UTC, non revérifié ici) : 16 clés d'amont sur les services Java, `API_GATEWAY_UPSTREAM=gateway:8080`, `TRASH_PURGE_OWNER=board`, aucune requête reçue par `api` depuis 10:58 UTC, aucun message d'outbox `PENDING` ni `FAILED`.

## 1. Dépendances

**B** = bloque l'arrêt d'`api` en production. **N** = bloque seulement une installation neuve ou la suppression de `backend/`. **—** = nettoyage.

### 1.1 Exécution

| Fichier:ligne | Rôle | Bloque | Remplacement |
|---|---|---|---|
| `services/gateway/…/routing/UpstreamSettings.java:10,71` | amont `api:80` pour `DEFAULT` et pour toute clé absente | **B** (502 au lieu d'un 404) | `DEFAULT` n'a plus d'amont : la gateway répond (§3). Clé absente : service Java de la famille, WARN gardé |
| `…/routing/RouteTable.java:66-71` | `/api/attachments/{id}/content` hors GET et HEAD → `DEFAULT` | **B** | toutes les méthodes vers attachment : `ContentMethodGateFilter` y rend déjà le 405 de Symfony |
| `…/in/web/InternalPathGuard.java:29-35` | `/api/internal/**` → `DEFAULT` | **B** | 404 de la gateway |
| `…/out/upstreams/UpstreamsFileSource.java:169,200-204` | repli et message « api:80 utilisé » | — | suit `UpstreamSettings` |
| `frontend/nginx.conf:78-82` | `/content` hors GET et HEAD → `api:80` (mode `legacy`) | — | la `map` disparaît, `$upstream_attachment_t1` pour toutes les méthodes |
| `frontend/nginx.conf:139-142` et `425-438` | reste de `/api/` → `api:80` en `legacy` | — (secours) | en `legacy`, nginx répond lui-même (§3) |
| `frontend/nginx.conf:428` | `proxy_redirect http://api:80/ /` | — | supprimé. Il est sur `/api/`, **pas sur `/uploads/`** (447-454), qui n'en a aucun et suit déjà `$upstream_attachment_t1` |
| `frontend/docker/taskora-upstream:84-128` | `api:80` par défaut et admis ; purge `api` par défaut et déduite | N | défauts = services Java, `gateway:8080`, `board` ; `api:80` et `api` refusés avec un message explicite. **Mêmes clés, même format** : le fichier du volume n'est pas réécrit |
| `frontend/Dockerfile:14-24` | mêmes défauts dans l'image | N | mêmes valeurs Java |
| `docker-compose.yml:77-131` | service `api`, `env_file` `backend/.env`, port 8081 | — | supprimé |
| `docker-compose.yml:145-146` | `web` dépend d'`api` | N | supprimé (`api` est résolu à la requête, `nginx.conf:54`) |
| `docker-compose.yml:158-189` | défauts `api:80`, `api`, `legacy` de `web` | N | valeurs Java |
| `docker-compose.yml:213, 257, 319, 388, 437, 516, 578` | db-init, identity, board, jwt-public, attachment, notification et import attendent `api` | N | `database` sain ; `jwt-keys` terminé pour identity, board et jwt-public |
| `docker-compose.yml:271, 329` | `SYMFONY_INTERNAL_URL` d'identity et de board | — | lot R6. Repli seulement : inutilisé quand `INVITATION_CLAIM_URL`, `NOTIFICATION_INTERNAL_URL` et `STORAGE_INTERNAL_URL` sont posées |
| `backend/docker/entrypoint.sh:13-14` | crée la paire de clés JWT (`jwt_keys`) | N | service unique `jwt-keys` (§2.2) |
| `backend/docker/entrypoint.sh:16` | migrations Doctrine : crée les tables `taskora.*` | N | `05-taskora-schema.sql` (§2.1) |
| `backend/docker/entrypoint.sh:21`, `trash-purge-loop.sh` | purge planifiée | — | déjà faite par board (`TRASH_PURGE_OWNER=board`) |
| `services/board-service/…/config/BoardProperties.java:92-97` | board **refuse de démarrer** sans `INTERNAL_SECRET_BOARD_TO_SYMFONY` | — | la variable reste dans compose jusqu'au lot R6 |
| `…/config/NotificationEndpointProperties.java:45-47`, `StorageEndpointProperties.java:44-46` | repli vers Symfony si l'adresse est vide | N | `.env.example` pose les adresses ; R6 supprime le repli (adresse vide = refus de démarrer) |
| `services/identity-service/…/IdentityProperties.java:67-75`, `UseCaseConfig.java:119-129` | identity refuse de démarrer sans `INTERNAL_API_SECRET` ; repli du claim | — | variable gardée jusqu'à R6 |
| `JdbcOutbox.java:47-48`, `OutboxDeliveryService.java:39`, `JpaOutboxAdapter.java:28` | destinations `symfony-notifications`, `symfony-storage`, `symfony-invitations`, valeurs **stockées** | — | **gardées telles quelles** : les renommer rendrait des lignes existantes orphelines |
| `services/board-service/…/db/migration/V1__create_outbox_message.sql:6` | commentaire qui cite Symfony | — | **ne jamais modifier** : somme de contrôle Flyway |
| `ConfigurationGuard` d'attachment, notification et import | refusent les secrets de Symfony | — | gardés (défense en profondeur) |
| `docker-compose.attachment-ci.yml:22-32`, `docker-compose.notification-vapid-ci.yml:5`, `docker/compat-runner/e2e-doubles.yml:7` | surcouches de CI sur `api` | N (compose refuse un service sans image) | bloc `api` retiré, dans le même lot que le service |
| `frontend/proxy.conf.mjs:28-49` | `ng serve` vise le port 8081 | N | vise `WEB_PORT` (8080), qui sert aussi `/uploads` |
| `frontend/src/app/pages/profile/profile.component.ts:101` | texte « clés VAPID absentes de backend/.env » | — | « clés VAPID absentes de la configuration du serveur » |

### 1.2 Commandes Symfony

| Commande (`backend/src/Command`) | Remplacement |
|---|---|
| `app:import-trello` | existe : `--import.trello=<fichier> --import.owner=<e-mail>` (`ImportCommandRunner`) |
| `app:storage:check` | existe : `--attachment.storage-check` (`StorageCheckRunner`) |
| `app:trash:purge`, `app:trash:purge-pass` | purge planifiée de board ; pas de commande manuelle |
| `app:push:keys` | recette `openssl` dans le README (méthode de `paire()`, `rehearsal-notification-t2.sh:252`) ; contrôle par `VapidFingerprintCommandRunner` |
| `app:storage:migrate` (local → S3) | **aucun équivalent** : abandonnée, reste dans l'étiquette (Q3) |
| `app:seed-demo` | abandonnée (données de test de charge) |

### 1.3 CI, tests et exploitation

| Fichier:ligne | Rôle | Remplacement |
|---|---|---|
| `.github/workflows/backend.yml`, `ci.yml:174-179` | PHPUnit | supprimés |
| `{identity,board,attachment,notification,import}-compat.yml` | miroirs contre Symfony | contrats figés (§4.2) |
| `gateway-compat.yml:107,147,208` | legacy contre gateway, pile avec `api` | gardé, sans `api` |
| `frontend.yml:172, 392-399, 557-560, 641, 713-741` ; `gateway-e2e.yml:222-229, 384-387, 469, 542-547` ; `frontend-e2e-attachment-notif.yml:183` | e2e par configuration C0 à C5 | une configuration : tout sur les services Java |
| `{board,attachment,notification,import}-service.yml` (étape `taskora-schema.sh --check`) | construit l'image Symfony pour comparer le schéma | contrôle du §2.1, sans PHP |
| `docker/mariadb/tools/taskora-schema.sh:64-90` | génère le schéma depuis Doctrine | dernier passage en R1, puis réécrit sans Doctrine |
| `attachment-compat.yml:470-493`, `notification-compat.yml:485`, `import-compat.yml:93` | garde de dérive de l'oracle PHP | supprimées : la source ne peut plus dériver ; les JSON restent |
| `SymfonySource.java:12`, `TrelloTransferIT.java:34`, `TrelloImportAfterSymfonyIT.java:30`, `T4Oracle.java:31`, `CustomValueNormalizationTest.java:298` | **tests ordinaires qui lisent `backend/`** : rouges dès sa suppression | copie des fichiers PHP cités dans `src/test/resources/php-source/` ; seul le chemin change, aucune assertion |
| `docker/compat-runner/{compat,import,notification}-run.sh`, `attachment-stack.sh:101-110`, `gateway-stack.sh:59`, `notification-t1-measure.sh:46` | lancent ou comparent `api` | adaptés aux contrats figés ; la mesure T1 est supprimée |
| `docs/ops/scripts/precontrole.sh:89`, `session.sh:84,108` | exigent `api` ; `claim` s'exécute dans `api` | `api` retiré ; `claim` lancé depuis `identity` ou supprimé |
| `docs/ops/scripts/go-maj-web.sh:362` | exige `api` ; refuse un commit qui touche autre chose que `frontend/` et la documentation | `api` retiré ; ne sert pas au retrait (§5). Script supprimé ensuite (D-RESTES-MIGRATION) |
| `go-*`, `check-*`, `commun-*`, `dc-*`, `prep-*`, `mesures-*`, `correctif-corps*`, `rehearsal-*` des tranches passées, et leurs workflows `rehearsal-*.yml` | bascules terminées, retour vers `api:80` | supprimés, gardés par l'étiquette. Restent : `precontrole`, `session`, `go-maj-web`, `check-gateway`, `retour-gateway`, `commun-gateway`, `recette*`, leurs tests et `rehearsal-maj-web`. `go-maj-web`, ses tests et `rehearsal-maj-web` retirés ensuite (D-RESTES-MIGRATION) |
| `.github/scripts/attachment-compose-check.sh:66`, `import-compose-check.sh:68` | attendent `api:80` par défaut | attendent les valeurs Java |
| `README.md:8-38, 54-55, 72, 93-121, 155-167`, `CLAUDE.md:5,21`, `.env.example` | installation, commandes, variables | réécrits |

`backend/.env` n'est pas suivi par git et n'a pas été lu. `git rm backend/` le laisse sur le disque, toujours ignoré par le `.gitignore` racine (`.env`).

## 2. Installation neuve sans Symfony

Règle : tout ce qui suit agit **seulement si la donnée manque**. Le bloc `database` de compose n'est pas modifié, même dans ses valeurs par défaut : son empreinte changerait et `up -d` recréerait la base.

### 2.1 Schéma `taskora.*`
- **Fichier de référence** : `docker/mariadb/initdb.d/05-taskora-schema.sql`, joué avant `10-taskora-init.sh`. Les tests d'intégration montent déjà le schéma sous ce nom (`BoardDatabase.java:112`). L'image MariaDB ne lit ce dossier que sur un volume vide : une base existante ne l'exécute jamais.
- **Contenu** : les 20 tables, **sans `DROP TABLE`** (la version de test en contient), sans `IF NOT EXISTS`, sans `CREATE DATABASE` ni `USE` (le nom vient de `DB_NAME`). Rejoué par erreur sur une base remplie, il échoue sans rien changer.
- **`doctrine_migration_versions`** : créée avec ses 13 lignes. Une base neuve est alors identique à une base existante, et le code de l'étiquette peut la relire sans rejouer les migrations. Aucun service Java ne lit cette table.
- **Contrôle avant le retrait (R1)** : charger le fichier dans une MariaDB vide, exporter avec la normalisation de `taskora-schema.sh`, comparer à l'export des migrations Doctrine et à la liste des versions. Écart = rouge.
- **Contrôle après** : même export, comparé aux quatre copies de test (aujourd'hui identiques, même empreinte MD5).
- `db-init` reste nécessaire : droits sur un volume existant, changement de mot de passe.

### 2.2 Clés JWT
- Service unique `jwt-keys` (image `docker/attachment-init`, plus `openssl`), sans réseau, seul à monter `jwt_keys` en écriture. Profils : ceux de `jwt-public`, plus `identity` et `board`.
- Les deux fichiers présents → rien, code 0. Un seul présent → échec, rien n'est écrit. Aucun → RSA 4096, PKCS#8 chiffré AES-256 avec `JWT_PASSPHRASE` (lu par `LexikKeyLoader`), écriture atomique, mode 644 comme aujourd'hui.
- `JWT_PASSPHRASE` passe par l'environnement, jamais en argument ni dans les journaux.

### 2.3 Le reste
- **Comptes** : aucun à créer, l'inscription passe par identity. Pas de données de démonstration.
- **`.env.example`** doit poser ce que Symfony masquait :
  - `COMPOSE_PROFILES=identity,board,attachment,notification,import,gateway` : sans profil, il ne resterait que la base, `converter` et `web`. Les `profiles:` ne changent pas (contrôlés par `.github/scripts/*-compose-check.sh`) ;
  - `COMPOSE_FILE` avec les surcouches `attachment-local`, `import-egress` et `notification-egress` ;
  - `NOTIFICATION_INTERNAL_URL` et `STORAGE_INTERNAL_URL` à `http://web:8088` ;
  - `BOARD_GRANT_COMMENT_FILES`, `BOARD_GRANT_TRELLO_IMPORT` et `ATTACHMENT_GRANT_TRELLO_FILES` à `on` (leur défaut est `off`) ;
  - les secrets internes, à générer.
- **Clés push** : `NOTIFICATION_VAPID_*`, facultatives.

## 3. Comportement cible

| Cas | Aujourd'hui, par la gateway | Cible |
|---|---|---|
| Route inconnue sous `/api/`, jeton absent ou invalide | 401 Lexik de la gateway (écart GD-1, accepté) | **inchangé** |
| Route inconnue, jeton valide | 404 de Symfony, message `No route found for …` avec l'URL | 404 de la gateway, ci-dessous |
| `/api/internal/**`, jeton valide | 404 de Symfony | même 404 |
| `/api/auth…` et `/api/health…` hors routes connues (publics) | service ou Symfony | `/api/auth/` : identity, inchangé ; le reste : même 404 |
| `/api/attachments/{id}/content` en POST, PATCH… | 405 de Symfony | 405 au même corps, rendu par attachment |
| Barre finale (`/api/boards/`) | 301 de Symfony | 404 (401 sans jeton). `/api/notifications/` et `/api/push/` gardent leur 301. Aucun appel de ce type trouvé dans `frontend/src` |
| `GET` et `HEAD /api/health` | Symfony | la gateway, sans jeton : 200 `{"status":"ok","app":"Taskora"}`. Autre méthode : 404 |
| Amonts jamais lus | 503 | inchangé, **y compris pour `/api/health`** |

**404 exact** : `{"error":"Ressource introuvable."}`, `Content-Type: application/json`, `Cache-Control: no-cache, private`, `X-Content-Type-Options: nosniff`, `Content-Length`. Aucune URL ni méthode citée. `HEAD` : mêmes en-têtes, sans corps. `/api/health` porte les mêmes trois premiers en-têtes.

**`/api/health` ne prouve que la gateway**, pas les services : comme aujourd'hui, elle ne teste aucune dépendance. Les scripts gardent donc aussi `/api/boards` à 401 et la santé des conteneurs.

**Mode `legacy`** : gardé comme secours si la gateway tombe. nginx y répond lui-même : `/api/health` en 200 au même corps ; toute autre route inconnue en 404 au même corps, sans jeton aussi (nginx ne le vérifie pas).

**Borne de 2 Mio (U21)** : déjà appliquée par nginx, au message prévu, sur board et notification (PR #109, `nginx.conf:233-234` et suivantes). Restent à 105 Mio `trello-files` (410-421) et `location /api/` (425-438) : ajouter `client_max_body_size 2m` et le même `error_page`. **Rien dans la gateway** : une seconde borne serait redondante. Inchangés : identity 64 Kio, import 21 Mio, envois 105 Mio.

## 4. Lots

### 4.1 Découpage

Chaque lot : tests commités d'abord, puis code sans modification de test, puis revue.

| Lot | Propriétaire | Contenu | Fichiers (exclusifs au lot) | Après |
|---|---|---|---|---|
| **R0** | Paul | étiquette `archive/symfony-2026-12-29` sur `main`, vérifiée sur le dépôt distant | — | accord de pousser |
| **R1a schéma et clés** | DevOps | §2.1 et §2.2, contrôle contre Doctrine. Additif : `api` reste | `docker/mariadb/**`, `docker/attachment-init/**` | R0 |
| **R1b contrats figés** | backend | enregistrement des réponses de Symfony (§4.2), copie des sources PHP | `services/{identity,board,attachment,notification,import}-service/src/test/**` | R0 |
| **R2 gateway** | backend | §3, contrat `gateway.yaml` | `services/gateway/**`, `docs/contracts/openapi/gateway.yaml` | R0 |
| **R3 nginx et front** | front | `nginx.conf`, `taskora-upstream`, bornes de 2 Mio, proxy de développement, texte du profil, e2e | `frontend/**` | R0 |
| **R4 compose et CI** | DevOps | retrait du service `api`, workflows, scripts, README, `.env.example`, répétition | `docker-compose*.yml`, `.github/**`, `docker/compat-runner/**`, `docs/ops/**`, `README.md`, `CLAUDE.md` | R1a, R1b, R2, R3 |
| **R5 suppression** | backend | `git rm -r backend`, `symfony.internal.yaml` | `backend/**`, `docs/contracts/openapi/symfony.internal.yaml` | R4 |
| **R6 nettoyage** | backend, puis DevOps pour compose | secrets et adresses Symfony d'identity et board, replis supprimés, P-T3-1 (`ArchiveSearch.of` coupe à 100 points de code) | `services/{identity,board}-service/**`, puis leurs blocs dans compose | R5 |

R1a, R1b, R2 et R3 avancent en parallèle. **R2, R3, R4 et R5 fusionnent ensemble**, par une branche d'intégration : R2 et R3 seuls casseraient les jobs `*-compat`, qui attendent encore Symfony par défaut. R1 fusionne seul, avant.

### 4.2 Des `*-compat` aux contrats figés

**Méthode.** En R1b, les miroirs tournent une dernière fois contre Symfony et enregistrent chaque réponse normalisée (statut, en-têtes utiles, corps) dans `src/test/resources/contract-golden/`. Ensuite, la même classe rejoue les mêmes requêtes contre le service seul et compare au fichier. Normalisation et écarts nommés (DV-*, `INTENTIONAL_DIVERGENCES`) ne changent pas. Données synthétiques seulement. Un essai sur identity (le plus petit) valide la méthode avant les autres.

| Scénarios | Aujourd'hui | Devient |
|---|---|---|
| SC-IDENT-001 à 003, 007 à 009, 012, 014 à 018, 020 | `MirrorCompatibilityTest`, enveloppes | contrat figé, plus IT existants |
| SC-IDENT-010, 023 | jetons et mots de passe croisés | jeton et empreintes émis par Symfony, figés (`php-hashes.json` existe) ; le sens Java → Symfony est sans objet |
| SC-BOARD-001, 005 à 016, 021, 029 ; SC-LIST-* ; SC-CARD-001 à 048 ; SC-COMMENT-001 à 015 ; SC-ACTIVITY-* ; SC-ARCHIVE-* ; SC-TRASH-001 à 009 | miroirs T1 à T5, filtres, paramètres, nettoyeur HTML | contrats figés, plus IT et oracles existants |
| SC-BOARD-023, 030, 034 ; SC-CARD-032 | écritures croisées, numérotation partagée | lecture de lignes **écrites par Symfony** (jeu SQL figé) ; claim et concurrence : IT existants |
| SC-ATTACH-037, 039, 041, **049**, 058, 061, 062, 064, **069** | miroirs T1 à T4 | contrats figés, pilotes local et S3 |
| SC-ATTACH-**025**, **038**, 051 | objets et lignes des autres écrivains | jeu figé (objet, options, ligne) écrit par Symfony, relu, renommé puis supprimé par attachment |
| SC-NOTIF-021, 024, 026, 027, 031 ; SC-PUSH-002, 003 | miroirs T1 à T3 | contrats figés, plus IT existants |
| SC-IMPORT-**019**, 046 | miroir de l'import | instantané `BoardSnapshot` figé pour chaque export |
| SC-BOARD-**022** ; SC-ATTACH-018, 036, **050**, **059** ; SC-NOTIF-008, 020, **036** ; SC-IMPORT-017, **052**, 066 | routage par tranche | table de routage de la gateway, scripts `nginx-routing-*`, routes voisines comprises |
| SC-GW-001 à 006, 009, **010**, 020, 029 | `gateway-compat` | gardé (legacy contre gateway), sans Symfony |
| SC-CARD-**051**, SC-COMMENT-**020**, SC-NOTIF-**029** | retour arrière vers Symfony | **sans objet** ; le volet « Java relit ce que Symfony a écrit » passe dans les jeux figés |

En gras : scénarios sans aucun test Java hors `compat`. Ce sont les seuls où une suppression directe perdrait une exigence.

**PHPUnit** :

| Scénarios de `backend/tests` | Couverture restante |
|---|---|
| SC-IDENT-005, 006 | `ClaimInvitationsIT` (le cas de l'auteur disparu existe, SC-IDENT-006 à y nommer) |
| SC-BOARD-025 ; SC-NOTIF-022 | `CreateNotificationsIT` ; `NotificationAccessMatrixIT`, `NotificationEdgeCasesIT` |
| SC-CARD-037 ; SC-COMMENT-023 ; SC-TRASH-017 | SC-ATTACH-064 ; 061 ; 062 |
| SC-TRASH-012 | `TrashPurgeSwitchIT`, `TrashPurgeSchedulerIT` |
| SC-BOARD-026 | `LogHygieneIT`, `T5LogHygieneIT` |
| SC-ATTACH-068 ; SC-NOTIF-038 | **sans objet** (double secret propre à Symfony) |

**À déplacer avant de supprimer un workflow** (ce ne sont pas des miroirs) : contrôles compose (SC-ATTACH-033, SC-NOTIF-019, SC-IMPORT-036), scripts `nginx-routing-*`, migration du fichier d'amonts, droits du compte import (SC-IMPORT-033), mémoire (SC-IMPORT-050), contrôles de fuite des journaux.

**Supprimés** : e2e `board-t3-rollback`, `board-t4-rollback`, `board-t5-rollback` et leurs supports ; `board-cross-writes`, après vérification qu'aucun parcours n'y est unique ; configurations C0 à C4.

### 4.3 Tests existants à modifier (accord de Paul requis)

L'exigence change, elle n'est pas affaiblie. Chaque modification est commitée par BackTesteur ou FrontTesteur, avant le code :
- gateway : `UpstreamFailureTest:141`, `UpstreamsFileAfterFirstReadTest:79`, `UpstreamsFileBrokenLineTest:231,264`, `UpstreamsFileFromScriptTest:78`, `NginxRoutingOracle:124,141` ;
- board : `NginxClaimListenerStaticTest:697-704` ; chemin des sources PHP (5 fichiers du §1.3) ;
- nginx : les six `nginx-routing-*.sh` et `taskora-upstream-migration.sh` (défauts `api:80`) ;
- R6 : `InternalSecretRequiredTest`, `BoardSecretsConfigTest`, `NotificationEndpointConfigIT`, `StorageEndpointConfigIT`, `InternalSecretStartupTest`, `InvitationClaimUrlConfigTest`, tests des archives (coupe de `q`).

## 5. Gestes de production

> Gestes 1 à 5 faits le 30/12/2026. Script, page, répétition et gardes ont été supprimés à la demande de l'utilisateur ; ils restent dans l'historique git (`ec97f18`). Ce qui suit décrit ce qui a été joué. Le geste 6 suit `docs/ops/commandes-retrait-geste-6.md`, sans retour codé. SC-RETRAIT-002, 006, 013 et 014 ne sont donc plus rejoués en CI ; SC-RETRAIT-004 reste couvert en partie par la suite e2e (volumes neufs) et par le contrôle de `.env.example`.

Un script `go-retrait.sh` (R4), répété en CI, un geste par commande, avec `DRY=1`. Images construites **avant**, depuis un clone à part. Chaque geste commence par un pré-contrôle vert et finit par : `/api/health` 200, `/api/boards` 401, `/` 200, `/uploads/` servi par attachment, aucune 5xx, aucun autre conteneur recréé (`Id` et `StartedAt`).

| # | Geste | Image reconstruite | Contrôle propre | Retour |
|---|---|---|---|---|
| 1 | **Sauvegarde** : `dump` de `session.sh` (toutes les bases), copie de `jwt_keys` et du fichier d'amonts, hors dépôt, mode 600 ; identifiants d'images étiquetés `avant-retrait` | — | ligne `Dump completed`, 20 tables `taskora`, taille non nulle | rien n'a changé |
| 2 | **Gateway** : checkout avancé, `API_GATEWAY_UPSTREAM=legacy`, `up -d --no-deps gateway`, puis `gateway:8080` | `gateway` | 404 exact avec un jeton de recette ; `/api/health` compté par la gateway | image précédente ; à défaut `legacy` |
| 3 | **Web** : `up -d --no-deps web` (coupure de quelques secondes) | `web` | fichier d'amonts identique à l'octet près | image précédente : elle lit le même fichier |
| 4 | **Arrêt d'`api`** : `docker stop taskora-api-1`, après un journal d'`api` sans autre requête que sa sonde depuis le geste 3 | — | recette complète : connexion, carte, commentaire avec fichier, aperçu, notification, import, corbeille | `docker start taskora-api-1` |
| 5 | **Suppression du conteneur** `api`, sans `-v`, puis `docker compose --dry-run up -d` | — | aucun service recréé ; liste des volumes identique | recréer depuis l'étiquette et l'image gardée |
| 6 | **identity et board** sans variables Symfony (R6), l'un après l'autre | `identity`, `board` | `verify=check` de board ; inscription d'un invité ; outbox sans `PENDING` ni `FAILED` | images **et** compose précédents : l'ancienne image exige les secrets, donc `.env` n'est pas nettoyé avant la fin de ce geste |

`attachment`, `notification`, `import`, `database` et `converter` ne sont ni reconstruits ni recréés.

**Point de non-retour : après le geste 6, et seulement si l'utilisateur le veut** (actions à lui) : suppression de l'image `api`, de `backend/.env`, et révocation de la clé AWS propre à `api` (distincte de celle d'attachment, D-ATT-5). Les secrets de ce fichier n'existent peut-être nulle part ailleurs. Aucun geste ne modifie une donnée : la sauvegarde est une précaution, pas l'outil du retour.

**Répétition en CI (`rehearsal-retrait.yml`)** : pile de l'étiquette avec `api` et des données, amonts Java ; gestes 1 à 6, retour de chacun, puis reprise. Un second job part de volumes neufs, sans Symfony. À y prouver, car c'est supposé ici : retirer `depends_on` ne fait recréer aucun service.

## 6. Scénarios de recette

**SC-RETRAIT-001 — Schéma identique (critique, R1a).** Étant donné une MariaDB vide. Quand `05-taskora-schema.sql` est chargé. Alors l'export normalisé et les 13 versions sont ceux des migrations Doctrine.

**SC-RETRAIT-002 — Base existante intacte (critique).** Étant donné des volumes remplis par la pile de l'étiquette. Quand les gestes 1 à 6 sont joués. Alors schéma, nombre de lignes et contenu de `taskora.*`, empreintes des clés JWT, fichier d'amonts et liste des volumes sont inchangés, hors écritures de la recette.

**SC-RETRAIT-003 — Schéma rejoué par erreur (critique).** Étant donné une base remplie. Quand `05-taskora-schema.sql` y est exécuté à la main. Alors il échoue et aucune table ne change.

**SC-RETRAIT-004 — Installation neuve (critique).** Étant donné des volumes vides et `.env.example` complété. Quand `docker compose up -d` est lancé. Alors tous les services sont sains, et inscription, connexion, carte, commentaire avec fichier, aperçu, notification, import et corbeille fonctionnent, sans image PHP.

**SC-RETRAIT-005 — Clés JWT (critique, sécurité).** Étant donné `jwt_keys` avec deux, zéro ou un fichier. Quand `jwt-keys` s'exécute. Alors, dans l'ordre : rien ne change ; une paire lisible par identity est créée ; échec sans écriture. Aucun secret dans les journaux.

**SC-RETRAIT-006 — Sessions conservées (critique).** Étant donné un jeton émis avant le geste 1. Quand les six gestes sont finis. Alors il est toujours accepté.

**SC-RETRAIT-007 — Route sans service (critique).** Étant donné la gateway en service. Quand une route inconnue, `/api/internal/x` ou `/api/boards/` est appelée. Alors 404 exact du §3 avec un jeton valide, 401 Lexik sans jeton, aucun appel à un amont.

**SC-RETRAIT-008 — Méthode refusée sur `/content` (important).** Étant donné un jeton valide. Quand `POST /api/attachments/1/content` est appelé. Alors 405, au même corps que Symfony.

**SC-RETRAIT-009 — Santé (critique).** Étant donné la gateway prête, puis sans fichier d'amonts lisible, puis `web` en `legacy`. Quand `GET /api/health` est appelé sans jeton. Alors 200 au corps exact, 503, puis 200.

**SC-RETRAIT-010 — Secours `legacy` (critique).** Étant donné la gateway arrêtée. Quand `API_GATEWAY_UPSTREAM=legacy` est posé. Alors chaque famille est servie par son service Java, et une route inconnue donne le 404 exact.

**SC-RETRAIT-011 — `api:80` refusé (important).** Étant donné la nouvelle image `web`. Quand `set BOARD_T1_UPSTREAM=api:80` est lancé, ou qu'un fichier ancien porte `api:80`. Alors refus sans écriture, avec un message qui nomme la clé et la correction. *Révisé le 30/12/2026 (D-AMONTS-FIXES) : `set` refuse toute clé par tranche (« clé supprimée ») ; un fichier ou un `.env` ancien est repris, son `api:80` abandonné.*

**SC-RETRAIT-012 — Borne de 2 Mio (important).** Étant donné `trello-files` et une route inconnue. Quand le corps fait 2 Mio, puis un octet de plus. Alors il est relayé, puis 413 `{"error":"Corps de requête trop volumineux."}`. Import et envois de fichiers gardent leurs limites.

**SC-RETRAIT-013 — Arrêt d'`api` sans effet (critique).** Étant donné des sondes à 10/s par famille. Quand `api` est arrêté puis supprimé. Alors 0 × 5xx et aucune sonde sans réponse.

**SC-RETRAIT-014 — Retour de chaque geste (critique).** Étant donné la pile de répétition après chacun des gestes 2 à 6. Quand son retour est joué. Alors les contrôles communs sont verts et aucune donnée n'est perdue.

**SC-RETRAIT-015 — Contrats figés (critique, R1b).** Étant donné les réponses enregistrées. Quand un service répond autrement (statut, en-tête utile ou champ). Alors le test échoue ; et chaque scénario du §4.2 a au moins un test exécuté.

**SC-RETRAIT-016 — Aucune trace active (important, R5 et R6).** Étant donné le dépôt après R6. Quand on cherche `api:80`, `backend/`, `bin/console` et `SYMFONY_` hors `docs/`. Alors il ne reste que la liste nommée : destinations d'outbox, V1 de Flyway, `ConfigurationGuard`, `php-source` et messages de refus.

## 7. Bloquants et questions

**Bloquants**
1. Gateway : sans R2, `/api/health` et les routes inconnues donnent 502 dès l'arrêt d'`api`, et tous les contrôles d'exploitation passent au rouge.
2. Les réponses de Symfony s'enregistrent **avant** R5 : ensuite, il faut repartir de l'étiquette.
3. Le schéma, les clés JWT et `.env.example` avant R5, sinon aucune installation neuve n'est possible.
4. Cinq fichiers de tests ordinaires lisent `backend/`.

| Réf. | Question pour Paul | Recommandation |
|---|---|---|
| Q1 | Modifier les tests du §4.3 ? | **oui**, liste fermée |
| Q2 | Contrats figés pour tous les miroirs, ou seulement pour les scénarios en gras ? | **tous**, après l'essai sur identity ; repli : ceux en gras, les autres ayant déjà un test Java |
| Q3 | Abandonner `app:storage:migrate` et `app:seed-demo` ? | **oui** |
| Q4 | Garder `legacy` comme secours ? | **oui** : peu coûteux, seul retour si la gateway tombe |
| Q5 | Barre finale : 404 au lieu du 301 ? | **oui** |
| Q6 | Garder `doctrine_migration_versions` dans une base neuve ? | **oui** (§2.1) |
| Q7 | R6 dans la même série, ou plus tard ? | **plus tard** : il ne bloque pas l'arrêt, et ses variables sont inertes |
| Q8 | P-T3-1, couper `q` à 100 points de code dans board ? | **oui**, avec R6 |

**Réponses de Paul (29/12/2026)** : Q1, Q3 à Q8 : recommandations acceptées.
**Q2 : repli retenu.** Contrats figés pour les seuls scénarios en gras du §4.2, sans test Java hors `compat`, et jeux de données écrits par Symfony (jetons, empreintes, objets, lignes) relus par les services. Les autres miroirs sont supprimés avec Symfony : leurs exigences ont déjà un test Java, à prouver scénario par scénario dans la PR de R4 (tableau scénario, test, exécuté en CI). Un scénario critique sans test trouvé à cette occasion rejoint la liste figée. SC-RETRAIT-015 porte sur cette liste.
Le geste de mise à jour de `web` seul (`go-maj-web.sh`, PR #120) reste indépendant et vient avant. *(Outil retiré, D-RESTES-MIGRATION.)*

**À confirmer par l'utilisateur** : suppression de `backend/.env` et révocation de la clé AWS d'`api`, après le geste 6.
