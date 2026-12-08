# Revue front — tranche T4 (compositeur D-T4-6 et e2e @board C4)

Relecteur : FrontReviewer, 08/12/2026. Branche `feat/board-t4` (HEAD `0e75abc`, non poussée).
Références : `docs/specs/phase-3-board-workorder-t4.md` §7 et §10 (D-T4-6 : a ; D-F-T4-1 : a, bouton inchangé),
`docs/ci/requests/frontend.md` §11 (ordre C1 → C4 → C3 → C2 → C0).
Commits revus : `dfd0139` (unitaires, bloc A), `16c6010` (e2e, bloc B), `372d562` (code, FrontCodeur),
`dc4ad93` (CI, Manuel, partie `.github/workflows/frontend.yml`).

## 1. Verdict

**ACCEPTÉ.** Aucun point bloquant, aucun point majeur. Quatre points mineurs, dont aucun n'empêche la recette.

## 2. Résultats des outils (Node v24.23.0, depuis `frontend/`)

| Contrôle | Commande | Résultat |
|---|---|---|
| Tests unitaires | `npm test -- --watch=false` | **vert** : 12 fichiers, 130 tests ; `card-modal.component.spec.ts` : 16 tests, dont les 11 tests D-T4-6 |
| Lint | `npm run lint -- --max-warnings=761` | **vert** : 0 erreur, 759 avertissements (ligne de base 761). Les avertissements de `card-modal.component.ts` autour de `sendComment` (l. 453, 470, 475, 478) existaient déjà à `8711dfc`. Le nouvel objet `{ error, next }` respecte `perfectionist/sort-objects`. |
| Formatage | `npx prettier --check .` | **vert** |
| Types (application) | `npx tsc -p tsconfig.app.json --noEmit` | **vert** |
| Types (e2e) | `npx tsc -p e2e` | **vert** |
| Build | `npm run build` | **vert**, sans avertissement de budget |
| Dépendances | `npm audit --omit=dev` | 0 vulnérabilité |
| Listage Playwright | `npx playwright test --grep @board --project=chromium --list`, variables du §11.3 pour C1, C4, C3, C2 et C0 | **73 tests dans 18 fichiers dans chacune des cinq configurations**, soit 65 + 8. Les listes sont identiques une fois le suffixe `[Cx]` retiré : aucun `skip` conditionnel. On y trouve SC-COMMENT-001, 003, 007 a/b/c, 008/009, D-T4-6, SC-COMMENT-020, SC-BOARD-023 [C4] et SC-CARD-051. |
| e2e exécutés | — | Non joués ici (aucun Docker) : leur verdict viendra du job CI `frontend-e2e-board (C1, C4, C3, C2, C0)`. |

L'infrastructure est en place : ESLint avec perfectionist et Playwright sont configurés (`retries: 0`).

## 3. Points bloquants

Aucun.

## 4. Points majeurs

Aucun.

## 5. Points mineurs

1. **`frontend/src/app/pages/board/card-modal.component.ts:462` : course entre deux échecs rapprochés.**
   - Le cas : `openComposer` (l. 420-425) passe `composing` à `false`, puis le remet à `true` dans un `setTimeout`. Si le second échec arrive avant ce `setTimeout`, `!this.composing()` est encore vrai. Le second contenu écrase alors le premier dans `composerSeed`.
   - Pourquoi il n'est pas couvert : le test « deux envois en vol qui échouent » (spec l. 573) attend la stabilisation entre les deux échecs, donc il ne voit pas cette fenêtre.
   - Conséquence : faible, car l'un des deux textes est rendu quoi qu'il arrive.
   - Correction suggérée, pour une prochaine passe : garder un drapeau « réouverture en cours », ou tester `composerSeed()` en plus de `composing()`.
2. **`card-modal.component.ts:466` : la branche de succès n'a pas la garde « même carte ».** Ce défaut existait avant T4 et sort du périmètre de §7.1.
   - Le cas : `next` applique le commentaire à `this.card()!`. Si une autre carte est affichée quand le 201 arrive, le commentaire et ses fichiers sont ajoutés à l'affichage de cette autre carte, et `changed` est émis avec un contenu faux. Si la fiche est fermée, `card()` est `null`.
   - Pourquoi rien ne change maintenant : D-T4-6 limite la correction à l'échec (« aucun autre changement de page »).
   - Suite proposée : ouvrir un ticket pour appliquer la même garde `this.card()?.id === cardId` au succès.
3. **Le focus du compositeur rouvert n'est vérifié par aucun test.**
   - Ce que fait le code : la réouverture recrée `tk-rich-editor` avec `[autofocus]="true"`, soit `autofocus: 'end'` de TipTap (`rich-editor.component.ts:168`). Le focus revient donc dans l'éditeur, curseur en fin de texte, ce qui est conforme.
   - Ce qui manque : le test e2e D-T4-6 (`frontend/e2e/board-comments.spec.ts`, après `await expect(composerBox(page)).toHaveText(text)`) ne contrôle pas `toBeFocused()`. Le helper `openComposer` de `support/t4.ts:199` le fait pourtant à l'ouverture. Le `press` qui suit pose le focus de lui-même et masquerait une régression.
   - Effet de bord accepté : si l'utilisateur est passé dans un autre champ de la même carte pendant l'envoi (description, checklist), la réouverture lui prend le focus.
   - Suggestion pour FrontTesteur : ajouter `await expect(composerBox(page)).toBeFocused()`.
4. **Contrôle de fuite `t4-secret-` : couverture partielle des contenus de commentaire servis par board en C4.**
   - Ce qui est conforme : toutes les specs T4 portent le motif (board-comments, board-t4-rollback, SC-BOARD-022).
   - Ce qui échappe au contrôle de `frontend.yml` (l. 718) : des specs antérieures postent aussi des commentaires, qui passent par board-service en C4, sans le motif :
     - `frontend/e2e/board-cards-trash.spec.ts:180` (`'<p>Interdit</p>'`) ;
     - `frontend/e2e/board-activity.spec.ts:144` ;
     - `frontend/e2e/board-cards.spec.ts:200` et `:208` ;
     - `frontend/e2e/board-card-fields.spec.ts:267`.
   - Pourquoi ce n'est pas bloquant : §11.4.5 ne vise que les « specs T4 », et le contrôle reste représentatif.
   - Suggestion : ajouter le motif à ces contenus lors d'une prochaine passe de tests.

## 6. Contrôles manuels

### 6.1 Diff source
- `git diff dfd0139..HEAD -- frontend/src` ne touche qu'un fichier, `card-modal.component.ts`, et seulement `sendComment` (+16/−8). Le template et les autres méthodes sont inchangés.
- D-F-T4-1 est tenu : le bouton « Supprimer » d'un commentaire est inchangé, l'auteur seul le voit. SC-COMMENT-008 le vérifie en e2e.
- Garde « même carte » : `cardId` est capturé avant `cancelComposer()`, puis comparé avec `this.card()?.id === cardId` (l. 462). Il n'y a ni déréférencement forcé ni erreur si la fiche a été fermée.
- Garde « compositeur fermé » : `!this.composing()`. Un compositeur rouvert, ou ouvert par « Répondre », n'est pas touché (tests A3).
- Le composant n'affiche aucun toast : le message vient du seul intercepteur (`auth.interceptor.ts:24`, « Une erreur est survenue. » en cas d'erreur réseau). Les tests A1 vérifient `toast.show` non appelé par le composant, et l'e2e D-T4-6 vérifie le toast `IN_TRASH`.
- Le contenu vide ne déclenche aucune requête (A5).

### 6.2 Sécurité
- Le texte rendu à l'éditeur est la sortie de `editor.getHTML()` de l'utilisateur lui-même. Il est réinjecté par `content` de TipTap, donc analysé selon le schéma de l'éditeur. Il n'y a ni `innerHTML` ni `bypassSecurityTrust*` ajouté.
- Aucun jeton n'est persisté. `sc-comment-020.json` ne contient que des comptes `@exemple.test` et leurs mots de passe aléatoires, des identifiants et des textes synthétiques. `writeT4State` vérifie l'absence du motif `eyJ….eyJ…`, écrit en `0600` (`writeFileSync` puis `chmodSync`) et refuse tout dossier sous `reports/`.
- Les specs n'appellent aucun des ports 8081, 8083 ou 8088 (aucune occurrence dans `frontend/e2e`) et n'utilisent aucune URL absolue en dur. L'URL absolue de SC-COMMENT-007 a est construite sur `baseURL`.
- Il n'y a aucune interception de requête (`page.route`) ni attente fixe (`waitForTimeout`). D-T4-6 est joué par une vraie mise à la corbeille.

### 6.3 Routage et configuration
- `T4_PATH` (`frontend/e2e/support/cards.ts:215`) est **identique** à l'expression de `frontend/nginx.conf:153`, `^/api/(?:cards/[^/]+/comments|comments/[^/]+)$`.
- Table `CONFIGS` :
  - elle contient C0 à C4, conformes au tableau du §11.1 ;
  - `E2E_BOARD_T4_BACKEND` est obligatoire ;
  - le refus LIFO « T4 sur board avec T1 ou T2 sur Symfony » est présent ;
  - `UpstreamLog` vérifie le marqueur T4 sur chaque requête.
- Cohérence de `frontend.yml` avec `support/cards.ts` :
  - ordre des étapes C1 → C4 → C3 → C2 → C0, chacune avec `if: !cancelled() && steps.stack.outcome == 'success'` ;
  - le script n'accepte que les cinq combinaisons du §11.1 ;
  - `E2E_BOARD_T4_BACKEND="$t4"` est passé à Playwright, et `E2E_BOARD_T4_BACKEND: symfony` est présent à l'étape de listage ;
  - `BOARD_T4_UPSTREAM: api:80` au démarrage, et `BOARD_GRANT_COMMENT_FILES: "on"` contrôlé avant C1 ;
  - sonde `DELETE /api/comments/abc "$t4"` ;
  - contrôle de fuite `t4-secret-` sur `docker compose logs board`, toujours exécuté et bloquant.
- SC-BOARD-022 : l'ancienne voisine `GET …/comments` (405), qui était attendue sans marqueur, devient une route T4 vérifiée par `expectT4Upstream`. L'attendu est déplacé et renforcé (201, 204, 404, 405 avec corps sur board), pas retiré.

### 6.4 Accessibilité
- À la réouverture, le focus revient dans l'éditeur (`role="textbox"`, `aria-multiline`), curseur en fin de texte.
- Le message d'erreur reste le toast de l'intercepteur.
- Seul manque un test du focus après réouverture (mineur 3).

## 7. Intégrité des tests

| Contrôle | Résultat |
|---|---|
| `git diff dfd0139..HEAD -- 'frontend/src/**/*.spec.ts'` | **vide** |
| `git diff 16c6010..HEAD -- frontend/e2e` | **vide** |
| `xit`, `fit`, `.skip(`, `.only(`, `.fixme(` dans `card-modal.component.spec.ts` et `frontend/e2e` | aucun |
| `playwright.config.ts`, `e2e/tsconfig.json`, configuration Vitest, `angular.json` depuis `8711dfc` | inchangés (`retries: 0`) |

Les fichiers e2e existants modifiés par `16c6010` ont été comparés avec `git diff 8711dfc..16c6010 -- frontend/e2e`. Aucun affaiblissement :

| Fichier | Modification |
|---|---|
| `board-cards-trash.spec.ts` | commentaire seulement ; la route reste vérifiée par `call` → `expectUpstream`, qui couvre désormais T4 |
| `board-cross-writes.spec.ts`, `support/cross-writes.ts` | ajout de C4 ; `latestEntries` exige désormais quatre entrées (C1, C4, C3, C2) au lieu de trois |
| `board-home.spec.ts` | SC-BOARD-022 renforcé (§6.3) |
| `board-t3-rollback.spec.ts`, `support/t3-rollback.ts` | passe C4 en relecture seule de « a » ; `requirePasses` élargi (C3 exige C1 et C4, C2 exige C1, C4 et C3, C0 exige les quatre) |
| `board-t3.spec.ts` | commentaire seulement |

Dans les nouveaux fichiers, le seul délai est `expect.poll(…, { timeout: 10_000 })` de `afterSecondOf` (`support/t4.ts:76`), qui attend un changement de seconde pour garantir l'ordre des commentaires. Ce n'est pas un relèvement de délai existant.

## 8. Remarque de contexte
Pendant cette revue, la copie de travail contient une modification non commitée qui ne relève pas de cette revue : `services/board-service/src/main/java/com/taskora/board/domain/model/PhpHtmlText.java`. Elle n'a été ni lue ni incluse dans le commit de ce rapport.
