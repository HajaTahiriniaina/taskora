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

## Boucle 2 — commit `54fa400` (FrontTesteur, autorisé par Paul)

Relecteur : FrontReviewer, 08/12/2026. Branche `feat/board-t4` (HEAD `da95406`, non poussée).
Objet : `notificationsAfterSentinel` remplacé par `expectNotificationsExactly` (`frontend/e2e/support/cards.ts:600-655`). L'ancien helper reposait sur une hypothèse FIFO de l'outbox, qui est fausse. Le nouveau est appliqué à `board-comments.spec.ts`, `board-cards.spec.ts` et `board-card-fields.spec.ts`. Contexte : échec CI C4 (run 48059392034) de SC-COMMENT-001 et SC-COMMENT-003. La cause côté Symfony est corrigée à part (`da95406`).

### B2.1 Verdict

**ACCEPTÉ.** Aucun point bloquant, aucun point majeur, deux points mineurs.

### B2.2 Résultats des outils (Node v24.23.0, depuis `frontend/`)

| Contrôle | Commande | Résultat |
|---|---|---|
| Lint | `npm run lint -- --max-warnings=761` | **vert** : 0 erreur, 759 avertissements, inchangé depuis la boucle 1 |
| Formatage | `npx prettier --check .` | **vert** |
| Types (e2e) | `npx tsc -p e2e` | **vert** |
| Listage Playwright | `npx playwright test --grep @board --project=chromium --list`, variables du §11.3 (C1, C4, C3, C2, C0) | **73 tests dans 18 fichiers dans chaque configuration**. Listes identiques une fois `[Cx]` retiré. SC-COMMENT-001, SC-COMMENT-003, SC-CARD-006, SC-CARD-009 et SC-CARD-013 sont présents partout. |
| e2e exécutés | — | Non joués ici (aucun Docker). Le verdict viendra du job CI. |

### B2.3 Comparaison avec `16c6010` / `aefd378` (`git diff aefd378 54fa400 -- frontend/e2e`)

`54fa400` est le seul commit qui touche `frontend/e2e` entre `aefd378` et HEAD. `git diff 54fa400 HEAD -- frontend` est vide.

| Site | Avant | Après | Jugement |
|---|---|---|---|
| SC-COMMENT-001 (Bob, Carla, Alice) | messages `card_comment` triés `toEqual` après la témoin | même ensemble exact, attendu en présence (poll) puis relu après la témoin | équivalent ; Alice n'est toujours jamais notifiée pour elle-même |
| SC-COMMENT-003 Dan | ensemble trié de 2 messages | identique | équivalent |
| SC-COMMENT-003 Bob | `toEqual([])` | ensemble attendu `[]` | équivalent ; Eve (`apiAllNotifications` → `[]`) inchangée |
| SC-CARD-006 | `not.toContain('card_moved')` | `card_moved` attendu `[]` | équivalent |
| SC-CARD-009 Bob | `card_assigned` `toEqual([assigned])` (type et message) | `[assigned.message]` filtré sur le type | équivalent |
| SC-CARD-009 Alice | `card_assigned` `toEqual([])` | `[]` | équivalent |
| SC-CARD-013 après retrait | `toEqual([dueNotice])` | `[dueNotice.message]` × 1 | équivalent |
| SC-CARD-013 même date ×2 | `toHaveLength(expected.notices)` | `expected.notices` messages **identiques** | **renforcé** : le nombre devient un multi-ensemble de messages exacts |

Points vérifiés :

- **Ensemble exact avec multiplicités.** Les messages sont triés et comparés par `toEqual`. Une notification manquante, en trop ou en double fait échouer l'assertion, aussi bien pendant la présence (l. 632-637) qu'après la témoin (l. 654).
- **Absence prouvée après la témoin.** Avec un attendu vide, le poll de présence passe tout de suite. La preuve d'absence repose alors entièrement sur la relecture après la témoin, comme avant.
- **Aucun attendu retiré.** Tous les attendus précédents sont présents, et aucun n'est relâché.
- **Délais.** Seuls deux délais apparaissent : `timeout: 30_000` pour le poll de présence (nouveau) et pour la témoin (déjà présent). Aucun dépasse 30 s, et il n'y a ni `waitForTimeout` ni `setTimeout`.
- **Pas de `skip`/`only`/`fixme`/`xit`.** Aucun n'a été ajouté. Il ne reste aucune référence à `notificationsAfterSentinel` ni à l'hypothèse FIFO.
- **Filtre des témoins.** Le filtre `« Témoin outbox ` ne peut exclure qu'une carte témoin : aucune carte des scénarios ne porte ce préfixe. L'attente de la témoin cherche `« ${title} »`. Ce format est celui de `NotificationTexts.cardAssigned` (board-service) et celui de Symfony (`vous a assigné la carte « … »`).

**La limite reconnue est-elle plus faible que l'ancien comportement ? Non.**
- **Ce qui ne change pas.** Une notification en trop livrée après la témoin échappe aux deux versions. L'ancienne la manquait aussi, et prétendait à tort l'exclure grâce à l'ordre FIFO. Le nouveau commentaire décrit honnêtement ce que la témoin prouve : un délai d'un aller-retour par l'outbox, pas un ordre.
- **Ce qui change.** Une notification attendue mais livrée après la témoin (cas C4) faisait échouer l'ancien test à tort. Elle est maintenant acceptée dans la fenêtre de 30 s, et sa présence reste obligatoire.
- **Le cas d'un rejeu.** Un rejeu du même événement après un 5xx ne peut pas créer de doublon : `POST /internal/notifications` est idempotent par `eventId` (`backend/src/Controller/InternalNotificationController.php:30-31`, `internal_event_receipt`). La limite ne concerne donc qu'un événement distinct produit à tort et livré tardivement. Ce risque est le même qu'avant.

### B2.4 `card_due` : « 2 côté board, 3 côté Symfony »

La séquence du test : échéance fixée par la fiche, retrait, puis deux PATCH successifs avec la même date. Bob est assigné et Alice est l'actrice.

- **Symfony** (`backend/src/Controller/CardController.php:73-77`) : il notifie `card_due` dès que `dueDate` est non nul, sans comparer avec la valeur précédente. Le retrait ne notifie pas. Total : 1 + 0 + 1 + 1 = **3**. `Notifier::notify` exclut l'actrice et dédoublonne les destinataires. Le message utilise `format('d/m/Y')` sur l'instant `2026-12-01T16:00Z` et donne `01/12/2026` : les trois messages sont identiques à `dueNotice.message`.
- **board-service** (`UpdateCardService.notifyDue`, l. 279-310) : il ne notifie que si l'échéance après le PATCH est non nulle **et** différente, à la seconde près, de la précédente (E32), et jamais pour un retrait. Le premier PATCH suit le retrait (avant = null) et notifie. Le second ne notifie pas. Total : 1 + 0 + 1 + 0 = **2**. Le texte `NotificationTexts.cardDue` est formaté en UTC : il donne aussi `01/12/2026`.

Les deux attendus sont **exacts**. Passer d'un décompte à un multi-ensemble de messages identiques renforce l'assertion : un `card_due` dont la date ou la carte serait fausse est désormais détecté.

### B2.5 Points bloquants

Aucun.

### B2.6 Points majeurs

Aucun.

### B2.7 Points mineurs

1. **`frontend/e2e/support/cards.ts:654` : fenêtre d'absence non bornée explicitement.** Après la témoin, la relecture ne couvre que le temps d'un aller-retour de l'outbox. Ce temps peut être plus court que le délai de rejeu de 5 s après un 5xx. Une notification en trop, produite par un événement distinct puis rejouée, passerait donc inaperçue. C'est une limite déjà présente avant ce commit, et elle est documentée dans le JSDoc. Aucune action n'est exigée en T4. Si on veut la fermer un jour, il faudra une garantie côté serveur, par exemple un état « outbox vide » exposé aux tests, et non une attente fixe.
2. **Cartes témoins.** Chaque appel crée une carte « Témoin outbox … » dans la liste de témoins (`lists[0]` pour les commentaires). Les assertions de positions de SC-CARD-006 sont faites avant la création de la témoin, donc le test n'est pas touché. Les futurs scénarios qui compteraient les cartes de la liste après un appel au helper devront en tenir compte. Ajouter une phrase dans le JSDoc suffirait.

### B2.8 Intégrité des tests

| Contrôle | Résultat |
|---|---|
| Commits e2e depuis `aefd378` | `54fa400` uniquement, autorisé par Paul |
| `git diff 54fa400 HEAD -- frontend` | **vide** |
| `xit`, `fit`, `.skip(`, `.only(`, `.fixme(`, `waitForTimeout` ajoutés | aucun |
| Délais ajoutés | un seul, `expect.poll` de présence à 30 s. Aucun délai existant relevé. |
| Attendus | aucun retiré ; SC-CARD-013 renforcé |
