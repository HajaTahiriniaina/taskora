# Revue FrontReviewer — e2e `@board` de T3 (C3)

Date : 07/12/2026. Relecteur : FrontReviewer (lancé par Paul, ordre de FrontPierre).
Branche : `feat/board-t3`. Périmètre :
- `4a76eb9` `test(front): e2e @board T3 (C3)` (FrontTesteur) ;
- `51252d1` (Manuel), partie `.github/workflows/frontend.yml`, relue seulement pour la cohérence.

Références : ordre de travail T3 §1.1 et §7 ; `docs/ci/requests/frontend.md` §10.

## 1. Verdict

**ACCEPTÉ**, avec des réserves.

- Aucun point bloquant ni majeur.
- Il y a quatre points mineurs, dont deux décisions à remonter à Paul (m1 et m2).
- Réserve principale : les e2e n'ont pas été exécutés sur une pile. Docker ne répond plus sur cette machine et aucun navigateur Playwright n'est installé. Leur passage au vert de C0 à C3 reste à constater en CI (porte P2-T3) ou sur une pile jetable `-p taskora-t3-e2e`.

## 2. Résultats des outils

Les contrôles ont été lancés depuis une copie de `frontend/` prise à HEAD (`git archive`) dans un dossier temporaire hors du dépôt, avec Node 24.23.0 :
- `npm ci --ignore-scripts` ;
- aucun `node_modules` dans le worktree ;
- copie supprimée à la fin.

| Contrôle | Commande | Résultat |
|---|---|---|
| Installation | `npm ci --no-audit --no-fund` | Refusée par npm 11 (`ESTRICTALLOWSCRIPTS`, script d'installation de `fsevents`, optionnel et propre à macOS). Relancée avec `--ignore-scripts` : 492 paquets. Ce point ne concerne que le poste local, pas le runner Linux. |
| Lint | `npm run lint -- --max-warnings=761` | **0 erreur**, 761 avertissements : seuil tenu, aucun nouvel avertissement. |
| Lint des fichiers T3 | `npx eslint --max-warnings=0` sur les 4 nouveaux fichiers | **0 problème**. Les fichiers e2e sont bien couverts par les règles `perfectionist`. |
| Formatage | `npx prettier --check .` | **Vert** |
| Types e2e | `npx tsc -p e2e/tsconfig.json --noEmit` | **Vert** |
| Tests unitaires | `CI=true npx ng test --watch=false` (Vitest) | **12 fichiers, 90 tests, tous verts** |
| Listage | `npx playwright test --grep @board --project=chromium --list`, pour C0, C1, C2 et C3 | **65 tests dans 16 fichiers, pour chacune des 4 configurations** : même nombre partout, aucun `skip`. Les 59 tests existants sont toujours là, plus 6 nouveaux. |
| Garde-fous de configuration | SC-BOARD-022 lancé sans pile | Voir le détail sous ce tableau. |
| e2e sur une pile | — | **Non exécutés** (voir la réserve du §1) |
| Build, `npm audit` | — | Sans objet : aucun fichier de `frontend/src/**` ni de `package*.json` n'a changé. |

Détail des garde-fous de configuration, chacun échoue avec le message explicite attendu :
- C3 avec T2 sur Symfony → « Configuration interdite … (LIFO) » ;
- C2 avec T3 sur board → « Configuration incohérente … » ;
- `E2E_BOARD_T3_BACKEND` absente → « variable obligatoire dans les quatre configurations ».

## 3. Points bloquants

Aucun.

## 4. Points majeurs

Aucun.

## 5. Points mineurs

### m1 — SC-CARD-022 : la valeur orpheline n'est pas affichée par le front (décision à remonter à Paul)

Le constat de FrontTesteur est exact :
- `cards.md` SC-CARD-022 pose l'« HYPOTHÈSE : valeur orpheline affichée par son id » ;
- or `frontend/src/app/pages/board/card-format.ts:12-14` (`formatFieldValue`, cas `select`) renvoie `null` quand l'option est absente. La tuile n'affiche donc aucune puce, et la liste de la fiche ne propose pas l'id.

Le test le vérifie à l'API seulement :
- valeurs gardées par leur id ;
- filtre `cf[...]` ;
- `getCard`.

Ce n'est pas une régression de T3 : le comportement est le même quel que soit l'amont, et le critère d'acceptation, « cascade constatée », est couvert.

Attendu :
1. Paul tranche :
   - soit l'hypothèse est corrigée dans `cards.md` (« valeur orpheline conservée, non affichée ») ;
   - soit un ticket front est ouvert, hors T3, puisque `frontend/src/**` est interdit ici.
2. En attendant, FrontTesteur peut figer le comportement actuel pour qu'un changement ne passe pas inaperçu. Dans `frontend/e2e/board-t3.spec.ts:671`, juste après le retrait de « Globex », ajouter `await expect(tileChips(page, 'Bravo')).toHaveCount(0)`. L'assertion de la ligne 726 ne prouve rien sur ce point : elle vient après la suppression du champ.

### m2 — SC-CARD-051 : ajout par Symfony en C2 sur le jeu « a » plutôt que sur « b » (décision à remonter)

Le choix de FrontTesteur (`frontend/e2e/board-t3-rollback.spec.ts:347-369`, `extendA`) est fondé :
- `backend/src/Entity/Card.php:92` trie la checklist par `position` seule (`#[ORM\OrderBy(['position' => 'ASC'])]`) ;
- sur le jeu « b » (positions 0, 2 et 3, issues de E25 corrigé), un ajout par Symfony recevrait la position 3 en doublon ;
- l'ordre à l'écran ne serait alors pas déterministe, et une comparaison « à l'identique » deviendrait instable.

L'ajout sur « a » reste utile : Symfony complète une checklist dont un élément a été décoché par board-service en C3. En revanche, la limite de SC-CARD-051 (« positions issues de E25 puis complétées par Symfony : ordre stable par `position, id` ») n'est pas couverte côté front. Elle relève de RB5 (ordre de travail T3 §8 : « constat E25 consigné, rien de pire qu'avant ») et du miroir côté back.

Attendu : Paul ou BackAli corrigent le texte de la limite dans `phase-3-board-service.md` §7.4. Symfony ne garantit pas l'ordre `position, id` : il faut écrire « ordre par position, égalités non départagées par Symfony, constat RB5 ». Aucun changement de test n'est demandé.

### m3 — Message de configuration incohérente incomplet

`frontend/e2e/support/cards.ts:72` : le message se termine toujours par « « T1 sur Symfony, T2 sur board » est interdite (LIFO). », sans les deux interdits de T3. Ils sont pourtant couverts par le contrôle précédent, lignes 59-65. C'est cosmétique.

Attendu : citer les trois combinaisons interdites, ou renvoyer à l'ordre de travail T3 §1.

### m4 — SC-CARD-020 : la phrase d'historique de la date n'est pas vérifiée à l'écran

`frontend/e2e/board-t3.spec.ts:588-597` : la phrase « a défini Échéance client sur 01/12/2026 » manque dans la liste des phrases contrôlées. La valeur affichée `01/12/2026` est bien vérifiée à l'API, lignes 599-609. Il suffit de l'ajouter à la liste.

## 6. Contrôles demandés

### 6.1 Périmètre

`git diff 0644ca6..HEAD --stat -- frontend` ne touche que `frontend/e2e/**` (9 fichiers, +1901/−42) :
- aucun fichier de `frontend/src/**` ;
- ni `playwright.config.ts`, `package*.json`, `angular.json` ni `tsconfig*`.

`git diff 4a76eb9..HEAD -- frontend` est vide : les commits back qui suivent ne touchent pas au front.

### 6.2 Intégrité des tests

**Specs existantes modifiées**, deux seulement, dans les limites autorisées par le §1.1 :
- **`board-home.spec.ts`, SC-BOARD-022.**
  - La partie T1/T2 est inchangée (le diff commence après la création de la carte T2).
  - `POST labels` sort des voisines et entre dans un groupe de **10 routes T3**. Ce groupe est vérifié par `expect(t3).toHaveLength(10)`, `sliceOf(...) === 't3'` et `expectT3Upstream`. Les 10 routes sont celles du contrat : 3 pour les étiquettes, 4 pour les champs et valeurs, 3 pour la checklist.
  - Chaque voisine vérifie désormais aussi `sliceOf === 'other'`, et la voisine T4 est ajoutée.
  - Les voisines restent sans marqueur dans toutes les configurations : **renforcement**, aucun affaiblissement.
- **`board-cross-writes.spec.ts` et `support/cross-writes.ts`, SC-BOARD-023.**
  - Le test est étendu à C3. C3 écrit et ajoute en plus une pièce jointe (`config !== 'C1'`).
  - `latestEntries` exige les entrées C1, C3 et C2 avant C0 : renforcement.

**`support/node-t2.d.ts`** : un seul ajout, la déclaration de `chmodSync`.

**Modificateurs et délais** : aucun `skip`, `only`, `fixme`, `fail`, `slow`, `setTimeout`, `waitForTimeout` ni `retries` dans les fichiers du commit. `playwright.config.ts` est inchangé (`retries: 0`).

**`byT3`**, 4 usages, tous assortis d'un renvoi au §1.6 :
- `board-t3.spec.ts:283` et `:290-291` : E25 (position après suppression, puis tri) ;
- `board-t3.spec.ts:572` et `:587` : E26 (même valeur renvoyée).

Aucune autre divergence n'est paramétrée.

### 6.3 Couverture du §7

| Scénario | Test | Amont vérifié |
|---|---|---|
| SC-CARD-011 | `board-t3.spec.ts:84` | `t3Action`, `api()`/`call()` (via `expectUpstream`), fixture `upstreams` |
| SC-CARD-012 | `board-t3.spec.ts:199` | idem |
| SC-CARD-019 | `board-t3.spec.ts:346` | idem |
| SC-CARD-020 | `board-t3.spec.ts:466` | idem |
| SC-CARD-022 | `board-t3.spec.ts:619` | idem (voir m1) |
| SC-CARD-051 | `board-t3-rollback.spec.ts:428` | idem ; relecture par `relogin` (`expectNoMarker` sur la route d'authentification) |
| SC-BOARD-022 et 023 | `board-home.spec.ts:163`, `board-cross-writes.spec.ts:237` | étendus à T3 et C3 |

Chaque titre commence par l'identifiant de son scénario.

**Routage**
- `T3_PATH` (`support/cards.ts:164`) est identique, caractère pour caractère (barres obliques échappées comprises), à l'expression de la `location` T3 de `frontend/nginx.conf:139`.
- La fixture `upstreams` (`UpstreamLog.violations`) attend `t3: 'board'` si et seulement si `t3Backend() === 'board'`.

**Garde-fous**
- Configuration incohérente et LIFO : contrôlés à l'exécution (voir §2).
- État absent : `requireDataset` et `requirePasses` donnent l'ordre C1 → C3 → C2 → C0 explicitement.
- Le jeu « b » d'une exécution antérieure est retiré à l'entrée de C3.
- Dossier sous `reports/` : refus par `/\/reports(\/|$)/`, même règle que SC-BOARD-023.

**Fichiers d'état**
- `sc-card-051.json` est écrit en `0o600`, puis `chmodSync`.
- Le motif `eyJ….eyJ…` est contrôlé avant chaque écriture.
- Contenu : comptes `@exemple.test` (`support/boards.ts:95`), mots de passe aléatoires, identifiants et textes synthétiques, conformément à frontend.md §10.4.
- Aucun jeton : le `TestAccount` reconstruit n'est jamais persisté.

### 6.4 Points signalés par FrontTesteur

1. **Valeur orpheline non affichée** : constat confirmé dans le code, voir m1.
2. **Voisine T4 attendue en 405** : correct.
   - `backend/src/Controller/CardController.php:230` ne déclare `/cards/{id}/comments` qu'en `POST`. Le routeur de Symfony répond donc 405 avant le pare-feu.
   - La route ne relève ni de `T2_PATH` ni de `T3_PATH` : elle passe par `/api/` vers `api`, sans marqueur.
   - Le statut est stable tant que T4 n'est pas commutée. À la tranche T4, ce test devra être adapté, comme ici.
3. **SC-CARD-051, ajout en C2 sur « a »** : accepté, voir m2.

### 6.5 Cohérence avec `51252d1` (`frontend.yml`)

Le workflow est conforme à frontend.md §10 :
- **Ordre et configurations** : C1 → C3 → C2 → C0, chacune avec `if: !cancelled() && steps.stack.outcome == 'success'`.
- **`e2e-board-config.sh`**, à 4 arguments :
  - liste blanche des 4 combinaisons de §10.1 ;
  - `taskora-upstream set` avec `BOARD_T3_UPSTREAM` ;
  - relecture `^BOARD_T[123]_UPSTREAM=`.
- **Sondes** : `DELETE /api/labels/abc` pour T3, et la voisine `GET /api/cards/999999/comments`, sans marqueur.
- **Variables** :
  - `E2E_BOARD_T3_BACKEND` est passée à Playwright ;
  - l'étape de listage ajoute `E2E_BOARD_T3_BACKEND: symfony` à C2, ce qui est cohérent avec `CONFIGS` ;
  - `BOARD_T3_UPSTREAM: api:80` est fixé au démarrage.
- **Dossier d'état** : `0700` sous `$RUNNER_TEMP`.
- **Artefacts** : `reports/board/$config`, donc C3 compris.
- **Contrôle « exécutés = listés, 0 ignoré »** : inchangé.

Les variables du workflow correspondent exactement à ce qu'exige `boardConfig()`.

## 7. Réserves

1. **e2e non exécutés sur une pile** (Docker indisponible, aucune action Docker entreprise). Le passage de C0 à C3 n'est donc pas démontré. Les points les plus sensibles à l'exécution sont :
   - sélecteurs CSS des tuiles et de la fiche (`.cf .cf-chip`, `.meta .m`, `.progress`, `.feed .act .act-main p`) ;
   - formats affichés `12,5` et `1 déc.` (fuseau `Europe/Paris` fixé) ;
   - l'empreinte complète de SC-CARD-051 entre amonts.

   À constater en CI (P2-T3) ou sur `-p taskora-t3-e2e`.
2. Les garde-fous d'état de SC-CARD-051 ont été vérifiés à la lecture seulement : le navigateur Playwright est absent, et la fixture `page` empêche de les déclencher sans lui.
3. m1 et m2 attendent une décision de Paul. Ni l'une ni l'autre ne bloque P1-T3.
