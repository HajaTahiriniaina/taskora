# Revue e2e @board de T5 (frontend)

- Date : 2026-12-10
- Relecteur : FrontReviewer
- Branche : `feat/board-t5` (HEAD relu `234a055`) ; commit de tests front `6099c91`, fusionné en `556a63e` ; référence de départ `dccf89f`.
- Périmètre : `frontend/e2e/**` (specs T5, supports, configuration C5), `frontend/nginx.conf` (lecture), job CI `frontend-e2e-board` (`.github/workflows/frontend.yml`, script `e2e-board-config.sh` embarqué), `docs/ci/requests/frontend.md` §12, ordre de travail T5 §7.
- Aucune pile Docker lancée : l'exécution réelle est laissée à la CI.

## 1. Verdict : ACCEPTÉ

Aucun point bloquant. Un point majeur non bloquant (décision de Paul à tracer) et quelques points mineurs.

## 2. Intégrité des tests

| Contrôle | Résultat |
|---|---|
| `git diff dccf89f..HEAD -- frontend/src` | vide |
| Modifications de `frontend/e2e/**` après `6099c91` | aucune (`git diff 6099c91..HEAD -- frontend/e2e playwright.config.ts package.json nginx.conf` vide) |
| Dernier commit touchant `frontend/e2e` | `6099c91` seul |
| `skip`, `fixme`, `xit`, `retries`, `--grep-invert`, `grepInvert`, `.only` ajoutés | aucun (`retries: 0` inchangé ; aucun délai ajouté dans le diff ; les `timeout` présents sont antérieurs) |
| Valeurs C0 à C4 de `CONFIGS` (`support/cards.ts`) | identiques ; seul `t5` est ajouté (`symfony` pour C0 à C4, `board` pour C5) |
| Fichiers antérieurs modifiés par `6099c91` | `board-cross-writes.spec.ts`, `board-t3-rollback.spec.ts`, `board-t4-rollback.spec.ts`, `support/cross-writes.ts`, `support/t3-rollback.ts`, `support/t4-rollback.ts` : uniquement la passe C5 (relecture sans modification, type `'C5'`, `latestEntries`) et des commentaires ; aucune assertion existante retirée ni affaiblie |

## 3. Outils (depuis `frontend/`, Node 24.23.0)

Le `node_modules` n'existait pas dans le worktree : un lien symbolique vers celui de `taskora-wt-board-t5-front` (`package-lock.json` identique, vérifié par `cmp`) a été utilisé pour la revue, puis retiré. Le worktree est resté propre.

| Outil | Résultat |
|---|---|
| `npm run lint` | 0 erreur ; 759 avertissements `perfectionist`, tous dans `frontend/src` (antérieurs, `src` inchangé depuis `dccf89f`) ; `npx eslint e2e` : aucune sortie, 0 avertissement |
| `npx prettier --check .` | « All matched files use Prettier code style! » |
| `npx tsc -p e2e` | code 0, aucune erreur |
| `npx playwright test --grep @board --project=chromium --list` | **81 tests dans 20 fichiers** dans les six configurations : C1 81, C5 81, C4 81, C3 81, C2 81, C0 81 (`E2E_BOARD_STATE_DIR` dans le scratchpad, aucun fichier créé par le listage) |

## 4. Contrôles ciblés

- **`T5_PATH`** (`support/cards.ts`) : `^\/api\/trash\/(?:cards|lists|boards)\/[^/]+$`, strictement identique à la `location` de `frontend/nginx.conf` ligne 174. Elle ne capture ni `/restore` (segment supplémentaire ; classé T1 pour les tableaux, T2 pour cartes et listes par `sliceOf`, le test SC-BOARD-022 le vérifie) ni `GET /api/trash/boards` (pas d'identifiant ; T1).
- **`byT5`** : un seul usage, E12 (`abc` sur les trois routes, `board-t5.spec.ts:449`) ; Symfony : refus seulement (`response.ok()` faux). Conforme à la consigne.
- **Garde LIFO de T5** : `boardConfig()` refuse `E2E_BOARD_T5_BACKEND=board` avec T1 ou T2 sur Symfony, exige `E2E_BOARD_T5_BACKEND` (message explicite) et contrôle la cohérence avec `CONFIGS`.
- **SC-CARD-051 et SC-COMMENT-020** : branche C5 en relecture seule (`requirePasses(['C1'])`, relit « a » ou « s » sans l'écrire, enregistre `C5`). Les gardes d'ordre existantes (sous-suite) restent satisfaites.
- **`latestEntries`** (`support/cross-writes.ts`) : couvre `['C1','C5','C4','C3','C2']`, message d'erreur mis à jour ; `discardEntries`/`write` acceptent C5.
- **Fichiers d'état** : `sc-board-023-t5.json` écrit en `0600` (`writeFileSync` mode + `chmodSync`), dossier refusé s'il est sous `reports/`, test de fuite `eyJ….eyJ…` avant écriture ; contenu : comptes `@exemple.test`, mots de passe aléatoires, identifiants et titres synthétiques, aucun jeton. Le CI crée le dossier en `0700` hors `frontend/reports/`.
- **Motif `t5-secret-`** : tous les titres de tableaux, listes, cartes et noms de fichiers des specs T5 passent par `secret()`/`secretFile()` (`support/t5.ts`), y compris le jeu SC-BOARD-023 (`writeT5Dataset`). Les comptes de test portent des noms synthétiques sans donnée réelle.
- **Messages exacts** (apostrophe `’`) : « Cet élément n’est pas dans la corbeille. », « Ce tableau n’est pas dans la corbeille. », « Ce tableau est dans la corbeille. », « Seuls les administrateurs du tableau peuvent supprimer définitivement. », « Seul le propriétaire du tableau peut le restaurer ou le supprimer. », « Ressource introuvable. » (E12), « Cet élément est dans la corbeille. » : tous conformes à `docs/contracts/openapi/board-service.yaml` (`purgeTrashedCard`, `purgeTrashedList`, `purgeTrashedBoard`, lignes 1728 à 1814 et E12).
- **Scénarios minimum** (titres commençant par l'identifiant) :
  - SC-BOARD-022 (marqueur par configuration, routes T5 et voisines T1/T2) ;
  - SC-TRASH-005 (confirmation « irréversible », Annuler sans DELETE, 204, carte introuvable, admin 204, membre sans bouton et 403) ;
  - SC-TRASH-006 deux fois (liste avec E30, tableau depuis l'accueil) ;
  - SC-TRASH-016 trois fois (matrice d'accès par l'API ; volet front : toast 403 d'un admin rétrogradé ; toast 404 d'un élément déjà purgé) ;
  - SC-BOARD-023 volet T5 (`board-t5-rollback.spec.ts`).
  Soit 8 tests T5, sept dans `board-t5.spec.ts` et un dans `board-t5-rollback.spec.ts`.
- **Cohérence avec le CI de Manuel** (`frontend.yml`, script `e2e-board-config.sh`) : job nommé `frontend-e2e-board (C1, C5, C4, C3, C2, C0)` ; six étapes dans l'ordre C1 → C5 → C4 → C3 → C2 → C0 avec `if: ${{ !cancelled() && steps.stack.outcome == 'success' }}` ; six combinaisons exactes, tout le reste refusé ; `E2E_BOARD_CONFIG`, `E2E_BOARD_BACKEND`, `E2E_BOARD_T2_BACKEND` à `E2E_BOARD_T5_BACKEND`, `E2E_BOARD_STATE_DIR` passés comme au §12.3 (étape « Lister » : C2 avec `T5=symfony`) ; `TRASH_PURGE_OWNER` dans la même commande `taskora-upstream set` ; sonde `DELETE /api/trash/cards/abc` avec repli sur `999999999` ; non-recréation de web, identity, api et board ; contrôle de fuite `t5-secret-` (journaux de board et lignes d'api `/internal/storage/release`) ; contrôle `executés = listés, 0 ignoré` appliqué à C5 ; aucun `continue-on-error`.

## 5. Sécurité et accessibilité

- Aucun secret, aucun jeton dans les specs, les supports ni l'état ; les jetons transitent seulement dans les en-têtes des requêtes de test (comme T2 à T4). Traces désactivées en CI.
- Sélecteurs par rôles et noms accessibles existants dans `src` : « Paramètres du tableau » (`board.component.html:104`), boutons « Supprimer définitivement la carte » et « Supprimer définitivement la liste » (`board-settings.component.html:486` et `535`), « Supprimer définitivement » de l'accueil (`dashboard.component.html:317`), dialogue « Corbeille », boîte SweetAlert « Supprimer définitivement ? » (titres du `src`). Aucune page modifiée.

## 6. Points bloquants

Aucun.

## 7. Points majeurs (non bloquants)

- **M1. Décision de Paul non tracée pour le volet SC-BOARD-023.** Le commentaire de `frontend/e2e/board-t5-rollback.spec.ts` (lignes 21 à 23) écrit « décision de Paul, frontend.md §12.8 point 1 », alors que `docs/ci/requests/frontend.md` §12.8 le présente encore comme « soumis à Paul » et que `decisions.md` ne contient aucune trace du plan C1 → C5, C5 → C4, C2 → C0 (à la place du « C2 → C5 » de l'ordre de travail §7). Correction attendue (FrontPierre) : consigner la décision dans `decisions.md` et dans le §12.8, ou corriger la formulation du commentaire. Le plan joué est cohérent avec l'ordre de CI imposé.

## 8. Points mineurs

- **m1.** Le volet SC-BOARD-023 enregistre la configuration qui a écrit chaque jeu (`writtenIn`) et les passes, mais pas la configuration qui l'a purgé, que §12.5 annonçait. Sans conséquence : la purge est déterministe par jeu (s en C5, b en C4, c en C0).
- **m2.** Côté Symfony, E12 (`abc`) est seulement vérifié comme refus (`response.ok()` faux) : assertion volontairement lâche (divergence voulue), à resserrer si le statut de Symfony est figé.
- **m3.** Le dossier d'état est créé en `mkdirSync` sans mode (défaut umask) en exécution locale ; en CI il est en `0700`. Le fichier lui-même est bien en `0600`. À durcir si d'autres usages locaux apparaissent.
- **m4.** Le volet front de SC-TRASH-016 pour un tableau (403 « Seul le propriétaire… ») n'est pas atteignable par l'écran (corbeille d'accueil limitée aux tableaux possédés) : couvert par l'API, comme annoncé au §12.8 point 2. La libération effective des fichiers n'est pas observable depuis Playwright (§12.8 point 3) : reste à `board-compat`.
- **m5.** Les 759 avertissements `perfectionist` de `frontend/src` restent à traiter hors de ce périmètre (aucun dans `e2e`).

## 9. Limites de la revue

Les tests n'ont pas été exécutés (aucune pile) : verts à confirmer en CI. En particulier, la sonde `DELETE /api/trash/cards/abc` en C5 et la cohérence de comportement de board-service sur E12 ne sont vérifiées qu'à l'exécution.
