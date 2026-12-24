# Demande CI/CD backend — identity-service (phase 1)

Demandeur : BackAli. Destinataire : Manuel. Statut : **ouverte** (26/11/2026).
Références : architecture §7 (versions), §9 (ADR), [identity-migration.md](../../architecture/identity-migration.md), contrats `docs/contracts/openapi/identity-service*.yaml`, plan de Paul `docs/specs/phase-1-identity.md` §5.

## 1. Conventions communes à tous les jobs
- Runner `ubuntu-latest` avec Docker (Testcontainers). `permissions: contents: read` (plus `checks: write` / `pull-requests: write` seulement pour la publication des rapports).
- Actions **épinglées par SHA** ; `actions/setup-java` distribution `temurin`, `java-version: 25`, `cache: maven`.
- Toutes les commandes depuis `services/` avec le wrapper : `./mvnw -B -ntp …` (Maven 3.10.2, wrapper 3.3.4 `only-script`).
- Aucun secret réel. Les seuls secrets de dépôt demandés : `NVD_API_KEY` (OWASP), `SONAR_TOKEN` (Sonar, facultatif).
- **Paire de clés JWT de test générée à l'exécution**, jamais commitée, chiffrée comme celle de Lexik :
  ```bash
  mkdir -p "$RUNNER_TEMP/jwt"
  export JWT_PASSPHRASE="$(openssl rand -hex 24)"
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -aes256 -pass env:JWT_PASSPHRASE -out "$RUNNER_TEMP/jwt/private.pem"
  openssl pkey -in "$RUNNER_TEMP/jwt/private.pem" -passin env:JWT_PASSPHRASE -pubout -out "$RUNNER_TEMP/jwt/public.pem"
  echo "::add-mask::$JWT_PASSPHRASE"
  ```
  Les tests unitaires et d'intégration génèrent **eux-mêmes** leur paire en mémoire (classe de test `TestKeys`) : cette étape ne sert qu'aux jobs qui démarrent la stack compose.
- `INTERNAL_API_SECRET` de CI : `openssl rand -hex 32`, masqué.
- Testcontainers : `TESTCONTAINERS_RYUK_DISABLED` **non** positionné (Ryuk actif) ; image `mariadb:11.8` (pré-tirée pour le cache : `docker pull mariadb:11.8`). Pas de RabbitMQ ni de LocalStack en phase 1.

## 2. Jobs demandés

| Job | Déclencheur | Commande(s) | Bloquant |
|---|---|---|---|
| `identity-build` | PR et push touchant `services/**` | `./mvnw -B -ntp -pl identity-service -am verify` | oui |
| `identity-quality` | idem | `./mvnw -B -ntp -pl identity-service -am -Pquality verify -DskipTests` puis `./mvnw -B -ntp -pl identity-service rewrite:dryRun` (échec si `target/rewrite/rewrite.patch` non vide) | oui |
| `identity-security` | PR touchant `services/**/pom.xml` + hebdomadaire (lundi 05:00 UTC) | `./mvnw -B -ntp -pl identity-service -am -Psecurity-scan verify -DskipTests -DnvdApiKey=${{ secrets.NVD_API_KEY }}` | oui (CVSS ≥ 7) |
| `identity-compat` | PR touchant `services/identity-service/**`, `backend/**`, `docker-compose.yml`, `frontend/nginx.conf` | stack compose complète (§3), puis `./mvnw -B -ntp -pl identity-service verify -Pcompat -Dcompat.symfony.url=http://localhost:8081 -Dcompat.identity.url=http://localhost:8082 -Dcompat.web.url=http://localhost:8080` | oui |
| `backend-phpunit` | PR touchant `backend/**` | `docker compose run --rm -e APP_ENV=test -e DATABASE_URL=… api sh -c 'composer install --no-interaction && php bin/console doctrine:database:create --if-not-exists --env=test && php bin/console doctrine:migrations:migrate -n --env=test && vendor/bin/phpunit --log-junit var/phpunit-junit.xml'` (image avec dépendances `require-dev`, base `taskora_test`) | oui |
| `identity-sonar` | PR (si `SONAR_TOKEN` présent) | `./mvnw -B -ntp -pl identity-service -am verify sonar:sonar -Dsonar.token=${{ secrets.SONAR_TOKEN }} -Dsonar.qualitygate.wait=true` | oui si actif |
| `identity-image` | push sur `main` et PR | `docker build -f services/identity-service/Dockerfile services/` (build seulement en PR ; pas de push de registre sans accord de l'utilisateur) | oui |
| `frontend-e2e-identity` | PR touchant `frontend/**` ou `services/identity-service/**` | à définir avec FrontPierre (Playwright `identity.spec.ts` contre la stack compose) | oui |

### Ce que lance `verify` (profil par défaut)
- Surefire : tests `*Test` (unitaires, ArchUnit, MockMvc). Failsafe : tests `*IT` (Testcontainers MariaDB, WireMock, `@SpringBootTest`).
- Tag JUnit `compat` **exclu** par défaut, inclus seulement par `-Pcompat` (il exige la stack compose).
- JaCoCo `check` : lignes ≥ 90 % et branches ≥ 80 % sur `com.taskora.identity.domain..` et `..application..` ; lignes ≥ 80 % sur le module (A12).
- Enforcer : Java ≥ 25, Maven ≥ 3.9, convergence des dépendances.

### Profil `quality`
`spotless:check` (google-java-format 1.37.0), `checkstyle:check` (google_checks, `failOnViolation`, `violationSeverity=warning`), compilation avec le Nullness Checker (Checker Framework 4.4.0) sur `src/main` uniquement.

### Profil `security-scan`
`dependency-check:check` 13.0.0, `failBuildOnCVSS=7`, formats `HTML,JSON,SARIF`, cache de la base NVD (`~/.m2/repository/org/owasp/dependency-check-data`) par `actions/cache` avec clé hebdomadaire.

## 3. Stack pour `identity-compat` (et développement local)

À ajouter à `docker-compose.yml` **sans casser la stack actuelle** :
1. Service `identity` :
   - build `services/identity-service/Dockerfile`, contexte `services/` ; multi-étapes `maven:3.10.2-eclipse-temurin-25` → `eclipse-temurin:25-jre` ; utilisateur non root (uid 10001) ; `-XX:MaxRAMPercentage=75` ;
   - `healthcheck` sur `http://localhost:8091/actuator/health` ;
   - ports : `8082:8080` en développement (`IDENTITY_PORT`), rien d'autre ; 8091 non publié ;
   - volume `jwt_keys:/run/taskora/jwt:ro` ; `depends_on: api: condition: service_healthy` (les clés sont créées par l'entrypoint de `api`) et `database: service_healthy` ;
   - environnement : `IDENTITY_DB_URL=jdbc:mariadb://database:3306/identity`, `IDENTITY_DB_USER=identity`, `IDENTITY_DB_PASSWORD=${IDENTITY_DB_PASSWORD}`, `JWT_PRIVATE_KEY_PATH=/run/taskora/jwt/private.pem`, `JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem`, `JWT_PASSPHRASE=${JWT_PASSPHRASE}` (même variable que `api`), `LEGACY_SCHEMA=taskora`, `LEGACY_ZONE=Europe/Paris`, `SYMFONY_INTERNAL_URL=http://api:80`, `INTERNAL_API_SECRET=${INTERNAL_API_SECRET}`.
2. Service `api` : ajouter `INTERNAL_API_SECRET=${INTERNAL_API_SECRET}` et un `healthcheck` (`/api/health`) ; **recommandation** : publier `8081` sur `127.0.0.1` seulement (l'endpoint `/internal/*` est sinon joignable depuis le réseau de l'hôte ; il reste protégé par le secret).
3. Base : script d'initialisation **idempotent exécuté en root** (le compte `taskora` n'a de droits que sur `taskora.*`) : schéma `identity`, utilisateur `identity` et droits exacts de [identity-migration.md §2](../../architecture/identity-migration.md#2-comptes-mariadb-init-sql-idempotent-manuel-exécuté-en-root) ; base `taskora_test` + droits de `taskora` dessus (PHPUnit). Attention : `/docker-entrypoint-initdb.d` ne s'exécute que sur un volume vide ; prévoir un service d'initialisation `db-init` (client `mariadb`, `restart: "no"`) pour les volumes existants.
4. nginx (`frontend/nginx.conf`) : `location /api/auth/` et `location = /api/me` vers un amont **paramétrable** (`IDENTITY_UPSTREAM`, défaut `api:80` tant que la bascule n'est pas faite ; `identity:8080` après), rechargeable sans reconstruction (gabarit `envsubst` du conteneur nginx officiel). Prévoir aussi le mode « gel » (503 JSON sur `POST /api/auth/register` et `PATCH /api/me`) décrit dans identity-migration.md §5.
5. `.env.example` : `IDENTITY_DB_PASSWORD`, `INTERNAL_API_SECRET`, `IDENTITY_PORT`, `IDENTITY_UPSTREAM` avec valeurs factices.
6. RabbitMQ : **non requis** en phase 1 (U2-a).

Dans `identity-compat`, le job génère la paire de clés (§1) **dans le volume** avant le démarrage d'`api` (`--skip-if-exists` la réutilise) : `docker volume create taskora_jwt_keys` + copie via un conteneur `alpine`, ou laisser `api` la générer avec `JWT_PASSPHRASE` aléatoire de CI (plus simple, recommandé).

## 4. Rapports et artefacts (rétention 14 jours)
| Artefact | Chemin |
|---|---|
| JUnit (Surefire + Failsafe) | `services/identity-service/target/surefire-reports/`, `target/failsafe-reports/` (publication via un rapporteur de tests épinglé) |
| Couverture | `services/identity-service/target/site/jacoco/` (`jacoco.xml` pour Sonar) |
| Checkstyle / Spotless | `target/checkstyle-result.xml` |
| OpenRewrite | `target/rewrite/rewrite.patch` |
| OWASP | `target/dependency-check-report.{html,json,sarif}` (SARIF téléversé dans l'onglet Security si autorisé) |
| PHPUnit | `backend/var/phpunit-junit.xml` |
| Journaux compose en cas d'échec de `identity-compat` | `docker compose logs --no-color` (vérifier qu'ils ne contiennent ni jeton ni mot de passe : le job échoue si `grep` trouve la passphrase ou un motif `eyJ…\.eyJ…`) |

## 5. Seuils (récapitulatif)
- Tests : 0 échec, 0 test ignoré non justifié (BackReviewer).
- JaCoCo : domaine + application lignes ≥ 90 %, branches ≥ 80 % ; module lignes ≥ 80 %.
- Checkstyle, Spotless, Nullness : 0 violation.
- OWASP : CVSS < 7.
- Sonar : quality gate vert.

## 6. Réponse de Manuel
Statut : **accepté avec modifications** (26/11/2026). Détail : [../README.md](../README.md).
- Workflows : `identity-service.yml` (identity-build, identity-test-report, identity-quality, identity-sonar, identity-image), `identity-security.yml`, `identity-compat.yml`, `backend.yml` (backend-phpunit). `frontend-e2e-identity` : en attente de FrontPierre.
- Écarts :
  - `identity` n'a que le réseau interne `backend` ; le port 8082 (127.0.0.1) est publié par `docker-compose.identity-dev.yml` (utilisé par `identity-compat`).
  - Init MariaDB : `docker/mariadb/initdb.d/10-taskora-init.sh` (initdb + service `db-init` du profil `identity`, après `api` sain, car le droit sur `taskora.user` exige la table).
  - nginx : `IDENTITY_UPSTREAM` (défaut `api:80`) et `IDENTITY_WRITE_FREEZE` (`on|off`) ; changement = `docker compose up -d web`, sans reconstruction (gabarit rendu au démarrage du conteneur, pas `nginx -s reload`).
  - Sonar : jeton lu par variable d'environnement (pas `-Dsonar.token` en ligne de commande) ; URL du serveur = variable de dépôt `SONAR_HOST_URL`.
  - backend-phpunit : `DATABASE_URL` de compose vise déjà `/taskora` (suffixe `_test` ajouté par doctrine.yaml) ; ajout de `unset INTERNAL_API_SECRET` et de `lexik:jwt:generate-keypair`.

### Orchestration (Manuel, 26/11/2026)
- Les workflows `identity-service`, `identity-security`, `identity-compat` et `backend` sont appelés par `ci.yml`, sans changement de leurs jobs. Ils tournent selon les mêmes chemins, calculés par le job `changes`. Le seul check requis sur `main` est `ci-gate` ; les checks s'appellent désormais `<zone> / <job>`, par exemple `identity-service / identity-build (verify)`. Détail : [../README.md](../README.md#orchestration--ciyml-et-le-check-unique-ci-gate).

### Boucle de revue 1 (Manuel, 26/11/2026)
- B5 : `identity-security` échoue avec « NVD_API_KEY absent : dependency-check 13 ne peut pas s'exécuter » si le secret manque ; clé passée par `-DnvdApiKeyEnvironmentVariable=NVD_API_KEY`. Secret `NVD_API_KEY` créé par l'utilisateur dans GitHub.
- Rapport OWASP : `identity-security` vert sur la PR #1 ; résumé chiffré : voir N7 ci-dessous.
- m2 : nginx `client_max_body_size 64k` + 413 JSON sur `/api/auth/` et `location = /api/me` (vérifié : 65 536 octets → 400 du backend, 65 537 → 413, `chunked` → 413).
- m9 : fait par le coordinateur (`DB_BIND=127.0.0.1` par défaut, 0b6af27).
- m10 : digests pour mariadb, gotenberg, sonarqube, node, nginx ; `mem_limit`/`pids_limit` sur `identity`. `eclipse-temurin:25-jdk` et `25-jre` (`services/identity-service/Dockerfile`) sont épinglés par digest depuis (BackCodeur) ; `dunglas/frankenphp` et `composer` (`backend/Dockerfile`) le sont par N2 ci-dessous.

### Suites de la recette du 26/11/2026 (Manuel, 26/11/2026)
Référence : [recette identity-service](../../reviews/2026-11-26-identity-service-recette.md), points N2 et N7.

#### N2 : images du backend Symfony épinglées par digest
`backend/Dockerfile` : mêmes étiquettes, suivies du digest d'index multi-architecture, résolu le 26/11/2026 par `docker buildx imagetools inspect <image:tag>`.

| Image | Digest (index OCI multi-architecture) |
|---|---|
| `dunglas/frankenphp:1-php8.4-alpine` | `sha256:f81693fa548684eb12964eeab78d86325b75c5cd91289c09ffc4dd4404a641e5` |
| `composer:2` | `sha256:0049ce90b432795bf413a738b073963ada1a689e1a8708104684baafe94586ec` |

Vérification : `docker build -f backend/Dockerfile backend/` (contexte `./backend` du service `api` de `docker-compose.yml`) réussi, sous une étiquette jetable supprimée ensuite. Mise à jour : relancer `imagetools inspect`, remplacer le digest, reconstruire.

#### N7 : résumé OWASP (condition C1)
- Gate (`identity-security.yml` + profil `security-scan` de `services/pom.xml`) : `./mvnw -B -ntp -pl identity-service -am -Psecurity-scan verify -DskipTests -DskipITs`, dependency-check-maven 13.0.0, `failBuildOnCVSS=7`. Le job échoue dès qu'une dépendance a un score CVSS ≥ 7 ; un job vert signifie donc **0 vulnérabilité de CVSS ≥ 7**. Les vulnérabilités de score < 7 ne bloquent pas, mais figurent dans le rapport.
- Run local impossible sans clé NVD. Essai du 26/11/2026 : `./mvnw -B -ntp -pl identity-service -am -Psecurity-scan org.owasp:dependency-check-maven:check -DfailBuildOnCVSS=7`, dans `eclipse-temurin:25-jdk` (même digest que le Dockerfile d'identity), avec un dépôt Maven jetable. Résultat : échec en 21 s, avec `NvdApiException: Invalid API Key, length of 0` puis `NoDataException: No documents exist`. Aucune clé n'a été demandée ni lue.
- Les nombres sont donc à reporter depuis l'artefact du **dernier run vert** de `identity-security` (PR #1, fusion `86b3b07`, ou le dernier run hebdomadaire vert) :
  1. GitHub → *Actions* → run `ci` de la PR #1 (ou run `identity-security` planifié) → job `identity-security / identity-security` vert ;
  2. section *Artifacts* → **`identity-dependency-check`** (rétention 14 jours ; s'il a expiré, relancer `identity-security` par *Run workflow*) ;
  3. dans l'archive : `dependency-check-report.html` (en-tête *Summary*), `dependency-check-report.json` et `dependency-check-report.sarif`, produits dans `services/identity-service/target/`. Depuis le JSON :
     - dépendances analysées : `jq '.dependencies | length'` ;
     - dépendances vulnérables : `jq '[.dependencies[] | select(.vulnerabilities)] | length'` ;
     - vulnérabilités par sévérité : `jq -r '[.dependencies[].vulnerabilities[]? | .severity] | group_by(.) | map("\(.[0]): \(length)") | .[]'` ;
     - CVE et scores : `jq -r '.dependencies[] | select(.vulnerabilities) | .fileName as $f | .vulnerabilities[] | "\($f) \(.name) \(.cvssv3.baseScore // .cvssv2.score)"'`.

| Indicateur | Valeur |
|---|---|
| Run de référence (n°, date) | à compléter depuis l'artefact CI |
| Version de dependency-check / date de la base NVD | 13.0.0 / à compléter depuis l'artefact CI |
| Dépendances analysées | à compléter depuis l'artefact CI |
| Dépendances avec au moins une vulnérabilité | à compléter depuis l'artefact CI |
| Vulnérabilités CVSS ≥ 7 (bloquantes) | 0 (job vert ; à confirmer depuis l'artefact CI) |
| Vulnérabilités CVSS < 7 (identifiant, dépendance, score) | à compléter depuis l'artefact CI |
| Suppressions (`suppressionFile`) | aucune configurée dans `services/pom.xml` |

---

# Demande CI/CD backend — board-service (phase 3)

Demandeur : BackAli. Destinataire : Manuel. Statut : **ouverte** (27/11/2026).
Références : architecture §10 (B-ADR-1 à 12), [board-migration.md](../../architecture/board-migration.md) (§2 schéma `board`, §3 droits, §5.2 routage, §7 répétition), contrats `docs/contracts/openapi/board-service*.yaml` et `symfony.internal.yaml`, spec `docs/specs/phase-3-board-service.md` §13, ordre de travail `docs/specs/phase-3-board-workorder-t0-t1.md`.
Principe : **même orchestration que pour identity** (`ci.yml`, zones calculées par `changes`, workflows réutilisables, `ci-gate` seul check requis). Les conventions du §1 ci-dessus s'appliquent telles quelles (SHA épinglés, `permissions: {}` puis minimales, secrets éphémères masqués, pas de `secrets: inherit`, artefacts 14 jours, contrôle de fuite avant publication, `-Pquality` jamais suivi de tests sans `clean`).

## B1. Nouvelles zones dans `changes` (`ci.yml`)
| Sortie | Chemins (ERE) | Événements |
|---|---|---|
| `board_service` | `^(services/board-service/\|services/pom\.xml$\|services/config/\|services/\.mvn/\|services/mvnw\|\.github/workflows/board-service\.yml$)` | PR, push `main` |
| `board_security` | `^(services/board-service/pom\.xml$\|services/pom\.xml$\|\.github/workflows/board-security\.yml$)` | PR (+ planifié lundi 05:30 UTC et manuel, en autonome) |
| `board_compat` | `^(services/board-service/\|services/identity-service/\|backend/\|docker-compose[^/]*\.yml$\|docker/mariadb/\|frontend/nginx\.conf$\|frontend/Dockerfile$\|\.github/workflows/board-compat\.yml$)` | PR |
| `backend` (existante) | ajouter `docs/contracts/openapi/symfony\.internal\.yaml$` (les tests PHPUnit des endpoints internes le valident) | PR |
| `frontend` (existante) | ajouter `services/board-service/` (e2e `@board` sur les deux amonts) | PR, push `main` |
- `ci.yml` modifié relance toutes les zones (règle existante).
- La zone `identity_service` (`^services/`) se déclenche aussi sur une modification de board-service : **voulu** (parent Maven commun).
- Sur push `main` : `board_security` et `board_compat` à `false` (comme identity).

## B2. Workflows demandés (réutilisables, `on: workflow_call`)
| Workflow / job | Commande(s) (depuis `services/`) | Bloquant | Artefact |
|---|---|---|---|
| `board-service.yml` / `board-build (verify)` | `./mvnw -B -ntp -pl board-service -am verify` (unitaires, ArchUnit, IT Testcontainers MariaDB + WireMock, JaCoCo A12) | oui | `board-test-reports` |
| `board-service.yml` / `board-test-report` | rapporteur JUnit épinglé (seul job avec `checks: write`, pas sur les PR de fork) | non | — |
| `board-service.yml` / `board-quality (Spotless, Checkstyle, Nullness, OpenRewrite)` | `./mvnw -B -ntp -pl board-service -am clean -Pquality verify -DskipTests -DskipITs` puis `./mvnw -B -ntp -pl board-service rewrite:dryRun` (échec si `target/rewrite/rewrite.patch` non vide) | oui | `board-quality-reports` |
| `board-service.yml` / `board-sonar` | comme `identity-sonar` (`-pl board-service`, clé de projet `taskora-board-service`) ; si `SONAR_TOKEN` + `SONAR_HOST_URL` | oui si actif | — |
| `board-service.yml` / `board-image (build, Trivy)` | `docker build -f services/board-service/Dockerfile services/` puis Trivy **identique** au job `identity-image` (même digest, mêmes options `--severity HIGH,CRITICAL --ignore-unfixed --pkg-types os,library --exit-code 1`, `.trivyignore` lu dans `services/board-service/`) ; pas de push | oui | `board-image-trivy` |
| `board-security.yml` / `board-security` | `./mvnw -B -ntp -pl board-service -am -Psecurity-scan verify -DskipTests -DskipITs -DnvdApiKeyEnvironmentVariable=NVD_API_KEY` ; CVSS ≥ 7 bloquant ; SARIF → onglet Security | oui | `board-dependency-check` |
| `board-compat.yml` / `board-compat` | stack compose complète (§B3) puis `./mvnw -B -ntp -pl board-service verify -Pcompat -Dcompat.symfony.url=http://127.0.0.1:8081 -Dcompat.board.url=http://127.0.0.1:8083 -Dcompat.web.url=http://127.0.0.1:8080` (miroir Symfony ↔ board-service sur la **même base**, matrice d'accès SC-BOARD-021, écritures croisées SC-BOARD-023, claim croisé SC-BOARD-030, puis **test de routage** SC-BOARD-022 : le job commute `BOARD_T1_UPSTREAM` `api:80` → `board:8080` → `api:80` par `docker compose up -d web` et vérifie la table route → amont avec le marqueur `X-Taskora-Backend`) | oui | `board-compat-reports`, `board-compat-compose-logs` |
| `backend.yml` / `backend-phpunit` (existant) | inchangé ; couvre désormais `BoardAccess` en 404 (U8-a), `/internal/notifications`, migration `internal_event_receipt` (`doctrine:migrations:migrate` puis `doctrine:schema:validate`) | oui | `backend-phpunit-junit` |
| `frontend.yml` / `frontend-e2e-board (symfony\|board)` | à définir avec FrontPierre : matrice `BOARD_T1_UPSTREAM` = `api:80` / `board:8080`, `--grep @board`, même gabarit que `frontend-e2e-identity` | oui | `frontend-e2e-board-<backend>`, `frontend-compose-logs-board-<backend>` |
- `ci-gate` : ajouter `board-service`, `board-security`, `board-compat` à `needs` (même règle : `success` ou `skipped`).
- Permissions des appels : `board-service` → `contents: read`, `actions: read`, `checks: write` (test-report seul) ; `board-security` → `contents: read`, `actions: read`, `security-events: write` ; `board-compat` → `contents: read`. Secrets transmis explicitement : `SONAR_TOKEN` → `board-service`, `NVD_API_KEY` → `board-security`.
- Concurrence : groupe à nom fixe `board-security-<ref>` pour les runs autonomes (pas `github.workflow`).
- Alternative acceptée : généraliser `identity-security.yml` en un workflow paramétré par module (`inputs.module`) appelé deux fois ; noms d'artefacts distincts obligatoires.

### Ce que lance `verify` (board-service)
- Surefire `*Test` (unitaires, ArchUnit, MockMvc), Failsafe `*IT` (Testcontainers `mariadb:11.8` avec le **schéma `taskora` créé par les migrations Doctrine de `backend/migrations`**, voir B4 ; WireMock pour Symfony).
- Tag JUnit `compat` exclu par défaut, inclus par `-Pcompat`.
- JaCoCo : lignes ≥ 90 %, branches ≥ 80 % sur `com.taskora.board.domain..` et `..application..` ; lignes ≥ 80 % sur le module.
- Tag JUnit `concurrency` (IT de concurrence, 20–100 répétitions) **inclus** dans `verify` ; durée attendue < 10 min. Si le job dépasse 20 min, Manuel le signale à BackAli (pas de sortie silencieuse du tag).

## B3. Stack pour `board-compat` (et développement local)
À ajouter **sans casser** la stack actuelle ni le profil `identity` :
1. Service `board` (profil `board`) :
   - build `services/board-service/Dockerfile`, contexte `services/` ; multi-étapes `maven:3.10.2-eclipse-temurin-25` → `eclipse-temurin:25-jre` (digests épinglés comme identity) ; utilisateur non root (uid 10001) ; `-XX:MaxRAMPercentage=60` ; `mem_limit: 1024m` (I-ADR-11 : mesure SC-IMPORT-050), `pids_limit: 256` ;
   - `healthcheck` `http://localhost:8091/actuator/health` ; réseau `backend` seulement ; port publié **uniquement** par `docker-compose.board-dev.yml` (`127.0.0.1:8083:8080`) ; 8091 jamais publié ;
   - volume `jwt_keys:/run/taskora/jwt:ro` mais **seul `public.pem` est lu** (`JWT_PUBLIC_KEY_PATH`) ; **aucune** variable `JWT_PASSPHRASE` ni `JWT_PRIVATE_KEY_PATH` dans son environnement (vérifié par un test de configuration et par BackReviewer) ;
   - `depends_on` : `api` sain (clés et migrations), `database` sain, `db-init` terminé avec succès ;
   - environnement : `BOARD_DB_URL=jdbc:mariadb://database:3306/taskora`, `BOARD_DB_USER=board`, `BOARD_DB_PASSWORD=${BOARD_DB_PASSWORD}`, `JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem`, `SYMFONY_INTERNAL_URL=http://api:80`, `INTERNAL_SECRET_IDENTITY_TO_BOARD=${INTERNAL_SECRET_IDENTITY_TO_BOARD}`, `INTERNAL_SECRET_BOARD_TO_SYMFONY=${INTERNAL_SECRET_BOARD_TO_SYMFONY}` (**jamais** `INTERNAL_API_SECRET`, U12), `LEGACY_ZONE=Europe/Paris`, `BOARD_ROUTING_MARKER=${BOARD_ROUTING_MARKER:-off}`, `BOARD_PURGE_ENABLED=off`.
2. Base (`docker/mariadb/initdb.d/10-taskora-init.sh` et `db-init`) : schéma `board` et compte `board` avec **exactement** les droits de board-migration.md §3 (`REVOKE ALL` puis `GRANT`, droits sur `taskora.*` seulement quand les tables existent), variable `BOARD_DB_PASSWORD` (obligatoire si le profil `board` est actif). Le droit T4 (`INSERT` sur `attachment`) n'est accordé que si `BOARD_GRANT_COMMENT_FILES=on` (défaut `off`).
3. nginx (`frontend/nginx.conf`, gabarit `envsubst`) : `BOARD_T1_UPSTREAM` … `BOARD_T5_UPSTREAM` (défaut `api:80`), emplacements par expression régulière de board-migration.md §5.2, déclarés **avant** `location /api/` et après les emplacements d'identité ; `proxy_pass` par variable comme `IDENTITY_UPSTREAM` ; les routes « toujours Symfony » ne doivent être capturées par aucune expression (test de routage dans `board-compat`). Corps : limite actuelle de `/api/` inchangée (105 Mo).
4. Symfony (`api`) : ajouter `INTERNAL_SECRET_BOARD_TO_SYMFONY=${INTERNAL_SECRET_BOARD_TO_SYMFONY}` (U12) à côté de l'existant `INTERNAL_API_SECRET` (identity → Symfony, conservé) ; pour T5 : `TRASH_PURGE_ENABLED` (défaut `on`) lu par `docker/entrypoint.sh`.
5. identity : nouvelles variables `INVITATION_CLAIM_URL` (défaut `${SYMFONY_INTERNAL_URL}`) et `INVITATION_CLAIM_SECRET` (défaut `${INTERNAL_API_SECRET}`) ; après la bascule de T1 : `http://board:8080` et `${INTERNAL_SECRET_IDENTITY_TO_BOARD}`, commutés ensemble.
5 bis. **Secrets internes par appelant (U12)** : trois secrets **distincts**, générés éphémères en CI et en recette (`openssl rand -hex 32` chacun, masqués, jamais égaux : le job échoue si deux valeurs coïncident) : `INTERNAL_API_SECRET` (identity → Symfony), `INTERNAL_SECRET_IDENTITY_TO_BOARD` (identity → board), `INTERNAL_SECRET_BOARD_TO_SYMFONY` (board → Symfony). Chaque conteneur ne reçoit que les siens (B-ADR-5 §6) : `board` = les deux derniers ; `api` = le premier et le troisième ; `identity` = les deux premiers. `backend-phpunit` : valeurs factices distinctes dans `backend/.env.test` et `unset` des deux variables réelles, comme aujourd'hui.
6. `.env.example` : `BOARD_DB_PASSWORD`, `BOARD_PORT`, `BOARD_T1_UPSTREAM`…`BOARD_T5_UPSTREAM`, `BOARD_ROUTING_MARKER`, `INVITATION_CLAIM_URL`, `INVITATION_CLAIM_SECRET`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `BOARD_GRANT_COMMENT_FILES`, valeurs factices **différentes**.
7. Dans `board-compat` : projet compose dédié (`-p taskora-ci-board`), secrets `openssl rand` masqués, `BOARD_ROUTING_MARKER=on`, `down -v` toujours ; contrôle de fuite des journaux (jeton `eyJ….eyJ…`, les trois secrets internes, `BOARD_DB_PASSWORD`, motif d'e-mail `@exemple.test` dans les lignes `INFO` de `board`) avant publication.

### Mesure des faits (U11)
`docs/architecture/board-facts.sql` n'est **jamais** exécuté par la CI ni sur une stack de CI : Manuel le lance à la main sur la base de travail, uniquement avec l'accord explicite de l'utilisateur au moment de l'exécution, après la démo client, avant RB0 de T1 puis avant T2 (board-migration.md §1.3).

## B4. Schéma `taskora` dans les tests d'intégration
Les IT de board-service créent le schéma `taskora` **avec les migrations Doctrine réelles** (spec §9.1), pas avec un script réécrit. Mécanisme demandé (à valider par Manuel) : un fichier `services/board-service/src/test/resources/schema/taskora-schema.sql` **généré** par un job ou une commande documentée (`docker compose run --rm --no-deps api php bin/console doctrine:migrations:migrate -n` sur une base vide, puis `mariadb-dump --no-data --skip-comments taskora`) et **contrôlé en CI** : le job `board-build` régénère le fichier et échoue si `git diff --exit-code` n'est pas vide (dérive entre Doctrine et le fichier). Alternative : conteneur Symfony dans Testcontainers (plus lent). Réponse de Manuel attendue avant l'étape 1 de l'ordre de travail.

## B5. Seuils
Mêmes seuils que §5 (identity), plus : 0 test `@Disabled` ou tag exclu non justifié ; Trivy HIGH/CRITICAL corrigeables = 0 ; `board-compat` : 0 différence hors divergences listées dans le code (`INTENTIONAL_DIVERGENCES`).

## B6. Réponse de Manuel

### Réponse à B4 (Manuel, 27/11/2026) : **accepté**, fichier généré et contrôlé en CI
Choix : le fichier SQL généré (proposition de BackAli). Le conteneur Symfony dans Testcontainers est écarté : il faudrait construire l'image PHP à chaque `verify` (plusieurs minutes), alors que le fichier généré donne le même schéma, octet pour octet.

**1. Fichier** : `services/board-service/src/test/resources/schema/taskora-schema.sql` (sur le classpath de test).
- Propriétaire : **BackTesteur**. Il le génère avec la commande ci-dessous et le commite avec les tests de l'étape 1.
- Le fichier est dans `src/test/**`, donc protégé contre les Codeurs par le hook `protect-tests.sh`.
- Contenu (structure seule, aucune donnée) :
  - un en-tête qui donne le nombre de migrations et la dernière appliquée ;
  - `SET NAMES utf8mb4`, puis `SET FOREIGN_KEY_CHECKS = 0` ;
  - `CREATE DATABASE IF NOT EXISTS taskora` (utf8mb4_unicode_ci), puis `USE taskora` ;
  - un `DROP TABLE IF EXISTS` et un `CREATE TABLE` par table : les 18 tables Doctrine et `doctrine_migration_versions` (sans ses lignes) ;
  - `SET FOREIGN_KEY_CHECKS = 1` à la fin.
- Normalisation pour un résultat déterministe :
  - aucun commentaire conditionnel `/*!…*/` ni `/*M!…*/` (ScriptUtils les supprimerait sans les exécuter, ce qui casserait les clés étrangères) ;
  - aucun `AUTO_INCREMENT=N`, aucune date.
- Le fichier se charge à l'identique par le client `mariadb`, par `/docker-entrypoint-initdb.d` ou par `ScriptUtils` (`withInitScript`).

**2. Production** : `docker/mariadb/tools/taskora-schema.sh` (Manuel). Commande depuis la racine du dépôt :
```
docker/mariadb/tools/taskora-schema.sh            # écrit le fichier ci-dessus
docker/mariadb/tools/taskora-schema.sh --check    # contrôle : code 1 et diff unifié si le fichier a dérivé
docker/mariadb/tools/taskora-schema.sh --output <chemin>   # autre destination (essais)
```
- Étapes du script :
  1. Il construit l'image Symfony depuis `backend/` (cache Docker). Variante : `TASKORA_SCHEMA_API_IMAGE=<image>` réutilise une image déjà construite ; `backend/migrations` y est alors monté en lecture seule.
  2. Il démarre MariaDB jetable : réseau Docker `--internal` et conteneur `taskora-schema-*`. L'image est lue dans le service `database` de `docker-compose.yml` (même digest), avec `--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci`. Les mots de passe sont éphémères et ne sont jamais affichés.
  3. Il lance `php bin/console doctrine:migrations:migrate -n` (`APP_ENV=prod`, sans l'entrypoint : pas de clés JWT, pas de purge).
  4. Il vérifie que le nombre de migrations appliquées est égal au nombre de fichiers `Version*.php`.
  5. Il exporte avec `mariadb-dump --no-data`, puis normalise le résultat.
  6. Il supprime toujours le conteneur et le réseau, même en cas d'échec.
- Différence avec la commande proposée en B4 : le script ne passe **pas** par `docker compose`. Il ne peut donc ni viser ni modifier les stacks `taskora` ou `taskora-e2e`.
- Prérequis : `docker`, `openssl`, `git`.
- Durée mesurée le 27/11/2026 : environ 13 s avec le cache de l'image (12 migrations, dernière `Version20261125165023`).
- Déterminisme vérifié : deux générations successives donnent un fichier identique (`--check` à 0). Une ligne ajoutée au fichier fait échouer `--check` (code 1).

**3. Contrôle en CI** (mis en place avec §6.2) :
- Dans `board-service.yml`, le job `board-build` lance d'abord `docker/mariadb/tools/taskora-schema.sh --check`, puis `verify`. Le job échoue si le fichier ne correspond plus aux migrations Doctrine.
- La zone `board_service` de `changes` (§B1) est étendue à `^backend/migrations/` et `^docker/mariadb/` : une migration Doctrine relance le contrôle.
- **Conséquence pour l'ordre de travail** : la migration `internal_event_receipt` (§4.2, BackCodeur) fera dériver le fichier. BackCodeur ne peut pas écrire dans `src/test/**`. BackTesteur régénère donc le fichier (une commande, commit `test(board): schéma taskora régénéré`) après le commit de BackCodeur. BackReviewer vérifie que le diff du fichier ne contient que la nouvelle table. Si BackAli préfère que ce fichier échappe à la règle des tests (il est entièrement déterminé et contrôlé par la CI), c'est à lui de trancher.

**4. Chargement recommandé dans les IT** (vérifié à la main le 27/11/2026, avec le fichier généré et le script d'init de la branche ; **corrigé le 27/11/2026** d'après BackTesteur, voir « Correctifs » ci-dessous) :
- Conteneur : `MariaDBContainer` sur l'image `mariadb@sha256:e1d5495f445654134f226f55a41ce0da227116f6f27f283101f405c794d841fc` (**digest seul**, même digest que compose : Testcontainers refuse la forme « étiquette + digest » `mariadb:11.8@sha256:…`), commande `--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci`.
- Deux fichiers copiés dans `/docker-entrypoint-initdb.d/`, exécutés par l'entrypoint en root et dans l'ordre alphabétique :
  - `05-taskora-schema.sql` : `MountableFile.forClasspathResource("schema/taskora-schema.sql")` ;
  - `10-taskora-init.sh` : `MountableFile.forHostPath("../../docker/mariadb/initdb.d/10-taskora-init.sh", 0755)`. Le chemin est relatif au module : Failsafe s'exécute dans `services/board-service`.
- Variables d'environnement du conteneur :
  - `MARIADB_DATABASE=taskora` ;
  - `MARIADB_USER=taskora` et `MARIADB_PASSWORD` (valeur aléatoire) : le compte applicatif reçoit les droits sur `taskora_test`, comme dans compose ;
  - `MARIADB_ROOT_PASSWORD` (le script l'exige ; à fixer par `withEnv` si la version de Testcontainers ne le positionne pas) ;
  - `IDENTITY_DB_PASSWORD` et `BOARD_DB_PASSWORD` : valeurs aléatoires générées par le test ;
  - `BOARD_GRANT_COMMENT_FILES` : facultatif, défaut `off`.
- Résultat : le **vrai** compte `board`, avec exactement les droits de board-migration.md §3, créé par le **vrai** script d'init. `BoardDbPrivilegesIT` éprouve donc le script livré et non une copie.
- Ce qui a été constaté sous le compte `board` :
  - 16 tables visibles dans `taskora`, 54 droits de table, `SELECT` par colonne sur `user` (`avatar_color, created_at, email, id, name`) ;
  - `ALTER TABLE card` → 1142, `SELECT password` → 1143, `INSERT` dans `notification` → 1142 ;
  - `CREATE TABLE` dans `board` accepté, mais `DROP TABLE` dans `board` → 1142, car §3 n'accorde pas `DROP`. Flyway `clean` est donc impossible (garder `cleanDisabled`) ; les IT ne doivent pas compter sur un `DROP` sous ce compte.
- Variante plus légère : `withInitScript("schema/taskora-schema.sql")`. Le compte `board` doit alors être créé par le test, et ce n'est plus le script livré qui est vérifié.

**Correctifs du 27/11/2026** (retour de BackTesteur, étape 1) :
- Sans `MARIADB_USER`, le script d'init échouait : `GRANT ALL PRIVILEGES ON taskora_test.* TO 'taskora'@'%'` → erreur 1133 (compte inexistant), et le conteneur ne démarrait pas. Les IT fixent `MARIADB_USER=taskora` (`BoardDatabase`), ce qui suffit.
- Le script est en outre rendu robuste : `10-taskora-init.sh` vérifie d'abord que `<MARIADB_USER>@%` existe (`mysql.user`) ; s'il est absent, il crée quand même `taskora_test`, saute seulement ce `GRANT` et l'écrit dans sa sortie (« compte taskora@% absent… »). Rien ne change quand le compte existe (compose, `db-init`, IT).
- Vérifié sur MariaDB jetable (même digest, réseau `none`, aucun port, secrets éphémères non affichés, conteneurs supprimés), fichier de schéma en `05-` et script en `10-` dans `/docker-entrypoint-initdb.d/` :
  - sans `MARIADB_USER` : init OK, 54 droits de table `board` sur `taskora`, 5 colonnes sur `user`, aucun droit sur `taskora_test` ;
  - avec `MARIADB_USER=taskora` : init OK, mêmes droits `board`, droits de `taskora` sur `taskora_test` présents.
- Image : `mariadb@sha256:e1d5…` (digest seul) dans les IT et pour le pré-tirage du job `board-build`.

### Workflows board-service (§B2, réalisé le 27/11/2026, étape 4 de l'ordre de travail)
Statut : **accepté** ; tests rouges jusqu'à l'étape 2 (BackCodeur), comme prévu (aucun `continue-on-error`, aucune exclusion).
- `ci.yml` : zones `board_service` (§B1 + `backend/migrations/` et `docker/mariadb/`, §B6), `board_security`, `board_compat` ; `backend` + `docs/contracts/openapi/symfony.internal.yaml` ; `frontend` + `services/board-service/`. Sur push `main` : `board_security` et `board_compat` à `false`. Appels `board-service` (`SONAR_TOKEN`), `board-security` (`NVD_API_KEY`), `board-compat` (aucun secret), permissions de §B2 ; ajoutés aux `needs` de `ci-gate`.
- `board-service.yml` :
  - `board-build (verify)` : `docker/mariadb/tools/taskora-schema.sh --check` (dérive du schéma `taskora` → échec et diff), pré-tirage `mariadb@sha256:e1d5…`, puis `./mvnw -B -ntp -pl board-service -am verify` (tag `concurrency` inclus, `compat` exclu) ; artefact `board-test-reports` ;
  - `board-test-report` (JUnit dans l'onglet Checks, seul job avec `checks: write`, pas sur les PR de fork) ;
  - `board-quality (Spotless, Checkstyle, Nullness, OpenRewrite)` : `clean -Pquality verify -DskipTests -DskipITs`, puis `rewrite:dryRun` (patch non vide → échec) ; artefact `board-quality-reports` ;
  - `board-sonar` : PR, si `SONAR_TOKEN` + `SONAR_HOST_URL` ; clé de projet = variable `SONAR_BOARD_PROJECT_KEY`, sinon `taskora-board-service` ; `SONAR_ORGANIZATION` partagée avec identity ;
  - `board-image (build, Trivy)` : `docker build -f services/board-service/Dockerfile services/` puis Trivy identique à `identity-image` (même digest, mêmes options, `services/board-service/.trivyignore` s'il existe) ; artefact `board-image-trivy`. Rouge tant que le `Dockerfile` n'existe pas (étape 2).
- `board-security.yml` : `board-security` (`-Psecurity-scan verify -DskipTests -DskipITs -DnvdApiKeyEnvironmentVariable=NVD_API_KEY`, CVSS ≥ 7 bloquant, échec explicite sans `NVD_API_KEY`, SARIF catégorie `owasp-dependency-check-board`) ; autonome le lundi 05:30 UTC et manuel ; concurrence `board-security-<ref>` ; artefact `board-dependency-check`.
- `board-compat.yml` : stack `-p taskora-ci-board`, profil `board` + `docker-compose.board-dev.yml`, tous les ports sur `127.0.0.1`, `BOARD_ROUTING_MARKER=on` ; neuf secrets éphémères (`openssl rand -hex 32`, masqués, échec si deux coïncident) dont les trois secrets internes U12, exportés dans l'environnement du job (lus par les tests compat) ; puis :
  1. `verify -Pcompat` contre 8081 / 8083 / 8080 avec T1 sur Symfony (miroir, matrice d'accès, écritures et claim croisés, routage) ;
  2. bascule `BOARD_T1_UPSTREAM=board:8080` par `up -d --no-build --no-deps web`, `RoutingCompatTest` seul (`-Dcompat.board.t1=board`) ;
  3. retour `api:80`, `RoutingCompatTest` seul (`-Dcompat.board.t1=api`) ; suffixes de rapport distincts ;
  4. contrôle de fuite **toujours exécuté et bloquant** (neuf secrets, jeton `eyJ….eyJ…`, `@exemple.test` dans une ligne `INFO` de `board`), journaux publiés seulement en cas d'échec et s'ils sont propres (`board-compat-compose-logs`) ; rapports `board-compat-reports` ; `down -v --remove-orphans` toujours.
  - Écart : `identity` n'est pas démarré (aucun test compat de board ne passe par lui ; `identity-compat` le couvre).
- `backend.yml` / `backend-phpunit` : inchangé, sauf `unset INTERNAL_SECRET_BOARD_TO_SYMFONY` à côté de `unset INTERNAL_API_SECRET` (§B3.5 bis : compose définit la variable, vide en CI, ce qui masquerait la valeur factice de `backend/.env.test`).
- `frontend-e2e-board` : en attente de FrontPierre (§6.3 de l'ordre de travail).
- Vérifications : `actionlint` (1.7.12, digest du README) sans erreur ; `docker compose config -q` (env-file vide, `-p taskora-ci-board`) sans profil, `board`, `identity`+`board` ; `taskora-schema.sh --check` à 0 (12 migrations, ~15 s) ; build Maven `-pl board-service -am verify -DskipTests -DskipITs -Djacoco.skip=true` dans `eclipse-temurin:25-jdk` (dépôt Maven jetable) : compilation principale et de test OK.

### Stack board-service (§B3, réalisé le 27/11/2026, étape 0 de l'ordre de travail)
- `docker-compose.yml` :
  - service `board` (profil `board`) conforme à B3.1 : build `services/` + `board-service/Dockerfile` (à écrire par BackCodeur), uid 10001, `read_only`, `cap_drop: ALL`, `no-new-privileges`, `mem_limit: 1024m` et tas à 60 % (768m et 75 % à la livraison du 27/11 ; I-ADR-11), `pids_limit: 256`, healthcheck 8091, réseau `backend` seul ;
  - variables de `board` : `jwt_keys` en lecture seule avec `JWT_PUBLIC_KEY_PATH` seul ; les deux secrets internes de board (jamais `INTERNAL_API_SECRET`) ; `BOARD_ROUTING_MARKER` (défaut `off`) ; `BOARD_PURGE_ENABLED=off` ;
  - `depends_on` de `board` : `database` sain, `api` sain, `db-init` terminé ;
  - `db-init` : profils `identity` **et** `board` ;
  - `database` et `db-init` reçoivent `BOARD_DB_PASSWORD` et `BOARD_GRANT_COMMENT_FILES` ;
  - `api` reçoit `INTERNAL_SECRET_BOARD_TO_SYMFONY` ;
  - `identity` reçoit `INVITATION_CLAIM_URL` (défaut `http://api:80`) et `INVITATION_CLAIM_SECRET` (défaut : la valeur de `INTERNAL_API_SECRET`) ;
  - `web` reçoit `BOARD_T1_UPSTREAM` … `BOARD_T5_UPSTREAM` (défaut `api:80`).
  - `BOARD_DB_PASSWORD` vide : le compte `board` n'est ni créé ni modifié (message de l'init). La stack sans profil n'est donc pas cassée, et board-service ne peut pas se connecter.
- `docker-compose.board-dev.yml` : publie `127.0.0.1:8083:8080`, variables `BOARD_BIND` et `BOARD_PORT`. Le port 8091 n'est jamais publié.
- `docker/mariadb/initdb.d/10-taskora-init.sh` : schéma `board` et compte `board` selon board-migration.md §3 :
  - `REVOKE ALL`, puis les `GRANT` exacts ;
  - droits sur `taskora` seulement quand les 16 tables existent ;
  - `INSERT` sur `attachment` seulement si `BOARD_GRANT_COMMENT_FILES=on` ; un retour à `off` retire ce droit à l'exécution suivante (vérifié) ;
  - script idempotent.
- `frontend/nginx.conf` : une `location ~` par tranche, déclarée avant `location /api/`. Chaque alternative reprend une expression de board-migration.md §5.2. Les blocs reprennent les en-têtes et délais de `/api/` ; la limite de corps du serveur (105 Mo) est inchangée. `frontend/Dockerfile` : valeurs par défaut `api:80` des cinq variables (sans elles, envsubst laisserait `${BOARD_Tn_UPSTREAM}` dans la configuration).
- `.env.example` : variables du §B3.6, avec des valeurs factices distinctes. `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` sont laissées vides (valeurs par défaut avant la bascule).
- Hors de l'étape 0 : `TRASH_PURGE_ENABLED` (T5) et les workflows (§6.2, après le commit des tests de l'étape 1).
- Vérifications du 27/11/2026 :
  - `docker compose config -q` sans profil et avec `identity`, `board`, `identity+board+quality` (fichiers `-identity-dev` et `-board-dev` compris) ;
  - `nginx -t` sur le gabarit (image `nginx` de `frontend/Dockerfile`) ;
  - **table de routage** : 55 chemins, faux amonts `api`/`board` sur un réseau interne jetable. Le jeu couvre chaque expression de T1 à T5 et les routes « toujours Symfony » (pièces jointes, `trello-files`, imports, notifications, push, auth, `/api/me`, health) ; un corps de 70 Ko passe sur `/api/boards`. Résultat : 0 erreur, que tout aille vers Symfony, que tout aille vers board ou que seule T1 soit basculée ;
  - stack jetable `-p taskora-board` (ports 127.0.0.1 libres, secrets éphémères) : `database` et `api` sains, puis `db-init` → « OK (schéma board, compte board…) », 54 droits de table et 5 colonnes sur `user`. Stack supprimée ensuite (`down -v --rmi local`).

### Mesure des faits (U11) : commande prête, **non exécutée**
À lancer par Manuel seulement, avec l'accord explicite de l'utilisateur donné au moment même, après la démo client et avant RB0 de T1 :
```
docker exec -i taskora-database-1 sh -c 'MYSQL_PWD="$MARIADB_PASSWORD" exec mariadb --batch -u "$MARIADB_USER" "$MARIADB_DATABASE"' \
  < docs/architecture/board-facts.sql > "$TMPDIR/board-facts.tsv"
```
- Le compte applicatif et son mot de passe sont lus dans l'environnement du conteneur ; ils ne sont jamais affichés.
- La session est en lecture seule (en tête du fichier SQL) et ne renvoie que des agrégats.
- Les nombres sont ensuite recopiés dans board-migration.md §1.4, puis le `.tsv` est supprimé.

## B7. Avenant U14 : adresse fixe du claim (BackAli → Manuel)
Le détail exact est dans l'ordre de travail T0–T1, §14.5, point 4. Résumé des changements de `board-compat` :
- **Démarrage** :
  - ajouter `--profile identity` à `COMPOSE` ;
  - `IDENTITY_UPSTREAM: identity:8080` ;
  - attendre qu'identity soit `healthy` ;
  - publier `web:8088` sur `127.0.0.1:8088`, par `docker-compose.board-dev.yml` seulement.
- **Contrôle de configuration**, avant le démarrage, sans afficher de valeur :
  - `config --hash identity` identique pour `BOARD_T1_UPSTREAM` = `api:80` et `board:8080` ;
  - `INVITATION_CLAIM_URL` d'identity = `http://web:8088` ;
  - empreintes du secret par défaut : `INTERNAL_SECRET_IDENTITY_TO_BOARD`, ou `INTERNAL_API_SECRET` si la première est vide ;
  - `api` reçoit `INTERNAL_SECRET_IDENTITY_TO_BOARD` ;
  - 8088 non publié par `docker-compose.yml` seul.
- **Passes** :
  - toutes les passes reçoivent `-Dcompat.claim.url=http://127.0.0.1:8088` ;
  - les passes 2 et 3 lancent `RoutingCompatTest,ClaimFixedAddressCompatTest` et commutent `web` seul ;
  - après chaque commutation, le gabarit rendu de `web` contient `board:8080` 2 fois ou 0.
- **identity jamais redémarré** : `Id`, `State.StartedAt` et `RestartCount` d'identity sont égaux après le démarrage, la passe 2 et la passe 3, avec `RestartCount` = 0 ; sinon le job échoue.
- **Artefacts** : ceux d'aujourd'hui, plus les journaux d'identity dans `board-compat-compose-logs`.
- **À vérifier sans les modifier** : `identity-compat` et `frontend` (e2e) doivent rester verts. Leur `web` démarre, et sans `INTERNAL_SECRET_IDENTITY_TO_BOARD` identity envoie `INTERNAL_API_SECRET`, qu'accepte Symfony.

## B8. Tranche T2 (BackAli → Manuel, 02/12/2026)
Références : ordre de travail `docs/specs/phase-3-board-workorder-t2.md` §6.1 ; contrat `board-service.yaml` (T2 détaillée) ; routage T2 de board-migration.md §5.2.
1. **`board-compat`, passes T2** (la passe 1 reste la première) :
   - passe 1 : toutes les classes `compat` (T1 et T2), `BOARD_T1_UPSTREAM` = `BOARD_T2_UPSTREAM` = `api:80` ;
   - passe 2 : `BOARD_T1_UPSTREAM` = `BOARD_T2_UPSTREAM` = `board:8080`, une seule recréation de `web` ; `RoutingCompatTest` (méthodes T1 **et** `#t2Routes`, `#t2NeighboursStaySymfony`) + `ClaimFixedAddressCompatTest` ; gabarit rendu de `web` : `board:8080` présent pour T1 et T2 ;
   - passe 3 : retour de **T2 seule** (`BOARD_T2_UPSTREAM=api:80`, T1 reste sur `board:8080`) ; mêmes classes ; table de routage : T1 → board, T2 → Symfony ;
   - la configuration « T1 sur Symfony, T2 sur board » n'est **jamais** jouée (règle LIFO, ordre de travail §9) ;
   - identity jamais recréé ni redémarré (contrôle `Id`, `StartedAt`, `RestartCount` inchangé après chaque passe, comme U14).
   - Propriété `-Dcompat.t2.enabled=true` transmise aux trois passes (les tests T2 l'exigent pour jouer les routes T2).
2. **`frontend-e2e-board`** : rappel de la demande `docs/ci/requests/frontend.md` (FrontPierre). **Requis par `ci-gate` avant la validation de T2.** Matrice C0 (`T1=api:80`, `T2=api:80`), C1 (`T1=board:8080`, `T2=api:80`), C2 (`T1=board:8080`, `T2=board:8080`), `--grep @board`, amont vérifié par le marqueur `X-Taskora-Backend`.
3. **Durée** : les IT de concurrence T2 (`@Tag("concurrency")`, 20 à 100 répétitions) restent dans `board-build (verify)`. Si le job dépasse 20 min, le signaler à BackAli (pas de retrait silencieux du tag).
4. **Sonar sur les poussées vers `main`** : **seulement si l'utilisateur la retient** (déclaration « T1 prête », §2.1 et §7 point 3). Sans cette décision, rien n'est changé.
5. **Commits de tests autorisés** pour le contrôle d'intégrité du BackReviewer (T2) : ceux de l'étape 1 (`test(board): tranche T2…`, `test(backend): miniature interne (T2)`), plus l'adaptation de `NginxClaimListenerStaticTest` du lot N2 (§6.2), qui ne peut que **durcir** le test. Les SHA sont consignés dans le rapport de recette de T2.
6. **Précisions après l'étape 1 (lot D)** :
   - passes 1 et 2 : `-Dcompat.t2.enabled=true` (obligatoire : sans elle, les classes `compat` de T2 sont ignorées ; le job doit échouer si le rapport Surefire de `board-compat` ne contient pas `T2MirrorCompatibilityTest`) ;
   - passe 3 : `-Dcompat.t2.enabled=true -Dcompat.board.t2=api` (sinon `compat.board.t2` reprend `compat.board.t1`) ; passe 2 : `-Dcompat.board.t2=board` ;
   - `-Dcompat.board.verify.command='docker compose -p taskora-ci-board run --rm --no-deps board --board.verify=check'` (code de sortie 0 exigé par `CrossWritesCompatTest` avant et après les écritures croisées).
7. **Après la revue T2 boucle 1 (B5)** — `board-compat.yml` ne contient encore **aucune** passe T2 (à faire par Manuel) :
   - `BOARD_T2_UPSTREAM` dans le gabarit nginx et la commutation ; gabarit rendu de `web` : `board:8080` **3 fois** en passe 2 (T1 ×2 dont le claim, T2 ×1), **2 fois** en passe 3 ;
   - `verify` : la commande du point 6 est **fausse** (`check` exige `--board.verify.baseline-file`) ; faire une passe `--board.verify=baseline --board.verify.baseline-file=/baseline/board.json` sur un volume partagé avant les tests, puis `-Dcompat.board.verify.command='docker compose -p taskora-ci-board run --rm --no-deps -v <volume>:/baseline board --board.verify=check --board.verify.baseline-file=/baseline/board.json'` ;
   - échec du job si le rapport de la passe 1 ne contient pas `T2MirrorCompatibilityTest` (garde contre l'oubli de `-Dcompat.t2.enabled=true`).
   - code de sortie de `verify` dans les écritures croisées : 0, ou 2 **seulement** si les compteurs en hausse sont V1/V2 (positions écrites par Symfony sans verrou, B-ADR-14 point 15) ; V3 à V8 sans hausse.

### Réponse de Manuel à B8 (03/12/2026, branche `feat/board-t2-ci`, non poussée)
Statut : points 1, 2, 6 et 7 **implémentés** ; point 3 inchangé (tag `concurrency` toujours dans `board-build`) ; point 4 non fait (pas de décision de l'utilisateur).
- **`board-compat.yml`** :
  - état initial de `verify` sur un dossier de `RUNNER_TEMP` lié en `/baseline`, suivi d'un `check` immédiat (code 0 exigé) ; la commande `check` est passée à la passe 1 par `-Dcompat.board.verify.command` (avec `-f` et `--profile` explicites, car elle est lancée depuis le module) ;
  - passes (T1, T2) : 1 (api, api), 2 (board, board), 3 (board, api), 4 (api, api, retour de T1 conservé de U14) ; `board:8080` dans le gabarit rendu : 0, 3, 2, 0 ; `-Dcompat.t2.enabled=true` partout ;
  - gardes : après la passe 1, `T2MirrorCompatibilityTest` présent avec des tests exécutés et **0 test ignoré** dans tout le miroir ; après les passes 2 à 4, 0 test ignoré dans `RoutingCompatTest` ;
  - contrôles conservés : configuration U14 (variante `BOARD_T2_UPSTREAM` ajoutée à l'empreinte d'identity), identity jamais redémarré (après chaque passe), `AUTO_INCREMENT` d'identity, contrôle de fuite, `down -v`.
- **`frontend.yml` / `frontend-e2e-board`** (requis par `ci-gate` via l'appel `frontend`) : une seule stack (`-p taskora-ci-e2e-board`), commutée **C1 → C2 → C0** par `web` seul (hypothèse du workorder T2 §8). À chaque configuration : gabarit rendu, marqueur sur `/api/boards` (T1), `/api/cards/999999` (T2) et `/api/notifications` (toujours Symfony) avec un compte de sonde éphémère, identity inchangé, `playwright test --grep @board`. Échec si aucun test `@board` n'est listé, ou si aucun n'est exécuté dans une configuration. Artefacts : `frontend-e2e-board` (un dossier par configuration), `frontend-compose-logs-board` (échec).
- **Variables offertes aux specs `@board`** (à reprendre par FrontPierre) : `E2E_BOARD_CONFIG` (`C1`, `C2`, `C0`), `E2E_BOARD_BACKEND` (amont de T1 : `board` ou `symfony`), `E2E_BOARD_T2_BACKEND` (amont de T2 : idem), `E2E_BOARD_STATE_DIR` (dossier conservé d'une configuration à l'autre, jamais publié ; pour SC-BOARD-023), `E2E_BASE_URL`, `E2E_BACKEND`.
- **Rejeu local** (03/12/2026, étapes `run` extraites des workflows, ports `127.0.0.1` décalés, env-file vide, piles `-p taskora-t2-ci` et `-p taskora-t2-ci-e2e` supprimées avec volumes et images) :
  - `board-compat` : **vert**. Passe 1 : 259 tests, 0 échec, 0 ignoré (`T2MirrorCompatibilityTest` 6/6), 10 min 40 ; passes 2 à 4 vertes (`RoutingCompatTest` 4/4) ; identity inchangé ; 0 fuite. La garde échoue bien si le rapport T2 est absent, ignoré ou vide.
  - `frontend-e2e-board`, avec les seules specs T1 présentes (18 tests) : contrôles d'amont conformes sur C1, C2, C0 ; **C0 18/18** ; **C1 17/18** (un dépassement du délai de 30 s, poste très chargé : charge moyenne 26) ; **C2 16/18** : un dépassement de délai et **un échec attendu**, SC-BOARD-022 (T1) exige que `/api/boards/{id}/cards` ne soit pas servie par board, ce qui est faux en C2. **Le job restera rouge en C2 tant que FrontTesteur n'a pas rendu ce test dépendant de `E2E_BOARD_T2_BACKEND`.**

## B9. Tranche T3 (BackAli → Manuel, 07/12/2026)
Références : ordre de travail `docs/specs/phase-3-board-workorder-t3.md` §5 ; contrat `board-service.yaml` (T3 détaillée, 10 opérations) ; B-ADR-15 ; routage T3 de board-migration.md §5.2 (déjà présent dans `frontend/nginx.conf` : `$upstream_board_t3`, clé `BOARD_T3_UPSTREAM`, défaut `api:80`). À faire **dès le commit de l'étape 1** (`test(board): tranche T3`). Aucune action sur les piles `taskora` ni `taskora-e2e`.
1. **Routage** : ne rien modifier si `RoutingCompatTest#t3Routes` et `#t3NeighboursStaySymfony` sont verts. Un écart constaté par ces tests est signalé à BackAli avant toute modification de `nginx.conf`.
2. **`board-compat`, passes T3** (la passe 1 reste la première ; commutations par `taskora-upstream set` seulement, contrôle du marqueur `X-Taskora-Backend` après chaque commutation, lot N2) :
   | Passe | T1 | T2 | T3 | Classes | `board:8080` dans le fichier d'amonts rendu (indicatif, à confirmer sur le gabarit) |
   |---|---|---|---|---|---|
   | 1 | `api:80` | `api:80` | `api:80` | toutes les classes `compat` (T1, T2, T3) | 0 |
   | 2 | `board:8080` | `board:8080` | `board:8080` | `RoutingCompatTest`, `ClaimFixedAddressCompatTest` | T1 (dont le claim), T2, T3 |
   | 3 | `board:8080` | `board:8080` | `api:80` (retour de **T3 seule**) | mêmes classes | T1, T2 |
   | 4 | `board:8080` | `api:80` (retour de T2, T3 déjà sur Symfony) | `api:80` | mêmes classes | T1 |
   | 5 | `api:80` | `api:80` | `api:80` (retour de T1, comme aujourd'hui) | mêmes classes | 0 |
   - Propriétés à **toutes** les passes : `-Dcompat.t2.enabled=true -Dcompat.t3.enabled=true` ; amonts : `-Dcompat.board.t1=…`, `-Dcompat.board.t2=…` (comme en B8) et **`-Dcompat.board.t3=board|api`** selon la passe (défaut `api`).
   - Règle LIFO : les configurations « T2 sur Symfony, T3 sur board » et « T1 sur Symfony, T3 sur board » ne sont **jamais** jouées.
   - `verify` : état initial et `check` comme en B8 point 7 (commande passée par `-Dcompat.board.verify.command`) ; code 2 toléré **seulement** pour les compteurs que B-ADR-14 point 15 autorise (V1, V2, `V3.card_seq_behind`) ; pas de V9 (B-ADR-15 point 12).
   - identity jamais recréé ni redémarré (`Id`, `StartedAt`, `RestartCount` comparés après chaque passe) ; contrôle de fuite des journaux et `down -v` inchangés. Ajouter au contrôle de fuite : aucune ligne `INFO` de `board` contenant un contenu de checklist, un nom d'étiquette ou de champ, ou une valeur de champ des tests (les tests T3 emploient des marqueurs `t3-secret-…` dans ces textes ; motif `t3-secret-`).
3. **Garde « tests T3 réellement exécutés »** (rapport Surefire de la passe 1, comme pour T2) : échec du job si l'un de ces rapports est absent, a 0 test exécuté, ou contient un test ignoré : `TEST-com.taskora.board.compat.T3MirrorCompatibilityTest.xml`, `…T3RollbackReadCompatTest.xml`, `…CustomValueCompatTest.xml`. Après les passes 2 à 5 : 0 test ignoré dans `RoutingCompatTest` (les méthodes `#t3Routes`, `#t3NeighboursStaySymfony` exigent `-Dcompat.t3.enabled=true`).
4. **`frontend-e2e-board`** (demande de FrontPierre dans `docs/ci/requests/frontend.md`, rappel) : ajouter **C3** = T1, T2, T3 sur `board:8080`. Matrice C0, C1, C2, C3 ; `--grep @board` sur chaque configuration ; amonts vérifiés par le marqueur, dont une sonde T3 (par exemple `PATCH /api/labels/999999` avec le compte de sonde : 404, marqueur `board` en C3 seulement). Variable offerte aux specs : `E2E_BOARD_T3_BACKEND` (`board` ou `symfony`). **Ordre et détail : ceux de `frontend.md` §10 (FrontPierre, 07/12/2026), qui font foi : C1 → C3 → C2 → C0** dans la pile unique (le retour C3 → C2 joue le volet front de SC-CARD-051 avec `E2E_BOARD_STATE_DIR` ; les retours respectent LIFO). BackAli n'y ajoute rien. Si la durée pose problème, proposer à Paul un découpage, aucune configuration retirée sans accord écrit.
5. **Durée** : les IT de concurrence T3 (`@Tag("concurrency")`, 100 exécutions pour SC-CARD-045 et 049) restent dans `board-build (verify)`. Au-delà de 20 min, le signaler à BackAli (pas de retrait silencieux du tag).
6. **Oracle PHP** : la CI **ne relance pas** PHP ; les tests lisent `services/board-service/src/test/resources/php-oracle/*.json` (versionnés). Aucun job à ajouter. Le script de génération (`php-oracle/generate.sh`) n'est lancé qu'en local par BackTesteur, depuis l'image `api` locale, `--network none`, sans variable d'environnement ni base.
7. **Commits de tests autorisés** pour le contrôle d'intégrité du BackReviewer (T3) — `<sha-test-board-t3>` = dernier commit de la liste A :
   - **A.** les commits de BackTesteur de l'étape 1, dans l'ordre : (a) `test(board): gardes de contrat ouvertes à T3` (seuls fichiers et changements permis : `support/LotDMatrix.java` — `Op#isT2` devient l'appartenance à `T2_OPERATION_IDS` ; `security/AccessMatrixIT.java#matrixCoversContract` — liste attendue étendue aux 10 opérations T3 et titre ; `compat/MirrorScopeTest.java#everyOperationMirrored` et `#everyT2OperationMirroredOrListedAsDivergence` — union avec `T3_MIRRORED_OPERATIONS` (taille 10) et filtre T2 par `T2_OPERATION_IDS`, taille 22 conservée ; `compat/RoutingCompatTest.java#t2NeighboursStaySymfony` — retrait des 9 lignes T3, **déplacées** dans `#t3Routes` qui les exige toutes) ; (b) un ou plusieurs commits `test(board): tranche T3[ (lot …)]` qui n'ajoutent que des classes, des méthodes, des ressources de test (fixture `board-t3.sql`, oracle) et les squelettes `main` ;
   - **B.** tout commit de correction de test **accepté par écrit** par BackAli (SHA et motif consignés dans la recette de T3), qui ne peut que corriger une erreur du test ou le durcir. BackCodeur n'en écrit aucun.
   Aucune autre modification de `services/board-service/src/test/**` entre `<sha-test-board-t3>` et la tête de branche.

## B10. Tranche T4 (BackAli → Manuel, 08/12/2026)
Références : ordre de travail `docs/specs/phase-3-board-workorder-t4.md` §5 ; contrat `board-service.yaml` (T4 publiée : `addComment`, `deleteComment`) ; `symfony.internal.yaml#inspectStorageObjects` ; B-ADR-6 et B-ADR-16 ; routage T4 de board-migration.md §5.2 (déjà présent : `$upstream_board_t4`, clé `BOARD_T4_UPSTREAM`, défaut `api:80`) ; droit `BOARD_GRANT_COMMENT_FILES` (board-migration.md §3, déjà géré par `10-taskora-init.sh` et `docker-compose.yml`). À faire **dès le commit de l'étape 1** (`test(board): tranche T4`). Aucune action sur les piles `taskora`, `taskora-e2e` ni d'autres projets Docker.
1. **Routage** : ne rien modifier si `RoutingCompatTest#t4Routes` et `#t4NeighboursStaySymfony` sont verts. Un écart est signalé à BackAli avant toute modification de `nginx.conf`. À noter pour la sonde du front (`frontend.md`, « voisine T4 `GET /api/cards/999999/comments` sans marqueur ») : l'expression T4 capture **toutes** les méthodes ; cette sonde porte donc le marqueur `board` en C4 (attendu), et reste sans marqueur en C0 à C3.
2. **Droit `INSERT` sur `attachment` dans la pile de CI** : `BOARD_GRANT_COMMENT_FILES=on` **avant la passe 1** et pour tout le job (le miroir de la passe 1 poste des commentaires avec fichiers **directement** à board-service, `-Dcompat.board.url`, quel que soit le routage ; et, comme en exploitation, le droit est conservé au retour arrière, D-T4-4). Mécanisme : variable passée au service `database`/`db-init` au premier démarrage, ou rejeu de l'init (`docker compose run --rm db-init`) **sans recréer la base** ; contrôle après coup, sans afficher de secret : `SELECT PRIVILEGE_TYPE FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE = "'board'@'%'" AND TABLE_SCHEMA = 'taskora' AND TABLE_NAME = 'attachment'` → exactement `SELECT` et `INSERT`. Le cas « droit absent » est prouvé par `CommentFilesGrantIT` (Testcontainers, `board-build`), pas par `board-compat`. Stockage de `api` dans la pile de CI : pilote **local** (volume `uploads`), aucun secret S3.
3. **`board-compat`, passes T4** (la passe 1 reste la première ; commutations par `taskora-upstream set` seulement, contrôle du marqueur `X-Taskora-Backend` après chaque commutation) :
   | Passe | T1 | T2 | T3 | T4 | Classes |
   |---|---|---|---|---|---|
   | 1 | `api:80` | `api:80` | `api:80` | `api:80` | toutes les classes `compat` (T1 à T4) |
   | 2 | `board:8080` | `board:8080` | `board:8080` | `board:8080` | `RoutingCompatTest`, `ClaimFixedAddressCompatTest` |
   | 3 | `board:8080` | `board:8080` | `board:8080` | `api:80` (retour de **T4 seule**) | mêmes classes |
   | 4 | `board:8080` | `board:8080` | `api:80` | `board:8080` (T1, T2, T4 sur board, T3 sur Symfony : configuration **autorisée**, ordre de travail §1) | mêmes classes |
   | 5 | `board:8080` | `board:8080` | `api:80` | `api:80` (retour de T4 puis de T3) | mêmes classes |
   | 6 | `board:8080` | `api:80` | `api:80` | `api:80` (retour de T2) | mêmes classes |
   | 7 | `api:80` | `api:80` | `api:80` | `api:80` (retour de T1) | mêmes classes |
   - Propriétés à **toutes** les passes : `-Dcompat.t2.enabled=true -Dcompat.t3.enabled=true -Dcompat.t4.enabled=true` ; amonts `-Dcompat.board.t1=…`, `-Dcompat.board.t2=…`, `-Dcompat.board.t3=…` (comme en B9) et **`-Dcompat.board.t4=board|api`** selon la passe (défaut `api`).
   - Règle LIFO : « T2 sur Symfony et T4 sur board » n'est **jamais** jouée ; la passe 4 est la seule configuration hors ordre autorisée (T4 ne dépend que de T2).
   - `verify` : état initial et `check` comme en B9 (code 2 toléré seulement pour V1, V2, `V3.card_seq_behind`) ; T4 n'ajoute aucun compteur.
   - identity jamais recréé ni redémarré ; `down -v` inchangé.
   - **Contrôle de fuite** : ajouter le motif `t4-secret-` (contenus de commentaire et noms de fichiers des tests T4) et le motif `uploads/` (clés de stockage) : aucune ligne `INFO` de `board` ne doit les contenir ; même contrôle sur les lignes `INFO` de `api` pour `/internal/storage/inspect` (aucune clé journalisée, SC-COMMENT-023).
4. **Garde « tests T4 réellement exécutés »** (rapport Surefire de la passe 1, comme T2 et T3) : échec si l'un de ces rapports est absent, a 0 test exécuté ou contient un test ignoré : `TEST-com.taskora.board.compat.T4MirrorCompatibilityTest.xml`, `…T4RollbackReadCompatTest.xml`, `…CommentSanitizerCompatTest.xml`. Passes 2 à 7 : 0 test ignoré dans `RoutingCompatTest` (`#t4Routes`, `#t4NeighboursStaySymfony` exigent `-Dcompat.t4.enabled=true`).
5. **Durée — proposition chiffrée demandée** : `board-compat` est déjà à 35–45 min pour une limite (`timeout-minutes`) de 60. T4 ajoute des classes à la passe 1 (miroir, relecture, nettoyage des commentaires, écritures croisées) et 2 passes de routage. Manuel remet à Paul et BackAli, **avant** de fusionner le workflow T4 :
   - les durées mesurées de la dernière exécution verte (construction des images, démarrage de la pile, `verify` initial, passe 1 par classe ou groupe de classes, chaque passe de routage, arrêt) et l'estimation avec T4 ;
   - si l'estimation dépasse 45 min, une solution chiffrée (durée prévue, minutes d'exécuteur, risques), par exemple : (a) matrice de jobs parallèles par groupe de passes, chacun sur sa pile (`-p taskora-ci-board-<groupe>`) ; (b) passe 1 découpée en deux jobs parallèles par groupe de classes (T1–T2 / T3–T4), chacun avec sa base ; (c) image `api` construite une fois et partagée (cache de la construction ou artefact `docker save`) ; (d) passes 2 et suivantes déjà limitées aux classes de routage et de claim ;
   - **aucune passe retirée, aucune classe exclue, aucun `timeout-minutes` relevé au-delà de 60** sans accord écrit de Paul.
6. **`frontend-e2e-board`** : C4 = T1, T2, T3, T4 sur `board:8080`, demande de FrontPierre dans `docs/ci/requests/frontend.md` (qui fait foi pour l'ordre : C1 → C4 → C3 → C2 → C0, D-F-T4-2, accepté par Paul le 08/12/2026 ; C4 → C3 = retour de T4 seule). BackAli ajoute seulement : sonde de marqueur T4 `DELETE /api/comments/999999` avec le compte de sonde (404 `Ressource introuvable.`, marqueur `board` en C4 seulement) ; `BOARD_GRANT_COMMENT_FILES=on` dans cette pile avant C4 (et conservé ensuite) ; stockage local. Même règle de durée que le point 5.
7. **`backend` (PHPUnit)** : inchangé. Le nouveau `backend/tests/Controller/InternalStorageInspectTest.php` (SC-COMMENT-023) est pris par la suite existante ; la zone `backend` couvre déjà `symfony.internal.yaml`.
8. **`board-build (verify)`** : les IT de concurrence T4 (`@Tag("concurrency")`, `CommentFilesConcurrencyIT`, 100 exécutions) y restent ; au-delà de 20 min, le signaler à BackAli (pas de retrait silencieux du tag). Les IT T4 utilisent WireMock pour Symfony et un compte MariaDB **avec** et **sans** `INSERT` sur `attachment` (Testcontainers).
9. **Oracle PHP** : la CI ne relance pas PHP ; les tests lisent `php-oracle/t4-comments.json` (versionné). Aucun job à ajouter.
10. **Commits de tests autorisés** pour le contrôle d'intégrité du BackReviewer (T4) — `<sha-test-board-t4>` = dernier commit de la liste A :
    - **A.** les commits de BackTesteur de l'étape 1, dans l'ordre : (a) `test(board): gardes de contrat ouvertes à T4` — seuls fichiers et changements permis : `compat/MirrorScopeTest.java` (`#everyOperationMirrored` : union avec `T4MirrorCompatibilityTest.T4_MIRRORED_OPERATIONS`, taille 2, titre « 2 de T4 » ; `#everyT3OperationMirroredOrListedAsDivergence` : opérations T4 retirées avant la comparaison, liste T3 exacte inchangée), `security/AccessMatrixIT.java#matrixCoversContract` (liste attendue étendue à `addComment`, `deleteComment`, titre), `compat/RoutingCompatTest.java` (`#t2NeighboursStaySymfony`, `#t3NeighboursStaySymfony` : retrait des 2 lignes T4, **déplacées** dans la nouvelle méthode `#t4Routes` qui les exige), plus toute autre garde que la publication du contrat T4 rend fausse **par construction**, constatée en exécutant les suites T1–T3 contre le contrat publié et listée dans le message de commit ; (b) un ou plusieurs commits `test(board): tranche T4[ (lot …)]` et `test(backend): inspection du stockage (T4)` qui n'ajoutent que des classes, des méthodes, des ressources de test (fixture T4, corpus et oracle `php-oracle/t4-*`) et les squelettes `main` (`throw new UnsupportedOperationException("BackCodeur")`, `throw new \LogicException('BackCodeur')`) ;
    - **B.** tout commit de correction de test **accepté par écrit** par BackAli (SHA et motif consignés dans la recette de T4), qui ne peut que corriger une erreur du test ou le durcir. BackCodeur n'en écrit aucun.
    Aucune autre modification de `services/board-service/src/test/**` ni de `backend/tests/**` entre `<sha-test-board-t4>` et la tête de branche ; aucun test de T1 à T3 modifié hors du commit (a).

### Réponse de Manuel à B10 (08/12/2026, branche `feat/board-t4`, non poussée)
Statut : points 1 à 4 et 6 **implémentés** (`.github/workflows/board-compat.yml`, `.github/workflows/frontend.yml`) ; points 7 à 9 sans changement ; point 5 : **aucune solution de découpage nécessaire** (mesures ci-dessous).
- **Point 1, routage** : lecture conforme à board-migration.md §5.2 : `location ~ ^/api/(?:cards/[^/]+/comments|comments/[^/]+)$` → `$upstream_board_t4`, déclarée avant `location /api/` ; clé `BOARD_T4_UPSTREAM` dans la liste fermée de `taskora-upstream` (`api:80` | `board:8080`, défaut `api:80`). `/api/cards/{id}/attachments` n'est capturée par aucune expression. Rien de modifié ; le verdict final reste `RoutingCompatTest#t4Routes` et `#t4NeighboursStaySymfony`.
- **Point 2, droit** : `BOARD_GRANT_COMMENT_FILES: "on"` dans l'`env` du job : `db-init` l'accorde au premier démarrage, avant la passe 1. Nouvelle étape avant l'état initial de `verify` : contrôle `information_schema.TABLE_PRIVILEGES` (exactement `INSERT,SELECT`), **rejeu** de l'init par `docker compose run --rm --no-deps -T db-init` (mécanisme d'exploitation de §6.1), contrôle que `database` n'est ni recréée ni redémarrée (`Id`, `StartedAt`, `RestartCount`), puis nouveau contrôle des droits. Le contrôle de configuration vérifie aussi que `db-init` reçoit `on`, et que la définition d'identity ne change ni avec `BOARD_T4_UPSTREAM` ni avec `BOARD_GRANT_COMMENT_FILES`. Stockage d'`api` : pilote `local` (défaut de `backend/.env.dist`), aucun secret S3.
- **Point 3, passes** : 1 (api ×4, toutes les classes) ; 2 (board ×4, puis redémarrage de `web`) ; 3 (retour de T4 seule) ; 4 (T1, T2, T4 board, T3 api) ; 5 (board, board, api, api) ; 6 (retour de T2) ; 7 (retour de T1). `-Dcompat.t2/t3/t4.enabled=true` et `-Dcompat.board.t1…t4` à chaque passe. Le script de commutation refuse « T1 api, T2 board », « T2 api, T3 board » et « T2 api, T4 board ». Sondes du marqueur après chaque commutation : T4 `DELETE /api/comments/abc` (même motif que la sonde T3 `DELETE /api/labels/abc`) ; la voisine `GET /api/cards/999999/comments` est remplacée par `GET /api/cards/999999/attachments` (toujours Symfony). Fuite : `t4-secret-` et `uploads/` absents des lignes `INFO` de `board` ; `uploads/` et `t4-secret-` absents de toute ligne d'`api` contenant `/internal/storage/inspect`.
- **Point 4, garde** : liste paramétrée dans l'`env` du job, `COMPAT_REQUIRED_T4: T4MirrorCompatibilityTest T4RollbackReadCompatTest CommentSanitizerCompatTest`, une seule ligne à corriger si BackTesteur choisit d'autres noms. Une liste vide fait échouer le job. Elle est rouge tant que ces classes n'existent pas.
  - **Correctif du 08/12/2026 (revue BackReviewer T4, §3.1)** : `COMPAT_REQUIRED_T4` aligné sur les classes de BackTesteur (`T4MirrorCompatibilityTest T4RollbackReadCompatTest T4MixedActivityCompatTest T4CrossWritesCompatTest T4RoutingCompatTest CommentSanitizerCompatTest`) ; `T4RoutingCompatTest` ajouté au `-Dtest` des passes 2 à 7 et à leur garde (rapport présent, au moins un test, aucun ignoré), au même titre que `RoutingCompatTest`.
- **Point 5, durée mesurée** (runs de la PR #27, lecture seule ; dernier run vert `47999354616`) : le job `board-compat` dure **5 min 32 à 7 min 27** (332 s, 402 s, 447 s), et non 35 à 45 min ; le run `ci.yml` complet dure environ 12 min 50 de bout en bout. Détail du run `47999354616` : préparation 21 s ; construction et démarrage de la pile 168 s ; attente 17 s ; `verify` initial 9 s ; passe 1 167 s, dont ≈ 160 s de tests (`CardNumberingCompatTest` 42 s, `CrossWritesCompatTest` 37 s, `CustomValueCompatTest` 25 s, `HtmlSanitizerCompatTest` 6,5 s, autres ≤ 6 s) ; passe 2 (avec redémarrage de `web`) 23 s ; passes 3, 4 et 5 de 11 à 12 s chacune ; rapports, fuite et arrêt 4 s.
  - **Estimation avec T4** : passe 1 + 30 à 120 s (miroir et relecture ≈ 2 à 5 s chacun, comme T2 et T3 ; nettoyage des commentaires 10 à 30 s, sur le modèle des corpus `HtmlSanitizer` et `CustomValue` ; extension des écritures croisées 10 à 60 s) ; 2 passes de routage de plus, soit + 25 s ; rejeu de l'init + 10 s. **Total estimé : 8 à 10 min, 12 min au pire**, pour une limite de 60 min.
  - Aucune matrice, aucun cache d'image ni aucun découpage n'est donc nécessaire. Les passes 2 et suivantes sont déjà limitées à `RoutingCompatTest` et `ClaimFixedAddressCompatTest`. À réexaminer si une exécution réelle dépasse 30 min.
- **Point 6** : voir la réponse dans `frontend.md` §11.8.
- **Validation locale** : `actionlint` 1.7.7 (shellcheck inclus), lancé dans un conteneur jetable sur tous les workflows : 0 remarque. `bash -n` sur les scripts embarqués. Les gardes d'arguments de `web-switch.sh` et de `e2e-board-config.sh` ont été rejouées à vide : les 7 passes et les 5 configurations sont acceptées ; « T1 board, T2 api, T4 board », « T2 api, T3 board », « T1 api, T2 board » et une configuration C3 incohérente sont refusées. La pile complète n'a pas été rejouée : les classes T4 et l'implémentation ne sont pas encore sur la branche.

## B11. Tranche T5 (BackAli → Manuel, 09/12/2026)
Références : ordre de travail `docs/specs/phase-3-board-workorder-t5.md` §5 ; contrat `board-service.yaml` (T5 publiée : `purgeTrashedCard`, `purgeTrashedList`, `purgeTrashedBoard`) ; `symfony.internal.yaml#releaseStorageKeys` ; B-ADR-9 révisée et B-ADR-17 ; **mécanisme d'interrupteur D-T5-1 = b : board-migration.md §5.2 « Interrupteur de la purge planifiée »** (fait foi). À faire **dès le commit de l'étape 1** (`test(board): tranche T5`). Aucune action sur les piles `taskora`, `taskora-e2e` ni d'autres projets Docker ; piles locales jetables `-p taskora-t5-<usage>` seulement, sous le verrou Docker.
1. **Routage** : route T5 déjà présente (`$upstream_board_t5`, clé `BOARD_T5_UPSTREAM`). Ne rien modifier si `RoutingCompatTest#t5Routes` est vert ; un écart est signalé à BackAli avant toute modification de `nginx.conf`.
2. **Interrupteur `TRASH_PURGE_OWNER` (Manuel, `frontend/docker/taskora-upstream`)** :
   - clé ajoutée **en dernier** dans `KEYS` et dans `KEYS_ADDED_LATER` ; variable nginx `trash_purge_owner` (`map "" $trash_purge_owner { default "<v>"; }`) ; valeurs `api`, `board`, `none` ; défaut d'un volume neuf : variable `TRASH_PURGE_OWNER` de `web`, sinon `api` ;
   - **règle de cohérence** dans `load`, `init` et `set` : `BOARD_T5_UPSTREAM=api:80` ⇒ `TRASH_PURGE_OWNER` ∈ {`api`, `none`} ; `board:8080` ⇒ {`board`, `none`} ; violation → refus **avant écriture**, sans rechargement, message « commuter BOARD_T5_UPSTREAM et TRASH_PURGE_OWNER ensemble » (au démarrage : `web` refuse de démarrer) ;
   - migration d'un fichier antérieur : valeur **déduite** de `BOARD_T5_UPSTREAM` (jamais de l'environnement) ;
   - `frontend/docker/tests/taskora-upstream-migration.sh` (fichier de Manuel, adaptation **par construction** de la liste des clés : à citer dans le message de commit) : `want` du cas (a) complété par `TRASH_PURGE_OWNER=api` ; nouveaux cas (f) fichier à 11 clés (image actuelle) migré, `TRASH_PURGE_OWNER` déduit (`api`, puis `board` avec `BOARD_T5_UPSTREAM=board:8080`) ; (g) `set BOARD_T5_UPSTREAM=board:8080` seul refusé, `set TRASH_PURGE_OWNER=board` seul refusé, `set TRASH_PURGE_OWNER=maybe` refusé, sans écriture ni rechargement ; (h) `set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board` accepté puis retour `api:80`/`api` ; `set TRASH_PURGE_OWNER=none` accepté dans les deux états ; (i) volume neuf avec `TRASH_PURGE_OWNER=board` et `BOARD_T5_UPSTREAM=api:80` dans l'environnement → `web` ne démarre pas.
3. **`docker-compose.yml`** (Manuel) :
   - `web` : `TRASH_PURGE_OWNER: ${TRASH_PURGE_OWNER:-api}` (valeur initiale d'un volume neuf seulement) ;
   - `api` : volume `web_upstreams:/run/taskora-switches:ro` ; `TRASH_PURGE_ENABLED: ${TRASH_PURGE_ENABLED:-on}` ; `TRASH_PURGE_SWITCH_FILE: /run/taskora-switches/upstreams.conf` ; rythme facultatif `TRASH_PURGE_TICK_SECONDS`, `TRASH_PURGE_FIRST_DELAY_SECONDS`, `TRASH_PURGE_INTERVAL_SECONDS` (absents = 60, 300, 21 600) ;
   - `board` : même volume en lecture seule ; `BOARD_PURGE_ENABLED: ${BOARD_PURGE_ENABLED:-on}` (remplace `"off"` : autorisation locale, la clé décide) ; `BOARD_PURGE_SWITCH_FILE: /run/taskora-switches/upstreams.conf` ; rythme facultatif `BOARD_PURGE_TICK`, `BOARD_PURGE_FIRST_DELAY`, `BOARD_PURGE_INTERVAL` (durées ISO-8601 ; absents = `PT1M`, `PT5M`, `PT6H`) ;
   - `.env.example` : noms seulement (`TRASH_PURGE_OWNER=api`, `TRASH_PURGE_ENABLED=on`, `BOARD_PURGE_ENABLED=on`) ; contrôle de configuration : la définition d'identity ne change pas avec ces variables.
4. **Pile de CI** : rythme court pour observer les passes, fixé **à la création** de la pile (jamais pour commuter) : `api` `TRASH_PURGE_TICK_SECONDS=2`, `TRASH_PURGE_FIRST_DELAY_SECONDS=15`, `TRASH_PURGE_INTERVAL_SECONDS=3600` ; `board` `BOARD_PURGE_TICK=PT2S`, `BOARD_PURGE_FIRST_DELAY=PT15S`, `BOARD_PURGE_INTERVAL=PT1H`. Commutation par le **même mécanisme** qu'en exploitation (`taskora-upstream set`). Stockage d'`api` : pilote `local` (volume `uploads` de la pile).
5. **`board-compat` — passes T5** (la passe 1 reste la première ; commutations par `taskora-upstream set` seulement, `TRASH_PURGE_OWNER` toujours dans la même commande que `BOARD_T5_UPSTREAM` ; marqueur `X-Taskora-Backend` sondé après chaque commutation, sonde T5 `DELETE /api/trash/cards/abc`) :
   | Passe | T1 | T2 | T3 | T4 | T5 | `TRASH_PURGE_OWNER` | Classes |
   |---|---|---|---|---|---|---|---|
   | 1 | api | api | api | api | api | `api` | toutes les classes `compat` (T1 à T5) |
   | 2 | board | board | board | board | board | `board` | `RoutingCompatTest`, `T4RoutingCompatTest`, `ClaimFixedAddressCompatTest` ; observation de purge (point 6) |
   | 3 | board | board | board | board | api | `api` (retour de **T5 seule**) | mêmes classes ; observation de purge |
   | 4 | board | board | board | api | api | `api` (retour de T4, ancienne passe 3) | mêmes classes |
   | 5 | board | board | api | board | api | `api` (ancienne passe 4) | mêmes classes |
   | 6 | board | board | api | api | board | `board` (**T1, T2, T5 sur board ; T3, T4 sur Symfony** : configuration autorisée, ordre de travail §1) | mêmes classes ; observation de purge |
   | 7 | board | board | api | api | api | `api` (retour de T5 depuis la passe 6, ancienne passe 5) | mêmes classes ; observation de purge |
   | 8 | board | api | api | api | api | `api` (retour de T2) | mêmes classes |
   | 9 | api | api | api | api | api | `api` (retour de T1) | mêmes classes |
   - Propriétés à **toutes** les passes : `-Dcompat.t2.enabled=true -Dcompat.t3.enabled=true -Dcompat.t4.enabled=true -Dcompat.t5.enabled=true` ; amonts `-Dcompat.board.t1…t4=…` (comme en B10) et **`-Dcompat.board.t5=board|api`** selon la passe (défaut `api`).
   - Règle LIFO : « T2 sur Symfony et T5 sur board » n'est **jamais** jouée ; le script de commutation la refuse, ainsi que toute commande sans `TRASH_PURGE_OWNER` cohérent.
   - Contrôle de non-recréation (D-T5-1 = b) : `Id`, `State.StartedAt`, `RestartCount` de `api`, `board`, `web` et identity **identiques** avant la passe 2 et après la passe 9 (sauf le redémarrage volontaire de `web` déjà prévu en passe 2, à garder **avant** la commutation T5 de cette passe).
   - `verify` : état initial et `check` comme en B9/B10 ; T5 n'ajoute aucun compteur (les purges diminuent les comptes, jamais d'invariant violé).
6. **Observation de la purge — « exactement un exécutant »** (passes 2, 3, 6, 7, après la commutation) :
   - avant la commande : une carte synthétique mise dans la corbeille par l'API de Symfony, avec un fichier téléversé (`POST /api/uploads` puis `POST /api/cards/{id}/attachments`), puis **antidatée** en SQL dans la base de la pile jetable (`UPDATE card SET deleted_at = <maintenant Paris − 31 jours> WHERE id = ?`) ; horodatage `T` relevé ;
   - attendre au plus **45 s** (premier passage 15 s après l'activation) : dans les journaux postérieurs à `T`, **exactement une** ligne `trash-purge pass … outcome=executed` avec `cards=1`, sur le côté désigné par `TRASH_PURGE_OWNER` ; **aucune** ligne `outcome=executed` de l'autre côté ; sur chaque côté, une ligne `trash-purge switch … active=<yes|no>` conforme ; la carte n'existe plus (`SELECT COUNT(*)`), le nombre de fichiers du volume `uploads` a diminué de 1 (miniature comprise si image) ;
   - après la passe 3 et la passe 7 (retour à Symfony) : outbox de board `symfony-storage` : `PENDING = 0`, `FAILED = 0` ;
   - contrôle au démarrage de la pile : une ligne `trash-purge switch side=api …` et une ligne `trash-purge switch side=board …` dans les 90 s ; `docker compose exec -T api php bin/console app:trash:purge-pass --status` → `owner=api active=yes`.
7. **Garde « tests T5 réellement exécutés »** (rapport Surefire de la passe 1) : `COMPAT_REQUIRED_T5: T5MirrorCompatibilityTest T5CrossWritesCompatTest` (une ligne à corriger si BackTesteur choisit d'autres noms) — rapport présent, au moins un test, aucun ignoré. Passes 2 à 9 : 0 test ignoré dans `RoutingCompatTest` (`#t5Routes` exige `-Dcompat.t5.enabled=true`).
8. **Durée — objectif chiffré** : dernières mesures 5 min 32 à 7 min 27 (B10, avant T4), estimation T4 8 à 10 min. T5 ajoute : passe 1 + 1 à 2 min (miroir T5, écritures croisées) ; 2 passes de routage (+ 25 s) ; 4 observations de purge (≤ 4 × 45 s, en pratique ≈ 4 × 20 s). **Objectif : ≤ 13 min de bout en bout ; alerte à BackAli et Paul au-delà de 20 min** ; `timeout-minutes` reste 60. Aucune passe retirée, aucune classe exclue, aucun délai d'observation raccourci sous 30 s sans accord écrit de Paul.
   - **Contrôle de fuite** : ajouter le motif `t5-secret-` (titres et noms de fichiers des tests T5) et `uploads/` : absents des lignes `INFO` de `board`, de toute ligne d'`api` contenant `/internal/storage/release`, et de toute ligne `trash-purge` des deux conteneurs.
9. **Commits de tests autorisés** pour le contrôle d'intégrité du BackReviewer (T5) — `<sha-test-board-t5>` = dernier commit de la liste A :
   - **A.** les commits de BackTesteur de l'étape 1, dans l'ordre : (b0) au besoin, un premier commit `test(board): tranche T5 (squelettes)` qui crée `T5MirrorCompatibilityTest` (avec `T5_MIRRORED_OPERATIONS`) pour que (a) compile ; (a) `test(board): gardes de contrat ouvertes à T5` — **seuls** fichiers et changements permis :
     1. `compat/MirrorScopeTest.java#everyOperationMirrored` : union avec `T5MirrorCompatibilityTest.T5_MIRRORED_OPERATIONS`, `hasSize(3)` pour T5, titre « 3 de T5 » ; tailles T1–T4 inchangées ;
     2. `compat/MirrorScopeTest.java#everyT3OperationMirroredOrListedAsDivergence` : retrait de `purgeTrashedCard`, `purgeTrashedList`, `purgeTrashedBoard` avant la comparaison (à côté du retrait des opérations T4), liste T3 exacte inchangée ;
     3. `compat/T4MirrorScopeTest.java#t4OperationsMirrored` : retrait des 3 opérations T5 avant la comparaison, attendu T4 inchangé (`addComment`, `deleteComment`) ;
     4. `security/AccessMatrixIT.java#matrixCoversContract` : liste attendue étendue aux 3 opérations T5, titre ;
     5. `compat/RoutingCompatTest.java` : `#alwaysSymfony` (retrait de `DELETE /api/trash/boards/999999`), `#t2NeighboursStaySymfony` (retrait des 3 lignes `DELETE /api/trash/{cards,lists,boards}/999999`), `#t3NeighboursStaySymfony` (retrait des 2 lignes `DELETE /api/trash/…`) ; ces 6 lignes sont **déplacées** dans la nouvelle méthode `#t5Routes` (`@EnabledIfSystemProperty compat.t5.enabled`), qui exige l'amont T5 (`board` si `-Dcompat.board.t5=board`, sinon aucun marqueur) ; javadoc de classe ajustée ;
     6. `compat/T4RoutingCompatTest.java#t4NeighboursStaySymfony` : retrait de `DELETE /api/trash/cards/999999` (couvert par `RoutingCompatTest#t5Routes`) ;
     plus toute autre garde que la publication du contrat T5 rend fausse **par construction**, constatée en exécutant les suites T1–T4 contre le contrat publié (au minimum `-Dtest=MirrorScopeTest,T4MirrorScopeTest` et `-Dit.test=AccessMatrixIT#matrixCoversContract`) et listée dans le message de commit ; **aucun** fichier de la liste « ne pas toucher » (T4MirrorCompatibilityTest, T4Compat, T4CompatCommentOrderTest, AddCommentServiceTest, JdbcUnitOfWorkAddCommentRetryTest, CardListIndexIT, tests de décompte de liste) ;
     (b) un ou plusieurs commits `test(board): tranche T5[ (lot …)]` et `test(backend): libération du stockage et interrupteur de purge (T5)` qui n'ajoutent que des classes, des méthodes, des ressources de test (fixture T5, `php-oracle/t5-*` dont `t5-threshold.json` généré) et les squelettes `main` (`throw new UnsupportedOperationException("BackCodeur")`, `throw new \LogicException('BackCodeur')`) ;
   - **B.** tout commit de correction de test **accepté par écrit** par BackAli (SHA et motif consignés dans la recette de T5), qui ne peut que corriger une erreur du test ou le durcir. BackCodeur n'en écrit aucun.
   - **Hors liste A/B, par Manuel** : `frontend/docker/tests/taskora-upstream-migration.sh` (point 2), dans son commit d'infrastructure, changement cité dans le message.
   - **Constat de la recette (BackAli, 10/12/2026 ; revue T5 m6)** — liste A effective : (b0) `46963a8`, (a) `c8118f4` + `45b7133`, (b) `5f1091b`, `532874b` ; `<sha-test-board-t5>` = `532874b`. Ajouts de (a) **au-delà** du point 5 ci-dessus, **acceptés** (ajouts purs qui renforcent les gardes, cités dans le message de commit, aucun attendu de T1–T4 changé) : nouvelle méthode `RoutingCompatTest#t5NeighboursStayOnTheirTranche` ; cas `DELETE /api/trash/{cards,lists,boards}/abc` dans `#t5Routes` ; `45b7133` = recoupage Spotless de deux commentaires de (a), sans effet. Commits de type **B** acceptés par écrit : `fd5efcf` (7 corrections autorisées par Paul, revue T5 §4 : chacune corrige une erreur du test ou le durcit) et `feb8cc7` (bornes de `TrashPurgeLoopScriptTest`, M1 de la revue : borne basse égale à la résolution d'une seconde du script, borne haute proportionnée à la charge ; m8 noté). Accepté d'avance sous condition : régénération de `t5-threshold.json` (B-ADR-17 point 14.5). Contrat : `1e5129a` (guillemets de deux descriptions 204 de `board-service.yaml`) entériné par BackAli.
   Aucune autre modification de `services/board-service/src/test/**` ni de `backend/tests/**` entre `<sha-test-board-t5>` et la tête de branche ; aucun test de T1 à T4 modifié hors du commit (a).
10. **`backend` (PHPUnit)** : nouveaux tests pris par la suite existante : `backend/tests/Controller/InternalStorageReleaseTest.php` (SC-TRASH-017), `backend/tests/Service/TrashPurgeSwitchTest.php`, `backend/tests/Service/TrashPurgePassTest.php` (verrou nommé : MariaDB de la suite, ou double de la connexion si la suite n'a pas de base), `backend/tests/Docker/TrashPurgeLoopScriptTest.php` (exécute `docker/trash-purge-loop.sh` avec un `php` factice en tête du `PATH` et un rythme d'une seconde : passe à l'heure, ligne de changement d'état, première passe après l'activation). `bash` requis dans l'image de test (déjà présent : `entrypoint.sh` est en bash).
11. **`board-build (verify)`** : IT T5 avec Testcontainers et WireMock (Symfony) ; tag `concurrency` : `PurgeRestoreConcurrencyIT` (50 exécutions), `PurgeCardIT#concurrentPurge` ; tag **`volume`** : `LargeBoardPurgeIT` (300 listes, 9 000 cartes, SC-TRASH-014) — **inclus** dans `verify` (seul `compat` est exclu, `services/pom.xml`). Durée de cette classe consignée dans le rapport (U5) ; si `board-build` dépasse 20 min, le signaler à BackAli (pas de retrait silencieux du tag). Machine locale chargée : BackTesteur et BackCodeur peuvent laisser cette classe à la CI en le disant dans leur rapport.
12. **Oracle PHP** : la CI ne relance pas PHP ; les tests lisent `php-oracle/t5-threshold.json` (versionné). Aucun job à ajouter.
13. **`frontend-e2e-board`** : C5 = T1 à T5 sur `board:8080` (demande de FrontPierre dans `frontend.md`, qui fait foi pour l'ordre ; proposé C1 → C5 → C4 → C3 → C2 → C0). BackAli ajoute seulement : passage en C5 par `taskora-upstream set … BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board` (la règle de cohérence refuse la clé de route seule) et retour C5 → C4 par `BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api` ; sonde de marqueur T5 `DELETE /api/trash/cards/abc` (marqueur `board` en C5 seulement) ; stockage local.


### Réponse de Manuel à B11 (09/12/2026) — statut : **implémentée, à valider en CI**
Branche `feat/board-t5-ci` (issue de `feat/board-t5` au commit `cb0d345`). Rien n'a été démarré en pile compose (le code T5 n'est pas prêt) ; aucune action sur la pile `taskora`.
1. **Routage** : `frontend/nginx.conf` inchangé.
2. **`taskora-upstream`** : `TRASH_PURGE_OWNER` en dernier dans `KEYS` et `KEYS_ADDED_LATER` ; règle de cohérence dans `load`, `init` (chemin depuis l'environnement) et `set` (refus avant écriture, sans rechargement, message « commuter BOARD_T5_UPSTREAM et TRASH_PURGE_OWNER ensemble ») ; migration déduite de `BOARD_T5_UPSTREAM`. `taskora-upstream-migration.sh` : `want` du cas (a) complété, cas (f) à (i) ajoutés (adaptation par construction de la liste des clés, citée dans le message de commit). **Joué** sur une image légère (nginx:alpine + scripts + `nginx.conf`, sous le verrou Docker) : cas (a) à (i) verts, 36 s. Le job `attachment-compat` rejoue déjà ce script sur l'image `web` réelle.
3. **`docker-compose.yml`** : `web` `TRASH_PURGE_OWNER: ${TRASH_PURGE_OWNER:-api}` ; `api` volume `web_upstreams:/run/taskora-switches:ro`, `TRASH_PURGE_ENABLED` (défaut `on`), `TRASH_PURGE_SWITCH_FILE`, rythme ; `board` même volume en lecture seule, `BOARD_PURGE_ENABLED` (défaut `on`), `BOARD_PURGE_SWITCH_FILE`, rythme. Le rythme est transmis avec ses valeurs par défaut explicites (60 / 300 / 21 600 s ; `PT1M` / `PT5M` / `PT6H`), équivalentes à « absent ». Noms vérifiés contre les tests : propriétés `board.purge.switch-file`, `board.purge.tick`, `board.purge.first-delay`, `board.purge.interval` (liaison relâchée de Spring : `BOARD_PURGE_SWITCH_FILE`, `BOARD_PURGE_TICK`, `BOARD_PURGE_FIRST_DELAY`, `BOARD_PURGE_INTERVAL`) et variables `TRASH_PURGE_*` de `TrashPurgeLoopScriptTest`. `docker compose config` : définitions d'`identity`, `database`, `db-init` et `converter` identiques à l'avant. `.env.example` : noms et valeurs factices seulement.
4. **Pile de CI** : rythme court fixé à la création de la pile (variables d'environnement du job `board-compat`), jamais pour commuter. Le job `frontend-e2e-board` garde le rythme par défaut (frontend.md §12.2).
5. **`board-compat`** : neuf passes comme demandé (passe 6 = T1, T2, T5 sur board), `-Dcompat.t5.enabled=true` et `-Dcompat.board.t5` à chaque passe, `TRASH_PURGE_OWNER` déduit de T5 et passé dans la même commande `set`, sonde `DELETE /api/trash/cards/abc` (repli `/999999999` si board ne marque pas la 404), amonts relus (six clés). Passe 2 : redémarrage de web **avant** la commutation de T5, puis référence d'état de web ; contrôle `Id`/`StartedAt`/`RestartCount` d'identity, `api` et `board` (et de web) après chaque passe. Le contrôle de configuration U14 est étendu (définition d'identity inchangée quand les variables de purge varient ; volume `:ro`, fichier et rythme vérifiés dans `api` et `board`).
6. **Observation** (passes 2, 3, 6, 7 ; script `purge-observe.sh` du job) : compte jetable inscrit par `web`, tableau, liste, carte créés et fichier téléversé (`POST /api/cards/{id}/attachments`, un `.txt` : pas de miniature) directement sur Symfony (8081), carte mise à la corbeille, antidatée en SQL (`TZ=Europe/Paris`, 31 jours) dans la base jetable, **précondition : une seule carte échue dans la base** ; commutation ; au plus 45 s : exactement un `outcome=executed` du côté désigné avec `cards=1`, zéro de l'autre, lignes `trash-purge switch … active=yes|no` conformes, carte absente, un fichier de moins dans `uploads` (30 s de marge de plus pour la libération asynchrone côté board). Passes 3 et 7 : outbox `symfony-storage` `PENDING = 0`, `FAILED = 0` (base `board`, table `outbox_message`). Démarrage de la pile : lignes `trash-purge switch side=api` et `side=board` dans les 90 s et `--status` = `owner=api active=yes`. Le point 6 cite `POST /api/uploads` puis l'attachement : j'utilise le téléversement direct de `POST /api/cards/{id}/attachments` (même fichier, un seul fichier créé ; `/api/uploads` seul laisserait un fichier orphelin que la purge ne supprime pas).
7. **Garde** `COMPAT_REQUIRED_T5: T5MirrorCompatibilityTest T5CrossWritesCompatTest` (noms constatés sur la branche : à corriger dans `board-compat.yml` si BackTesteur les change). Passes 2 à 9 : 0 ignoré dans `RoutingCompatTest` et `T4RoutingCompatTest`.
8. **Durée** : estimation 12 à 15 min (T4 : 8 à 10 min ; +1 à 2 min miroir T5, +2 invocations de routage, 4 observations d'environ 25 s) ; **à mesurer au premier run vert** ; étape finale `Durée du job` : notice toujours, avertissement au-delà de 20 min (à signaler à BackAli et Paul). Contrôle de fuite étendu : `t5-secret-` et `uploads/` dans les lignes INFO de `board`, les lignes d'`api` contenant `/internal/storage/release` et toute ligne `trash-purge` des deux conteneurs.
9. à 12. : rien à ajouter à l'infrastructure. **13.** : voir frontend.md §12.9 (réponse de Manuel).
**Non joué localement** (pile non démarrée, code T5 absent) : toute la logique d'observation, de commutation et de contrôle des passes ; seuls actionlint (avec shellcheck), `bash -n`, `docker compose config` et le test de `taskora-upstream` ont été exécutés. Premier run en CI attendu rouge tant que l'implémentation de BackCodeur n'est pas sur la branche.

# Demande CI/CD backend — attachment-service (phase 4)

Demandeur : BackAli. Destinataire : Manuel. Statut : **ouverte** (08/12/2026, étape 0 de la tranche T0).
Références : architecture §11 (A-ATT-1 à A-ATT-10), [attachment-migration.md](../../architecture/attachment-migration.md) (§1.6 vérification des faits, §4.4 droits exacts, §7 routage, §12 oracle), contrats `docs/contracts/openapi/attachment-service*.yaml`, ordre de travail `docs/specs/phase-4-attachment-workorder-t0.md`, avis d'infrastructure de Manuel du 08/12/2026 (accepté, avec les arbitrages ci-dessous).
Principe : **même orchestration que pour board** (`ci.yml`, zones calculées par `changes`, workflows réutilisables, `ci-gate` seul check requis). Les conventions du §1 et du §B2 s'appliquent telles quelles : SHA épinglés, `permissions: {}` puis minimales, `persist-credentials: false`, aucun `pull_request_target`, secrets éphémères masqués, pas de `secrets: inherit`, artefacts 14 jours, contrôle de fuite avant publication, `-Pquality` jamais suivi de tests sans `clean`. **Aucune publication d'image (GHCR ou autre) en T0.** Les fichiers de la PR #30 (`board-compat.yml`, `frontend.yml`) ne sont **pas** modifiés : tout passe par de nouveaux workflows et par `ci.yml`.

## AT1. Zones de `changes` (`ci.yml`)
| Sortie | Chemins (ERE) | Événements |
|---|---|---|
| `attachment_service` | `^(services/attachment-service/\|services/pom\.xml$\|services/config/\|services/\.mvn/\|services/mvnw\|docs/contracts/openapi/attachment-service[^/]*\.yaml$\|docs/contracts/openapi/symfony\.internal\.yaml$\|docker/mariadb/\|\.github/workflows/attachment-service\.yml$)` | PR, push `main` |
| `attachment_security` | `^(services/attachment-service/pom\.xml$\|services/pom\.xml$\|\.github/workflows/attachment-security\.yml$)` | PR (+ planifié lundi 06:00 UTC et manuel, en autonome) |
| `attachment_compat` | `^(services/attachment-service/\|services/board-service/\|services/identity-service/\|backend/\|docker-compose[^/]*\.yml$\|docker/mariadb/\|frontend/nginx\.conf$\|frontend/Dockerfile$\|frontend/docker/\|\.github/workflows/attachment-compat\.yml$)` | PR |
| `board_compat`, `identity_compat`, `frontend` (existantes) | ajouter `frontend/docker/` (une modification de `taskora-upstream` doit relancer leurs tests de routage ; trou relevé par Manuel) | inchangés |
- Sur push `main` : `attachment_security` et `attachment_compat` valent `false` (comme board et identity).
- `docker/mariadb/` est dans `attachment_service`, car `AttachmentDbPrivilegesIT` exécute le vrai `10-taskora-init.sh`.

## AT2. Workflows demandés (réutilisables, `on: workflow_call`)
| Workflow / job | Commande(s) (depuis `services/`) | Bloquant | Artefact |
|---|---|---|---|
| `attachment-service.yml` / `attachment-build (verify)` | (1) `docker/mariadb/tools/taskora-schema.sh --check --output services/attachment-service/src/test/resources/schema/taskora-schema.sql` (depuis la racine) ; (2) pré-tirage **par digest** de `mariadb` (digest de compose) et de `adobe/s3mock:5.2.3` (digest inscrit dans le code de test par BackTesteur) ; (3) `./mvnw -B -ntp -pl attachment-service -am verify` (unitaires, ArchUnit, oracles PHP lus depuis les JSON versionnés, IT Testcontainers MariaDB + s3mock, WireMock dans la JVM, JaCoCo A12) | oui | `attachment-test-reports` (Surefire, Failsafe, JaCoCo) |
| `attachment-service.yml` / `attachment-test-report` | rapporteur JUnit épinglé ; seul job avec `checks: write` ; pas sur les PR de fork | non | — |
| `attachment-service.yml` / `attachment-quality (Spotless, Checkstyle, Nullness, OpenRewrite)` | `./mvnw -B -ntp -pl attachment-service -am clean -Pquality verify -DskipTests -DskipITs`, puis `./mvnw -B -ntp -pl attachment-service rewrite:dryRun` (échec si `services/attachment-service/target/rewrite/rewrite.patch` n'est pas vide). **Étape non bloquante** (`continue-on-error: true`, résumé dans `$GITHUB_STEP_SUMMARY`) : comparaison des copies `PhpJsonEncoder` et `LegacyClock` avec celles de board (A-ATT-5), après retrait de la ligne `package` et du commentaire d'origine | oui (sauf l'étape signalée) | `attachment-quality-reports` |
| `attachment-service.yml` / `attachment-sonar` | comme `board-sonar` (`-pl attachment-service`, clé `vars.SONAR_ATTACHMENT_PROJECT_KEY`, sinon `taskora-attachment-service`) ; seulement si `SONAR_TOKEN` et `SONAR_HOST_URL` | oui si actif | — |
| `attachment-service.yml` / `attachment-image (build, Trivy)` | `docker build -f services/attachment-service/Dockerfile services/`, puis Trivy **identique** à `board-image` (même digest, `--severity HIGH,CRITICAL --ignore-unfixed --pkg-types os,library --exit-code 1`, `.trivyignore` lu dans `services/attachment-service/`) ; plus l'assertion `docker image inspect --format '{{.Config.User}}'` = `10003:10003`. Pas de push | oui | `attachment-image-trivy` |
| `attachment-security.yml` / `attachment-security` | `./mvnw -B -ntp -pl attachment-service -am -Psecurity-scan verify -DskipTests -DskipITs -DnvdApiKeyEnvironmentVariable=NVD_API_KEY` ; CVSS ≥ 7 bloquant ; SARIF de catégorie `owasp-dependency-check-attachment` | oui | `attachment-dependency-check` |
| `attachment-compat.yml` / `attachment-compose-check` | léger, **sans construction** : contrôles du §4 de l'avis de Manuel sur `docker compose … config --format json` (avec et sans les surcouches `attachment-s3`, `attachment-local`, `attachment-dev`) : `user` 10003:10003, `read_only`, aucun `tmpfs`, volume disque sur `/tmp`, `mem_limit` 1g, `cap_drop: [ALL]`, `no-new-privileges`, `pids_limit`, réseaux `[backend, converter]` (`storage_egress` seulement avec la surcouche s3), aucun `ports` sans la surcouche dev, `uploads` monté seulement avec la surcouche locale, aucun montage de `jwt_keys` (volume `jwt_public` seul), 8088 non publiée par les surcouches attachment ; définitions de `identity` et `board` **identiques** quand les variables `ATTACHMENT_*` varient (même méthode que l'étape U14 de board-compat) (SC-ATTACH-033) | oui | `attachment-compose-config` |
| `attachment-compat.yml` / `attachment-compat` | pile compose jetable (AT3), puis les passes de AT3 point 4 | oui | `attachment-compat-reports`, `attachment-compat-compose-logs` |
- `ci-gate` : ajouter `attachment-service`, `attachment-security`, `attachment-compat` à `needs` (même règle : `success` ou `skipped`).
- Permissions des appels : `attachment-service` → `contents: read`, `actions: read`, `checks: write` (rapporteur seul) ; `attachment-security` → `contents: read`, `actions: read`, `security-events: write` ; `attachment-compat` → `contents: read`. Secrets transmis explicitement : `SONAR_TOKEN` → `attachment-service`, `NVD_API_KEY` → `attachment-security`.
- Concurrence : groupe à nom fixe `attachment-security-<ref>` pour les exécutions autonomes.

### Ce que lance `verify` (attachment-service)
- Surefire `*Test` : unitaires, ArchUnit (SC-ATTACH-032), tests paramétrés sur l'oracle PHP (SC-ATTACH-020 à 023, 029 à 031). Failsafe `*IT` : `AttachmentDbPrivilegesIT`, `TaskoraSchemaUntouchedIT` (MariaDB, vrai script d'init), `S3ObjectStorageIT` (s3mock + WireMock), `LocalObjectStorageIT`, `StorageCheckCommandIT`, `ConfigurationGuardIT`, `LogHygieneIT`.
- Tag JUnit `compat` exclu par défaut, inclus par `-Pcompat` (`AttachmentRoutingCompatTest`, `StorageInteropCompatTest`).
- JaCoCo : lignes ≥ 90 % et branches ≥ 80 % sur `com.taskora.attachment.domain..` et `..application..` ; lignes ≥ 80 % sur le module (A12).
- Durée attendue < 10 min (objet de 100 Mo compris). Au-delà de 20 min, le signaler à BackAli ; aucun test retiré en silence.
- **La CI ne relance jamais PHP** : l'oracle (`src/test/resources/php-oracle/*.json`) et le corpus (`src/test/resources/corpus/**`) sont versionnés ; `generate.sh` n'est lancé qu'en local par BackTesteur.

## AT3. Pile pour `attachment-compat` (et développement local)
À ajouter **sans casser** les profils `identity` et `board`. Arbitrages de BackAli sur l'avis de Manuel :
1. **Service `attachment`** (profil `attachment`, **non activé par défaut**) : définition de l'avis §1.1 **acceptée**, avec `mem_limit: 1g` (justifié dans A-ATT-7), uid **10003**, volume disque `attachment_tmp:/tmp`, réseaux `[backend, converter]`, santé sur 8091. Noms de variables (A-ATT-7) : `ATTACHMENT_DB_URL`, `ATTACHMENT_DB_USER`, `ATTACHMENT_DB_PASSWORD`, `LEGACY_ZONE`, `STORAGE_DRIVER`, `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_S3_ENDPOINT`, `AWS_S3_PREFIX`, `AWS_S3_PUBLIC_URL`, `AWS_ACCESS_KEY_ID` ← `${ATTACHMENT_AWS_ACCESS_KEY_ID:-}`, `AWS_SECRET_ACCESS_KEY` ← `${ATTACHMENT_AWS_SECRET_ACCESS_KEY:-}`, `ATTACHMENT_LOCAL_DIR=/srv/uploads`, `GOTENBERG_URL=http://converter:3000`, `INTERNAL_SECRET_BOARD_TO_ATTACHMENT`, `JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem`, `ATTACHMENT_ROUTING_MARKER` (défaut `off`), `ATTACHMENT_UPLOAD_CONCURRENCY` (défaut 4). **Jamais** `env_file: backend/.env`, ni `INTERNAL_API_SECRET`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `JWT_PASSPHRASE` (le service refuse alors de démarrer).
2. **Surcouches acceptées** : `docker-compose.attachment-s3.yml` (réseau non interne `storage_egress`, seul `attachment` y est attaché), `docker-compose.attachment-local.yml` (`uploads:/srv/uploads` et service jetable `uploads-acl`), `docker-compose.attachment-dev.yml` (`127.0.0.1:8084:8080`), `docker-compose.attachment-ci.yml` (**CI seulement** : service s3mock épinglé par digest sur `backend` avec le bucket créé, `STORAGE_DRIVER=s3` et `AWS_*` factices pour `api` **et** `attachment`, mêmes bucket et préfixe). Aucune n'est activée par défaut (Q1 ouverte).
3. **Clé JWT publique seule** : service jetable `jwt-public` **accepté** (copie de `public.pem` vers le volume `jwt_public`) ; `attachment` ne monte jamais `jwt_keys`.
4. **Base** : bloc `attachment` de `10-taskora-init.sh` avec **exactement** les droits de attachment-migration.md §4.4 (dont le contrôle des colonnes avant émission, et « OK partiel » sinon) ; `ATTACHMENT_DB_PASSWORD` dans `database` et `db-init` ; `db-init.profiles += attachment`.
5. **nginx et `taskora-upstream`** : variables `$upstream_attachment_t1` … `t4` (défaut `api:80`) ; emplacements T1–T3 de l'écoute 80, **tous vers `api:80` en T0** ; ceux de 8088 (limites par emplacement, contrat `attachment-service.internal.yaml`) **reportés à T4** (commit `b133a21`, maintenu le 09/12/2026, architecture A-ATT-12 point 1 : `NginxClaimListenerStaticTest#onlyClaimIsRelayed` de board exige le seul claim sur 8088 ; amendement autorisé de ce test en T4 d'attachment, D-ATT-5) ; la clé `ATTACHMENT_T4_UPSTREAM` reste dans `taskora-upstream` ; en-têtes `nosniff` et CSP de `/uploads/` inchangés, rien d'autre ajouté au bloc `/uploads/` ; `valid()` rendu fermé par famille de clés (`BOARD_T*` → `api:80|board:8080`, `ATTACHMENT_T*` → `api:80|attachment:8080`, autre → refus) ; **migration au démarrage** du fichier d'amonts persistant (clés `ATTACHMENT_*` ajoutées à `api:80` seulement si toutes les clés d'origine sont présentes et valides ; `load` reste strict sinon ; `set` ne migre jamais) — avis de Manuel §7.3, **accepté**.
6. **Passes de `attachment-compat`** (projet `taskora-ci-attachment`, surcouches `board-dev` + `attachment-dev` + `attachment-ci`, profils identity, board, attachment ; secrets internes `openssl rand -hex 32` masqués, **tous distincts** : le job échoue si deux valeurs coïncident ; `ATTACHMENT_ROUTING_MARKER=on`) :
   1. migration du fichier d'amonts : cas (a) à (d) de l'avis de Manuel §7.3 ;
   2. **SC-ATTACH-018** : `./mvnw -B -ntp -pl attachment-service verify -Pcompat -Dtest=AttachmentRoutingCompatTest -Dsurefire.failIfNoSpecifiedTests=false -Dcompat.symfony.url=http://127.0.0.1:8081 -Dcompat.web.url=http://127.0.0.1:8080 -Dcompat.attachment.url=http://127.0.0.1:8084 -Dcompat.claim.url=http://127.0.0.1:8088` ; puis `taskora-upstream show` (`ATTACHMENT_T1_UPSTREAM` … `T4` = `api:80`) ; valeurs hors liste (`attachment:9999`, `board:8080` pour une clé `ATTACHMENT_*`) refusées sans rechargement ;
   3. **SC-ATTACH-025, pilote S3** : `-Dtest=StorageInteropCompatTest -Dcompat.storage.driver=s3` ; puis **pilote local** : recréation d'`api` et d'`attachment` avec la surcouche locale et `uploads-acl`, même projet, `-Dcompat.storage.driver=local` ;
   4. garde de dérive de l'oracle : sha256 des sources Symfony listées dans l'en-tête des JSON de `php-oracle/` (attachment-migration.md §12.1), comparés à `backend/` ; écart → échec avec le message « régénérer l'oracle » ;
   5. contrôle de fuite des journaux (motifs de board-compat, plus : les trois secrets internes, `ATTACHMENT_DB_PASSWORD`, les identifiants AWS factices, `X-Amz-Signature=` suivi d'autre chose que `…`, `X-Amz-Credential=`, toute clé `\d{4}/\d{2}/[a-f0-9]{32}` dans une ligne `INFO` d'`attachment`), puis `down -v` du **seul** projet CI.
   - **Garde « tests réellement exécutés »** : échec si `TEST-com.taskora.attachment.compat.AttachmentRoutingCompatTest.xml` ou `…StorageInteropCompatTest.xml` est absent, a 0 test exécuté, ou contient un test ignoré (pour `StorageInteropCompatTest`, une exécution par pilote).
   - identity et board jamais recréés ni redémarrés pendant les passes (`Id`, `StartedAt`, `RestartCount` comparés).
   - **Écart accepté (BackAli, 09/12/2026, A-ATT-12 point 2)** : les passes 2 et 3 n'utilisent pas les URL `127.0.0.1` ci-dessus ; les tests `compat` tournent dans le conteneur `docker/compat-runner` attaché au réseau `backend` du projet (`-Dcompat.symfony.url=http://api:80 -Dcompat.web.url=http://web:80 -Dcompat.claim.url=http://web:8088 -Dcompat.attachment.url=http://attachment:8080 -Dcompat.s3.endpoint=http://s3:9090`), Maven hors ligne après préchauffage, volume `uploads` monté pour le pilote local. Motif : l'émulateur S3 doit avoir la même adresse pour `api`, `attachment` et le test (URL présignées comparables) sans être publié. Conditions : bases de l'image épinglées par digest, image jamais publiée ni utilisée en exploitation, identifiants factices seulement, socket Docker monté dans ce seul conteneur jetable ; même garde « tests réellement exécutés ». La publication des ports sur l'hôte reste prouvée par `attachment-compose-check`.
7. **Exécution des tests `compat`** : `AttachmentRoutingCompatTest` et `StorageInteropCompatTest` sont **écrits par BackTesteur** et **exécutés par Manuel**, en local sur une pile jetable `taskora-att-t0-compat` à l'étape 4 (sous le verrou Docker, `down -v` à la fin), puis en CI par ce job.

## AT4. Schéma `taskora` dans les IT
Même mécanisme que §B4 de board, fichier propre au module : `services/attachment-service/src/test/resources/schema/taskora-schema.sql`, généré par `docker/mariadb/tools/taskora-schema.sh --output …` (outil existant, non modifié) et contrôlé par `--check` dans `attachment-build`. Le fichier de board n'est pas lu (gelé, PR #30).

## AT5. Seuils
Mêmes seuils que §5 et §B5, plus : 0 test `@Disabled` ou tag exclu non justifié ; Trivy HIGH/CRITICAL corrigeables = 0 ; `USER` de l'image différent de root ; oracles : 0 écart hors des listes de divergences du code (`TYPE_DIVERGENCES`, `SLUG_DIVERGENCES`, constantes DV-n) ; `attachment-compose-check` : toutes les conditions de SC-ATTACH-033.

## AT6. Commits de tests de référence (contrôle d'intégrité, T0)
`<sha-test-attachment-t0>` = commit `test(attachment): tranche T0` de BackTesteur (étape 1). Entre ce commit et la tête de branche, aucune modification de `services/attachment-service/src/test/**`, sauf un commit de correction de test **accepté par écrit** par BackAli (SHA et motif consignés dans la recette), qui ne peut que corriger une erreur du test ou le durcir. BackCodeur n'en écrit aucun.

**Valeurs après le rebase de Paul sur `origin/main` `8ec276d` (BackAli, 09/12/2026)** — les SHA d'avant rebase cités dans la revue (`ca6dbdb`, `2025730`) sont remplacés :
- `<sha-test-attachment-t0>` = **`f1367c5`** (`test(attachment): tranche T0`).
- Commits de test **acceptés** (autorisés par écrit par Paul, relus par BackAli ; motif complet dans le message de chaque commit) :
  | SHA | Motif | Effet sur les exigences |
  |---|---|---|
  | `873cca1` | ordre des `@DynamicPropertySource` (la classe de base masquait les surcharges : `ConfigurationGuardIT` voyait la sentinelle au lieu de `""`, `LogHygieneIT` tournait sur le pilote local au lieu de S3) ; `&` échappé dans le XML d'erreur S3 simulé ; recettes OpenRewrite mécaniques | **durcissement** : les deux IT éprouvent enfin le cas exigé ; aucune valeur attendue changée, aucune assertion retirée (revue boucle 1, §7) |
  | `7b0f47a` | SC-ATTACH-025, pilote local : la sonde écrivait en `www-data`, alors qu'`api` écrit avec l'uid effectif du processus (root, mesure M11) ; uid lu dynamiquement (`id -u`), sens 2 renforcé (fichier **et** sous-dossier), sondes supprimées et absence vérifiée | **correction d'une erreur du test, et durcissement** |
- Aucune autre modification de `services/attachment-service/src/test/**` entre `f1367c5` et la tête de branche ; aucun changement de `services/board-service/**` sur la branche.

## AT7. Suites de la revue T0 boucle 1 (BackAli → Manuel, 09/12/2026)
1. `.env.example:78` : remplacer la valeur d'exemple de `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` par une valeur de **moins de 32 caractères**, `change_me_board_to_attachment` (29), et ajouter au-dessus le commentaire « à générer par `openssl rand -hex 32` ; une valeur de moins de 32 caractères est refusée au démarrage (A-ATT-7) ». Ainsi un `.env` copié sans changement fait refuser le démarrage au lieu de démarrer avec un secret public (mineur 11). Aucun autre fichier.
2. Aucun workflow à modifier pour les exclusions Sonar (A-ATT-11 : propriétés de `services/pom.xml`, lues par `attachment-sonar` tel qu'il est).
3. L'écart `docker/compat-runner` est accepté (AT3 point 6, A-ATT-12 point 2) : rien à changer.

## AT8. Tranche T1 d'attachment-service (BackAli → Manuel, 09/12/2026)
Références : ordre de travail T1 §5, contrat `attachment-service.yaml` (T1 publiée, `x-tranches.T1.mirror`), A-ATT-13 à A-ATT-17, attachment-migration.md §1.7 et §12.5. **Aucune route basculée** : `ATTACHMENT_T1_UPSTREAM` … `T4` restent `api:80` partout ; le profil `attachment` n'est pas activé en production ; aucune pile `taskora` ni `taskora-e2e` touchée.
1. **`verify` (attachment-build)** : commande inchangée. Elle inclut désormais les IT de T1 (`S3DeliveryIT`, `LocalDeliveryIT`, `UploadPathSecurityIT`, `ContentIT`, `UploadPublicAccessIT`, `T1AccessMatrixIT`, `DownloadNameQueryIT`, `StorageFailureIT`, `VerifyCommandIT`, `LogHygieneIT` étendu) et le tag `volume` (`ContentStreamingIT`, `LocalDeliveryIT#centMio` : 100 Mio, 20 téléchargements simultanés). Le tag `volume` **n'est pas exclu** de `verify`. Durée attendue < 15 min ; au-delà de 25 min, le signaler à BackAli (aucun test retiré en silence).
2. **Passes T1 d'`attachment-compat`** (même projet, même `docker/compat-runner`, même règle d'adresses qu'AT3 point 6 ; en-tête `Host: taskora.exemple.test` envoyé aux deux amonts), après les passes de T0 :
   1. jeu de données semé **par l'API Symfony** (`T1MirrorSeed`, classe de test : téléversements réels puis ajustements SQL synthétiques, comptes `@exemple.test`) ;
   2. **pilote S3, mode 302** : `-Pcompat -Dtest='T1MirrorCompatibilityTest,MirrorScopeTest,CrossWritersReadCompatTest' -Dcompat.storage.driver=s3 -Dcompat.s3.public-url=` ;
   3. **pilote S3, mode 301** : recréation d'`api` **et** d'`attachment` avec `AWS_S3_PUBLIC_URL=https://cdn.exemple.test/` (même valeur des deux côtés), puis `-Dtest=T1MirrorCompatibilityTest -Dcompat.storage.driver=s3 -Dcompat.s3.public-url=https://cdn.exemple.test/` ;
   4. **pilote local** : recréation avec la surcouche locale et `uploads-acl`, `-Dtest='T1MirrorCompatibilityTest,MirrorScopeTest,CrossWritersReadCompatTest' -Dcompat.storage.driver=local -Dcompat.local.symfony-prefix=/index.php` (référence `UploadController`, D-ATT-13 = b par défaut) ;
   5. **à travers `web`** (`-Dtest=T1WebPathCompatTest`) : `/uploads/<clé>` et `/api/attachments/{id}/content` via `http://web:80` avec `ATTACHMENT_T1_UPSTREAM=api:80` **seulement** (aucune bascule, même en CI) : présence de `nosniff` et de la CSP ajoutés par nginx, requêtes refusées par nginx (octet nul, caractère de contrôle brut) ;
   6. garde de dérive de l'oracle (AT3 point 6.4) étendue aux sources des entrées O15 à O19 (`InputBag`, `ParameterBag`, `RedirectResponse`, `BinaryFileResponse`, `ArgumentResolver`), et garde des pages de référence : `services/attachment-service/src/test/resources/t1/*`, le gabarit de redirection et le gabarit d'erreur de `src/main/resources` **identiques octet pour octet** à `docs/contracts/fixtures/attachment-service/t1/` (diff vide) ;
   7. `docker compose down -v` du seul projet CI.
3. **Garde « tests réellement exécutés »** (extension d'AT3) : échec si l'un des rapports `TEST-com.taskora.attachment.compat.{T1MirrorCompatibilityTest,MirrorScopeTest,CrossWritersReadCompatTest,T1WebPathCompatTest}.xml` est absent, a 0 test ou un test ignoré ; `T1MirrorCompatibilityTest` doit avoir tourné **trois fois** (s3-302, s3-301, local : un rapport par passe, renommé avec le suffixe de la passe) ; dans le rapport Failsafe de `verify`, chacune des classes du point 1 doit avoir ≥ 1 test exécuté et 0 ignoré, `ContentStreamingIT` compris.
4. **Contrôle de fuite** (AT3 point 6.5, étendu) : en plus des motifs de T0, échec si les journaux d'`attachment` contiennent, à tout niveau : `X-Amz-Signature=` suivi d'autre chose que `…`, `X-Amz-Credential=`, `response-content-disposition`, une clé `\d{4}/\d{2}/[a-f0-9]{32}`, `Bearer `, `eyJ` (jeton), un nom du jeu semé (liste exportée par `T1MirrorSeed` dans `target/compat/seed-names.txt`), une adresse `@exemple.test`, une trace de pile (`\tat `), ou une ligne `ERROR` pendant les passes de coupure client (A-ATT-14 point 7). Les journaux d'`api` ne sont pas soumis à ce contrôle (AF-T1-11 : Symfony journalise l'URL S3).
5. **SC-ATTACH-043, latence** (pile jetable locale, pas en CI partagée) : projet `taskora-att-t1-latency`, **sous le verrou Docker** (`timeout 30 docker version` puis `df -h` d'abord ; Docker muet → arrêt et compte rendu, jamais de redémarrage de Docker Desktop), surcouche **dédiée** `docker-compose.attachment-latency.yml` (jetable, jamais fusionnée dans les autres) qui ajoute à `web` un `log_format` avec `$request_time` et `$upstream_response_time` et deux emplacements de mesure **dans cette surcouche seulement** : `/__lat/api/uploads/` → `api:80`, `/__lat/att/uploads/` → `attachment:8080` (réécriture vers `/uploads/`). Jeu de 200 clés semées par l'API (mélange du §12 : images, PDF, bureautique, une vidéo de 5 Mio). Q1 ouverte : **mesurer les deux pilotes** (`s3`, puis `local`). Charge : 1 000 requêtes par amont, 10 en parallèle, après 100 requêtes de chauffe non comptées, ordre entrelacé. Rapport : p50, p95, p99 de `$upstream_response_time` par amont et par pilote, et le critère **D-T1-1 = b** : « bloquant pour la bascule si p95(attachment) > p95(Symfony) + 20 ms ». Pile, volumes, réseau, images de travail supprimés à la fin. La valeur M12 (production) n'est **pas** mesurée ici.
6. **M1 à M12 : préparation seulement, aucune exécution réelle.** Rédiger `docs/ops/attachment-t1-mesures.md` (commandes SQL en lecture seule, comptes, rendu chiffré attendu, sans donnée personnelle) et les **jouer à blanc** sur une base jetable `taskora-att-t1-dryrun` semée de données synthétiques (même schéma par `taskora-schema.sql`), sous le verrou, supprimée à la fin. Chaque mesure réelle attend l'accord explicite de l'utilisateur, une par une (Paul le demande). M11 : commande `find … -printf '%u:%g %m\n' | sort | uniq -c` préparée pour le volume, jamais lancée sur le vrai volume `uploads`. M12 : lecture du journal d'accès de `web` préparée, jamais lancée sur la pile `taskora` (surveillance de 48 h en cours).
7. **Notes de configuration nginx** (rien à changer en T1) : l'emplacement `^~ /uploads/` a `proxy_read_timeout 60s` ; l'emplacement `/content` garde 300 s (A-ATT-14 point 7). Avant la bascule de T1, Manuel confirmera que les deux valeurs s'appliquent aussi à `attachment:8080`.
8. **Commits de tests de référence (T1)** :
   - `<sha-test-attachment-t1>` = commit `test(attachment): tranche T1` de BackTesteur ;
   - au plus un commit (a) `test(attachment): gardes de contrat ouvertes à T1`, **antérieur** au commit de référence, limité au mineur 6 (`S2699` d'`AttachmentDbPrivilegesIT` : `assertThatCode(…).doesNotThrowAnyException()` à la place de l'appel nu, aucune exigence retirée) et, nommément, à toute garde de T0 que la publication de T1 rend fausse par construction. Constat de BackAli à l'étape 0 : `ContractCoverageTest` reste vrai (9 opérations, `x-tranches.T0.routes` vide), `ContentSniffingOracleTest` reste vrai (Q-T0-1 = b par `MimeRefinement`, A-ATT-16) ; **aucune autre garde n'est attendue** dans (a) : toute entrée supplémentaire doit être justifiée par écrit dans le message de commit et acceptée par BackAli ;
   - entre `<sha-test-attachment-t1>` et la tête de branche, aucune modification de `services/attachment-service/src/test/**` ; aucun changement de `services/board-service/**`, `backend/**`, `docs/specs/phase-3-*`.

## AT9. Passes compat de T1 d'attachment-service (BackAli → Manuel, 14/12/2026)
Statut : **ouverte**. Remplace AT8 points 2, 3 et 4 (les points 1, 5, 6, 7 et 8 d'AT8 restent valables). Origine : recette T1 ([2026-12-14-attachment-t1-recette.md](../../reviews/2026-12-14-attachment-t1-recette.md), réserve R1 et §6), ordre de travail T1 §5 point 2, décision de Paul du 14/12/2026. Objectif : **SC-ATTACH-034, 036, 037 et 038 réellement exécutés dans `attachment-compat` de la PR**, sur les deux pilotes. Aucune route basculée hors du projet jetable `taskora-ci-attachment` ; aucune pile `taskora` ni `taskora-e2e` touchée ; aucun secret ajouté (secrets éphémères existants seulement).

### AT9.0 Prérequis (relevés dans le code au 14/12/2026, à lever avant ou avec AT9)
| # | Constat | Effet si non levé | Action |
|---|---|---|---|
| P1 | `frontend/nginx.conf` : `location ~ ^/api/attachments/[^/]+/content$` envoie **toutes les méthodes** à `$upstream_attachment_t1`. Or `AttachmentRoutingT1CompatTest#t1NeighboursStaySymfony` exige que `POST /api/attachments/999999/content` reste sur Symfony, et `RoutingMarkerFilter` (ordre `HIGHEST_PRECEDENCE`) pose le marqueur avant `ContentMethodGateFilter`. | passe de bascule 2 **rouge à coup sûr** | **Décision BackAli** (à confirmer par Paul ; aucun test modifié) : seules `GET` et `HEAD` de `/content` suivent l'amont de T1, les autres méthodes vont à `api:80`. Mise en œuvre (Manuel) : au niveau `http`, `map $request_method $upstream_attachment_t1_content { GET $upstream_attachment_t1; HEAD $upstream_attachment_t1; default api:80; }`, et dans l'emplacement `/content` : `set $attachment_upstream "http://$upstream_attachment_t1_content";`. Rien d'autre ne change (délais 300 s, en-têtes). SC-ATTACH-036 ne route que `GET|HEAD` ; le 405 d'attachment-service reste une défense en profondeur. `^~ /uploads/` inchangé (AF-T1-6 : 404 HTML pour toute méthode, identique des deux côtés). |
| P2 | `docker-compose.attachment-ci.yml` fige `AWS_S3_PUBLIC_URL: ""` pour `api` et `attachment`. | passe s3-301 impossible | remplacer, pour les deux services, par `AWS_S3_PUBLIC_URL: ${ATTACHMENT_CI_S3_PUBLIC_URL:-}` (même variable des deux côtés). `attachment-compose-check` inchangé. |
| P3 | `target/compat/seed-names.txt` (AT8 point 4) n'est produit par **aucune** classe (`T1MirrorSeed` n'écrit rien). | contrôle des noms inopérant | liste **fixe** dans le workflow (AT9.4) ; les nouvelles classes de R3 et R4 nomment leurs fichiers et comptes avec le préfixe `att-compat-` (ordre de travail de BackTesteur). |
| P4 | `-Dcompat.s3.public-url` et `-Dcompat.local.symfony-prefix` (AT8 point 2) ne sont lues par aucune classe. Le préfixe `/index.php` est codé dans `T1MirrorSeed#symfonyPath` (pilote `local`). `compat.web.upstream` (javadoc de `T1WebPathCompatTest`) n'est pas lue non plus. | aucun (propriétés ignorées) | ne pas les passer. La passe 301 se distingue par la seule recréation d'`api` et d'`attachment` (P2). |
| P5 | `compat-run.sh` n'accepte qu'**une** classe (rapport et garde calculés sur `$class`). | `-Dtest='A,B'` ou `-Dtest='A#m'` : garde en échec ou faussée | étendre le script (AT9.2). |
| P6 | Les journaux d'un conteneur recréé sont perdus : le contrôle de fuite actuel ne voit que les derniers `api` et `attachment` (trou déjà présent en T0 pour la passe S3). | fuite de la passe s3-302 ou s3-301 invisible | capturer les journaux d'`attachment` (et le journal complet) **avant chaque recréation** (AT9.4). |
| P7 | `resolver 127.0.0.11 valid=10s` dans nginx : après recréation d'`api` ou d'`attachment`, `web` peut viser l'ancienne adresse pendant 10 s. | 502 intermittents dans les passes à travers `web` | après chaque recréation, attendre que `curl -s -o /dev/null -w '%{http_code}' -H 'Host: taskora.exemple.test' http://127.0.0.1:8080/uploads/2026/12/0123456789abcdef0123456789abcdef/absent.pdf` rende 404 (pas 502), au plus 60 s. |
| P8 | AT8 point 3 cite `ContentIT` et `ContentStreamingIT`, qui n'existent pas. | garde de `verify` inapplicable | noms corrigés en AT9.5. |
| P9 | AT8 point 4 : « ligne `ERROR` pendant les passes de coupure client » : aucune passe compat ne coupe un client (la coupure est éprouvée en IT : `StreamingContract#clientCut`, `StorageFailureIT#cutAfterHeaders`, et les journaux par `LogHygieneWebIT`). | — | retiré du contrôle compat. |
| P10 | Classes R3 et R4 pas encore écrites (`JdbcUserDirectoryIT`, `IdentityTokenContentIT`, `BoardCommentWriterCompatTest`, `TrelloTransferWriterCompatTest`, `IdentityTokenCompatTest`). | garde rouge (rapport absent) | ordre de travail BackTesteur du 14/12/2026 ; la garde AT9 les exige **dès leur commit**. Tant qu'elles n'existent pas, Manuel peut livrer AT9 sans elles **dans une branche** : la PR n'est fusionnable qu'avec la garde complète. |

### AT9.1 Valeurs communes
- Projet, surcouches, profils, secrets éphémères, préchauffage Maven, image `docker/compat-runner`, adresses dans le réseau `backend` : **inchangés** (AT3 point 6, écart A-ATT-12 point 2).
- Toute passe T1 ajoute aux propriétés de `compat-run.sh` : `-Dcompat.board.url=http://board:8080 -Dcompat.identity.url=http://identity:8080` (lues par les nouvelles classes R3/R4 ; déjà déclarées dans `services/pom.xml`, sans effet sur les autres).
- État de référence relevé après « Attendre … » : `identity`, `board` (existant) **et `web`** (`{{.Id}} {{.State.StartedAt}} {{.RestartCount}}`). `identity`, `board` et `web` ne sont **jamais** recréés ni redémarrés ; contrôle après chaque bloc (AT9.3).
- `timeout-minutes` d'`attachment-compat` : 60 → **90**. Au-delà, le signaler à BackAli ; aucune passe retirée en silence.

### AT9.2 `compat-run.sh` étendu (P5)
Usage : `compat-run.sh <suffixe> <pilote s3|local> <liste> [-Dprop=… …]`, où `<liste>` est passée telle quelle à `-Dtest` (`A,B,C` ; `A#m1+m2` admis).
- Garde, **pour chaque élément** de la liste : `classe = élément jusqu'au premier #` ; rapport `services/attachment-service/target/surefire-reports/TEST-com.taskora.attachment.compat.<classe>-<suffixe>.xml` présent, `tests` ≥ 1, `skipped="0"`, `failures="0"`, `errors="0"` ; sinon `::error::<classe> (<suffixe>) : …` et échec.
- Pour les tests paramétrés, la garde exige en plus le nombre minimal de `<testcase` indiqué au tableau AT9.3 (colonne « min ») : un corpus vidé ne doit pas passer.
- Le reste du script (montage `uploads` en `local`, identifiants S3 factices, Maven `-o`) est inchangé.

### AT9.3 Passes (dans cet ordre, après les passes de T0 de chaque pilote)
Notation : `R <suffixe> <pilote> <liste>` = `bash "$RUNNER_TEMP/compat-run.sh" <suffixe> <pilote> <liste> -Dcompat.board.url=http://board:8080 -Dcompat.identity.url=http://identity:8080`. `SET v` = `$COMPOSE exec -T web taskora-upstream set ATTACHMENT_T1_UPSTREAM=v`, suivi de `taskora-upstream show` (attendu : `ATTACHMENT_T1_UPSTREAM=v`, `T2` à `T4` = `api:80`, clés `BOARD_*` et `IDENTITY_*` égales au relevé initial) et du contrôle « `web` non recréé » (`Id`, `StartedAt`, `RestartCount` égaux au relevé ; un rechargement nginx ne change aucun des trois).

**Bloc S3, mode 302** (pile de départ, `AWS_S3_PUBLIC_URL` vide), après « SC-ATTACH-025 — StorageInteropCompatTest, pilote S3 » :
| Étape | Commande | SC | min |
|---|---|---|---|
| S1 | `R s3-302 s3 T1MirrorCompatibilityTest,MirrorScopeTest,CrossWritersReadCompatTest,BoardCommentWriterCompatTest,TrelloTransferWriterCompatTest,IdentityTokenCompatTest` | 034 (miroir), 037, 038, 039 | `T1MirrorCompatibilityTest` ≥ 37 (36 cas comparés de `#same` + `#identifierDivergence`) |
| S2 | `R web-api-s3 s3 T1WebPathCompatTest` (amont T1 = `api:80`) | 036 | ≥ 70 (chemins `/uploads/` de `t0-route-match.json`) |
| S3 | bascule passe 1 : `R bascule1-s3 s3 AttachmentRoutingCompatTest` | 036 (T1 sur Symfony), 018 | 3 |
| S4 | `SET attachment:8080` | 036 | — |
| S5 | bascule passe 2 : `R bascule2-s3 s3 'AttachmentRoutingT1CompatTest,AttachmentRoutingCompatTest#boardAndIdentityUnchanged+markerActiveOnDirectPort,T1WebPathCompatTest'` | 036 | `AttachmentRoutingT1CompatTest` 2 ; `AttachmentRoutingCompatTest` 2 ; `T1WebPathCompatTest` ≥ 70 |
| S6 | `SET api:80` (dans un `trap` du pas S5 : le retour est fait même si S5 échoue) | 036 | — |
| S7 | bascule passe 3 : `R bascule3-s3 s3 AttachmentRoutingCompatTest` | 036 (retour) | 3 |
| S8 | `unchanged.sh s3-t1` (identity, board, **web**) | — | — |

Remarques : à la passe 2, `AttachmentRoutingCompatTest#t0AllOnSymfony` **ne doit pas** tourner (il échoue par construction quand T1 est basculée) ; `T1WebPathCompatTest` tourne aux deux valeurs de l'amont, comme le déclare sa javadoc (SC-ATTACH-036 : chemins bruts identiques, `nosniff` et CSP posés par nginx).

**Bloc S3, mode 301** :
1. Capturer les journaux (AT9.4, phase `s3-302`).
2. Recréation d'`api` **et** d'`attachment` : `ATTACHMENT_CI_S3_PUBLIC_URL=https://cdn.exemple.test/ $COMPOSE up -d --no-build --force-recreate api attachment` ; attendre `healthy` (300 s) ; vérifier `printenv AWS_S3_PUBLIC_URL` = `https://cdn.exemple.test/` **dans les deux** ; attente P7.
3. `R s3-301 s3 T1MirrorCompatibilityTest` (min ≥ 37).
4. `unchanged.sh s3-301`.
Le pas « bascule sur le pilote local » de T0 n'exporte pas `ATTACHMENT_CI_S3_PUBLIC_URL` : la valeur revient à vide à la recréation suivante (le vérifier : `printenv AWS_S3_PUBLIC_URL` vide dans `attachment` après la bascule locale).

**Bloc local**, après « SC-ATTACH-025 — StorageInteropCompatTest, pilote local » (capturer d'abord les journaux de la phase `s3-301`, **avant** la recréation locale de T0 ; attente P7 après elle) :
| Étape | Commande |
|---|---|
| L1 | `R local local T1MirrorCompatibilityTest,MirrorScopeTest,CrossWritersReadCompatTest,BoardCommentWriterCompatTest,TrelloTransferWriterCompatTest,IdentityTokenCompatTest` |
| L2 | `R web-api-local local T1WebPathCompatTest` |
| L3 | `R bascule1-local local AttachmentRoutingCompatTest` |
| L4 | `SET attachment:8080` |
| L5 | `R bascule2-local local 'AttachmentRoutingT1CompatTest,AttachmentRoutingCompatTest#boardAndIdentityUnchanged+markerActiveOnDirectPort,T1WebPathCompatTest'` |
| L6 | `SET api:80` (trap, comme S6) |
| L7 | `R bascule3-local local AttachmentRoutingCompatTest` |
| L8 | `unchanged.sh local-t1` |
Mêmes minimums qu'en S3.

**Gardes de sources** (AT8 point 2.6, reprises telles quelles) : dérive de l'oracle étendue aux entrées O15 à O19 ; `diff -r services/attachment-service/src/test/resources/t1/ docs/contracts/fixtures/attachment-service/t1/` vide, plus les gabarits de redirection et d'erreur de `src/main/resources` identiques octet pour octet à leur copie de `fixtures/…/t1/`.

**Fin** : `down -v --remove-orphans` du seul projet CI (inchangé).

### AT9.4 Contrôle de fuite (remplace AT8 point 4 ; P3, P6, P9)
- **Capture par phase** : avant chaque recréation (`s3-302` avant le mode 301, `s3-301` avant la bascule locale) et en fin de job (`local`), `$COMPOSE logs --no-color attachment > "$RUNNER_TEMP/compose-logs/attachment-<phase>.log"` et `$COMPOSE logs --no-color > "$RUNNER_TEMP/compose-logs/compose-<phase>.log"`. Fichiers supprimés si une fuite est trouvée (règle existante : journaux publiés seulement s'ils sont propres et que le job a échoué).
- **Tous les journaux** (`compose-*.log`) : motifs de T0 inchangés (secrets éphémères, identifiants AWS factices, `eyJ….eyJ…`, `X-Amz-Signature|Credential|Security-Token` autre que `…`).
- **Journaux d'`attachment`** (`attachment-*.log`), **à tout niveau** : `X-Amz-Signature=` suivi d'autre chose que `…` ; `X-Amz-Credential=` ; `response-content-disposition` ; `[0-9]{4}/[0-9]{2}/[a-f0-9]{32}` ; `Bearer ` ; `eyJ` ; `@exemple\.test` ; `att-compat-` ; les noms semés `png.png`, `pdf-minimal.pdf`, `image.svg`, `donnees.csv`, `renomme.pdf` (liste fixe de `T1MirrorSeed` et `CrossWritersReadCompatTest`, recherche `grep -F`) ; une trace de pile (`^\s+at [a-z]` ou tabulation suivie de `at `).
- Les journaux d'`api` ne sont pas soumis aux motifs propres à `attachment` (AF-T1-11).

### AT9.5 Garde « tests réellement exécutés » de `verify` (attachment-build ; remplace AT8 point 3, dernière phrase ; P8)
Après `./mvnw … verify` (même commande), étape bloquante : pour chaque classe ci-dessous, le rapport existe, `tests` ≥ 1, `skipped="0"`. Rapports Failsafe `services/attachment-service/target/failsafe-reports/TEST-com.taskora.attachment.<paquet>.<Classe>.xml` :
- `adapter.in.web` : `LocalDeliveryIT`, `S3DeliveryIT`, `S3PublicDeliveryIT`, `LocalRangeOracleIT`, `UploadPathSecurityIT`, `UploadPublicAccessIT`, `LocalContentIT`, `S3ContentIT`, `ContentIdOracleIT`, `T1AccessMatrixIT`, `StorageFailureIT`, `LocalStreamingIT`, `S3StreamingIT`, **`IdentityTokenContentIT`** (R3) ;
- `adapter.out.persistence` : `DownloadNameQueryIT`, **`JdbcUserDirectoryIT`** (R3) ;
- `adapter.in.cli` : `VerifyCommandIT` ; `security` : `LogHygieneIT`, `LogHygieneWebIT`.
- Tag `volume` réellement joué : `<testcase name=` contenant `hundredMib`, `twentyConcurrent` et `clientCut` dans **chacun** de `LocalStreamingIT` et `S3StreamingIT`, et `centMio` dans `LocalDeliveryIT`.
Rapports Surefire `…/surefire-reports/TEST-com.taskora.attachment.<paquet>.<Classe>.xml` : `architecture.ArchitectureT1Test`, `application.service.DeliverUploadServiceTest`, `application.service.AuthenticatedUserResolverTest`, `contract.T1FixturesIdentityTest`, `adapter.in.web.RedirectBodyOracleTest`, `domain.model.SymfonyCacheControlTest`.

### AT9.6 Ce qui fait échouer le job
1. Un rapport attendu (AT9.3, AT9.5) absent, à 0 test, avec un test ignoré, en échec ou en erreur, ou sous le minimum de cas.
2. `taskora-upstream set` refusé pour une valeur de la liste, `show` différent de l'attendu après `SET`, ou amont T1 resté à `attachment:8080` en fin de bloc (le `trap` de S6/L6 doit l'avoir remis ; échec **en plus** de l'échec de S5/L5).
3. `web`, `identity` ou `board` recréé ou redémarré (`Id`, `StartedAt`, `RestartCount`).
4. `AWS_S3_PUBLIC_URL` d'`api` ou d'`attachment` différent de l'attendu (301 : la valeur ; local : vide).
5. Fuite (AT9.4), dérive de l'oracle ou écart des pages de référence.
6. `api` ou `attachment` non `healthy` après recréation (300 s), ou `web` toujours en 502 après 60 s (P7).

### AT9.7 Rapports publiés
`attachment-compat-reports` (inchangé : `surefire-reports/`), qui contient alors, par pilote : `TEST-com.taskora.attachment.compat.<Classe>-<suffixe>.xml` pour les suffixes `s3-302`, `s3-301`, `local`, `web-api-s3`, `web-api-local`, `bascule1-s3`, `bascule2-s3`, `bascule3-s3`, `bascule1-local`, `bascule2-local`, `bascule3-local`, en plus de ceux de T0 (`routage`, `s3`, `local`). `T1MirrorCompatibilityTest` y figure **trois fois** (`s3-302`, `s3-301`, `local`). Résumé dans `$GITHUB_STEP_SUMMARY` : une ligne par rapport (classe, suffixe, tests, durée).

### AT9.8 Dépendances
- P1 et P2 sont des modifications de Manuel (`frontend/nginx.conf`, `docker-compose.attachment-ci.yml`) ; elles relancent `board_compat`, `identity_compat`, `frontend` et `attachment_compat` (zones AT1) : tous doivent rester verts.
- Les classes de R3 et R4 (P10) sont écrites par BackTesteur dans la même branche ; la garde AT9 les exige nommément.
- Commit de référence des tests de T1 (AT8 point 8) : les nouvelles classes et le commit de titres (m9, m10) sont des **ajouts autorisés par Paul le 14/12/2026** ; leurs SHA seront consignés par BackAli à la recette, avec la règle d'AT8 point 8 pour tout le reste.

### AT9.9 Avenant (BackAli, 14/12/2026, revue boucle 3, mineur m2)
**Remplace la sonde d'AT9.0 P7** (rien d'autre ne change dans P7 : même délai de 60 s, même échec AT9.6 point 6). La sonde réelle de `docker/compat-runner/attachment-stack.sh` (`wait-web`) est **acceptée telle quelle** :
`curl -s -o /dev/null -w '%{http_code}' -H 'Host: taskora.exemple.test' http://127.0.0.1:8080/uploads/absent.pdf` doit rendre **404** (pas 502), au plus 60 s, interrogée toutes les 2 s.
- Motif : `absent.pdf` est une clé **hors motif** (`KeyPattern`), donc 404 HTML de Symfony (et d'attachment-service) **dans les trois modes** (`s3` 302, `s3` 301 avec `AWS_S3_PUBLIC_URL`, `local`), quel que soit l'amont de T1. La clé valide proposée en P7 (`2026/12/0123…cdef/absent.pdf`) est redirigée en S3 sans contrôle d'existence (302 ou 301, AF-T1-5) : elle ne pouvait pas servir de sonde commune.
- Ce que la sonde prouve : `web` résout de nouveau l'amont recréé (fin des 502 du `resolver valid=10s`). Elle ne prouve pas le mode de diffusion : celui-ci reste vérifié par `printenv AWS_S3_PUBLIC_URL` (AT9.3, bloc S3 mode 301, et AT9.6 point 4).

# Tickets séparés backend (hors de la PR en cours)
Consignés ici parce qu'ils se vérifient par un **miroir en CI** (jobs `identity-compat` et `board-compat`). Chaque ticket a son propre ordre de travail et sa propre branche ; il n'est **jamais** traité dans la PR qui l'a révélé.

## TK-1. F4 et F3 probables dans identity-service et board-service (BackAli, 14/12/2026)
Statut : **401 corrigé le 15/12/2026 (PR #47, `fix/tk1-identity-board-401-json`) ; écarts 405, 404 route inconnue, 400 non ASCII et 401 « Unable to find key » acceptés comme divergences (D-TK1-1, décidée le 15/12/2026 par l'utilisateur)** (voir « Suite donnée (15/12/2026) » après « Vérification demandée »). **Ne pas corriger dans la PR #42** (`feat/attachment-t1`). Origine : diagnostic des passes AT9 d'attachment-service (run 49270578908, `e706aa4`), écarts F4 (en-têtes du 401) et F3 (encodage JSON du 405), dont la cause est un code **copié** d'identity et de board (A-ATT-5 : copie, pas de module partagé).

**Constats dans le code** (lecture au 14/12/2026, non joués) :
1. **401 (F4)** : `LexikAuthenticationEntryPoint.write` d'identity (`services/identity-service/src/main/java/com/taskora/identity/adapter/in/web/security/LexikAuthenticationEntryPoint.java`) appelle `setContentType("application/json")` **puis** `setCharacterEncoding("UTF-8")` : Tomcat émet `Content-Type: application/json;charset=UTF-8`, alors que Lexik (sous-classe de `JsonResponse`) émet `application/json` sans `charset`. Aucun `Cache-Control` n'est posé, alors que Symfony envoie `Cache-Control: no-cache, private`. Celui de board (`services/board-service/src/main/java/com/taskora/board/adapter/in/web/security/LexikAuthenticationEntryPoint.java`) a le même code (mêmes deux appels, aucun `Cache-Control`).
2. **405 et erreurs JSON (F3, peut-être)** : les `ApiErrorHandler` d'identity et de board sérialisent par Jackson (`Map.of("error", …)`). Jackson n'applique pas les options 15 de `JsonResponse` : non-ASCII en clair (`é` au lieu de l'échappement `\u00e9`), `/` non échappé, guillemet en `\"`. Exemple : le 405 de board, `Méthode non autorisée.`. À comparer aussi aux 404, 400 et 500 JSON des deux services (règle « Corps JSON » d'`attachment-service.yaml`, `info.description`).
3. **Pourquoi les miroirs existants ne l'ont pas vu** : `MirrorCompatibilityTest` d'identity ne compare que le statut, le corps décodé et `WWW-Authenticate` ; `BoardMirrorCompatibilityTest` ne compare pas `Cache-Control` ni `Content-Type`.

**Enjeu** : identity est **en production depuis le 04/12/2026** (bascule de T1 le 07/12 sur la pile locale), board aussi pour ses tranches basculées. Un client qui lit `Content-Type` à l'égalité stricte, ou un cache intermédiaire sans `Cache-Control`, peut se comporter autrement qu'avec Symfony. Gravité à établir par le miroir, pas avant.

**Constat joué (14/12/2026)** : requêtes `GET` anonymes, pile locale, même requête envoyée aux services (port 8080, via `web`) et à Symfony (port 8081, `api`). Aucune donnée lue ni écrite.

| Requête | Services Java | Symfony |
|---|---|---|
| `/api/me` et `/api/boards` sans jeton, `/api/me` jeton invalide : statut, corps, `WWW-Authenticate: Bearer` | identiques | identiques |
| mêmes requêtes : `Content-Type` | `application/json;charset=UTF-8` | `application/json` |
| mêmes requêtes et 405 : `Cache-Control` | `no-cache, no-store, max-age=0, must-revalidate` | `no-cache, private` |
| `GET /api/auth/login` (405) : en-tête `Allow` | `POST` | absent |
| même 405 : corps | `{"error":"Méthode non autorisée."}` | `{"error":"No route found for \u0022GET http:…\u0022: Method Not Allowed (Allow: POST)"}` |

Le constat 1 est donc à corriger sur un point : `Cache-Control` n'est pas absent, les services envoient la valeur par défaut de Spring Security, **plus stricte** que celle de Symfony (pas de risque de mise en cache). Gravité faible : statuts et corps des 401 identiques ; aucun écart visible dans le front n'est connu (non testé ici).

**Non joués** : jeton expiré, 404 et 400 JSON, 405 de board (demandent un jeton). Ils restent à couvrir par les cas de miroir ci-dessous.

**Vérification demandée (avant toute correction)** :
1. BackTesteur ajoute (ajout seul, aucun test existant modifié) des cas de miroir pour identity et board : 401 sans jeton, jeton invalide, jeton expiré ; 405 sur une route connue ; un 404 JSON et un 400 JSON avec un message non ASCII. Comparaison : statut, **corps octet pour octet**, `Cache-Control` exact, `Content-Type` avec la règle DV-14 (espaces autour de `;` seulement, casse exacte), `WWW-Authenticate`.
2. Manuel les joue dans `identity-compat` et `board-compat` (pile jetable de CI, jamais la pile `taskora`).
3. Selon le résultat, BackAli décide pour chaque écart confirmé : corriger (ordre de travail dédié, branche `fix/<id>-identity-board-401-json`) ou consigner une divergence décidée, avec l'accord de Paul ; tout changement visible en production passe par l'utilisateur.

**Suite donnée (15/12/2026, PR #47, branche `fix/tk1-identity-board-401-json`)** :
- **Miroir ajouté** (ajout seul, aucun test existant modifié) : `ErrorEnvelopeMirrorCompatibilityTest` dans `identity-service` (`compat`) et `board-service` (`compat`) : statut, corps octet pour octet, `Cache-Control` exact, `Content-Type` (DV-14), `WWW-Authenticate`, `Allow`. Cas : 401 sans jeton, jeton invalide, jeton expiré (signé par une clé jetable : « Expired » l'emporte sur la signature) ; 405 ; 404 route inconnue (et tableau inexistant pour board) ; 400 à message non ASCII. Les 401 sont comparés sans réserve. Les écarts de 405/404/400 sont listés dans `PENDING_DECISION` (non assertés, écrits dans la sortie du test) ; statut et `Content-Type` y restent assertés. Une fois la décision prise : retirer l'entrée (corrigé) ou la passer en divergence consignée. Les cas sont à jouer par Manuel dans `identity-compat` et `board-compat`.
- **401 corrigé** : `LexikAuthenticationEntryPoint` d'identity et de board posent `Cache-Control: no-cache, private` et `Content-Type: application/json` sans charset, comme attachment-service. IT `UnauthorizedEnvelopeIT` dans chaque service (jouées en local : 3/3).
- **Écart nouveau, 401 « Unable to find key "username" … »** (lecture du code, non jouée, non testable sans la clé privée) : le message contient un guillemet ; Jackson l'émet `\"`, `JsonResponse` de Symfony `\u0022`. Non corrigé.
- **Divergences acceptées, aucune correction (D-TK1-1, [decisions.md](../../specs/decisions.md), décidée le 15/12/2026 par l'utilisateur)** : 405 (`Allow`, corps, `Cache-Control`), 404 route inconnue (corps, `Cache-Control`), 400 avec message non ASCII (corps, `Cache-Control`), guillemet du 401 « Unable to find key ». Reste à décider : le `Cache-Control` du 404 d'un tableau inexistant côté board (non joué).

---

# Demande CI/CD backend — notification-service (phase 5)

Demandeur : BackAli. Destinataire : Manuel. Statut : **ouverte** (14/12/2026, étape 0 de la tranche T0).
Références : architecture §12 (N-ADR-1 à N-ADR-8), [notification-migration.md](../../architecture/notification-migration.md) (§1 vérification des faits, §3 droits exacts, §4 oracle, §5 divergences), contrats `docs/contracts/openapi/notification-service*.yaml`, ordre de travail `docs/specs/phase-5-notification-workorder-t0.md`. L'avis d'infrastructure de Manuel (ordre de travail §5 point 5) **n'est pas encore recueilli** : les valeurs ci-dessous sont celles de BackAli, que Manuel peut contester par écrit avant l'étape 4.
Principe : **même orchestration que pour attachment** (`ci.yml`, zones calculées par `changes`, workflows réutilisables, `ci-gate` seul check requis). Les conventions du §1, du §B2 et de l'en-tête de la demande attachment s'appliquent telles quelles : SHA épinglés, `permissions: {}` puis minimales, `persist-credentials: false`, aucun `pull_request_target`, secrets éphémères masqués, pas de `secrets: inherit`, artefacts 14 jours, contrôle de fuite avant publication, `-Pquality` jamais suivi de tests sans `clean`. **Aucune publication d'image en T0. Aucun appel à un service push réel**, ni en test, ni en CI (le réseau de sortie n'est pas attaché dans les piles de CI). Les workflows de board, identity et attachment ne sont pas modifiés, hors `ci.yml` (zones, `needs` de `ci-gate`).

## NT1. Zones de `changes` (`ci.yml`)
| Sortie | Chemins (ERE) | Événements |
|---|---|---|
| `notification_service` | `^(services/notification-service/\|services/pom\.xml$\|services/config/\|services/\.mvn/\|services/mvnw\|docs/contracts/openapi/notification-service[^/]*\.yaml$\|docs/contracts/openapi/symfony\.internal\.yaml$\|docs/contracts/openapi/board-service\.internal\.yaml$\|docker/mariadb/\|\.github/workflows/notification-service\.yml$)` | PR, push `main` |
| `notification_security` | `^(services/notification-service/pom\.xml$\|services/pom\.xml$\|\.github/workflows/notification-security\.yml$)` | PR (+ planifié lundi 06:00 UTC et manuel, en autonome) |
| `notification_compat` | `^(services/notification-service/\|services/board-service/\|services/identity-service/\|services/attachment-service/\|backend/\|docker-compose[^/]*\.yml$\|docker/mariadb/\|frontend/nginx\.conf$\|frontend/Dockerfile$\|frontend/docker/\|\.github/workflows/notification-compat\.yml$)` | PR |
- Sur push `main` : `notification_security` et `notification_compat` valent `false` (comme les autres services).
- `docker/mariadb/` est dans `notification_service`, car `NotificationDbPrivilegesIT` exécute le vrai `10-taskora-init.sh`. `backend/` est dans `notification_compat`, car la garde de dérive de l'oracle compare les sha256 des sources Symfony.

## NT2. Workflows demandés (les 4 checks de P2-T0)
| Check | Workflow / job | Commande(s) (depuis `services/`) | Bloquant | Artefact |
|---|---|---|---|---|
| `notification-service` | `notification-service.yml` / `notification-build (verify)` | (1) `docker/mariadb/tools/taskora-schema.sh --check --output services/notification-service/src/test/resources/schema/taskora-schema.sql` (depuis la racine) ; (2) pré-tirage **par digest** de `mariadb` (digest de compose) ; (3) `./mvnw -B -ntp -pl notification-service -am verify` (unitaires, ArchUnit, tests paramétrés sur les JSON d'oracle versionnés, vecteurs RFC 8291, IT Testcontainers MariaDB, WireMock en HTTPS dans la JVM de test, JaCoCo A12) | oui | `notification-test-reports` (Surefire, Failsafe, JaCoCo) |
| | `notification-service.yml` / `notification-test-report` | rapporteur JUnit épinglé ; seul job avec `checks: write` ; pas sur les PR de fork | non | — |
| | `notification-service.yml` / `notification-sonar` | comme `attachment-sonar` (`-pl notification-service`, clé `vars.SONAR_NOTIFICATION_PROJECT_KEY`, sinon `taskora-notification-service`) ; seulement si `SONAR_TOKEN` et `SONAR_HOST_URL` | oui si actif | — |
| | `notification-service.yml` / `notification-image (build, Trivy)` | `docker build -f services/notification-service/Dockerfile services/`, puis Trivy **identique** à `attachment-image` (même digest, `--severity HIGH,CRITICAL --ignore-unfixed --pkg-types os,library --exit-code 1`, `.trivyignore` lu dans `services/notification-service/`) ; plus l'assertion `docker image inspect --format '{{.Config.User}}'` = `10004:10004`. Pas de push | oui | `notification-image-trivy` |
| `notification-quality` | `notification-service.yml` / `notification-quality (Spotless, Checkstyle, Nullness, OpenRewrite)` | `./mvnw -B -ntp -pl notification-service -am clean -Pquality verify -DskipTests -DskipITs`, puis `./mvnw -B -ntp -pl notification-service rewrite:dryRun` (échec si `services/notification-service/target/rewrite/rewrite.patch` n'est pas vide). **Étape non bloquante** (`continue-on-error: true`, résumé dans `$GITHUB_STEP_SUMMARY`) : comparaison de la copie de `LegacyClock` avec celle d'attachment (N-ADR-8), après retrait de la ligne `package` et du commentaire d'origine | oui (sauf l'étape signalée) | `notification-quality-reports` |
| `notification-security` | `notification-security.yml` / `notification-security` | `./mvnw -B -ntp -pl notification-service -am -Psecurity-scan verify -DskipTests -DskipITs -DnvdApiKeyEnvironmentVariable=NVD_API_KEY` ; CVSS ≥ 7 bloquant ; SARIF de catégorie `owasp-dependency-check-notification`. Le rapport doit lister `httpclient5` (N-ADR-3) | oui | `notification-dependency-check` |
| `notification-compat` | `notification-compat.yml` / `notification-compose-check` | léger, **sans construction**, sur `docker compose … config --format json` (avec et sans les surcouches `notification-dev` et `notification-egress`) : `user` `10004:10004`, `read_only`, `tmpfs` sur `/tmp`, `mem_limit` `512m`, `cap_drop: [ALL]`, `no-new-privileges`, `pids_limit`, réseaux `[backend]` seulement sans surcouche (le réseau de sortie n'apparaît **qu'avec** la surcouche `notification-egress`, où seul `notification` y est attaché ; avec la surcouche `notification-dev` : `[backend, default]` exactement, écart accepté, NT3 point 2), aucun `ports` sans la surcouche dev (`127.0.0.1:8085:8080` avec), contrôle des variables interdites refait aussi sur la configuration **exacte** de `notification-compat` (surcouches `board-dev`, `attachment-dev`, `attachment-ci`, `notification-dev`) : aucune variable `AWS_*` ni `STORAGE_*` dans l'environnement de `notification`, aucun montage de `jwt_keys` (volume `jwt_public` seul), aucun `env_file` (jamais `backend/.env`), aucune des variables interdites de N-ADR-7 dans l'environnement du service ; définitions d'`identity`, `board` et `attachment` **identiques** quand les variables `NOTIFICATION_*` varient (SC-NOTIF-019) | oui | `notification-compose-config` |
| | `notification-compat.yml` / `notification-compat` | pile compose jetable (NT3), puis les passes de NT3 point 6 | oui | `notification-compat-reports`, `notification-compat-compose-logs` |
- `ci-gate` : ajouter `notification-service`, `notification-security`, `notification-compat` à `needs` (même règle : `success` ou `skipped`). `notification-quality` est un job de `notification-service.yml` : il remonte par `notification-service`.
- Permissions des appels : `notification-service` → `contents: read`, `actions: read`, `checks: write` (rapporteur seul) ; `notification-security` → `contents: read`, `actions: read`, `security-events: write` ; `notification-compat` → `contents: read`. Secrets transmis explicitement : `SONAR_TOKEN` → `notification-service`, `NVD_API_KEY` → `notification-security`.
- Concurrence : groupe à nom fixe `notification-security-<ref>` pour les exécutions autonomes.

### Ce que lance `verify` (notification-service)
- Surefire `*Test` : unitaires, ArchUnit (SC-NOTIF-018), tests paramétrés sur l'oracle PHP (SC-NOTIF-010, 011, 012, 015), vecteurs RFC 8291 et JWT (SC-NOTIF-013), interopérabilité O6 (`WebPushOracleInteropTest`), garde de couverture du contrat. Failsafe `*IT` : `NotificationDbPrivilegesIT`, `TaskoraSchemaUntouchedIT` (MariaDB, vrai script d'init), `PushGatewayIT` (WireMock HTTPS, double du résolveur DNS et `SSLContext` de test fournis par le contexte de test), `ConfigurationGuardIT`, `LogHygieneIT`.
- Tag JUnit `compat` exclu par défaut, inclus par `-Pcompat` (`NotificationRoutingCompatTest`).
- JaCoCo : lignes ≥ 90 % et branches ≥ 80 % sur `com.taskora.notification.domain..` et `..application..` ; lignes ≥ 80 % sur le module (A12).
- Durée attendue < 6 min. Au-delà de 15 min, le signaler à BackAli ; aucun test retiré en silence.
- **La CI ne relance jamais PHP** : l'oracle (`src/test/resources/php-oracle/*.json`) est versionné ; `generate.sh` n'est lancé qu'en local par BackTesteur, sous le verrou Docker.
- **Aucun accès réseau sortant** pendant `verify` : WireMock écoute dans la JVM, le résolveur de test renvoie `127.0.0.1` ; un test qui tenterait de joindre un vrai service push échouerait sur le réseau isolé du runner sans être rejoué.

## NT3. Pile pour `notification-compat` (et développement local)
À ajouter **sans casser** les profils `identity`, `board` et `attachment`.
1. **Service `notification`** (profil `notification`, **non activé par défaut**) : image `services/notification-service/Dockerfile`, uid **10004**, `read_only`, `tmpfs: /tmp` (taille 64m), `mem_limit: 512m` (justifié dans N-ADR-7), `cap_drop: [ALL]`, `no-new-privileges`, `pids_limit`, réseau `backend` seul, santé sur 8091 (`/actuator/health`, même commande que board). Noms de variables (N-ADR-7) : `NOTIFICATION_DB_URL`, `NOTIFICATION_DB_USER`, `NOTIFICATION_DB_PASSWORD`, `LEGACY_ZONE`, `VAPID_PUBLIC_KEY` ← `${NOTIFICATION_VAPID_PUBLIC_KEY:-}`, `VAPID_PRIVATE_KEY` ← `${NOTIFICATION_VAPID_PRIVATE_KEY:-}`, `VAPID_SUBJECT` ← `${NOTIFICATION_VAPID_SUBJECT:-}`, `INTERNAL_SECRET_BOARD_TO_NOTIFICATION`, `JWT_PUBLIC_KEY_PATH=/run/taskora/jwt/public.pem`, `NOTIFICATION_ROUTING_MARKER` (défaut `off`). Les trois valeurs VAPID d'exploitation seront fournies **par l'utilisateur** avant P3-T2 (Q-N2) ; en T0 elles sont **vides** (service non configuré, aucun envoi). **Jamais** `env_file: backend/.env`, ni `INTERNAL_API_SECRET`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `INTERNAL_SECRET_BOARD_TO_ATTACHMENT`, `JWT_PASSPHRASE`, `JWT_SECRET_KEY`, `AWS_SECRET_ACCESS_KEY` (le service refuse alors de démarrer).
2. **Surcouches** : `docker-compose.notification-dev.yml` (`127.0.0.1:8085:8080` ; **écart accepté le 14/12/2026** : `networks: [backend, default]`, comme `board-dev` et `attachment-dev`, car un port ne se publie pas depuis le réseau interne `backend` seul ; cela donne au service un accès Internet **en développement et en CI seulement** ; acceptable en T0 : VAPID vides, donc aucun envoi, aucune route basculée, liste blanche et filtre d'adresses (N-ADR-5) actifs quel que soit le réseau ; à réexaminer en T2, quand des clés VAPID de développement existeront : la surcouche dev ne doit alors jamais être combinée à des clés d'exploitation) ; `docker-compose.notification-egress.yml` (réseau **non interne** dédié, nom proposé `push_egress`, seul `notification` y est attaché ; **préparée, non utilisée en T0**, ni en CI ni dans la pile `taskora` avant T2 ; choix du réseau soumis par Manuel). Aucune n'est activée par défaut.
3. **Clé JWT publique seule** : service jetable `jwt-public` existant (volume `jwt_public`) ; `notification` ne monte jamais `jwt_keys`.
4. **Base** : bloc `notification` de `10-taskora-init.sh` avec **exactement** les droits de notification-migration.md §3 (dont le contrôle des 6 tables et 14 colonnes avant émission, et « OK partiel » sinon) ; `NOTIFICATION_DB_PASSWORD` dans `database` et `db-init` ; `db-init.profiles += notification` ; mot de passe vide = rien créé.
5. **nginx et `taskora-upstream`** : variables `$upstream_notification_t1` … `t3` (défaut `api:80`) ; clés `NOTIFICATION_T1_UPSTREAM` … `NOTIFICATION_T3_UPSTREAM` ∈ {`api:80`, `notification:8080`} ajoutées **en dernier** à la liste fermée (famille `NOTIFICATION_T*` → `api:80|notification:8080`, autre valeur → refus), migration `KEYS_ADDED_LATER` du fichier d'amonts persistant (mêmes règles que les clés `ATTACHMENT_*`) ; emplacements de l'écoute 80 `location ~ ^/api/notifications(/.*)?$` (T1) et `location ~ ^/api/push(/.*)?$` (T2), **tous deux vers `api:80` en T0**, URI d'origine transmise ; **aucun** emplacement `/internal/notifications` sur l'écoute 8088 en T0 (T3, avec l'amendement autorisé de `NginxClaimListenerStaticTest#onlyClaimIsRelayed`, comme A-ATT-12 point 1). Vérifier qu'aucune expression de board ou d'attachment ne capture ces chemins, et que `/api/notificationsX` reste sur l'amont par défaut.
6. **Passes de `notification-compat`** (projet `taskora-ci-notification`, surcouches `board-dev` + `attachment-dev` + `attachment-ci` + `notification-dev` ; **écart accepté le 14/12/2026** : `attachment-ci` (émulateur S3 sur `backend`, `AWS_*` factices pour `api` et `attachment`) est nécessaire pour qu'attachment démarre sain comme dans `attachment-compat` ; condition : aucune variable `AWS_*`/`STORAGE_*` dans l'environnement de `notification`, contrôlée par `notification-compose-check` sur cette configuration exacte, profils identity, board, attachment, notification ; secrets internes `openssl rand -hex 32` masqués, **tous distincts** : le job échoue si deux valeurs coïncident ; VAPID **vides** ; `NOTIFICATION_ROUTING_MARKER=on`) :
   1. migration du fichier d'amonts : mêmes cas (a) à (d) que pour attachment (fichier sans les clés `NOTIFICATION_*` → ajoutées à `api:80` ; fichier invalide → `load` strict) ;
   2. **SC-NOTIF-008** (précision du 14/12/2026 : « le 404 de nginx sur l'écoute 8088 » est la réponse de `location /` de l'écoute 8088 dans `frontend/nginx.conf` : statut 404, `Content-Type` `application/json`, corps **exactement** `{"error":"Ressource introuvable."}`, sans `X-Taskora-Backend` ; c'est ce corps exact, et non le mot « nginx », qui prouve que la requête n'a été relayée à aucun amont) : `./mvnw -B -ntp -pl notification-service verify -Pcompat -Dtest=NotificationRoutingCompatTest -Dsurefire.failIfNoSpecifiedTests=false` avec `-Dcompat.symfony.url`, `-Dcompat.web.url`, `-Dcompat.claim.url`, `-Dcompat.notification.url` (dans le conteneur `docker/compat-runner` sur le réseau `backend` du projet, comme l'écart accepté d'AT3 point 6 : `http://api:80`, `http://web:80`, `http://web:8088`, `http://notification:8080`) ; puis `taskora-upstream show` (`NOTIFICATION_T1_UPSTREAM` … `T3` = `api:80`, clés `BOARD_*` et `ATTACHMENT_*` inchangées) ; valeurs hors liste (`notification:9999`, `attachment:8080` pour une clé `NOTIFICATION_*`) refusées sans rechargement ;
   3. **garde de dérive de l'oracle** : sha256 des sources Symfony listées dans l'en-tête des JSON de `services/notification-service/src/test/resources/php-oracle/` (notification-migration.md §4.1), comparés à `backend/` ; écart → échec avec le message « régénérer l'oracle (notification) » ; PHP n'est **jamais** lancé ;
   4. contrôle de fuite des journaux (motifs de board-compat et d'attachment-compat, plus : `INTERNAL_SECRET_BOARD_TO_NOTIFICATION`, `NOTIFICATION_DB_PASSWORD`, toute chaîne `vapid t=`, `eyJ` suivi de deux points dans une ligne de `notification`, toute URL `https://` d'un hôte de la liste blanche dans une ligne de `notification`), puis `down -v` du **seul** projet CI.
   - **Garde « tests réellement exécutés »** : échec si `TEST-com.taskora.notification.compat.NotificationRoutingCompatTest.xml` est absent, a 0 test exécuté, ou contient un test ignoré.
   - identity, board et attachment jamais recréés ni redémarrés pendant les passes (`Id`, `StartedAt`, `RestartCount` comparés).
7. **Exécution des tests `compat`** : `NotificationRoutingCompatTest` est **écrit par BackTesteur** et **exécuté par Manuel**, en local sur une pile jetable `taskora-notif-t0-compat` à l'étape 4 (sous le verrou Docker, `down -v` à la fin), puis en CI par ce job.

## NT4. Schéma `taskora` dans les IT
Même mécanisme que §B4 et AT4, fichier propre au module : `services/notification-service/src/test/resources/schema/taskora-schema.sql`, généré par `docker/mariadb/tools/taskora-schema.sh --output …` (outil existant, non modifié) et contrôlé par `--check` dans `notification-build`. Les fichiers de board et d'attachment ne sont pas lus.

## NT5. Seuils
Mêmes seuils que §5, §B5 et AT5, plus : 0 test `@Disabled` ou tag exclu non justifié ; Trivy HIGH/CRITICAL corrigeables = 0 ; `USER` de l'image = `10004:10004` ; oracles : 0 écart hors des listes de divergences du code (constantes `INTENTIONAL_DIVERGENCES` citant EN5, EN6, EN9, N-DV-1 à N-DV-3, N-DV-6), et **0 endpoint accepté par Java et refusé par Symfony** ; `notification-compose-check` : toutes les conditions de SC-NOTIF-019.

## NT6. Commits de tests de référence (contrôle d'intégrité, T0)
`<sha-test-notification-t0>` = commit `test(notification): tranche T0` de BackTesteur (étape 1). Entre ce commit et la tête de branche, aucune modification de `services/notification-service/src/test/**`, sauf un commit de correction de test **accepté par écrit** par BackAli (SHA et motif consignés dans la recette), qui ne peut que corriger une erreur du test ou le durcir. BackCodeur n'en écrit aucun. Valeur à inscrire ici après l'étape 1 : `f27e960`.
- **Correction de test acceptée par écrit (BackAli, 14/12/2026, avant l'étape 2)** : un seul commit de BackTesteur, `test(notification): T0 — corrections après arbitrage (upsert, Retry-After, 404 8088)`, limité à `NotificationDbPrivilegesIT#deviceUpsert` (séquence INSERT, 1062, UPDATE par colonnes ; ODKU constaté refusé), `PushRetryPolicyTest` et `PushGatewayIT#refused` + nouveau `#retryAfterHeader` (Retry-After porté par `Refused`), `NotificationRoutingCompatTest#internalNotExposed` (corps exact du 404 de 8088), et les squelettes `PushResult`/`PushRetryPolicy` (signatures). Motif : contradiction mesurée entre les droits et l'ODKU ; signature incapable de porter une exigence de N-ADR-6 ; assertion contraire au comportement voulu. Aucune exigence affaiblie (EN7, N-ADR-6 et SC-NOTIF-008 sont durcis ou précisés). SHA à inscrire ici par BackAli à la réception.

**Valeurs inscrites (BackAli, 14/12/2026, après la revue boucle 1, revue m7)** :
- `<sha-test-notification-t0>` = **`f27e960`** (`test(notification): tranche T0`).
- Commits de test **acceptés** (autorisés par écrit par Paul, relus par BackAli et par BackReviewer, revue boucle 1 §6) :
  | SHA | Motif | Effet sur les exigences |
  |---|---|---|
  | `e44c30b` | corrections après arbitrage, liste ci-dessus (`deviceUpsert`, Retry-After porté par `Refused`, corps exact du 404 de 8088, squelettes `PushResult` et `PushRetryPolicy`) ; un cas ajouté hors liste nominative, `redirectRetryAfterIgnored` | **durcissement** : assertions remplacées plus fortes, aucune retirée |
  | `4e19ab8` | couverture de `parse_url` (jeu **E** porté de 128 à 201 entrées : 73 ajoutées, 0 retirée, 0 modifiée ; sorties reproduites par PHP) et recettes OpenRewrite mécaniques sur 6 fichiers Java (`getFirst()`, `waitFor(Duration)`, références de méthodes, `equals` inversé) | **durcissement** (jeu E) ; réécritures de forme strictement équivalentes |
- Aucune autre modification de `services/notification-service/src/test/**` entre `f27e960` et `64f4f4a`.
- **Boucle 2 (autorisée à l'avance par BackAli, 14/12/2026, N-ADR-10)** : un commit de BackTesteur `test(notification): T0 — boucle 2 (échéance de 8 s, NOT_CONFIGURED, PAYLOAD_TOO_LARGE)`, fait **uniquement d'ajouts** dans `PushGatewayIT`, `PushServiceSimulator`, `PushRetryPolicyTest` et un nouveau `HttpPushGatewayTest`, plus deux constantes de squelette dans `PushResult.FailureKind` et la branche correspondante de `PushRetryPolicy` (pour que les tests compilent, comme `e44c30b`) ; et, **seulement avec l'accord écrit de Paul**, la réécriture équivalente de l'expression de `ArchitectureTest.java:350` (N-ADR-10 point 5), seule modification admise. SHA à inscrire ici à la réception.

**Valeurs inscrites (BackAli, 14/12/2026, recette T0, revue boucle 2 m8)** :
| SHA | Motif | Effet sur les exigences |
|---|---|---|
| `fc705c3` | boucle 2 (N-ADR-10) : `PushGatewayIT#slowDnsWithinDeadline`, `#silentAddressesWithinDeadline`, `#concurrencyLimitWithinDeadline`, `#payloadTooLarge`, `#payloadAtLimit` ; nouveau `HttpPushGatewayTest` (`notConfigured`, `logWithoutEndpoint`) ; `PushRetryPolicyTest` (2 constantes ajoutées à la liste, dernière ligne prolongée) ; `PushServiceSimulator` (hôtes `SLOW_DNS`, `SLOW_DNS_BIS`, `SILENT_ADDRESSES`, liste SAN prolongée) ; squelettes `PushResult.FailureKind.NOT_CONFIGURED`, `PAYLOAD_TOO_LARGE` et branche de `PushRetryPolicy` ; `ArchitectureTest.java:350` | **durcissement** : ajouts seulement, hors la ligne 350 ; aucune assertion retirée, aucun `@Disabled` |

- **`SLOW_DNS_BIS` (ajout hors liste nominative, accepté par Paul sous réserve) : accord de BackAli.** Motif : le pool n'ouvre que 4 connexions par hôte ; avec le seul `SLOW_DNS`, 4 envois seulement garderaient leur permis au-delà de l'échéance et le neuvième envoi n'éprouverait pas la limite de 8 envois simultanés de N-ADR-3. Le second hôte (`lent2.push.apple.com`) est dans la liste blanche, n'est résolu que par le double DNS du contexte de test (N-ADR-5 point 5) et ne provoque aucun appel réel. C'est un ajout qui rend `concurrencyLimitWithinDeadline` capable d'échouer : durcissement, réserve levée.
- **`ArchitectureTest.java:350` (revue boucle 1 m4, `java:S8786`) : accord écrit de Paul** (consigné dans le message de `fc705c3`, conformément à N-ADR-10 point 5). `matches(".*(allow-?list|white-?list|ssrf|allowed-?host|allowed_host).*")` devient `find()` sur `allow-?list|white-?list|ssrf|allowed[-_]?host` : même ensemble de noms refusés pour toute chaîne sans fin de ligne, et `find()` refuse en plus les noms contenant une fin de ligne (`.` ne la traverse pas dans `matches`). Aucun affaiblissement ; équivalence vérifiée par BackReviewer sur 111 110 chaînes (revue boucle 2 §3).
- Aucune autre modification de `services/notification-service/src/test/**` entre `f27e960` et `846747d` : `git log f27e960..846747d -- 'services/**/src/test/**'` = `e44c30b`, `4e19ab8`, `fc705c3`.
- **À faire avant T3 (revue boucle 2 m9, BackTesteur)** : ajouter à `PushGatewayIT` le cas « pool saturé puis envois réussis » (8 envois vers un hôte dont 4 en attente de connexion, échéance, puis 8 envois réussis : aucune connexion ni bail perdu). Le comportement n'est prouvé aujourd'hui que par la sonde hors dépôt de BackReviewer. Ajout seulement, à inscrire ici avec son SHA.

## NT7. Avis attendu de Manuel (étape 0, ordre de travail §5 point 5)
Réponse écrite sous cette section, avant l'étape 4 : (a) réseau de sortie (`push_egress` dédié ou `default`) et sa surcouche ; (b) faisabilité du double du résolveur DNS dans le contexte de test (aucune action de Manuel attendue : il est dans la JVM de test, N-ADR-5 point 5) ; (c) `mem_limit: 512m` et la mesure demandée par N-ADR-7 ; (d) partage du verrou Docker avec la répétition de T2 de board (génération de l'oracle, passes `compat` locales) ; (e) port de développement 8085 et uid 10004 libres.

### Réponse de Manuel à NT7 (mesures relayées par BackAli le 14/12/2026) — point (c) et image
| Mesure | Valeur | Critère | Statut |
|---|---|---|---|
| Mémoire au démarrage | 215 Mio | — | — |
| Pic après 8 000 requêtes | 320 Mio | pic + 30 % = 416 Mio ≤ 512 Mio (N-ADR-7) | **tenu** : `mem_limit: 512m` confirmé |
| Démarrage à froid / `healthy` | 14,3 s / 16,8 s | < 30 s | **tenu** |
| Trivy (image) | 0 HIGH/CRITICAL | 0 corrigeable (NT5) | **tenu** |
| Swap | 512 Mo par défaut, non limité (`memswap_limit` absent) | — | **à corriger** : NT8 point 1 |

Décision de BackAli (N-ADR-7) : 512m maintenu ; le pic dépasse de 20 Mio l'estimation (300 Mio) sans effet sur la limite, à remesurer en T3 avec la file et le relais. Points (a), (b), (d), (e) de NT7 : réponse de Manuel attendue sous cette section si elle n'a pas été donnée ailleurs ; (b) n'appelle aucune action.

## NT8. Suites de la revue T0 boucle 1 (BackAli → Manuel, 14/12/2026)
1. **Swap** (N-ADR-7) : `memswap_limit: 512m` sur le service `notification` de `docker-compose.yml` (égal à `mem_limit`, aucun swap). `notification-compose-check` vérifie en plus que `memswap_limit` est égal à `mem_limit` dans la configuration résolue (avec et sans les surcouches `notification-dev` et `notification-egress`). Proposition non exigée en T0 : même réglage pour identity, board et attachment, à soumettre à BackAli avec une mesure.
2. **À consigner avant la recette** (revue boucle 1, §9) : passage de `NotificationRoutingCompatTest` sur pile jetable `taskora-notif-t0-compat` (SC-NOTIF-008, **critique** : nombre de tests exécutés, 0 échec, rapport joint) ; cas (j) et (k) de `frontend/docker/tests/taskora-upstream-migration.sh` ; inspection du conteneur (SC-NOTIF-019 : `User`, `ReadonlyRootfs`, `CapDrop`, `SecurityOpt`, réseaux) ; job `notification-security` (Dependency-Check) vert.
3. **Aucun workflow modifié pour Sonar** : l'exclusion `n1` (N-ADR-9) est dans `services/pom.xml`, déjà lu par `notification-sonar`.
4. **Durée de `notification-build`** : la boucle 2 ajoute trois cas d'environ 9 à 15 s chacun à `PushGatewayIT` (N-ADR-10 point 1) ; aucun délai de job à changer si la marge actuelle dépasse une minute, sinon le signaler.
