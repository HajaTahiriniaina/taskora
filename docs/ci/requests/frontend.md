# Demande CI/CD frontend — socle de tests et e2e d'identité (phase 2)

Demandeur : FrontPierre. Destinataire : Manuel. Statut : **traitée** (26/11/2026, réponse au §8).
Références :
- plan de Paul, `docs/reviews/2026-11-26-identity-service-validation-paul.md` §6 ;
- `docs/architecture/frontend.md` §5 (choix d'outillage) ;
- ordre de travail `docs/specs/phase-2-frontend-identity-workorder.md` ;
- scénarios `docs/specs/identity.md` (SC-IDENT-001, 002, 003, 007, 008, 017, 018, 025, 026) ;
- modèle de format : [backend.md](backend.md).

Cette demande remplace le workflow provisoire `frontend.yml` (« jobs évidents en attendant FrontPierre »). Les jobs marqués « après C0 » ou « après T1 » ne deviennent bloquants qu'une fois les commits correspondants de l'ordre de travail fusionnés : C0 = outillage qualité et formatage par FrontCodeur, T1 = socle de tests par FrontTesteur.

## 1. Conventions communes à tous les jobs

- Runner `ubuntu-latest`. `permissions: {}` au niveau du workflow, puis `contents: read` par job. `checks: write` uniquement pour le job de publication des rapports, jamais sur une PR de fork. Pas de `pull_request_target`.
- Actions **épinglées par SHA**, version en commentaire. Ces SHA sont déjà utilisés dans le dépôt :
  - `actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1`, avec `persist-credentials: false` ;
  - `actions/setup-node@949feb2413d6458794dcd2491c4babbbce0c15c1 # v7.1.0` ;
  - `actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2`.

  Les autres (`actions/cache` pour les navigateurs Playwright, rapporteur JUnit) sont à épingler par Manuel. Je n'ai pas vérifié leurs SHA.
- Node : `node-version: "24"`, `cache: npm`, `cache-dependency-path: frontend/package-lock.json`. Il faut **Node ≥ 24.15.0**, car `@angular/core` 22.3.0 exige `^22.22.3 || ^24.15.0 || >=26` et jsdom 31.0.1 exige `^24.15.0` (vérifié dans le lockfile et le registre npm le 26/11/2026). L'image `node:24-alpine` du `Dockerfile` est déjà épinglée par digest.
- Répertoire de travail `frontend/`. Installation : `npm ci --no-audit --no-fund` (npm 11, `packageManager: npm@11.19.1`).
- **Aucun secret de dépôt** n'est nécessaire. Les secrets de la stack e2e sont éphémères, générés à l'exécution et masqués, comme dans `identity-compat` (§3).
- `concurrency` : groupe `${{ github.workflow }}-${{ github.ref }}`, annulation en cours sur les PR.
- Rapports et artefacts : tout sort dans `frontend/reports/` (ignoré par Git), avec une rétention de 14 jours.

## 2. Jobs demandés

| Job | Déclencheur | Commande(s) (depuis `frontend/`) | Bloquant |
|---|---|---|---|
| `frontend-quality` | PR et push sur `main` touchant `frontend/**` ou le workflow | `npm ci` ; `npm run lint` (= `ng lint`, angular-eslint + perfectionist) ; `npx prettier --check .` ; `npx tsc -p tsconfig.app.json --noEmit` ; `npx tsc -p tsconfig.spec.json --noEmit` ; `npx tsc -p e2e/tsconfig.json --noEmit` | oui, après C0 pour lint et prettier. Les deux dernières commandes `tsc` s'ajoutent après T1. Ne bloquent que les **erreurs** ESLint ; les avertissements de la ligne de base sont comptés par FrontReviewer (architecture §5.4). |
| `frontend-unit` | idem | `npm ci` ; `npx ng test --watch=false --coverage` (Vitest via `@angular/build:unit-test`, jsdom) | oui, dès T1. Retirer la condition `hashFiles('frontend/src/**/*.spec.ts')` de l'étape actuelle. |
| `frontend-build` | idem | `npm ci` ; `npx ng build --configuration production` | oui (existant) |
| `frontend-image` | idem | `docker build -f frontend/Dockerfile frontend/`, depuis la racine du dépôt. Construction seulement : **aucun push** de registre sans accord de l'utilisateur. | oui |
| `frontend-e2e-identity` | PR et push sur `main` touchant `frontend/**`, `services/identity-service/**`, `backend/**`, `docker-compose.yml`, `docker/mariadb/**` ou le workflow ; `workflow_dispatch` (entrée `upstream` : `both` par défaut, `symfony` ou `identity`) | voir §3, matrice sur les deux amonts d'identité | oui, **les deux branches** de la matrice (`fail-fast: false`) |
| `frontend-test-report` | après `frontend-unit` et `frontend-e2e-identity` (`if: always()`), sauf sur une PR de fork | publication des JUnit `reports/unit-junit.xml` et `reports/e2e-junit.xml` par un rapporteur épinglé, comme `identity-test-report` | non (publication) |

Remarques :
- `frontend-quality`, `frontend-unit` et `frontend-build` peuvent partager un job pour éviter trois `npm ci`. Je garde la séparation pour la lisibilité ; Manuel choisit.
- Le JUnit et la couverture de `ng test` viennent de la configuration Vitest posée par FrontTesteur (T1) :
  - JUnit : `reports/unit-junit.xml` ;
  - couverture : `reports/coverage/`, au format `lcov` et `cobertura`.

  Les noms exacts des options du builder `unit-test` sont à vérifier sur le schéma installé (architecture §5.1). Si le builder ne les expose pas, FrontTesteur les passe par un fichier `vitest` `runnerConfig`, et la commande CI ne change pas.
- Pas de seuil de couverture en phase 2 : seuls les fichiers d'identité sont couverts, donc la couverture est publiée sans être bloquante. Le seuil sera fixé en phase 3.

## 3. `frontend-e2e-identity` : stack compose et matrice

```yaml
strategy:
  fail-fast: false
  matrix:
    include:
      - backend: symfony
        upstream: "api:80"
      - backend: identity
        upstream: "identity:8080"
timeout-minutes: 45
permissions:
  contents: read
env:
  COMPOSE: docker compose -f docker-compose.yml --profile identity
  IDENTITY_UPSTREAM: ${{ matrix.upstream }}
  IDENTITY_WRITE_FREEZE: "off"
  WEB_BIND: "127.0.0.1"
  WEB_PORT: "8080"
```

Étapes :
1. `checkout`, puis `setup-node`. Node 24 suffit pour Playwright 1.65.1, qui exige Node ≥ 20.
2. **Secrets éphémères**, à l'identique d'`identity-compat` : boucle sur `JWT_PASSPHRASE INTERNAL_API_SECRET IDENTITY_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD APP_SECRET`, chaque valeur obtenue par `openssl rand -hex 32`, masquée par `::add-mask::`, puis écrite dans `$GITHUB_ENV`. Aucun `.env` n'est créé ni lu.
3. `$COMPOSE up -d --build`. La même stack sert aux deux branches : `database`, `api`, `db-init`, `identity` et `web`. Seul `IDENTITY_UPSTREAM` change ; c'est la configuration de coexistence réelle.
4. **Attente** (10 min au plus, mêmes motifs d'échec que `identity-compat`) :
   - `identity` est `healthy` ;
   - `curl -fsS http://127.0.0.1:8080/` répond ;
   - `curl -fsS http://127.0.0.1:8080/api/health` répond.
5. **Contrôle de l'amont** : vérifier que le conteneur `web` tourne avec l'amont attendu, sinon la branche `identity` testerait Symfony sans le dire :
   ```bash
   docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$($COMPOSE ps -q web)" | grep -qx "IDENTITY_UPSTREAM=${IDENTITY_UPSTREAM}"
   ```
   L'environnement de `web` ne contient aucun secret ; seule la ligne `IDENTITY_UPSTREAM` est testée, et rien n'est affiché.
6. `npm ci --no-audit --no-fund`.
7. Navigateurs Playwright :
   - cache `~/.cache/ms-playwright`, clé = version de `@playwright/test` lue dans `package-lock.json` ;
   - puis `npx playwright install --with-deps chromium`.
8. Tests :
   ```bash
   E2E_BASE_URL=http://127.0.0.1:8080 E2E_BACKEND=${{ matrix.backend }} CI=true \
     npx playwright test --grep @identity --project=chromium
   ```
9. **Contrôle de fuite** avant toute publication, sur le même modèle qu'`identity-compat` :
   - périmètre : `frontend/reports/` et, en cas d'échec, `docker compose logs --no-color` ;
   - échec si l'on trouve l'une des six valeurs éphémères, ou le motif `eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+` ;
   - dans ce cas, les fichiers sont supprimés et non publiés.

   En CI, les traces Playwright sont désactivées (`trace: 'off'`) parce qu'elles contiennent les en-têtes `Authorization` et `localStorage`. Les rapports ne contiennent donc que des titres, des étapes et des captures d'écran.
10. Artefacts (rétention 14 jours) :
    - `frontend-e2e-identity-${{ matrix.backend }}` : `frontend/reports/e2e-junit.xml`, `frontend/reports/e2e-html/` et `frontend/reports/e2e-artifacts/` (captures d'écran des échecs) ;
    - en cas d'échec : `frontend-e2e-identity-${{ matrix.backend }}-compose-logs`.
11. `if: always()` : `$COMPOSE down -v --remove-orphans`. Les comptes créés par les tests disparaissent avec le volume.

Données de test : chaque test crée ses comptes par `POST /api/auth/register` à travers nginx, donc vers l'amont choisi. Les e-mails sont uniques, de la forme `e2e-<scénario>-<horodatage>-<aléa>@example.com`, et les mots de passe sont aléatoires pour chaque exécution. Le job n'utilise **aucun** compte de démonstration ni aucune donnée préchargée.

Exécution en local (pour la doc de Manuel, sans le lancer ici) : même stack avec `IDENTITY_UPSTREAM` dans `.env`, puis `docker compose up -d web` pour changer d'amont sans reconstruction. Ensuite, depuis `frontend/` : `npm run e2e` (= `playwright test`). Si `WEB_PORT` n'est pas 8080, exporter `E2E_BASE_URL`.

## 4. Formatage : les 59 fichiers non conformes à Prettier

- Ils sont corrigés par FrontCodeur dans un commit **dédié, sans aucun changement de logique** (ordre de travail, étape C0b) : `style(front): prettier --write (formatage seul)`.
  - Les fichiers sont listés par `npx prettier --list-different .`, puis formatés par liste explicite. Le hook `protect-tests.sh` refuse `prettier --write .`.
  - Ce commit est ensuite référencé dans `.git-blame-ignore-revs` à la racine.
- Les changements mécaniques d'ESLint (`--fix` de perfectionist sur les imports et les unions) sont dans un **autre** commit dédié, C0c.
- À la fusion de C0, retirer `continue-on-error: true` de l'étape Prettier : `prettier --check` devient bloquant.
- FrontReviewer vérifie que C0b et C0c ne contiennent que du formatage : ni fichier de test, ni `package*.json`, et `ng build` reste vert avant et après.

## 5. Rapports et artefacts (récapitulatif, rétention 14 jours)

| Artefact | Chemin (depuis `frontend/`) |
|---|---|
| JUnit unitaires et composants | `reports/unit-junit.xml` |
| Couverture | `reports/coverage/` (`lcov.info`, `cobertura-coverage.xml`) |
| JUnit e2e (par branche de matrice) | `reports/e2e-junit.xml` |
| Rapport HTML Playwright | `reports/e2e-html/` (`open: 'never'`) |
| Captures d'écran des échecs | `reports/e2e-artifacts/` |
| Journaux compose en cas d'échec | après contrôle de fuite (§3, étape 9) |

## 6. Seuils (récapitulatif)

- Tests unitaires, composants et e2e : 0 échec. Aucun `skip`, `fixme`, `only` ni `retries` > 0 en CI (`forbidOnly: true` dans la configuration Playwright).
- ESLint : 0 erreur. Les avertissements de la ligne de base de C0 ne doivent pas augmenter (compte relevé par FrontReviewer).
- Prettier : 0 fichier non conforme (après C0).
- Build de production : budgets d'`angular.json` inchangés.

## 7. Versions demandées (épinglées exactement, `--save-exact`)

| Outil | Version | Vérification |
|---|---|---|
| Angular (`@angular/*`, `@angular/build`, `@angular/cli`) | 22.3.0 (inchangé) | lockfile |
| TypeScript | 6.0.3 | lockfile |
| Prettier | 3.10.1 | lockfile |
| Vitest, `@vitest/coverage-v8` | 5.1.1 | registre npm (pair `vitest ^4.0.8 \|\| ^5.0.0` d'`@angular/build` 22.3.0 : lockfile) |
| jsdom | 31.0.1 | registre npm |
| `@playwright/test` | 1.65.1 (Chromium) | registre npm |
| ESLint | 10.15.0 | registre npm |
| angular-eslint | 22.8.0 | registre npm (pair : `eslint ^9 \|\| ^10`, `typescript-eslint ^8`) |
| typescript-eslint | 8.73.0 | registre npm (pair `typescript >=4.8.4 <6.1.0`, compatible avec 6.0.3) |
| eslint-plugin-perfectionist | 5.14.0 | registre npm |

Règle appliquée : je prends la dernière version stable publiée depuis au moins 7 jours. C'est pourquoi j'ai écarté Vitest 5.1.2 (25/11) et typescript-eslint 8.74.0 (23/11). Versions lues sur le registre npm le 26/11/2026 ; le contenu des paquets n'a pas été audité.
Non vérifié :
- les SHA d'`actions/cache` et du rapporteur JUnit ;
- les noms d'options du builder `@angular/build:unit-test` ;
- le fichier exact que génère `ng add angular-eslint`.

## 8. Réponse de Manuel

Statut : **implémentée** dans `.github/workflows/frontend.yml` (26/11/2026), revue m7 et m8 de `docs/reviews/2026-11-26-frontend-identity.md`. Non poussé : le premier run GitHub Actions attend l'accord de l'utilisateur.

Orchestration (26/11/2026) : `frontend.yml` est appelé par `ci.yml` (job `frontend`), avec les mêmes chemins, jobs et artefacts. Les checks s'appellent `frontend / <job>`. Le seul check requis sur `main` est `ci-gate`. Le lancement manuel avec l'entrée `upstream` reste possible sur `frontend.yml`. Détail : [../README.md](../README.md#orchestration--ciyml-et-le-check-unique-ci-gate).

### Jobs
| Job | Bloquant | Écarts ou précisions par rapport au §2 |
|---|---|---|
| `frontend-quality` | oui | `ng lint --max-warnings=$LINT_MAX_WARNINGS` (761 au 27/11/2026 après les lots B1 et B2 ; ligne de base initiale 904. Le seuil ne fait que baisser, jusqu'au compte mesuré ; toute hausse est interdite ; un changement d'option de règle qui supprime des avertissements sans corriger le code demande l'accord de Manuel et de FrontPierre dans la PR, cf. `docs/architecture/frontend.md` §5.2) : échec si 1 erreur **ou** si les avertissements dépassent la ligne de base. Sortie JSON `reports/eslint.json` (artefact `frontend-lint-report`), résumé et annotations `::error` des erreurs. Une notice demande d'abaisser `LINT_MAX_WARNINGS` quand le compte baisse. Prettier bloquant (plus de `continue-on-error`). Les trois `tsc --noEmit`. |
| `frontend-unit` | oui | `npx ng test --watch=false --coverage`, sans condition `hashFiles`. Artefact `frontend-unit-reports` (JUnit + `coverage/`). Pas de seuil (phase 2). |
| `frontend-build` | oui | inchangé. Trois jobs séparés (un `npm ci` chacun, cache npm), comme proposé. |
| `frontend-image` | oui | `docker build -f frontend/Dockerfile -t taskora/web:ci frontend/`, sans push. |
| `frontend-e2e-identity` | oui, les deux branches | voir ci-dessous. |
| `frontend-test-report` | non | `dorny/test-reporter` v3.2.0, deux rapports (« frontend unit tests », « frontend e2e identity »), après `actions/checkout`. Seul job avec `checks: write` (+ `actions: read`), ignoré sur les PR de fork. |

### `frontend-e2e-identity`
- Matrice `symfony`/`api:80` et `identity`/`identity:8080`, `fail-fast: false`, 45 min. `workflow_dispatch` : entrée `upstream` (`both` par défaut, `symfony`, `identity`) qui réduit la matrice.
- Projet compose explicite `-p taskora-ci` (le `name: taskora` du compose n'est jamais visé) ; `down -v --remove-orphans` en `if: always()`.
- Contrôle de l'amont : l'environnement du conteneur `web` (ligne `IDENTITY_UPSTREAM` exacte) **et** la configuration nginx rendue (`/etc/nginx/conf.d/default.conf` doit contenir `"http://<amont>"`). Rien n'est affiché hormis l'amont.
- Playwright sur le runner : version lue dans `package-lock.json` (1.65.1), cache `~/.cache/ms-playwright` par `actions/cache` v6.1.0 (clé = OS + version + chromium), `playwright install --with-deps chromium` sans cache, `install-deps chromium` avec cache. Je n'ai pas pris l'image `mcr.microsoft.com/playwright` en CI (≈ 2,5 Go à tirer à chaque run).
- Contrôle de fuite **avant** publication sur `frontend/reports/` (six valeurs éphémères + motif `eyJ….eyJ…`, fichiers binaires compris) : en cas de fuite, `reports/` est supprimé, rien n'est publié et le job échoue. Même contrôle sur les journaux compose en cas d'échec (artefact `frontend-compose-logs-<backend>`).
- Artefacts : `frontend-e2e-identity-<backend>` (JUnit, HTML, captures d'échec), 14 jours.

### Déclencheurs
Un seul workflow, donc un seul filtre de chemins : l'union de ceux du §2, plus `services/pom.xml` (parent Maven du build d'`identity`) et `docker-compose*.yml`. Conséquence assumée : une PR qui ne touche que `backend/**` relance aussi qualité, unitaires, build et image du front. Je n'ai pas ajouté d'action de filtrage de chemins (non utilisée dans le dépôt, à épingler et vérifier).

### Actions
Toutes déjà épinglées dans le dépôt et revérifiées par `git ls-remote` le 26/11/2026 : `actions/checkout` v7.0.1, `actions/setup-node` v7.1.0, `actions/upload-artifact` v7.0.2, `actions/download-artifact` v8.0.2, `actions/cache` v6.1.0 (`55cc8345863c7cc4c66a329aec7e433d2d1c52a9`), `dorny/test-reporter` v3.2.0 (`d1b5dff021aa968b288b02285a8bf47471c5928a`, commit de l'étiquette annotée).

### Scripts d'installation npm (m8)
Refus explicite des scripts de `esbuild`, `lmdb`, `msgpackr-extract` et `@parcel/watcher` dans `package.json#allowScripts`, et `strict-allow-scripts=true` dans `frontend/.npmrc` (copié par le `Dockerfile`). Détail et justification : `docs/ci/README.md`. Seul le champ `allowScripts` est ajouté à `package.json` : ni dépendance, ni script, ni cible `test` modifiés (à signaler à FrontReviewer pour son `git diff` d'intégrité).

### Validation locale
- YAML analysé (Ruby, Python) ; `actionlint` 1.7.12 (image épinglée par digest, shellcheck inclus) : 0 remarque sur tous les workflows.
- Dans `node:24-alpine` (épinglée, Node 24.22.3, npm 11.19.1), sur une copie propre (`git archive`, `node_modules` neuf) : `npm ci` sans avertissement ; `ng lint` 0 erreur, 904 avertissements, succès à 904 et échec à 903 ; `prettier --check .` conforme ; les trois `tsc` verts ; `ng test --watch=false --coverage` 16 tests verts, `unit-junit.xml`, `lcov.info` et `cobertura-coverage.xml` produits ; `ng build` vert ; `docker build` de l'image vert.
- Logique e2e rejouée sur une stack jetable `-p taskora-ci-dry` (ports 127.0.0.1, secrets éphémères, scripts des étapes extraits du workflow) : stack prête, contrôle d'amont correct sur les deux valeurs et en échec sur une valeur fausse, Playwright 1.65.1 (image `mcr.microsoft.com/playwright:v1.65.1-noble`) **14/14 verts sur `identity:8080` et sur `api:80`**, contrôle de fuite propre sur les rapports et les journaux, et en échec sur un faux jeton ; `down -v` ne laisse rien. Non rejoué : l'installation des navigateurs et le cache sur le runner GitHub.


## 9. Demande `frontend-e2e-board` (phase 3, T1 + T2) — FrontPierre → Manuel, 03/12/2026

Statut : **traitée** (réponse au §9.6).

Références : ordre de travail [phase-3-board-workorder-t2.md](../../specs/phase-3-board-workorder-t2.md) §6.1 point 2 et §8 ; job déjà écrit par Manuel sur `feat/board-t2-ci` (`a144ac4`, non fusionné), que cette demande **confirme** et complète. Specs : branche `feat/board-t2-e2e` (tests `a7362c2`, correction du front `ac469a7`).

### 9.1 Principe (confirmé)
- **Un seul job**, `frontend-e2e-board (C1, C2, C0)`, requis par `ci-gate` (via l'appel `frontend`), une seule pile compose, commutée dans l'ordre **C1 → C2 → C0** en ne recréant que `web` (`up -d --no-build --no-deps web`). L'ordre est **obligatoire** : SC-BOARD-023 relit en C0 les données écrites en C1 et C2. Pas de matrice en trois jobs.
- Pile : `docker compose -p taskora-ci-e2e-board -f docker-compose.yml --profile board --profile identity`, `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off`, `BOARD_ROUTING_MARKER=on`, ports en `127.0.0.1`, neuf secrets éphémères masqués (`JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY BOARD_DB_PASSWORD IDENTITY_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD APP_SECRET`), aucun `.env`. `docker-compose.board-dev.yml` **n'est pas nécessaire** : les specs ne passent que par `web` (aucun accès direct à 8081, 8083 ou 8088).
- Amonts :

| Config | `BOARD_T1_UPSTREAM` | `BOARD_T2_UPSTREAM` | `E2E_BOARD_BACKEND` | `E2E_BOARD_T2_BACKEND` | `board:8080` dans le gabarit rendu |
|---|---|---|---|---|---|
| C1 | `board:8080` | `api:80` | `board` | `symfony` | 2 |
| C2 | `board:8080` | `board:8080` | `board` | `board` | 3 |
| C0 | `api:80` | `api:80` | `symfony` | `symfony` | 0 |

La combinaison « T1 Symfony, T2 board » n'est jamais jouée (règle LIFO) ; les specs la refusent explicitement.

### 9.2 Commande exacte, à chaque configuration (depuis `frontend/`)
```bash
E2E_BASE_URL="http://127.0.0.1:8080" E2E_BACKEND="$config" E2E_BOARD_CONFIG="$config" \
  E2E_BOARD_BACKEND="$t1" E2E_BOARD_T2_BACKEND="$t2" \
  E2E_BOARD_STATE_DIR="$RUNNER_TEMP/e2e-board-state" CI=true \
  npx playwright test --grep @board --project=chromium
```
Variables lues par les specs (aucune autre ; rien n'est lu dans `.env`) :
- `E2E_BOARD_CONFIG` (`C1`|`C2`|`C0`), `E2E_BOARD_BACKEND`, `E2E_BOARD_T2_BACKEND` : contrôlées ensemble ; une incohérence fait échouer les tests avec un message explicite ;
- `E2E_BOARD_STATE_DIR` : dossier **hors de `frontend/reports/`** (refusé sinon), conservé de C1 à C0, créé par les specs. Il contient `sc-board-023.json` (comptes synthétiques `@exemple.test` avec leur mot de passe aléatoire, identifiants de tableaux et de cartes ; **aucun jeton**). Il ne doit **jamais** être publié en artefact ni mis en cache ; il disparaît avec le runner ;
- `E2E_BASE_URL`, `E2E_BACKEND` (titre du rapport), `CI`.

Volumétrie mesurée en local (Apple Silicon, 2 workers) : **59 tests @board** par configuration (18 de T1, 41 de T2 dont SC-BOARD-023 ; 55 avant les tests de M2), 133 à 153 s par configuration ; le plus long, SC-LIST-009 (300 listes, 600 cartes créées par l’API), 9 à 18 s pour un délai de 60 s. Les 60 min du job suffisent.

### 9.3 Compléments demandés au job de `a144ac4`
1. **0 test ignoré** : en plus de « au moins un test exécuté », échouer si l'attribut `skipped` du JUnit est > 0 (aucun `skip`/`fixme` admis, §6). Option souhaitée : échouer si `tests` diffère du total de l'étape de liste (mêmes 55 tests dans chaque configuration).
2. **Enchaînement** : si C1 échoue, C2 et C0 peuvent continuer (diagnostic), mais SC-BOARD-023 échouera en C0 faute d'état : c'est voulu, le message le dit. Ne pas « réparer » en sautant le test.
3. Le contrôle de fuite reste celui du job (neuf secrets, motif `eyJ….eyJ…`) sur `frontend/reports/` ; `E2E_BOARD_STATE_DIR` en est exclu puisqu'il n'est jamais publié.
4. Pas de `retries`, pas de relèvement de délai côté CI. Les dépassements de 30 s observés par Manuel (SC-TRASH-007 en C1, SC-BOARD-016 en C2) ne se reproduisent pas au calme : 3,4 à 7,4 s isolés, 3,9 à 6,9 s dans les passes complètes (charge du poste chez Manuel, charge moyenne 26). Si le runner les reproduit, me le signaler avec le rapport HTML plutôt que d'augmenter un délai.
5. Déclencheurs : ceux de `frontend-e2e-identity` **plus** `services/board-service/**` et `services/pom.xml` (déjà dans l'union des chemins de `frontend.yml`, à confirmer).

### 9.4 Rien d'autre à modifier
Ni `docker-compose*.yml` ni `frontend/nginx.conf` : la pile actuelle suffit (vérifié sur une pile jetable `-p taskora-t2-e2e` avec les mêmes fichiers). Artefacts : `reports/board/<config>/` (JUnit, HTML, captures d'échec), comme dans `a144ac4`.

### 9.5 Résultats locaux (03/12/2026, pile jetable `taskora-t2-e2e`, Playwright 1.65.1 en conteneur sur le réseau de la pile)
- Tests seuls (`a7362c2`), deux passes C1 → C2 → C0 : 53/55 à chaque exécution ; les 2 mêmes échecs partout = deux défauts du front (SC-ARCHIVE-005, SC-CARD-028), corrigés par `ac469a7`.
- Avec la correction (`ac469a7`) : **C1 55/55, C2 55/55, C0 55/55**.
- Ligne e2e de SC-BOARD-023 : reste `vert` (local) jusqu'au premier passage vert de ce job en CI (§8.5 de l'ordre de travail).

### 9.6 Réponse de Manuel (03/12/2026)

Statut : **implémentée** sur la branche `feat/board-t2-ci-complements` (`.github/workflows/frontend.yml`). Non poussé : le premier run GitHub Actions attend l'accord de l'utilisateur.

| Point | Réponse |
|---|---|
| 9.3.1 tests ignorés et total | L'étape « Lister les tests @board » exporte le total de `--list` (`BOARD_TESTS_LISTED`, non lu par les specs). Après chaque configuration : échec si `skipped` > 0, si `tests` diffère de ce total, si le total ou un attribut manque. Aucun nombre n'est figé. |
| 9.3.2 enchaînement | Inchangé : C2 et C0 tournent après un échec de C1 (`!cancelled()`) ; aucun test n'est sauté. |
| 9.3.3 état SC-BOARD-023 | `E2E_BOARD_STATE_DIR` = `$RUNNER_TEMP/e2e-board-state`. Seuls publiés : `frontend/reports/board/` et `$RUNNER_TEMP/compose-logs/` ; seul caché : `~/.cache/ms-playwright` (plus npm par `setup-node`). |
| 9.3.4 retries et délais | Aucun `--retries`, `--timeout` ni option équivalente dans le workflow ; `retries: 0` dans `playwright.config.ts`. Le délai de 60 s de SC-LIST-009 est posé par la spec. |
| 9.3.5 déclencheurs | Confirmé : la zone `frontend` de `ci.yml` couvre `services/board-service/**` et `services/pom.xml`. |

Complément hors demande : le job appelle désormais `.github/actions/maven-mirror` (`wrapper: "false"`) avant de construire `board` et `identity` (HTTP 429 de Maven Central, [../README.md](../README.md#maven--résistance-aux-http-429-de-maven-central)).

Validation locale : `actionlint` 1.7.12 sur tous les workflows, 0 remarque ; `shellcheck` sur le script des configurations, 0 remarque. Étapes de liste et script extraits du workflow, rejoués avec `docker`, `curl` et `npx` factices : succès sur 55/55 ; échec sur un test ignoré, 54 ou 56 exécutés pour 55 listés, total ou attribut absent, rapport absent, Playwright en échec ; mêmes verdicts sur des JUnit produits par Playwright 1.65.1 (avec et sans `test.skip`). Liste réelle : 55 tests dans 14 fichiers en C1, C2 et C0. Images `board` et `identity` construites par compose avec le miroir. La pile complète C1 → C2 → C0 n'a pas été rejouée ici (résultats du §9.5).


## 10. Demande `frontend-e2e-board` : configuration C3 (phase 3, T3) — FrontPierre → Manuel, 07/12/2026

Statut : **traitée** (implémentée par Manuel, `51252d1`, fusionnée avec la PR #27 ; CI verte, par exemple run `47999354616` : C1, C3, C2, C0 verts, 65 tests par configuration).

Références : ordre de travail [phase-3-board-workorder-t3.md](../../specs/phase-3-board-workorder-t3.md) §1 (porte P2-T3), §5 point 3, §7 et §9 ; scénario SC-CARD-051 ([phase-3-board-service.md](../../specs/phase-3-board-service.md) §7.4, volet « e2e C3 → C2 [front] ») ; job actuel `frontend-e2e-board` de `.github/workflows/frontend.yml` (§9.6). Les specs T3 arrivent sur `feat/board-t3` (commit de FrontTesteur, à venir) ; **aucun fichier de `frontend/src/**` ne change**.

### 10.1 Principe
- **Toujours un seul job**, renommé `frontend-e2e-board (C1, C3, C2, C0)`, une seule pile, mêmes profils, secrets, `BOARD_ROUTING_MARKER=on`, commutation par `taskora-upstream set` (lot N2) sans recréer ni redémarrer `web`, contrôle d'identity inchangé.
- **Ordre obligatoire : C1 → C3 → C2 → C0.**
  - SC-CARD-051 (critique) : C1 écrit des données T3 par Symfony ; C3 les relit et modifie par board-service, puis écrit son propre jeu ; C2 (retour arrière de T3 seule) relit le jeu de C3, puis le modifie par Symfony ; C0 relit tout par Symfony.
  - SC-BOARD-023 : C1 et C2 restent avant C0 ; C3 ajoute une entrée relue en C0.
  - Le saut C1 → C3 (T2 et T3 commutées ensemble) n'existe qu'en CI : il n'est jamais joué en exploitation, mais il n'enfreint pas la règle LIFO. Le retour suit C3 → C2 → C0, donc T3 revient avant T2 et T1.
- Amonts (aucune autre combinaison ; les specs refusent « T2 Symfony, T3 board » et « T1 Symfony, T3 board ») :

| Config | `BOARD_T1_UPSTREAM` | `BOARD_T2_UPSTREAM` | `BOARD_T3_UPSTREAM` | `E2E_BOARD_BACKEND` | `E2E_BOARD_T2_BACKEND` | `E2E_BOARD_T3_BACKEND` |
|---|---|---|---|---|---|---|
| C1 | `board:8080` | `api:80` | `api:80` | `board` | `symfony` | `symfony` |
| C3 | `board:8080` | `board:8080` | `board:8080` | `board` | `board` | `board` |
| C2 | `board:8080` | `board:8080` | `api:80` | `board` | `board` | `symfony` |
| C0 | `api:80` | `api:80` | `api:80` | `symfony` | `symfony` | `symfony` |

### 10.2 Commande exacte, à chaque configuration (depuis `frontend/`)
```bash
E2E_BASE_URL="http://127.0.0.1:8080" E2E_BACKEND="$config" E2E_BOARD_CONFIG="$config" \
  E2E_BOARD_BACKEND="$t1" E2E_BOARD_T2_BACKEND="$t2" E2E_BOARD_T3_BACKEND="$t3" \
  E2E_BOARD_STATE_DIR="$RUNNER_TEMP/e2e-board-state" CI=true \
  npx playwright test --grep @board --project=chromium
```
- `E2E_BOARD_T3_BACKEND` est **nouvelle et obligatoire** pour toutes les configurations. Si elle manque, ou si elle ne concorde pas avec `E2E_BOARD_CONFIG`, les tests échouent avec un message explicite (même règle que T2).
- **Conséquence** : tant que le workflow ne fournit pas cette variable, le job actuel échoue sur `feat/board-t3`. Le commit de tests T3 et la mise à jour du workflow doivent donc être dans la même PR.
- Étape « Lister les tests @board » : ajouter `E2E_BOARD_T3_BACKEND: symfony` à côté de la configuration C2 déjà utilisée. Le nombre de tests est **le même dans les quatre configurations** : chaque test choisit son comportement selon la configuration, sans `skip`. Le contrôle « exécutés = listés, 0 ignoré » du §9.6 s'applique donc tel quel à C3.

### 10.3 Changements demandés au script `e2e-board-config.sh`
1. **Quatrième argument**, l'amont de T3. Il est passé explicitement dans les quatre étapes :
   - `C1 board:8080 api:80 api:80`
   - `C3 board:8080 board:8080 board:8080`
   - `C2 board:8080 board:8080 api:80`
   - `C0 api:80 api:80 api:80`

   `BOARD_T3_UPSTREAM` est ajouté à `taskora-upstream set`. La relecture contrôle les trois lignes avec `grep -E '^BOARD_T[123]_UPSTREAM='`. Ajouter `BOARD_T3_UPSTREAM: api:80` à l'`env` de démarrage du job (C1).
2. **Sonde de marqueur T3**, sans aucune écriture. Les routes T3 n'ont pas de `GET`, donc il faut une requête qui ne peut rien modifier, par exemple `DELETE /api/labels/abc` avec le jeton de sonde. Sur board, E12 donne 404 `Ressource introuvable.` avant toute lecture ; sur Symfony, la route ne correspond pas.
   - Attendu : marqueur `board` si et seulement si T3 est sur board.
   - **À vérifier par Manuel** : board-service pose bien le marqueur sur cette 404, comme il le fait sur `GET /api/cards/999999`. Si ce n'est pas le cas, prendre `DELETE /api/checklist/999999999` (inexistant, aucune écriture).

   Les sondes T1, T2 et « toujours Symfony » (`/api/notifications`) restent inchangées. Ajouter une voisine T4, `GET /api/cards/999999/comments`, qui ne doit pas avoir de marqueur.
3. Étapes du job : `C1`, puis `C3`, puis `C2`, puis `C0`. Chacune a `if: ${{ !cancelled() && steps.stack.outcome == 'success' }}`, comme aujourd'hui : un échec en amont n'arrête pas les suivantes, et les tests d'enchaînement échouent alors avec un message explicite. **Ne rien sauter.**
4. Artefacts : `reports/board/C3/`, en plus des trois dossiers existants. Il n'y a pas de nouvel artefact.

### 10.4 État partagé entre configurations
`E2E_BOARD_STATE_DIR` contient désormais deux fichiers : `sc-board-023.json` (existant, plus une entrée `C3`) et `sc-card-051.json` (nouveau).
- Contenu de `sc-card-051.json` :
  - comptes synthétiques `@exemple.test` et leurs mots de passe aléatoires ;
  - identifiants des tableaux, cartes, étiquettes, champs et éléments de checklist ;
  - textes attendus à l'écran : noms et valeurs **synthétiques** non-ASCII.
- **Aucun jeton.** Fichier en mode `0600`.
- Mêmes règles que le §9.2 : le dossier reste **hors de `frontend/reports/`**, n'est jamais publié ni mis en cache, et disparaît avec le runner.
- Le contrôle de fuite reste inchangé : neuf secrets, motif `eyJ….eyJ…`, sur `frontend/reports/`.

### 10.5 Durée et seuils
- Aujourd'hui : 59 tests par configuration, 133 à 153 s en local. T3 ajoute de l'ordre de 6 à 10 tests (nombre exact donné par FrontTesteur).
- Estimation : 4 × 3 min environ, plus la construction de la pile. Les **60 min** du job devraient suffire ; à mesurer au premier passage. Si ce n'est pas le cas, proposer un découpage à Paul (ordre de travail T3 §5 point 3), **sans retirer de configuration**.
- Toujours 0 `retries`, 0 relèvement de délai, 0 test ignoré.
- **C3 sera rouge tant que l'implémentation T3 de board-service (étape 2 de l'ordre de travail) n'est pas sur la branche.** C'est attendu : pas de `continue-on-error`, pas d'exclusion. C0, C1 et C2 doivent rester verts dès le commit de tests.

### 10.6 Rien d'autre à modifier
- Ni `docker-compose*.yml`, ni `frontend/nginx.conf`, ni `frontend/docker/**` :
  - `BOARD_T3_UPSTREAM` est déjà dans le compose (défaut `api:80`) et dans les clés de `taskora-upstream` ;
  - le bloc T3 est déjà dans `nginx.conf`.
- Déclencheurs inchangés (§9.6).
- Les specs n'appellent que `web` : aucun accès aux ports 8081, 8083 ni 8088.


## 11. Demande `frontend-e2e-board` : configuration C4 (phase 3, T4) — FrontPierre → Manuel, 08/12/2026

Statut : **traitée** (réponse de Manuel au §11.8 ; ordre accepté par Paul, D-F-T4-2).

Références : ordre de travail [phase-3-board-workorder-t4.md](../../specs/phase-3-board-workorder-t4.md) §1 (porte P2-T4), §5 points 2 et 4, §7 et §9 ; scénarios SC-COMMENT-001, 003, 007, 008 ([comments-mentions.md](../../specs/comments-mentions.md)) et SC-COMMENT-020 ([phase-3-board-service.md](../../specs/phase-3-board-service.md) §7.5) ; job actuel `frontend-e2e-board` de `.github/workflows/frontend.yml` (§10). Les specs T4 et la correction du compositeur (§7.1 de l'ordre de travail, D-T4-6) arrivent sur `feat/board-t4`. **Le commit e2e T4 et ce changement de workflow partent dans la même PR** (même règle que D-F-T3-4).

### 11.1 Principe
- **Toujours un seul job**, renommé `frontend-e2e-board (C1, C4, C3, C2, C0)`, une seule pile, mêmes profils, mêmes neuf secrets, `BOARD_ROUTING_MARKER=on`, commutation par `taskora-upstream set` sans recréer ni redémarrer `web`, contrôle d'identity inchangé.
- **Ordre obligatoire : C1 → C4 → C3 → C2 → C0.** Il diffère de la proposition de l'ordre de travail (§5 point 4 : C1 → C3 → C4 → C2 → C0), à confirmer par Paul. Raison : SC-COMMENT-020 (§7.2 de l'ordre de travail) exige que les écritures de C4 soient **relues en C3**. Or C4 → C3 est exactement le retour de T4 seule (LIFO, RB4/RB5 de T4, passe « retour de T4 seule » de `board-compat`). Avec l'ordre proposé, C3 précède C4 : aucune écriture de board-service n'y serait jamais relue par Symfony, et C4 → C2 ramènerait T3 et T4 ensemble.
  - Sens Symfony → board-service : les commentaires et pièces jointes écrits par Symfony en C1 sont relus et supprimés par board-service en C4.
  - Sens board-service → Symfony : les écritures de C4 sont relues et supprimées par Symfony en C3, puis relues en C2 et C0.
  - SC-CARD-051 (T3) reste joué : C1 écrit le jeu « a », C4 le relit **sans le modifier**, C3 le relit et le modifie, puis écrit le jeu « b », etc. Les gardes `requirePasses` restent satisfaites (C1 avant C3, C3 avant C2).
  - SC-BOARD-023 : C4 ajoute sa propre entrée, que C0 relit avec celles de C1, C3 et C2.
  - Le saut C1 → C4 (T2, T3 et T4 commutées ensemble) n'existe qu'en CI, comme C1 → C3 aujourd'hui : il n'est jamais joué en exploitation et n'enfreint pas la règle LIFO. Les retours suivent C4 → C3 → C2 → C0.
  - Repli, si Paul tient à garder C3 avant C4 : C1 → C3 → C4 → C3 → C2 → C0, avec six passes et environ 2 min 30 de plus. Le script devra alors accepter C3 deux fois et nommer ses artefacts `C3`, puis `C3-retour`.
- Amonts. Aucune autre combinaison n'est jouée. Les specs refusent toute configuration où T4 est sur board alors que T1 ou T2 est sur Symfony. La combinaison « T1, T2, T4 sur board, T3 sur Symfony » est autorisée par l'ordre de travail §1, mais elle n'est jouée que dans `board-compat` (passe 3) et pas en e2e.

| Config | `BOARD_T1_UPSTREAM` | `BOARD_T2_UPSTREAM` | `BOARD_T3_UPSTREAM` | `BOARD_T4_UPSTREAM` | `E2E_BOARD_BACKEND` | `E2E_BOARD_T2_BACKEND` | `E2E_BOARD_T3_BACKEND` | `E2E_BOARD_T4_BACKEND` |
|---|---|---|---|---|---|---|---|---|
| C1 | `board:8080` | `api:80` | `api:80` | `api:80` | `board` | `symfony` | `symfony` | `symfony` |
| C4 | `board:8080` | `board:8080` | `board:8080` | `board:8080` | `board` | `board` | `board` | `board` |
| C3 | `board:8080` | `board:8080` | `board:8080` | `api:80` | `board` | `board` | `board` | `symfony` |
| C2 | `board:8080` | `board:8080` | `api:80` | `api:80` | `board` | `board` | `symfony` | `symfony` |
| C0 | `api:80` | `api:80` | `api:80` | `api:80` | `symfony` | `symfony` | `symfony` | `symfony` |

### 11.2 Droit `BOARD_GRANT_COMMENT_FILES`
- `BOARD_GRANT_COMMENT_FILES: "on"` est posé dans l'`env` du job **dès le démarrage de la pile**, pour que `db-init` accorde le droit `INSERT` sur `attachment` avant toute configuration.
- En exploitation, la règle est « droit accordé, puis commutation » (§1 P5-T4). Le droit reste accordé après un retour arrière (D-T4-4) et n'a aucun effet tant que T4 est sur Symfony. L'accorder au départ revient donc au même, sans rejeu de l'init entre deux configurations.
- Sans ce droit, SC-COMMENT-007 échoue en C4 avec un 503 `Service de fichiers indisponible, réessayez.` (SC-COMMENT-022). C'est un vrai échec : ne pas le contourner.
- Le cas « droit absent » est couvert côté back (`CommentFilesGrantIT`), pas en e2e.

### 11.3 Commande exacte, à chaque configuration (depuis `frontend/`)
```bash
E2E_BASE_URL="http://127.0.0.1:8080" E2E_BACKEND="$config" E2E_BOARD_CONFIG="$config" \
  E2E_BOARD_BACKEND="$t1" E2E_BOARD_T2_BACKEND="$t2" E2E_BOARD_T3_BACKEND="$t3" \
  E2E_BOARD_T4_BACKEND="$t4" \
  E2E_BOARD_STATE_DIR="$RUNNER_TEMP/e2e-board-state" CI=true \
  npx playwright test --grep @board --project=chromium
```
- `E2E_BOARD_T4_BACKEND` est **nouvelle et obligatoire** dans les cinq configurations. Si elle est absente ou incohérente avec `E2E_BOARD_CONFIG`, les tests échouent avec un message explicite.
- Étape « Lister les tests @board » : ajouter `E2E_BOARD_T4_BACKEND: symfony` à côté de la configuration C2. Le nombre de tests est **le même dans les cinq configurations** (aucun `skip`) : le contrôle « exécutés = listés, 0 ignoré » s'applique tel quel à C4.

### 11.4 Changements demandés au script `e2e-board-config.sh`
1. **Cinquième argument**, l'amont de T4, passé dans les cinq étapes :
   - `C1 board:8080 api:80 api:80 api:80`
   - `C4 board:8080 board:8080 board:8080 board:8080`
   - `C3 board:8080 board:8080 board:8080 api:80`
   - `C2 board:8080 board:8080 api:80 api:80`
   - `C0 api:80 api:80 api:80 api:80`

   Ajouter `BOARD_T4_UPSTREAM` à `taskora-upstream set`, et relire les quatre lignes avec `grep -E '^BOARD_T[1234]_UPSTREAM='`. Ajouter `BOARD_T4_UPSTREAM: api:80` à l'`env` de démarrage (C1).
2. **Sondes de marqueur** :
   - La sonde `GET /api/cards/999999/comments` attend aujourd'hui `symfony`. Elle deviendrait fausse en C4, car nginx envoie **toutes** les méthodes de ce chemin vers l'amont T4. Elle est **remplacée** par une sonde T4 sans écriture : `check DELETE /api/comments/abc "$t4"`.
     - Sur board, E12 donne 404 `Ressource introuvable.` avant toute lecture. C'est le même motif que la sonde T3 `DELETE /api/labels/abc`.
     - Sur Symfony, aucune ligne n'est touchée : l'identifiant non numérique échoue avant `findForMember`.
     - Attendu : marqueur `board` si et seulement si T4 est sur board. **À vérifier par Manuel** : le filtre de board-service pose bien le marqueur sur cette 404. Sinon, prendre `DELETE /api/comments/999999999` (inexistant, 404, aucune écriture).
   - Nouvelle voisine, toujours Symfony : `check GET /api/cards/999999/attachments symfony`. Les sondes T1, T2, T3 et `/api/notifications` sont inchangées.
3. Étapes du job, dans l'ordre : `C1`, `C4`, `C3`, `C2`, `C0`. Chacune garde `if: ${{ !cancelled() && steps.stack.outcome == 'success' }}`. **Ne rien sauter.**
4. Artefacts : ajouter `reports/board/C4/`.
5. **Contrôle de fuite propre à T4** (SC-BOARD-026, pendant e2e du contrôle `t4-secret-` de `board-compat`) : les contenus de commentaire des specs T4 contiennent tous le motif `t4-secret-`. Après C0, `docker compose logs --no-color board` ne doit pas le contenir, sinon le job échoue. Ce contrôle tourne même quand les tests sont verts. Les journaux de `board` ne sont publiés qu'après le contrôle de fuite existant. Rien n'empêche Symfony de journaliser ses propres requêtes : le contrôle ne porte que sur `board`.

### 11.5 État partagé entre configurations
`E2E_BOARD_STATE_DIR` contient désormais trois fichiers :
- `sc-board-023.json` : une entrée `C4` en plus ;
- `sc-card-051.json` : passe `C4` enregistrée, aucun changement de contenu ;
- `sc-comment-020.json` (nouveau) : comptes synthétiques `@exemple.test` et leurs mots de passe aléatoires ; identifiants des tableaux, cartes, commentaires et pièces jointes ; textes et noms de fichiers attendus, synthétiques. **Aucun jeton**, mode `0600`.

Les règles du §9.2 s'appliquent à l'identique : le dossier reste hors de `frontend/reports/` et n'est jamais publié ni mis en cache. Le contrôle de fuite reste celui d'aujourd'hui (neuf secrets, motif `eyJ….eyJ…`, sur `frontend/reports/`).

### 11.6 Durée et seuils
- **Durée actuelle** (relevée sur GitHub Actions, job `frontend / frontend-e2e-board (C1, C3, C2, C0)`) :

  | Run | Branche | Durée du job | Construction de la pile | Configurations (C1, C3, C2, C0) |
  |---|---|---|---|---|
  | `47851780192` | `feat/board-t3` (07/12) | 12 min 11 s | 2 min 49 s | 2 min 10, 2 min 05, 2 min 01, 2 min 08 |
  | `47997350675` | `feat/board-t3` (08/12) | 12 min 11 s | 2 min 52 s | 2 min 07, 2 min 05, 2 min 02, 2 min 07 |
  | `47999354616` | `feat/board-t3` (08/12) | 12 min 22 s | 2 min 53 s | 2 min 11, 2 min 03, 2 min 05, 2 min 13 |
  | `48001994427` | `main` (08/12) | 10 min 03 s | 2 min 02 s | 1 min 46, 1 min 43, 1 min 42, 1 min 43 |

  Il y a 65 tests par configuration, soit environ 1 min 40 à 2 min 15 par configuration, sous une limite de **60 min**.
- **Estimation avec T4** : de l'ordre de 8 tests de plus par configuration (nombre exact donné par FrontTesteur) et une cinquième passe. On compte 5 × 2 min 30 au plus, plus environ 3 min de pile et 1 min d'installation, soit **16 à 18 min**. La marge est large : aucun découpage n'est à prévoir. Au-delà de 30 min mesurées, me le signaler avec le rapport HTML. Si un découpage devient un jour nécessaire, le proposer à Paul **sans retirer de configuration**.
- Toujours 0 `retries`, 0 relèvement de délai, 0 test ignoré.
- **C4 sera rouge tant que l'implémentation T4 de board-service (étape 2 de l'ordre de travail) n'est pas sur la branche.** C'est attendu : pas de `continue-on-error`, pas d'exclusion. C0 à C3 doivent être verts dès que la correction du compositeur (D-T4-6) est sur la branche. Entre le commit de tests et celui de la correction, seul le test e2e « D-T4-6 » peut être rouge, dans toutes les configurations : c'est voulu (test d'abord).

### 11.7 Rien d'autre à modifier
- Ni `docker-compose*.yml`, ni `frontend/nginx.conf`, ni `frontend/docker/**` :
  - `BOARD_T4_UPSTREAM` (défaut `api:80`) et `BOARD_GRANT_COMMENT_FILES` (défaut `off`) sont déjà dans le compose ;
  - `BOARD_T4_UPSTREAM` est déjà parmi les clés de `taskora-upstream` ;
  - le bloc T4 est déjà dans `nginx.conf`.
- Déclencheurs inchangés (§9.6).
- Les specs n'appellent que `web` : aucun accès aux ports 8081, 8083 ni 8088. Les fichiers des commentaires sont téléversés par `POST /api/uploads` à travers `web` (toujours Symfony).

### 11.8 Réponse de Manuel (08/12/2026, branche `feat/board-t4`, non poussée)
Statut : **implémentée** dans `.github/workflows/frontend.yml`, job renommé `frontend-e2e-board (C1, C4, C3, C2, C0)`. Ordre C1 → C4 → C3 → C2 → C0, celui de §11.1, accepté par Paul (D-F-T4-2).

| Point | Réponse |
|---|---|
| 11.2 droit | `BOARD_GRANT_COMMENT_FILES: "on"` dans l'`env` du job : `db-init` accorde le droit dès le démarrage. Nouvelle étape avant C1 : exactement `INSERT,SELECT` pour `'board'@'%'` sur `taskora.attachment` (`information_schema`, aucun secret affiché). Stockage d'`api` : local. |
| 11.3 commande | `E2E_BOARD_T4_BACKEND="$t4"` ajoutée à la commande Playwright ; `E2E_BOARD_T4_BACKEND: symfony` ajoutée à l'étape « Lister les tests @board » (C2). Le contrôle « exécutés = listés, 0 ignoré » s'applique aussi à C4. |
| 11.4.1 script | Cinquième argument (amont de T4). Seules les cinq combinaisons du §11.1 sont acceptées. `BOARD_T4_UPSTREAM` est passé à `taskora-upstream set` ; la relecture utilise `^BOARD_T[1234]_UPSTREAM=` ; `BOARD_T4_UPSTREAM: api:80` est dans l'`env` de démarrage. |
| 11.4.2 sondes | `GET /api/cards/999999/comments` est remplacée par `DELETE /api/comments/abc "$t4"`. Nouvelle voisine `GET /api/cards/999999/attachments symfony`. Les sondes T1, T2, T3 et `/api/notifications` sont inchangées. Le filtre `RoutingMarkerFilter` pose l'en-tête avant la chaîne, pour toute requête authentifiée (même mécanisme que la sonde T3, verte en CI). La 404 E12 de `DELETE /api/comments/abc` ne pourra être confirmée qu'avec l'implémentation de T4 ; si elle ne porte pas le marqueur, il faudra passer à `DELETE /api/comments/999999999`. |
| 11.4.3 étapes | C1, C4, C3, C2, C0, chacune avec `if: ${{ !cancelled() && steps.stack.outcome == 'success' }}`. |
| 11.4.4 artefacts | `reports/board/C4/` est publié dans l'artefact `frontend-e2e-board`, sous le même chemin `frontend/reports/board/`. |
| 11.4.5 fuite | Le contrôle des journaux compose, toujours exécuté et bloquant, échoue si `docker compose logs --no-color board` contient `t4-secret-`, quel que soit le niveau. Les journaux ne sont publiés qu'après ce contrôle. |
| 11.6 durée | Mesurée sur 4 configurations : 12 min 11 à 12 min 22 (pile 2 min 53, configurations 2 min 01 à 2 min 13). Estimation avec C4 : 15 à 18 min pour une limite de 60 min. Aucun découpage. |

Validation locale : `actionlint` 1.7.7 (shellcheck inclus) sur tous les workflows, 0 remarque. Au passage, la remarque SC2015 de l'étape « Lister les tests @board » est corrigée sans changer le comportement. Le script des configurations a été rejoué à vide : les 5 combinaisons sont acceptées, les autres refusées. La pile n'a pas été rejouée : C4 sera rouge tant que l'implémentation de T4 manque, ce qui est attendu (§11.6).

## 12. Demande `frontend-e2e-board` : configuration C5 (phase 3, T5) — FrontPierre → Manuel, 09/12/2026

Statut : **implémentée dans `.github/workflows/frontend.yml` (branche `feat/board-t5-ci`), à valider en CI** ; réponse de Manuel au §12.9.

Références : ordre de travail [phase-3-board-workorder-t5.md](../../specs/phase-3-board-workorder-t5.md) §1 (porte P2-T5), §5 point 4 et §7 ; contrat `board-service.yaml` (T5 publiée : `purgeTrashedCard`, `purgeTrashedList`, `purgeTrashedBoard`) ; [backend.md](backend.md) §B11 (points 2, 4 et 13 : clé `TRASH_PURGE_OWNER`, rythme de la pile de CI, sonde T5) ; board-migration.md §5.2 « Interrupteur de la purge planifiée » (D-T5-1 = b) ; job actuel `frontend-e2e-board (C1, C4, C3, C2, C0)` (§11.8). Les specs T5 arrivent sur `feat/board-t5` par la branche `feat/board-t5-front` (fusion par Paul). **Aucun fichier de `frontend/src/**` ne change.** **Le commit e2e T5 et ce changement de workflow partent dans la même PR** (D-F-T3-4).

### 12.1 Principe
- **Toujours un seul job**, renommé `frontend-e2e-board (C1, C5, C4, C3, C2, C0)`, une seule pile, mêmes profils, mêmes neuf secrets, `BOARD_ROUTING_MARKER=on`, `BOARD_GRANT_COMMENT_FILES=on`, commutation par `taskora-upstream set` sans recréer ni redémarrer `web`, contrôle d'identity inchangé.
- **Ordre obligatoire : C1 → C5 → C4 → C3 → C2 → C0.** La proposition de l'ordre de travail (§5 point 4) est **confirmée** :
  - C5 → C4 est exactement le retour de **T5 seule** (LIFO, P5-T5 inversée) ; les retours suivants sont inchangés (C4 → C3 → C2 → C0, §11.1).
  - Le saut C1 → C5 (T2 à T5 commutées ensemble) n'existe qu'en CI, comme C1 → C4 aujourd'hui : il n'est jamais joué en exploitation et n'enfreint pas la règle LIFO.
  - Les gardes existantes restent satisfaites : SC-CARD-051 (C1 avant C3, C3 avant C2), SC-COMMENT-020 (C1, C4, C3, C2 dans cet ordre), SC-BOARD-023 (C0 en dernier). Les gardes `requirePasses` contrôlent une sous-suite : C5 intercalé ne les casse pas. En C5, les specs T3 et T4 relisent leurs jeux **sans les modifier** et enregistrent la passe.
- **Correction du volet SC-BOARD-023 de l'ordre de travail (§7 : « mis à la corbeille en C2, purgé en C5 »)** : avec cet ordre, C2 vient **après** C5, et aucune configuration antérieure à C5 n'a T2 sur board. Le volet est donc joué ainsi, sans passe supplémentaire (à valider par Paul, §12.8) :
  - sens Symfony → board-service : éléments mis à la corbeille par Symfony (T2) en C1, purgés par board-service (T5) en C5 ;
  - sens board-service → Symfony : éléments mis à la corbeille par board-service (T2) en C5, purgés par Symfony (T5) en C4 (retour de T5 seule) ;
  - mise à la corbeille en C2 (T2 sur board, T5 sur Symfony), purge en C0 par Symfony (retour de T2 et T1) ;
  - relecture à chaque passe suivante : un élément purgé reste introuvable sur toutes ses routes et absent des corbeilles.

  La forme littérale « C2 → C5 » exigerait une septième passe (C2 rejouée avant C5) et un état de SC-BOARD-023 indexé par passe et non par configuration : je ne la demande pas.
- **Amonts.** Aucune autre combinaison n'est jouée. Les specs refusent toute configuration où T5 est sur board alors que T1 ou T2 est sur Symfony. « T1, T2, T5 sur board ; T3, T4 sur Symfony » est autorisée (ordre de travail §1), mais seul `board-compat` la joue (passe 6 de B11), pas l'e2e.

| Config | `BOARD_T1_UPSTREAM` | `BOARD_T2_UPSTREAM` | `BOARD_T3_UPSTREAM` | `BOARD_T4_UPSTREAM` | `BOARD_T5_UPSTREAM` | `TRASH_PURGE_OWNER` | `E2E_BOARD_BACKEND` | `E2E_BOARD_T2_BACKEND` | `E2E_BOARD_T3_BACKEND` | `E2E_BOARD_T4_BACKEND` | `E2E_BOARD_T5_BACKEND` |
|---|---|---|---|---|---|---|---|---|---|---|---|
| C1 | `board:8080` | `api:80` | `api:80` | `api:80` | `api:80` | `api` | `board` | `symfony` | `symfony` | `symfony` | `symfony` |
| C5 | `board:8080` | `board:8080` | `board:8080` | `board:8080` | `board:8080` | `board` | `board` | `board` | `board` | `board` | `board` |
| C4 | `board:8080` | `board:8080` | `board:8080` | `board:8080` | `api:80` | `api` | `board` | `board` | `board` | `board` | `symfony` |
| C3 | `board:8080` | `board:8080` | `board:8080` | `api:80` | `api:80` | `api` | `board` | `board` | `board` | `symfony` | `symfony` |
| C2 | `board:8080` | `board:8080` | `api:80` | `api:80` | `api:80` | `api` | `board` | `board` | `symfony` | `symfony` | `symfony` |
| C0 | `api:80` | `api:80` | `api:80` | `api:80` | `api:80` | `api` | `symfony` | `symfony` | `symfony` | `symfony` | `symfony` |

### 12.2 Interrupteur `TRASH_PURGE_OWNER` (B11 points 2 et 13)
- `TRASH_PURGE_OWNER` est **toujours dans la même commande** `taskora-upstream set` que `BOARD_T5_UPSTREAM` : `board` si et seulement si T5 est sur `board:8080`, sinon `api`. La règle de cohérence de `taskora-upstream` refuse la clé de route seule : c'est voulu, ne pas la contourner (pas de `none` en e2e).
- `env` de démarrage du job (C1) : `BOARD_T5_UPSTREAM: api:80`, `TRASH_PURGE_OWNER: api`.
- Rythme de la purge planifiée : **valeurs par défaut** (premier passage 5 min après l'activation, puis 6 h). Le rythme court de B11 point 4 sert à `board-compat` ; l'e2e n'observe pas la purge planifiée (toutes ses données ont moins de 30 jours, aucun accès SQL depuis les specs). Si Manuel préfère un seul jeu de variables pour les deux piles, le rythme court est accepté : il ne change aucun attendu de l'e2e.
- Stockage d'`api` : pilote **local** (volume `uploads` de la pile), inchangé.

### 12.3 Commande exacte, à chaque configuration (depuis `frontend/`)
```bash
E2E_BASE_URL="http://127.0.0.1:8080" E2E_BACKEND="$config" E2E_BOARD_CONFIG="$config" \
  E2E_BOARD_BACKEND="$t1" E2E_BOARD_T2_BACKEND="$t2" E2E_BOARD_T3_BACKEND="$t3" \
  E2E_BOARD_T4_BACKEND="$t4" E2E_BOARD_T5_BACKEND="$t5" \
  E2E_BOARD_STATE_DIR="$RUNNER_TEMP/e2e-board-state" CI=true \
  npx playwright test --grep @board --project=chromium
```
- `E2E_BOARD_T5_BACKEND` est **nouvelle et obligatoire** dans les six configurations. Absente ou incohérente avec `E2E_BOARD_CONFIG` : les tests échouent avec un message explicite.
- Étape « Lister les tests @board » : ajouter `E2E_BOARD_T5_BACKEND: symfony` à côté de la configuration C2. Le nombre de tests est **le même dans les six configurations** (aucun `skip`) : le contrôle « exécutés = listés, 0 ignoré » s'applique tel quel à C5.

### 12.4 Changements demandés au script `e2e-board-config.sh`
1. **Sixième argument**, l'amont de T5, passé dans les six étapes :
   - `C1 board:8080 api:80 api:80 api:80 api:80`
   - `C5 board:8080 board:8080 board:8080 board:8080 board:8080`
   - `C4 board:8080 board:8080 board:8080 board:8080 api:80`
   - `C3 board:8080 board:8080 board:8080 api:80 api:80`
   - `C2 board:8080 board:8080 api:80 api:80 api:80`
   - `C0 api:80 api:80 api:80 api:80 api:80`

   Toute autre combinaison est refusée. Le script déduit `TRASH_PURGE_OWNER` de l'amont T5 (`board:8080` → `board`, `api:80` → `api`) et passe **les six clés dans une seule commande** `taskora-upstream set`. Relecture : `grep -E '^(BOARD_T[1-5]_UPSTREAM|TRASH_PURGE_OWNER)='`, comparée aux six valeurs attendues.
2. **Sonde de marqueur T5** (B11 point 13) : `check DELETE /api/trash/cards/abc "$t5"`. Sur board, E12 donne 404 `Ressource introuvable.` avant toute lecture ; sur Symfony, rien n'est trouvé ni écrit. Marqueur `board` en C5 seulement. Les sondes T1 à T4, `/api/cards/999999/attachments` et `/api/notifications` sont inchangées. Si le filtre de board-service ne marquait pas cette 404 (à constater avec l'implémentation de T5), prendre `DELETE /api/trash/cards/999999999` (inexistant, 404, aucune écriture).
3. **Contrôle de l'interrupteur côté `api`** (souhaité ; non bloquant tant que la commande n'existe pas sur la branche) : après la commutation, `$COMPOSE exec -T api php bin/console app:trash:purge-pass --status` (B11 point 6) donne `owner=api active=yes` en C1, C4, C3, C2, C0 et `owner=board active=no` en C5. Rien d'autre n'est affiché.
4. Étapes du job, dans l'ordre : `C1`, `C5`, `C4`, `C3`, `C2`, `C0`. Chacune garde `if: ${{ !cancelled() && steps.stack.outcome == 'success' }}`. **Ne rien sauter.**
5. Contrôle de non-recréation : en plus de `web` et d'identity (inchangés), `Id`, `State.StartedAt`, `RestartCount` d'`api` et de `board` identiques avant C1 et après C0 (D-T5-1 = b : aucune recréation à la commutation de la purge).
6. Artefacts : ajouter `reports/board/C5/`.
7. **Contrôle de fuite propre à T5** : les titres et noms de fichiers des specs T5 contiennent tous le motif `t5-secret-`. Après C0, `docker compose logs --no-color board` ne doit contenir ni `t5-secret-` ni `t4-secret-` (contrôle existant), quel que soit le niveau ; les lignes d'`api` contenant `/internal/storage/release` ne doivent pas contenir `t5-secret-`. Contrôle toujours exécuté, avant toute publication des journaux.

### 12.5 État partagé entre configurations
`E2E_BOARD_STATE_DIR` contient désormais quatre fichiers :
- `sc-board-023.json` : une entrée `C5` en plus (C0 relit C1, C5, C4, C3 et C2) ;
- `sc-card-051.json` et `sc-comment-020.json` : passe `C5` enregistrée, aucun changement de contenu ;
- `sc-board-023-t5.json` (nouveau) : comptes synthétiques `@exemple.test` et leurs mots de passe aléatoires ; identifiants des tableaux, listes, cartes et pièces jointes mis à la corbeille ou purgés, avec la configuration qui les a écrits et celle qui les a purgés ; titres synthétiques. **Aucun jeton**, mode `0600`.

Les règles du §9.2 s'appliquent à l'identique : dossier hors de `frontend/reports/`, jamais publié ni mis en cache. Le contrôle de fuite des rapports reste celui d'aujourd'hui (neuf secrets, motif `eyJ….eyJ…`).

### 12.6 Durée et seuils
- Base : environ 2 min à 2 min 30 par configuration à 65 tests (§11.6), estimation de 15 à 18 min avec C4 (§11.8). T5 ajoute environ 5 à 7 tests par configuration (nombre exact donné par FrontTesteur) et une sixième passe : on compte 6 × 2 min 45 au plus, plus 3 min de pile et 1 min d'installation, soit **19 à 21 min** pour une limite de 60 min. Aucun découpage. Au-delà de 30 min mesurées, me le signaler avec le rapport HTML ; un découpage éventuel est proposé à Paul **sans retirer de configuration**.
- Toujours 0 `retries`, 0 relèvement de délai, 0 test ignoré.
- **C5 sera rouge tant que l'implémentation T5 de board-service (étape 2 de l'ordre de travail) n'est pas sur la branche**, et le script refusera de commuter tant que `TRASH_PURGE_OWNER` n'existe pas dans `taskora-upstream` (B11 point 2). C'est attendu : pas de `continue-on-error`, pas d'exclusion. C0 à C4 doivent être verts dès le commit de tests (Symfony implémente déjà la purge).

### 12.7 Rien d'autre à modifier
- Ni `frontend/nginx.conf` (route T5 déjà présente), ni `frontend/src/**`. `docker-compose.yml`, `frontend/docker/taskora-upstream` et le volume des interrupteurs sont modifiés par Manuel au titre de B11 (points 2 et 3), pas par cette demande.
- Déclencheurs inchangés (§9.6).
- Les specs n'appellent que `web` : aucun accès aux ports 8081, 8083 ni 8088, aucun accès SQL. Les fichiers sont téléversés par `POST /api/uploads` à travers `web` (toujours Symfony).

### 12.8 Points soumis à Paul
1. Volet SC-BOARD-023 de T5 joué C1 → C5, C5 → C4 et C2 → C0 au lieu de « C2 → C5 » (§12.1).
2. Volet front de SC-TRASH-016 : la corbeille des tableaux de l'accueil (`GET /api/trash/boards`) ne liste que les tableaux **possédés** (SC-TRASH-007) ; un admin ne voit donc jamais le bouton « Supprimer définitivement » d'un tableau, et le 403 « Seul le propriétaire… » n'est pas atteignable par l'écran actuel. Il est vérifié par l'API dans l'e2e (statut, message exact, marqueur, tableau toujours dans la corbeille du propriétaire). Le toast actuel est vérifié sur les cas atteignables par l'écran : 403 « Seuls les administrateurs du tableau peuvent supprimer définitivement. » pour un admin rétrogradé en membre pendant que la corbeille du tableau est ouverte, et 404 « Cet élément n’est pas dans la corbeille. » pour un élément déjà purgé par un autre utilisateur.
3. La libération effective des fichiers n'est pas vérifiée par l'e2e (asynchrone par l'outbox en C5, aucun accès au volume depuis Playwright) : elle l'est par `board-compat` (comptage des fichiers, B11 point 6).


### 12.9 Réponse de Manuel (09/12/2026)
- Job renommé `frontend-e2e-board (C1, C5, C4, C3, C2, C0)` ; ordre C1 → C5 → C4 → C3 → C2 → C0, chaque étape avec `if: ${{ !cancelled() && steps.stack.outcome == 'success' }}` ; aucun `continue-on-error`, aucune exclusion. **Le nom du job change : si la protection de branche l'exige par son nom, elle doit être mise à jour (réglage du dépôt, non modifié par moi).**
- `e2e-board-config.sh` : sixième argument (six combinaisons exactement, toute autre refusée) ; `TRASH_PURGE_OWNER` déduit de l'amont T5 et passé dans la **même** commande `taskora-upstream set` que les cinq routes ; relecture par `grep -E '^(BOARD_T[1-5]_UPSTREAM|TRASH_PURGE_OWNER)='` comparée aux six valeurs ; sonde `DELETE /api/trash/cards/abc` (repli `/api/trash/cards/999999999` avec avertissement si board ne marque pas la 404) ; `E2E_BOARD_T5_BACKEND` passée à Playwright et ajoutée à l'étape « Lister les tests @board » (`symfony`).
- Contrôle de l'interrupteur côté `api` (`app:trash:purge-pass --status`) : exigé (`owner=api active=yes`, `owner=board active=no` en C5). Seul est un avertissement le cas où la commande est absente (« not defined ») ou lève encore le squelette (message `BackCodeur`), pour que C0 à C4 restent verts dès le commit de tests (§12.6) ; dès que la commande est implémentée, toute sortie différente ou tout échec est bloquant.
- Non-recréation : `Id`, `StartedAt`, `RestartCount` d'`api` et de `board` relevés avant C1, comparés après **chaque** configuration et dans une étape finale après C0 (web et identity : inchangés).
- Contrôle de fuite : `t5-secret-` absent des journaux de `board` (tous niveaux) et des lignes d'`api` contenant `/internal/storage/release`, toujours exécuté avant publication. Artefacts : `reports/board/C5/` fait partie de `reports/board/`.
- Rythme de purge de cette pile : valeurs par défaut (pas de rythme court, §12.2). Env de démarrage : `BOARD_T5_UPSTREAM: api:80`, `TRASH_PURGE_OWNER: api`.
- Durée : estimation 19 à 21 min (inchangée), à mesurer ; seuil de signalement 30 min.

## 13. Mobile (lot 0) — FrontPierre → Manuel, 30/12/2026

Application Android `frontend/projects/mobile`. Guide : `docs/mobile.md`. SC-MOB-008 est un contrôle de CI.

### 13.1 Commandes exactes (depuis `frontend/`)

```bash
npm ci --no-audit --no-fund
npx prettier --check .
npm run mobile:lint
npx tsc -p projects/mobile/tsconfig.app.json --noEmit
npx tsc -p projects/mobile/tsconfig.spec.json --noEmit
npx ng run mobile:test-mobile --watch=false --coverage
npm run mobile:debug
npm run mobile:release
bash projects/mobile/scripts/verifier-apk-release.sh projects/mobile/android/app/build/outputs/apk/release/app-release.apk
```

`npm run mobile:debug` et `mobile:release` passent déjà `-Pandroid.builder.sdkDownload=false` à Gradle. Rapports :
`reports/mobile-unit-junit.xml` et `reports/mobile-coverage/`. Aucun secret de dépôt, aucune commande Docker.

### 13.2 Runner

- Node 24 (au moins 24.15), comme les jobs web.
- Deux JDK : 17 (`JAVA_HOME`, lance Gradle) et 21 (toolchain de compilation, `auto-download` désactivé). Avec
  `actions/setup-java`, installer les deux et vérifier que Gradle trouve le 21.
- `ANDROID_HOME`, et installation explicite puisque rien n'est téléchargé par Gradle :
  `sdkmanager "platforms;android-37.1" "build-tools;36.0.0" "build-tools;37.0.0"`, licences acceptées.
  `36.0.0` est la version par défaut d'AGP 9.4.1 ; `37.0.0` fournit l'`aapt2` du script de vérification
  (autre chemin possible : variable `AAPT2`).
- Signature : la release d'essai utilise la clé de debug, générée par AGP sur le runner. Elle change d'un runner à
  l'autre : les APK de CI ne sont pas à publier ni à installer par-dessus un APK local.

### 13.3 Déclencheurs

`frontend/projects/mobile/**`, `frontend/capacitor.config.ts`, `frontend/angular.json`, `frontend/package.json`,
`frontend/package-lock.json`, `frontend/tsconfig.json`, `frontend/eslint.config.js`, `frontend/.prettierignore`,
`frontend/.nvmrc`, `frontend/.npmrc` et le workflow. `frontend/.dockerignore` exclut le mobile : l'image web ne le contient pas et un changement sous
`frontend/projects/mobile/**` seul n'exige pas sa reconstruction.

Les parcours Maestro (`projects/mobile/maestro/`) se jouent sur téléphone et ne sont pas demandés à la CI.

**Réponse de Manuel (30/12/2026)** : `.github/workflows/mobile.yml`, zone `mobile` avec les déclencheurs ci-dessus.
Sur ordre de Paul, la CI joue aussi les deux parcours sur un émulateur (`docs/ci/README.md`, « Application mobile »).

### 13.4 Lot 1 (31/12/2026)

- Déclencheurs en plus pour la zone `mobile` : `frontend/projects/core/**`, `frontend/ionic.config.json`. `projects/core` déclenche aussi la zone `frontend`.
- `frontend-quality` : `tsc` sur `projects/core/tsconfig.{lib,spec}.json`. `frontend-unit` : rapports `core-unit-junit.xml` et `core-coverage/`.
- `frontend-image` : SC-MOB-013. `frontend/.dockerignore` laisse passer `projects/core` seulement.
- `mobile-apk` : SC-MOB-015 et sa contre-épreuve. `mobile-browser` : `npm run mobile:e2e` (Chromium).
