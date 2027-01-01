# CI/CD et Docker — Taskora

Responsable : Manuel. Demandes d'entrée : [requests/backend.md](requests/backend.md) (BackAli), [requests/frontend.md](requests/frontend.md) (FrontPierre, traitée le 26/11/2026).

## Orchestration : `ci.yml` et le check unique `ci-gate`

Les filtres `paths` par workflow empêchaient de rendre leurs jobs obligatoires : une PR qui ne touche pas ces chemins (docs seules, par exemple) ne les déclenche jamais et GitHub attend indéfiniment (« Expected — Waiting for status »). D'où un seul workflow d'entrée.

- `ci.yml` (`name: ci`) se déclenche sur **toutes** les PR (sans filtre de chemins), sur push vers `main` et en manuel (`workflow_dispatch`). Concurrence : groupe `ci-<ref>`, annulation du run précédent sur PR seulement.
- Job `changes` : `actions/checkout` (`fetch-depth: 0`, `persist-credentials: false`) puis `git diff --name-only --no-renames` (aucune action de filtrage tierce) :
  - PR : `base.sha...head.sha` (diff « trois points », comme les filtres GitHub) ;
  - push sur `main` : `before..sha` ;
  - `workflow_dispatch`, commit introuvable ou premier push : tout est relancé.
  Il produit un booléen par zone, qui reproduit exactement les anciens filtres (rappelés en tête de chaque workflow appelé) ; toute modification de `ci.yml` relance toutes les zones.

  Source : l'étape « Zones modifiées » de `ci.yml`, qui prime sur ce tableau. Socle Java = `services/pom.xml`, `services/config/**`, `services/.mvn/**`, `services/mvnw*`, `.github/actions/maven-mirror/**`. Chaque zone comprend aussi son propre workflow.

  | Sortie | Chemins | Événements |
  |---|---|---|
  | `identity_service` | `services/**`, `.github/actions/maven-mirror/**` | PR, push `main` |
  | `identity_security` | `services/**/pom.xml` | PR (+ planifié et manuel, en autonome) |
  | `board_service` | `services/board-service/**`, socle Java, `docker/mariadb/**`, `effects.internal.yaml` | PR, push `main` |
  | `attachment_service` | `services/attachment-service/**`, socle Java, `docker/mariadb/**`, `effects.internal.yaml`, contrats `attachment-service*.yaml`, `attachment-verify-guard.sh` | PR, push `main` |
  | `notification_service` | `services/notification-service/**`, socle Java, `docker/mariadb/**`, `effects.internal.yaml`, contrats `notification-service*.yaml` et `board-service.internal.yaml` | PR, push `main` |
  | `import_service` | `services/import-service/**`, socle Java, contrats `import-service*.yaml`, `board-service.internal.yaml` et `attachment-service.imports.internal.yaml`, `import-trello-leak-check.sh` | PR, push `main` |
  | `board_security`, `attachment_security`, `notification_security`, `import_security` | le `pom.xml` du service, `services/pom.xml` | PR (+ planifié et manuel, en autonome) |
  | `frontend` | `frontend/**` (sauf `frontend/projects/mobile/**` ; `projects/core` compris), `services/**`, `.github/actions/maven-mirror/**`, `docker-compose*.yml`, `docker/mariadb/**`, `docker/attachment-init/**`, `docker/compat-runner/{gateway-e2e,e2e-doubles}*` | PR, push `main` |
  | `mobile` | `frontend/projects/{core,mobile}/**`, `frontend/{capacitor.config.ts,ionic.config.json,angular.json,package.json,package-lock.json,tsconfig.json,eslint.config.js,.prettierignore,.nvmrc,.npmrc}`, `.github/mobile/**` | PR, push `main` |
  | `gateway` | `services/gateway/**`, `services/security-jwt/**`, socle Java, `gateway.yaml`, `frontend/nginx.conf`, `frontend/Dockerfile`, `frontend/docker/**`, `docker-compose*.yml`, `docker/compat-runner/gateway-*`, `.github/scripts/gateway-*` | PR ; push `main` pour `gateway-service` seul |
  | `controles` | `.env.example`, `docker-compose*.yml`, `docker/{mariadb,attachment-init}/**`, `frontend/nginx.conf`, `frontend/Dockerfile`, `frontend/docker/**`, `services/{import,board}-service/src/main/**`, schéma de test d'import, `.github/scripts/**` | PR |
  | `retrait_schema` | `docker/{mariadb,attachment-init}/**`, `docker-compose.yml`, `docker-compose.identity-dev.yml`, `taskora-schema.sql` des tests, `.github/scripts/db-schema-compose-check.sh` | PR |
- `retrait-traces` tourne sur chaque run : aucune trace active de Symfony hors d'une liste nommée.
- Les autres workflows appelés sont **réutilisables** (`on: workflow_call`), par un job de même nom avec `if: needs.changes.outputs.<zone> == 'true'`. Rien ne tourne deux fois. Autonomes en plus : les `*-security` (lundi, entre 05:00 et 06:00 UTC, et manuel), `frontend` et `retrait-schema` (manuel).
- Hors de `ci.yml` et de `ci-gate`, avec leurs propres chemins : `ops-scripts`, `gateway-measures`.
- Permissions : `permissions: {}` partout au niveau du workflow. Chaque job appelant accorde l'union de ce que demandent les jobs appelés, qui gardent leurs propres permissions minimales. `checks: write` n'est accordé qu'aux appels `<service>-service` (hors gateway) et `frontend`, pour leurs seuls jobs `*-test-report` ; `security-events: write` qu'aux appels `*-security`.
- Secrets : pas de `secrets: inherit`. Seuls `SONAR_TOKEN` (vers les `*-service`) et `NVD_API_KEY` (vers les `*-security`) sont transmis explicitement. `vars.SONAR_HOST_URL` reste lu directement.
- Concurrence : seul `ci.yml` en a pour les runs de CI ; les workflows autonomes gardent un groupe à nom fixe (`frontend-<ref>`, `identity-security-<ref>`). Un appelé qui reprendrait `github.workflow` (qui vaut alors `ci`) partagerait le groupe de l'appelant et provoquerait un interblocage.
- Artefacts : tous les appels partagent le même run, donc les noms doivent être uniques : préfixe du service ou du workflow (`board-test-reports`, `identity-image-trivy`, `frontend-lint-report`…).
- Job `ci-gate` (`needs` : `changes`, `retrait-traces` et tous les appels, `if: always()`) :
  - échec si un résultat est `failure` ou `cancelled`, y compris l'échec de `changes` ;
  - succès si tous sont `success` ou `skipped` (zone non concernée).
  Il est rapporté sur **chaque** PR.

### Noms des checks (PR)
Format `<job appelant> / <job appelé>` ; un appel ignoré n'apparaît que sous le nom de l'appelant, avec le statut « ignoré ».
- `changes`, `ci-gate`
- `identity-service / identity-build (verify)`, `identity-service / identity-test-report`, `identity-service / identity-quality (Spotless, Checkstyle, Nullness, OpenRewrite)`, `identity-service / identity-sonar`, `identity-service / identity-image (build, Trivy)`
- `identity-security / identity-security`
- `board-service / board-build (verify)`, `board-service / board-test-report`, `board-service / board-quality (Spotless, Checkstyle, Nullness, OpenRewrite)`, `board-service / board-sonar`, `board-service / board-image (build, Trivy)`
- `board-security / board-security`
- `attachment-service`, `notification-service`, `import-service`, `gateway-service` et leurs `*-security` : mêmes noms, au préfixe près ; `gateway-compat / gateway-compat` ; `controles / …` ; `retrait-schema / …` ; `retrait-traces`
- `frontend / frontend-quality (lint, prettier, tsc)`, `frontend / frontend-unit (ng test, Vitest)`, `frontend / frontend-build (ng build production)`, `frontend / frontend-image`, `frontend / frontend-e2e (suite entière, pile Java)`, `frontend / frontend-test-report`
- Checks créés par `dorny/test-reporter` : `<service> tests` et ceux du front.

### Protection de `main` (à faire par l'utilisateur)
1. Pousser la branche `ci/ci-gate` et ouvrir sa PR : `ci-gate` doit y avoir tourné **au moins une fois**, sinon GitHub ne le propose pas dans la liste des checks.
2. Dans *Settings → Rules → Rulesets* (ou *Settings → Branches → Branch protection rules*), créer ou modifier la règle de `main` :
   - activer *Require status checks to pass* ;
   - ajouter **`ci-gate`** comme **seul** check requis, avec la source *GitHub Actions* ;
   - ne pas ajouter les checks `<appelant> / <appelé>` : ils sont ignorés sur certaines PR.
3. Facultatif mais recommandé : *Require branches to be up to date before merging*. La CI tourne alors sur la PR rebasée sur le dernier `main`, au prix de relances plus fréquentes.
4. Supprimer des checks requis les anciens noms (`identity-build (verify)`, …), s'ils y figuraient : ils ne seront plus jamais rapportés sous ce nom.

### Limites connues
- **PR de fork** : `NVD_API_KEY` n'est pas transmis aux forks. Une PR de fork qui touche un `pom.xml` fait donc échouer `identity-security`, puis `ci-gate` (comportement d'avant, désormais bloquant). Un mainteneur relance alors depuis une branche du dépôt. Sonar reste ignoré et les `*-test-report` sont sautés, comme avant.
- **Push sur `main`** : les `*-service` et `frontend` des zones touchées. Les `*-security`, `gateway-compat`, `controles` et `retrait-schema` ne tournent que sur PR (et les `*-security` chaque lundi).
- **Runs autonomes** : le run planifié d'`identity-security` et les runs manuels de `frontend` ne passent pas par `ci-gate` et ne bloquent rien. Un `workflow_dispatch` de `ci.yml` relance tout.
- **Workflows réutilisables** : au plus 4 niveaux d'imbrication et 20 workflows distincts par run (ici 1 niveau). Un appelé ne voit que les secrets transmis explicitement. Dans un appelé, `github.workflow` vaut `ci`, d'où les groupes de concurrence à nom fixe.
- **Coût** : chaque PR lance au minimum `changes` et `ci-gate`, deux jobs de quelques secondes.

## Workflows GitHub Actions (`.github/workflows/`)

Tous les déclencheurs PR et push passent par `ci.yml` (voir ci-dessus) ; la colonne indique les chemins de la zone correspondante.

| Workflow | Jobs | Déclencheurs |
|---|---|---|
| `identity-service.yml` | `identity-build` (`verify` : unitaires, ArchUnit, IT Testcontainers, JaCoCo), `identity-test-report` (publication JUnit, seul job avec `checks: write`, pas sur les PR de fork), `identity-quality` (`-Pquality`, puis `rewrite:dryRun` : échec si le patch n'est pas vide), `identity-sonar` (si `SONAR_TOKEN` + `SONAR_HOST_URL`), `identity-image` (`docker build` sans push, puis analyse Trivy de la même image : voir « Analyse Trivy de l'image identity ») | `ci.yml` : PR et push sur `main` touchant `services/**` |
| `identity-security.yml` | `identity-security` (OWASP Dependency-Check, CVSS ≥ 7 bloquant, cache NVD hebdomadaire, SARIF → onglet Security ; **échoue** si `NVD_API_KEY` est absent — dependency-check 13 ne tourne pas sans clé, donc aussi sur les PR de fork ; clé lue par `-DnvdApiKeyEnvironmentVariable=NVD_API_KEY`, jamais en ligne de commande) | `ci.yml` : PR touchant `services/**/pom.xml` ; autonome : lundi 05:00 UTC, manuel |
| `board-service.yml` | `board-build` (`test-initdb-schema.sh` : le schéma `taskora` des IT doit être celui d'une base neuve, puis `verify` : unitaires, ArchUnit, IT Testcontainers `mariadb@sha256:…`, concurrence, JaCoCo), `board-test-report`, `board-quality` (`clean -Pquality`, puis `rewrite:dryRun`), `board-sonar` (si `SONAR_TOKEN` + `SONAR_HOST_URL` ; clé `SONAR_BOARD_PROJECT_KEY` ou `taskora-board-service`), `board-image` (`docker build` sans push, Trivy comme `identity-image`) | `ci.yml` : PR et push sur `main` (zone `board_service`) |
| `board-security.yml` | `board-security` (OWASP Dependency-Check comme `identity-security`, SARIF catégorie `owasp-dependency-check-board`) | `ci.yml` : PR (zone `board_security`) ; autonome : lundi 05:30 UTC, manuel |
| `{attachment,notification,import}-service.yml`, `gateway-service.yml` | mêmes jobs que `board-service.yml` au préfixe près ; `gateway-service` ajoute `gateway-compose-check` et `gateway-nginx-routing`, sans `*-test-report` | `ci.yml` : PR et push sur `main` (zone du service) |
| `{attachment,notification,import}-security.yml`, `gateway-security.yml` | OWASP Dependency-Check comme `identity-security` ; `gateway-trivy` en plus pour la gateway | `ci.yml` : PR (zone `*_security`, `gateway`) ; autonome : lundi 06:00 UTC, manuel |
| `frontend.yml` | `frontend-quality` (`ng lint` : 0 erreur et avertissements ≤ ligne de base `LINT_MAX_WARNINGS` = 904 ; `prettier --check .` ; `tsc --noEmit` app, spec, core, e2e ; rapport `eslint.json`), `frontend-unit` (`ng test --watch=false --coverage` : web puis `projects/core` ; JUnit `reports/{unit,core-unit}-junit.xml`, couverture `reports/{coverage,core-coverage}/` sans seuil), `frontend-build` (`ng build --configuration production`), `frontend-image` (`docker build`, sans push ; SC-MOB-013 : `projects/core` seule dans les sources, aucun code mobile dans le bundle), `frontend-e2e` (suite Playwright entière sur une pile compose jetable de services Java ; contrôles de fuite avant publication ; `down -v` toujours), `frontend-test-report` (JUnit unitaires + e2e, seul job avec `checks: write`, pas sur les PR de fork). Tous bloquants sauf `frontend-test-report`. | `ci.yml` : PR et push sur `main` (zone `frontend`) ; autonome : `workflow_dispatch` |
| `mobile.yml` | `mobile-quality`, `mobile-apk`, `mobile-browser`, `mobile-e2e` : voir « Application mobile » | `ci.yml` : PR et push sur `main` (zone `mobile`) ; autonome : `workflow_dispatch` |
| `gateway-compat.yml`, `controles.yml`, `retrait-schema.yml` | pile entière par la gateway ; contrôles compose, nginx, droits de base et mémoire de l'import ; schéma d'une base neuve, clés JWT et `db-schema` (voir « Schéma taskora ») | `ci.yml` : PR (zones `gateway`, `controles`, `retrait_schema`) |
| `ops-scripts.yml` | gardes des scripts de production (macOS, bouchons) | PR touchant ces scripts, manuel ; hors de `ci-gate` |

Publication des images (GHCR) : `publish-images.yml`, à la main seulement ([production.md](../production.md)). Non implémenté : déploiement par la CI (accord de l'utilisateur requis).
`frontend` n'a qu'une zone (union des déclencheurs de la demande) : une PR qui ne touche que `services/**` relance aussi qualité, unitaires, build et image du front (quelques minutes).

Règles appliquées : `permissions: {}` au niveau du workflow puis minimales par job ; actions épinglées par SHA (version en commentaire) ; `persist-credentials: false` ; pas de `pull_request_target` ; secrets éphémères générés à l'exécution (`openssl rand`, masqués) ; paire de clés JWT de test générée par le conteneur `api` dans le volume `jwt_keys` ; artefacts conservés 14 jours ; journaux compose publiés seulement s'ils ne contiennent ni secret ni jeton `eyJ…​.eyJ…`.
OWASP : pas de clé NVD locale ; le résumé chiffré se lit dans l'artefact `identity-dependency-check` d'un run vert de `identity-security` (procédure : [requests/backend.md §6, N7](requests/backend.md#n7--résumé-owasp-condition-c1)).
Profil `quality` : ne **jamais** exécuter de tests sur des classes compilées avec `-Pquality` (le Checker Framework y écrit `@Pure` dans le bytecode, ArchUnit échoue) ; les jobs `quality` et `security-scan` passent `-DskipTests -DskipITs` (`-DskipTests` seul ne saute pas Failsafe), et en local toujours `clean` entre un build `-Pquality` et un build de tests.
Validation : `docker run --rm -v "$PWD":/repo -w /repo rhysd/actionlint@sha256:b1934ee5f1c509618f2508e6eb47ee0d3520686341fec936f3b79331f9315667` (1.7.12, shellcheck inclus).
SHA d'actions : vérifiés par `git ls-remote https://github.com/<owner>/<repo> refs/tags/<tag> 'refs/tags/<tag>^{}'` (le SHA épinglé est celui du commit, donc la ligne `^{}` pour une étiquette annotée comme `dorny/test-reporter`).

### Analyse Trivy de l'image identity (C-B1)
Job `identity-image` (check `identity-service / identity-image (build, Trivy)`), donc à chaque run d'`identity-service` (PR et push sur `main` touchant `services/**`) et couvert par `ci-gate`.
- **Outil** : binaire Trivy de l'image officielle `aquasec/trivy:0.76.2@sha256:8f6bb947dbc528902e11f2f5be52f7b519f6a39d5d148f41166f2040499768fb` (index multi-architecture, identique sur `ghcr.io/aquasecurity/trivy:0.76.2`, utilisé en repli ; vérifié par `docker buildx imagetools inspect` sur les deux). Pas d'action `aquasecurity/trivy-action` (incident de compromission d'étiquettes ; l'image figée par digest est préférée). Mise à jour : nouvelle version, `docker buildx imagetools inspect aquasec/trivy:<version>`, puis `TRIVY_IMAGE_DIGEST` et `TRIVY_IMAGES` dans `identity-service.yml`.
- **Cible** : l'image construite à l'étape précédente, passée en archive (`docker save` → `--input`) ; aucun socket Docker monté dans Trivy, aucun push. Trivy tourne avec l'UID du runner.
- **Seuil bloquant** : `--severity HIGH,CRITICAL --ignore-unfixed`, `--scanners vuln --pkg-types os,library` (paquets Ubuntu et JAR Java), `--exit-code 1`. Une vulnérabilité sans correctif publié ne bloque pas.
- **Bases** : `trivy-db` et `trivy-java-db` téléchargées à part (`--download-db-only`, `--download-java-db-only`) avec repli `mirror.gcr.io` puis `ghcr.io` (`TRIVY_DB_REPOSITORY`, `TRIVY_JAVA_DB_REPOSITORY`) et 3 tentatives ; l'analyse tourne ensuite avec `--skip-db-update --skip-java-db-update`. Base indisponible → job en échec (jamais d'analyse silencieuse sans base). Cache `actions/cache/restore` / `actions/cache/save` (même SHA que `actions/cache` v6.1.0), clé `trivy-db-<jour UTC>` avec repli `trivy-db-` ; Trivy ne retélécharge que si la base a dépassé sa date de mise à jour. Sauvegardé dès que les bases sont à jour, même si le seuil échoue.
- **Rapport** : artefact `identity-image-trivy` (`trivy-identity-image.json` et `.txt` en tableau, 14 jours), publié après un contrôle de fuite (jeton `eyJ….eyJ…` ou clé privée PEM → rien n'est publié). Pas d'envoi SARIF : l'appel `identity-service` n'a donc pas `security-events: write` (seul `identity-security` l'a).
- **Traiter un constat** :
  1. paquet OS (Ubuntu) : rafraîchir le digest de `eclipse-temurin:25-jdk` / `25-jre` dans `services/identity-service/Dockerfile` (`docker buildx imagetools inspect`) dès qu'Adoptium a reconstruit l'étiquette ; sinon attendre cette reconstruction ;
  2. bibliothèque Java : monter la version (BOM Spring Boot, propriété de version ou `<dependencyManagement>` dans `services/pom.xml`), puis relancer `identity-security` ;
  3. en dernier recours, `services/identity-service/.trivyignore` (lu automatiquement s'il existe) : une ligne `CVE-AAAA-NNNNN exp:AAAA-MM-JJ` par exception, précédée d'un commentaire `#` donnant la justification (non exploitable, pas de correctif applicable…), avec une expiration courte (≤ 90 jours). Toute exception est revue par BackReviewer.
- **Local** (même commande que la CI) :
  ```bash
  docker build -f services/identity-service/Dockerfile -t throwaway/identity:scan services/
  mkdir -p /tmp/trivy/cache && docker save -o /tmp/trivy/identity.tar throwaway/identity:scan
  docker run --rm --user "$(id -u):$(id -g)" -v /tmp/trivy/cache:/cache -v /tmp/trivy:/work -e TRIVY_CACHE_DIR=/cache \
    aquasec/trivy:0.76.2@sha256:8f6bb947dbc528902e11f2f5be52f7b519f6a39d5d148f41166f2040499768fb image --input /work/identity.tar \
    --scanners vuln --pkg-types os,library --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1
  docker image rm throwaway/identity:scan && rm -rf /tmp/trivy
  ```

### Analyse des autres images et du front (SC-PROD-207 et 208)
`images-security.yml` (script `.github/scripts/trivy-image.sh`, mêmes réglages que ci-dessus) :
- **PR** (zone `images`) : `web`, `init` et `db-schema`, une seule vulnérabilité HIGH ou CRITICAL corrigeable bloque ;
- **lundi 07:00 UTC et à la main** : toutes nos images, `npm audit`, et Caddy, MariaDB et Gotenberg telles qu'épinglées dans les fichiers compose. Une image tierce est signalée (avertissement et artefact) ; elle met le contrôle au rouge seulement si son étiquette publiée en amont a moins de vulnérabilités : mettre alors l'empreinte à jour.
- **Corriger** : monter l'image de base ; sinon mise à niveau ciblée du paquet dans le Dockerfile, ou retrait de l'outil inutile ; en dernier recours `.github/trivy/<image>.trivyignore`, mêmes règles que `services/*/.trivyignore` (justification, `exp:` à 90 jours au plus).
- **Limite** : Trivy ne connaît pas toujours les avis de nginx lui-même (paquet de nginx.org) : suivre https://nginx.org/en/security_advisories.html.

`frontend-quality` lance `npm audit --omit=dev --audit-level=high` (dépendances livrées seulement).

### Frontend : politique npm des scripts d'installation (m8)
npm 11 (`packageManager: npm@11.19.1`) **bloque par défaut** les scripts `preinstall`/`install`/`postinstall` des dépendances et avertit pour chaque paquet non couvert par `package.json#allowScripts`.
- Décision : **refus explicite** (`false`, nom seul) pour les quatre paquets signalés, écrit par `npm install-scripts deny` dans `frontend/package.json#allowScripts` :
  - `esbuild` (`postinstall: node install.js`, simple vérification/optimisation du binaire) ;
  - `lmdb`, `msgpackr-extract` (`node-gyp-build-optional-packages`) et `@parcel/watcher` (`build-from-source.js`) : compilation native de secours.
  Les binaires précompilés arrivent par les dépendances optionnelles du lockfile (`@esbuild/linux-x64`, `@lmdb/lmdb-linux-x64`, `@msgpackr-extract/msgpackr-extract-linux-x64`, `@parcel/watcher-linux-x64-glibc`, et les variantes `musl`/`arm64`/`darwin`) : aucun script n'est nécessaire ni exécuté. C'est le comportement par défaut de npm 11, désormais explicite et sans avertissement.
- `frontend/.npmrc` : `strict-allow-scripts=true`. Toute **nouvelle** dépendance avec un script non revu fait échouer `npm ci` (`ESTRICTALLOWSCRIPTS`) en CI, dans le `Dockerfile` (qui copie `.npmrc`) et en local : il faut alors la revoir puis `npm install-scripts approve <pkg>` (entrée épinglée `pkg@version`) ou `npm install-scripts deny <pkg>`. `--dangerously-allow-all-scripts` est interdit.
- Le lockfile ne change pas. Vérifié dans `node:24-alpine` (npm 11.19.1) : `npm ci` sans avertissement, `ng build` et `ng test` verts ; suppression d'une entrée → `npm ci` en échec comme attendu.
- Poste local en Node 16 : npm 8 ignore ces réglages ; mettre à niveau vers Node ≥ 24.15.0 (architecture front §5.4).

### Frontend : e2e en local
Même stack que la CI : `docker compose --profile identity up -d --build`. Depuis `frontend/` (Node ≥ 24.15) : `npx playwright install chromium` une fois, puis `npm run e2e -- --grep @identity` (`E2E_BASE_URL` si `WEB_PORT` ≠ 8080). Une stack dédiée (`-p <nom>` avec d'autres ports) évite d'accumuler des comptes `e2e-…@example.com` dans la base de développement.

### Secrets et variables à créer dans GitHub (par l'utilisateur)
| Nom | Type | Usage |
|---|---|---|
| `NVD_API_KEY` | secret (**créé**) | `identity-security`, `board-security` (obligatoire : sans lui le job échoue) |
| `SONAR_TOKEN` | secret | `identity-sonar` (facultatif : job ignoré s'il manque) |
| `SONAR_HOST_URL` | variable de dépôt | URL du serveur Sonar (facultatif, avec `SONAR_TOKEN`) |
| `SONAR_ORGANIZATION` | variable de dépôt | Clé d'organisation SonarQube Cloud (`-Dsonar.organization`) ; inutile pour un serveur auto-hébergé |
| `SONAR_PROJECT_KEY` | variable de dépôt | Clé de projet Sonar d'identity (`-Dsonar.projectKey`) ; sinon clé Maven par défaut |
| `SONAR_BOARD_PROJECT_KEY` | variable de dépôt | Clé de projet Sonar de board-service (facultatif ; défaut `taskora-board-service`) |

## Application mobile (`mobile.yml`, lots 0, 1 et 4)
Demande : [requests/frontend.md §13](requests/frontend.md#13-mobile-lot-0--frontpierre--manuel-30122026). Aucun secret, aucune image Docker, aucune publication.

- `mobile-quality` : `shellcheck` et `actionlint` des outils mobiles, `prettier --check .`, lint, `tsc`, tests unitaires (artefact `mobile-unit-reports`).
- `mobile-apk` : APK debug et release (JDK 17 pour Gradle, 21 pour la toolchain), puis SC-MOB-008 : VERT exigé sur la release, et ROUGE (sortie 1, défauts nommés) sur la debug pour prouver que le contrôle détecte. APK `essai` : la release reliée au serveur factice, refusée par le même contrôle pour ses deux seules différences. SC-MOB-015 : remplaçants du mode essai navigateur absents des APK debug et release, puis contre-épreuve (`contre-epreuve-navigateur.sh`) : la même recherche les trouve dans une copie de l'APK où on les a glissés, et la copie par Capacitor est refusée. Artefacts `mobile-apk` (3 jours ; signés avec la clé de debug du runner, à ne pas distribuer) et `mobile-apk-reports` (7 jours, dont le `mapping.txt` de R8).
- `mobile-browser` : `npm run mobile:e2e`, mode essai navigateur contre le serveur factice à travers le proxy de développement (SC-MOB-014, 016, 017, 040, 044, 048, 049, 051) ; artefact `mobile-browser-reports`, captures comprises.
- `mobile-e2e` : émulateur `android-37.0;google_apis;x86_64` avec KVM (`.github/mobile/emulateur.sh`), Maestro épinglé (version et SHA-256 dans le workflow). SC-MOB-007 sur l'APK **release**, puis SC-MOB-005 sur l'APK debug avec `.github/mobile/serveur-factice.mjs` sur 8080 (mêmes en-têtes CORS que la gateway) et `adb reverse`, enfin la lecture sur l'APK `essai` : synchronisation, 2 000 cartes (mesures dans le résumé, sans seuil), contrôle du stockage en administrateur (`controle-stockage.sh`, SC-MOB-050), serveur arrêté et mode avion, déconnexion, second contrôle. Captures des écrans dans l'artefact `mobile-captures` (14 jours). Versions d'Android et de la WebView dans le résumé du run ; capture et journaux (`mobile-e2e-diagnostic`, 7 jours) en cas d'échec.
- La zone `frontend` ignore `frontend/projects/mobile/**` : un changement mobile seul ne rejoue pas l'e2e web. Un changement de `projects/core` déclenche les deux zones.
- Limites : le serveur factice ne remplace pas la gateway (le CORS réel est testé par `gateway-service`) ; l'émulateur ne remplace pas l'essai sur téléphone (Keystore matériel, WebView du fabricant).
- Changer la version de Maestro : mettre à jour `MAESTRO_VERSION` et `MAESTRO_SHA256` (`gh api repos/mobile-dev-inc/Maestro/releases`, champ `digest` de `maestro.zip`).

## Maven : résistance aux HTTP 429 de Maven Central
Maven Central répond parfois 429 aux runners GitHub (POM parent, distribution du wrapper). Trois protections, sans contrôle désactivé :

| Protection | Où | Portée |
|---|---|---|
| Nouvelles tentatives par requête : 6 essais (au lieu de 3), attente croissante de 5 s (ou `Retry-After`), sur 429, 502, 503, 504 | `services/.mvn/maven.config` | partout (local, CI, images) |
| Miroir `https://maven-central.storage-download.googleapis.com/maven2` consulté **avant** Central, Central en repli ; somme de contrôle fausse sur le miroir refusée | `services/config/maven/settings-mirror.xml`, activé par `MAVEN_MIRROR_URL` | CI et images construites en CI |
| Distribution du wrapper : miroir puis Central, 5 tours avec attente croissante. Le miroir n'est activé pour les artefacts que s'il a servi le wrapper. Le build et les tests ne sont jamais rejoués | `services/config/maven/mvnw-retry.sh` | CI (`--github-env`) et Dockerfile des services |

- En CI, l'action locale `.github/actions/maven-mirror` se place après `setup-java` : elle exporte `MAVEN_MIRROR_URL`, `MVNW_REPOURL` et ajoute `-s …/settings-mirror.xml` à `MAVEN_ARGS`. `wrapper: "false"` pour les jobs sans JDK (images).
- Tout job qui lance `./mvnw`, `docker build` d'un service ou `docker compose up --build` avec le profil `identity` ou `board` doit appeler l'action **avant** cette étape, y compris les jobs frontend `frontend-e2e`. Un nouveau job ne l'hérite pas d'un autre.
- Images : `ARG MAVEN_MIRROR_URL`, vide par défaut. Transmis par `docker-compose.yml` (variable d'environnement) et par `docker build --build-arg MAVEN_MIRROR_URL`. En local, rien ne change sauf à définir la variable.
- Cache : `setup-java` (`cache: maven`) met en cache `~/.m2/repository` (clé : les `pom.xml`) et, à part, `~/.m2/wrapper/dists`. Le cache BuildKit des images ne survit pas d'un runner à l'autre : le miroir les couvre.
- Revenir à Central seul : entrée `mirror-url: ""` de l'action.
- La distribution du wrapper n'a pas de `distributionSha256Sum` : le JDK des images n'ayant pas `unzip`, `mvnw` y télécharge le `.tar.gz`, et le runner le `.zip` (deux sommes différentes pour une seule propriété).

## Docker Compose

| Profil | Services | Commande |
|---|---|---|
| (aucun) | `database`, `api`, `converter`, `web` | `docker compose up -d --build` |
| `identity` | + `db-schema`, `db-init`, `identity` | `docker compose --profile identity up -d --build` |
| `quality` | + `sonarqube` (http://127.0.0.1:9000) | `docker compose --profile quality up -d sonarqube` |

- Ports (réglables dans `.env` : `*_PORT` et `*_BIND`, voir README) : `web` 8080 ; `api` **127.0.0.1**:8081 ; `identity` non publié (réseau interne `backend`), ou 127.0.0.1:8082 avec `-f docker-compose.yml -f docker-compose.identity-dev.yml` ; 8091 (management) jamais publié.
- Réseaux : `backend` interne (database, api, identity, web), `converter` interne (api, Gotenberg).

### Base de données (`docker/mariadb/initdb.d/10-taskora-init.sh`)
Script idempotent exécuté en root : schéma `identity`, compte `identity` (droits exacts d'[identity-migration.md §2](../architecture/identity-migration.md), jamais `DELETE` sur `taskora.user`), base `taskora_test` et droits de `taskora` dessus.
- Volume neuf : exécuté par `/docker-entrypoint-initdb.d` (le droit sur `taskora.user` est accordé plus tard par `db-init`, la table n'existant qu'après les migrations Symfony).
- Volume existant : `docker compose exec database /docker-entrypoint-initdb.d/10-taskora-init.sh` (ou `db-init`, lancé automatiquement par le profil `identity`).
- Contrôle sans hash : interroger `information_schema.SCHEMA_PRIVILEGES` / `TABLE_PRIVILEGES` (pas `SHOW GRANTS`).

### Schéma taskora (`db-schema`, Flyway)
Lot 4 de la [mise en production](../specs/mise-en-production.md). Le service compose `db-schema` (profils de `db-init`) s'exécute une fois, après `database` (saine) et avant `db-init` : une migration en échec empêche le démarrage des services. Image construite par `docker/mariadb/schema/Dockerfile` (contexte `docker/mariadb`) ; migrations : [docker/mariadb/migrations](../../docker/mariadb/migrations/README.md).

- Version 1 : `docker/mariadb/initdb.d/05-taskora-schema.sql`, figé. Sans référence Flyway posée, `db-schema` compare la base à ce fichier (lignes `BLOQUANT : …` et `SANS EFFET : …`) ; sans écart bloquant, il pose la référence (`baseline`), puis joue les migrations.
- Compte : `DB_USER` / `DB_PASSWORD` (compte applicatif, jamais root). **`DB_PASSWORD` doit être celui de la création du volume `db_data`** : aucun service ne l'utilisait depuis le retrait de Symfony, une valeur changée depuis dans `.env` n'apparaît qu'ici.
- Codes : 0 bon ; 1 écart bloquant ou migration en échec ; 2 erreur technique (base injoignable, authentification, lecture en échec).

| Commande | Effet |
|---|---|
| `docker compose run --rm --no-deps db-schema check` | contrôle en lecture seule, Flyway non lancé |
| `docker compose run --rm --no-deps db-schema` | contrôle, référence si absente, migrations (`migrate`) |
| `docker compose run --rm --no-deps db-schema repair` | `flyway repair`, après correction d'une migration en échec. Il réaligne aussi les sommes de contrôle : il accepterait une migration publiée puis modifiée, à ne jamais faire |

**Mise à jour d'une pile existante**, dans cet ordre (avec les profils habituels, `COMPOSE_PROFILES`) :
1. `docker compose build db-schema` (n'arrête rien ; sans ce build, l'ancienne image et ses anciennes migrations seraient rejouées) ;
2. `docker compose run --rm --no-deps db-schema check` (lecture seule) ;
3. sauvegarder la base, fichier non vide et terminé par `Dump completed` :
   ```bash
   mkdir -p ~/taskora-backups && ( umask 077; docker compose exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb-dump -uroot --single-transaction --quick --routines --triggers --events --databases taskora' > ~/taskora-backups/avant-db-schema.sql ) && tail -n 1 ~/taskora-backups/avant-db-schema.sql
   ```
4. `docker compose run --rm --no-deps db-schema` ;
5. `docker compose up -d --build`, avec les mêmes surcouches `-f` que d'habitude.

`up -d` recrée les conteneurs **avant** de lancer les dépendances : une migration en échec pendant `up -d` laisserait les services arrêtés. Jouée d'abord (étape 4), elle les laisse tourner. `up -d --no-deps <service>` fonctionne avec ou sans référence posée, mais ne joue jamais `db-schema` : jouer l'étape 4 avant, dès qu'une version apporte une migration.

CI (`retrait-schema.yml`) : `db-schema` (lint, image, `docker/mariadb/tools/test-db-schema.sh`, images faussées refusées), `db-schema-compose` (`.github/scripts/db-schema-compose-check.sh`, mutations refusées), `db-schema-pile` (`docker/mariadb/tools/test-db-schema-stack.sh`, mutation refusée).

Édition gratuite de Flyway : la page Redgate [MariaDB](https://documentation.red-gate.com/flyway/reference/database-driver-reference/mariadb) (mise à jour le 16/12/2026) donne les versions vérifiées 5.1 à 12.3.2, donc 11.8 comprise.

### Amonts et commutations (nginx)
`frontend/nginx.conf` est copié tel quel (plus de gabarit `envsubst`, lot N2). Les adresses des services y sont fixes (`identity:8080`, `board:8080`, `attachment:8080`, `notification:8080`, `import:8080` ; D-AMONTS-FIXES). Le fichier persistant `/etc/nginx/taskora-upstreams/upstreams.conf` (volume `web_upstreams`), géré par `taskora-upstream` (`frontend/docker/taskora-upstream`), ne porte que trois commutations :
- `API_GATEWAY_UPSTREAM` : `gateway:8080` (défaut) ou `legacy` (secours : nginx sert les services sans la gateway).
- `TRASH_PURGE_OWNER` : `board` ou `none` (purge planifiée de la corbeille).
- `GATEWAY_LOGIN_LIMIT` : `off` ou `on` (lue par la gateway).
- Commuter : `docker compose exec -T web taskora-upstream set CLE=valeur [CLE=valeur …]` (liste fermée, `nginx -t`, `nginx -s reload`, sans recréation) ; lire : `… taskora-upstream show`.
- Les variables de `.env` ne servent qu'à créer le fichier sur un volume neuf ; ensuite elles sont ignorées (WARN au démarrage de `web` si elles diffèrent). Les anciennes variables d'adresse (`IDENTITY_UPSTREAM`, `BOARD_Tn_UPSTREAM`…) et `IDENTITY_WRITE_FREEZE` (gel d'identité retiré) sont sans effet, et `set` les refuse.
- Au démarrage, un fichier d'avant (quatre clés avec le gel, 19 clés, ou incomplet) est repris à ce format, valeurs des trois clés conservées, avec un WARN qui nomme les clés retirées. `web` et `gateway` se mettent à jour **ensemble** : une gateway d'avant, redémarrée sur le nouveau fichier, reste en 503.
- `web` refuse de démarrer si le fichier est invalide ; reprise : `docker compose run --rm --no-deps --entrypoint taskora-upstream web init --from-env` (valeurs **remplacées par celles de l'environnement** : relever d'abord le fichier).
- Retour à une image `web` d'avant le retrait du gel : elle refuse le fichier à trois clés. Relever `show`, poser dans l'environnement les valeurs différentes du défaut, lancer son `init --from-env` (commande ci-dessus). Une image d'avant D-AMONTS-FIXES exige en plus de revenir à la gateway d'avant.
- Corps plafonné à **64 Kio** sur `/api/auth/` et `/api/me` (A18, SC-IDENT-035) : au-delà, 413 `{"error":"Corps de requête trop volumineux."}` en JSON, y compris en `chunked` ; le reste de l'API garde 105 Mo (pièces jointes).

### Déploiement du lot N2 + m1 en exploitation (procédure, NON exécutée)
**Historique** : d'avant le retrait de Symfony et les adresses fixes ; ne pas rejouer.
Une seule recréation de `web` (coupure A7 de 1 à 3 s, la dernière), **annoncée**, hors heures de pointe, hors de toute fenêtre de bascule, **après** les 48 h de surveillance de T1 (09/12/2026 06:24 UTC), sur **accord explicite de l'utilisateur** (P6). L'image `web` construite depuis ce lot contient aussi `ac469a7` : la déployer tranche du même coup la question Q1 de la [livraison T2 §6](../reviews/2026-12-03-board-t2-livraison-paul.md) (option a), à confirmer.
1. **Relevés avant** (aucun secret affiché) : `Id` et `StartedAt` de `api`, `board`, `identity` ; amonts effectifs de l'**ancien** `web`, lus dans son gabarit rendu : `docker compose exec -T web sh -c "grep -v '^ *#' /etc/nginx/conf.d/default.conf | grep -oE 'http://(api:80|board:8080|identity:8080)' | sort | uniq -c"` (attendu aujourd'hui, gabarit de `fe15fd5` : `identity:8080` ×2, `board:8080` ×2 (route T1 et claim), `api:80` ×6 (T2–T5, plus les deux `proxy_pass http://api:80` fixes de `/api/` et `/uploads/`)).
2. **Aligner `.env`** sur ces amonts **avant** la recréation : le volume `web_upstreams` est neuf et sera créé depuis l'environnement de `web`. Contrôle sans ouvrir `.env` : `docker compose config --format json | jq '.services.web.environment'` (aucun secret dans l'environnement de `web`) doit donner exactement les valeurs du point 1 (`IDENTITY_WRITE_FREEZE=off`).
3. Exporter le journal de `web` : `docker compose logs --no-color web > <hors dépôt>/web-avant-n2.log`.
4. Mettre la copie de travail sur le commit déployé (contient ce lot et `ac469a7` : `git merge-base --is-ancestor ac469a7 HEAD`), puis `docker compose build web` (n'arrête rien).
5. `docker compose up -d --no-deps web` : **seule** recréation. Puis, dans l'ordre :
   - journal de `web` : `taskora-upstream: WARN : fichier d'amonts créé depuis l'ENVIRONNEMENT … ` avec les valeurs attendues ; aucun `[emerg]` ;
   - `docker compose exec -T web taskora-upstream show` = relevé du point 1 ;
   - claim (marqueur absent en exploitation) : depuis `api`, `POST http://web:8088/internal/invitations/claim` avec le secret d'identity et un `userId` inconnu → 404 `Utilisateur introuvable.`, et la ligne du journal 8088 porte `upstream=<ip>:8080/404` (board) ; `GET` sur ce chemin → 404 JSON (m1) ;
   - `api`, `board`, `identity` : mêmes `Id` et `StartedAt` qu'au point 1 ;
   - 30 min : 0 × 5xx dans le journal de `web`.
6. Ensuite, toute commutation se fait par `docker compose exec -T web taskora-upstream set …` (board-migration.md §5.2) ; garder `.env` aligné sur `show`.
- **Retour arrière du déploiement** : reconstruire `web` depuis le commit précédent (gabarit `envsubst`), même `.env`, `docker compose up -d --no-deps web` (une recréation). Le volume `web_upstreams` reste, inutilisé (ne pas le supprimer sans accord).
- Interdit pendant l'opération : `down`, `down -v`, `up -d` sans nom de service.

### Images épinglées par digest (m10)
`mariadb`, `gotenberg`, `sonarqube` (compose), `node`, `nginx` (`frontend/Dockerfile`), `eclipse-temurin:25-jdk` et `25-jre` (`services/identity-service/Dockerfile`, contrôlés le 27/11/2026, m6) : `tag@sha256:…` (index multi-architecture). Mise à jour : `docker buildx imagetools inspect <image:tag>`, puis reconstruire l'image concernée. Seul reste sur étiquette : `docker pull mariadb:11.8` des workflows (pré-chargement du cache pour Testcontainers, qui référence l'étiquette). `identity` : `mem_limit: 768m`, `pids_limit: 256`.
