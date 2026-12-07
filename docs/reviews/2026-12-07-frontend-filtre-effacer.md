# Revue frontend — « Effacer » du panneau Filtre annule le mot-clé en attente

- Date : 2026-12-07
- Relecteur : FrontReviewer
- Branche : `fix/front-filtre-effacer` (worktree `.claude/worktrees/front-clear`)
- Base : `origin/main` `4bb1030`
- Périmètre : `git diff 4bb1030..HEAD`
  - `63eb3b1` : tests de référence, `frontend/src/app/pages/board/filter-panel.component.spec.ts` (6 tests, +136 lignes) ;
  - `803b647` : correctif, `frontend/src/app/pages/board/filter-panel.component.ts` (+2 lignes dans `clear()`).
- Défaut d'origine : `docs/reviews/2026-12-03-board-t2-livraison-paul.md` l.200 (§9.5, point 2).
- Environnement : Node v24.23.0 (`~/.nvm`), `node_modules` existant.

## 1. Verdict

**ACCEPTÉ**

Aucun point bloquant, aucun point majeur. Deux points mineurs, sans action exigée dans ce périmètre (§4).

## 2. Résultats des outils (sur `803b647`)

| Contrôle | Commande | Résultat |
|---|---|---|
| Tests unitaires | `ng test --watch=false` | 12 fichiers, **90/90 verts** (dont les 6 nouveaux) |
| Rouge avant correctif | `ng test --watch=false --include …/filter-panel.component.spec.ts`, avec le correctif retiré | **1 échec / 5 verts** : le test 1 échoue (`filter-panel.component.spec.ts:72`, émission parasite `{ …EMPTY_FILTERS, q: 'abc' }`) |
| Vert après correctif | même commande sur HEAD | 6/6 verts |
| Lint | `ng lint` | 0 erreur, **761 avertissements** (plafond 761, aucun nouveau) ; aucun avertissement sur le spec ; ceux de `filter-panel.component.ts` sont préexistants (perfectionist, lignes 29-42 hors diff) |
| Formatage | `prettier --check .` | conforme |
| Types app | `tsc -p tsconfig.app.json --noEmit` | 0 erreur |
| Types spec | `tsc -p tsconfig.spec.json --noEmit` | 0 erreur |
| Build | `ng build` | réussi, total initial 438,31 kB (111,69 kB transférés), aucun avertissement de budget |
| e2e | non lancé | non exigé (voir §6) |
| `npm audit` | non lancé | aucune dépendance modifiée dans le périmètre |

Méthode de la phase rouge : application de `git diff 63eb3b1 803b647 -R`, exécution du spec seul, puis `git checkout -- frontend/src/app/pages/board/filter-panel.component.ts`. `git status` est vide après la restauration. Aucun changement de branche, aucun stash.

## 3. Points bloquants

Aucun.

## 4. Analyse

### 4.1 Correctif

`clear()` (`filter-panel.component.ts:116-122`) appelle maintenant `clearTimeout(this.keywordTimer)` puis remet `keywordTimer` à `null` avant de vider `keyword` et `current` et d'émettre `EMPTY_FILTERS`. Le correctif est minimal et reprend le motif de `ngOnDestroy` (l.70-72). Les autres comportements ne changent pas : `onKeyword`, `patch`, les bascules et `esc` sont intacts, et `clear()` émet toujours une seule fois, de façon synchrone. Le diff ne modifie aucun appel API ni aucun template.

### 4.2 Tests

- Couverture : frappe puis « Effacer » dans les 300 ms (test 1, le défaut) ; temporisation nominale de 299 puis 300 ms ; deux frappes rapprochées ; « Effacer » sans frappe ; destruction pendant la temporisation (chemin `ngOnDestroy`) ; frappe, « Effacer », nouvelle frappe (le minuteur repart bien après `clear()`).
- Temps simulé : `vi.useFakeTimers()` dans `beforeEach` et `vi.useRealTimers()` dans `afterEach`. Les bornes (`DEBOUNCE_MS - 1`, puis `+1`) et les marges (`DEBOUNCE_MS * 2`) sont déterministes, sans attente réelle ni dépendance à l'horloge. Les fake timers sont activés après `setup()`, mais le composant ne crée aucun minuteur à l'initialisation, donc cet ordre n'a pas d'effet.
- Aucun `xit`, `.skip`, `.only` ni exclusion. `angular.json`, `vitest.config.ts` et `tsconfig.spec.json` ne sont pas modifiés.

### 4.3 Autres chemins qui vident les filtres

**Destruction (`ngOnDestroy`)** : couverte par le test 5. Elle annulait déjà le minuteur avant le correctif.

**`BoardComponent.clearFilters()`** (`board.component.ts:567-569`, bouton « Effacer » du bandeau `filter-summary`, `board.component.html:186-189`) :
- Le bouton ne stoppe pas la propagation. Son clic, qu'il vienne de la souris ou du clavier (Entrée ou Espace sur un `<button>`), remonte jusqu'au `@HostListener('document:click') closeMenus()` (`board.component.ts:880-885`). Ce gestionnaire passe `showFilters` à `false` dans le même événement, ce qui détruit le panneau. `ngOnDestroy` annule alors le minuteur. Si le panneau est rouvert, `ngOnInit` recharge `keyword` depuis `current().q`, qui vaut `''`.
- **Ce chemin ne reproduit donc pas le défaut depuis l'interface.**
- **Risque résiduel, théorique** : si `clearFilters()` était un jour appelé sans clic remontant au document, alors que le panneau reste ouvert, deux problèmes apparaîtraient :
  - le minuteur en attente réappliquerait `q` sur les filtres vidés (`patch` part de `current()`, réinitialisé par le `linkedSignal`) ;
  - le champ garderait son texte, car `keyword` n'est lu depuis l'entrée `filters` qu'au `ngOnInit`.
- Qualification : **préexistant, hors périmètre**. Aucun scénario utilisateur actuel ne le déclenche. Le fait que le champ ne suive pas une remise à zéro décidée par le parent relève d'un **choix de produit et d'architecture** à trancher par FrontPierre : synchroniser `keyword` sur `filters()`, par exemple avec un `linkedSignal`, ou faire passer l'effacement du parent par le panneau.

### 4.4 Points mineurs (non bloquants)

1. `ngOnDestroy` (`filter-panel.component.ts:70-72`) ne remet pas `keywordTimer` à `null`, et le rappel du minuteur ne le fait pas non plus après son exécution. C'est sans effet fonctionnel, car `clearTimeout` sur un minuteur déjà écoulé ne fait rien. On peut l'aligner sur `clear()` à l'occasion.
2. Le risque résiduel du §4.3 (champ `keyword` non synchronisé avec `filters()` hors `ngOnInit`) est à consigner comme dette, sans correctif dans cette PR.

## 5. Contrôle d'intégrité des tests

- `git diff 63eb3b1 HEAD -- '*.spec.ts'` : **vide**.
- `803b647` ne touche que `filter-panel.component.ts`.
- Le test 1 est rouge sans le correctif et vert avec. Les 5 autres tests sont verts dans les deux cas : ils caractérisent le comportement existant et servent de garde-fous de non-régression.

## 6. e2e

Je ne l'exige pas. Le défaut tient à une course de 300 ms entre deux minuteurs, que les fake timers couvrent de façon déterministe. Un e2e Playwright devrait cliquer en moins de 300 ms après la frappe : il serait fragile et ne prouverait rien de plus. Le chemin du bandeau parent ne reproduit pas le défaut (§4.3). Le correctif ne change ni le DOM, ni les appels API, ni la navigation.

## 7. Référence

- Tête relue : `803b64746d6560f4f8930f064f71e9762f396956`.
