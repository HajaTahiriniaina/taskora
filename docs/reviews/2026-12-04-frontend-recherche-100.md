# Revue front — mot-clé de recherche du tableau borné avant envoi

- Date : 04/12/2026
- Auteur : FrontReviewer
- Branche : `fix/front-recherche-100`, de `c56ced0` à `554dbcc`
- Commits revus : `be8d8f9` (tests de référence, FrontTesteur), `554dbcc` (code, FrontCodeur)
- Demande : borner le mot-clé `q` du tableau à 100 caractères côté front, avec un résultat serveur strictement équivalent
- Références : [livraison T2](2026-12-03-board-t2-livraison-paul.md) §9.2 et §9.4, U22 (`docs/specs/decisions.md`)

## 1. Verdict

**ACCEPTÉ.** Aucun point bloquant. Un point majeur non bloquant (la borne n'est pas tenue pour une longue course de blancs à la frontière) et des points mineurs.

L'équivalence serveur demandée est tenue. Aucun autre changement de comportement ou d'interface.

## 2. Résultat des outils

Exécutions locales, Node 24.23.0.

| Contrôle | Résultat |
|---|---|
| `ng lint` | 0 erreur, 761 avertissements (plafond 761). `api.service.ts` : 44, comme sur `c56ced0`. Aucun avertissement dans les trois autres fichiers touchés |
| `prettier --check` (4 fichiers touchés, puis `.`) | conforme |
| `tsc --noEmit` (`tsconfig.app.json`, `tsconfig.spec.json`) | 0 erreur (2 sur 2) |
| `ng test --watch=false` | 11 fichiers, 77 tests verts |
| `ng build` (sortie hors du dépôt) | réussi, aucun avertissement de budget ; lot initial 438,29 kB (111,65 kB transférés) |
| `npm audit --omit=dev` | 0 vulnérabilité |
| e2e Playwright | **non lancés** (ordre de revue : ni Docker ni e2e). `board-card-filters.spec.ts` reste à jouer en CI |

## 3. Équivalence serveur

Notation : `S(v)` = coupe à 100 points de code après le trim PHP de `v` (`BoardController.php:123`, `CardFilter.java:128`). Le front envoyait `x.trim()` ; il envoie désormais `serverKeyword(x)`.

### 3.1 Raisonnement
Soit `u = phpTrim(x.trim())`.
- `u` d'au plus 100 points de code : `u` est envoyé, et `S(u) = u = S(x.trim())`.
- `u` plus long : le front envoie `u[0..k]`, `k` étant le premier non-blanc PHP à un indice d'au moins 99. `k` existe, car `u` finit par un non-blanc. La valeur envoyée commence et finit par un non-blanc : le serveur ne la retrime pas et garde `u[0..99]`.
- `u` vide : `q` n'est pas envoyé. Les deux serveurs lisent alors `''`, comme pour un `q` fait de blancs ou de NUL.

La coupe se fait par points de code (`Array.from`) : elle ne crée aucun substitut isolé.

### 3.2 Contrôle différentiel
Script indépendant des tests du dépôt : 40 009 entrées générées (emojis, séquences ZWJ, accents composés et décomposés, `% _ & +`, NUL, `\x0B`, `\f`, NBSP, U+3000, U+2003, U+2028, U+FEFF, U+0085, courses de blancs autour du 100e rang, entrées vides). Chaîne : `serverKeyword` transpilé depuis la source, puis `encodeURIComponent`, puis côté serveur `parse_str` + `mb_substr(trim())` en PHP, et `URLDecoder` + le `PhpString.java` de board-service compilé tel quel.

| Moteur | `S(serverKeyword(x))` différent de `S(x.trim())` |
|---|---|
| PHP 8.4.13 | 0 |
| PHP 8.2.29 | 0 |
| Java 25.0.2 | 0 |

Les sorties PHP et Java sont identiques octet pour octet. **Aucune divergence `mb_substr` / `offsetByCodePoints` sur un cas atteignable** : les deux comptent en points de code sur de l'UTF-8 valide. Limite : ni Symfony ni Tomcat réels n'ont été sollicités.

Substitut isolé : `encodeURIComponent` lève `URIError`, la requête ne part donc pas et le cas n'atteint aucun serveur. C'était déjà le cas avant. Seule différence : un substitut isolé situé au-delà de la coupe ne fait plus échouer l'envoi.

## 4. Chemins qui alimentent `q`

| Chemin | Constat |
|---|---|
| Saisie, collage, glisser-déposer, remplissage automatique | un seul événement `input` sur `#board-search` → `onKeyword` → délai de 300 ms → `filtersChange` → `board.filters` |
| URL | seul `?card` est lu (`board.component.ts:369`) ; aucun `q` |
| État restauré | `ngOnInit` du panneau reprend `filters().q`, en mémoire et non tronqué ; aucun stockage persistant |
| Réinitialisation | `clear()` et `clearFilters()` → `EMPTY_FILTERS` (`q: ''`) |
| Requêtes | `boardCards` (`board.component.ts:430` et `:501`) et `listCards` (`:446`) passent toutes par `filterParams` |

`filter-panel.component.ts`, son gabarit, `board.component.ts` et `models.ts` ne sont pas modifiés : champ, état et `activeFilterCount` inchangés. Seuls changements de production : `search-keyword.ts` (nouveau) et deux lignes de `filterParams`. Les endpoints appelés sont les mêmes.

`archivedCards` (`api.service.ts:337-342`) envoie aussi un `q`, hors `filterParams` : voir §8.

## 5. Points bloquants

Aucun.

## 6. Point majeur (non bloquant)

**M1 — la valeur envoyée n'est pas bornée quand une longue course de blancs chevauche le 100e rang.** `frontend/src/app/core/search-keyword.ts:17-19`.

`'a'.repeat(99) + ' '.repeat(8000) + 'b'` envoie 8 100 points de code, soit 24 100 octets encodés : au-delà de la limite de Tomcat, donc 400 sur board-service là où Symfony répond 200 (U22). Environ 2 600 espaces suffisent. Il faut un texte collé très inhabituel et ce n'est pas une régression (tout partait déjà), mais l'objectif de la demande n'est pas atteint dans ce cas.

Correction attendue : seuls les 100 premiers points de code et **un** non-blanc sont nécessaires. Les blancs des indices 100 à `k-1` peuvent être omis, soit 101 points de code au plus :

```ts
return codePoints.slice(0, MAX_CODE_POINTS).join('') + (last >= MAX_CODE_POINTS ? codePoints[last] : '');
```

Vérifié sur une copie hors dépôt : 0 écart d'équivalence sur 20 000 entrées ciblées, longueur maximale 101. 75 tests sur 77 restent verts, dont la propriété d'équivalence. Les 2 rouges figent la forme actuelle (`search-keyword.spec.ts`, « course de blancs … sur la frontière » et « borne exacte k+1 », avec `expectedSent`) : leur mise à jour revient à FrontTesteur, avant le code. Un cas « course de plusieurs milliers de blancs : au plus 101 points de code » est à ajouter.

Une borne à 100 exactement est incompatible avec l'équivalence stricte quand le 100e caractère est un blanc : 101 est le minimum.

## 7. Points mineurs

- **m1 — JSDoc imprécise** (`search-keyword.ts:7-8`). La valeur rendue n'est pas « équivalent de `mb_substr(trim(q), 0, 100)` » : elle peut dépasser 100, et la référence est `q.trim()` (JavaScript), pas `q` brut (un NBSP de tête est retiré, comme avant ce correctif). Formulation attendue : « valeur dont le traitement serveur donne le même mot-clé que l'envoi de `q.trim()` », avec la borne réelle.
- **m2 — numéros de ligne dans la JSDoc** (`search-keyword.ts:8`) : exacts aujourd'hui (123 et 128), mais fragiles. Citer `BoardController::filters` et `CardFilter.parse`.
- **m3 — traçabilité** : la ligne SC-CARD-023 de `docs/specs/traceability.md` ne cite pas les deux nouveaux fichiers de tests (à traiter par Paul).

## 8. Hors périmètre, signalé sans être tranché

- **Recherche dans les archives (choix de produit).** Le champ « Rechercher dans les archives » envoie un `q` non borné (`board-settings.component.ts:149`). Les deux serveurs le trimment **sans le tronquer** (`BoardController.php:187`, `ArchiveSearch.java`). Une troncature côté front changerait donc les résultats ; sans borne, un texte très long peut dépasser la limite de Tomcat. À soumettre à l'utilisateur.
- **Antérieur à ce correctif** : `clear()` (`filter-panel.component.ts:116-120`) n'annule pas `keywordTimer`. Un « effacer » dans les 300 ms suivant une frappe peut réappliquer le mot-clé.

## 9. Sécurité, accessibilité, performance

- Aucun `innerHTML`, `bypassSecurityTrust*`, jeton, stockage ou dépendance ajoutés. `q` reste encodé par `HttpParams`.
- Aucun gabarit modifié : accessibilité inchangée.
- `Array.from` parcourt tout le mot-clé à chaque requête de colonnes : coût négligeable aux tailles réalistes.
- Code court et lisible.

## 10. Intégrité des tests

- `git diff be8d8f9 554dbcc -- 'frontend/**/*.spec.ts' 'frontend/e2e/**'` : vide (donc `search-keyword.spec.ts` et `api.service.spec.ts` inchangés).
- Aucun `skip`, `only`, `xit`, `fixme`, `todo` ni exclusion ajoutés.
- `be8d8f9` crée aussi un bouchon `search-keyword.ts` (`q.trim()`) pour la compilation, remplacé ensuite par FrontCodeur.
- Pertinence, rejouée sur une copie hors dépôt :

| Variante | Tests rouges sur 77 |
|---|---|
| `be8d8f9` (bouchon, `filterParams` d'origine) | 22 |
| sans prolongation sur blanc | 6 |
| coupe en unités UTF-16 | 8 |
| sans trim PHP | 7 |

Les tests ne passent pas trivialement. L'oracle `serverSide` est écrit indépendamment du code de production.
