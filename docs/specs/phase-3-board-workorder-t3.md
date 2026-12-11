# Ordre de travail — Phase 3, tranche T3 (étiquettes, champs personnalisés, checklists)

```
Fonctionnalité : board-service, tranche T3 (étiquettes du tableau, champs personnalisés et leurs valeurs, checklists)
Spec : docs/specs/phase-3-board-service.md (§2.1 lignes T3, §3, §4.3 R5, §4.4 ligne T3, §6.2 E25 E26, §7.4), cards.md (SC-CARD-010 à 012, 019 à 022, 025), activity.md, decisions.md (E12, E22, E23, E25, E26, U8-a, U13, U19, U22)
Contrats : docs/contracts/openapi/board-service.yaml (T3 à publier par BackAli, étape 0 ; aujourd'hui seulement listé dans x-tranches)
Architecture : docs/architecture/backend-hexagonal.md §10 (B-ADR-1, 4, 8, 11, 12, 14), docs/architecture/board-migration.md §4 (R1–R10), §5.1 ligne T3, §5.2 (routes T3), §6 (RB T3), §7 (RB0–RB9)
CI : docs/ci/requests/backend.md (board-compat, passes T3), docs/ci/requests/frontend.md (frontend-e2e-board, configuration C3) — Manuel
Service(s) : board-service (services/board-service) ; frontend : e2e seulement, aucune page modifiée ; backend Symfony : aucun changement attendu
Branche : feat/board-t3 depuis main (bf64d33), aucun push sans accord de l'utilisateur
0. BackAli       — §2 : contrat T3, messages exacts, oracle PHP, demandes CI ; vérifie §1
1. BackTesteur   — §3 : tests rouges (commit test(board): tranche T3)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(board): tranche T3)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : passes T3 de board-compat, configuration C3 de frontend-e2e-board, routage ; dès l'étape 1
5. FrontTesteur  — §7 : e2e @board T3 (via FrontPierre), en parallèle de l'étape 1 dès le contrat publié ; FrontReviewer ensuite
6. BackAli       — recette (§9), puis Paul — validation ; répétition RB0–RB9 et bascule plus tard, portes §1
```
Auteur : Paul, 07/12/2026. Modèle : [ordre de travail T2](phase-3-board-workorder-t2.md) et sa [livraison](../reviews/2026-12-03-board-t2-livraison-paul.md) (PR #19, e2e `@board`). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés pour le détail.

## 1. Prérequis et portes

Le **développement** (étapes 0 à 5) commence tout de suite : il n'a aucun effet sur l'exploitation (routes T3 sur `api:80` par défaut, board-migration.md §5.2). La répétition et la bascule ont des portes.

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P1-T3 — fin du circuit de développement | Étapes 1 à 5 vertes en local ; `./mvnw -B verify` complet vert (Spotless, Checkstyle, Nullness, OpenRewrite `dryRun` sans changement proposé) ; revues sans bloquant ; intégrité des tests prouvée | Paul | non |
| P2-T3 — CI | CI verte sur la PR : `board-service`, `board-security`, `board-quality`, `board-compat` (passes T3), `frontend-e2e-board` (C0 à C3) | Manuel, Paul | push et PR : **oui** |
| P3-T3 — avant la répétition de T3 | **T2 basculée** (§5.1 de board-migration.md) **et** 48 h de surveillance stables ; lot N2 + m1 déployé en exploitation (P6 de T2) | Manuel, BackAli | — |
| P4-T3 — avant la bascule de T3 | Répétition RB0–RB9 de T3 réussie (§8) ; critères du §9 tenus ; matrice à jour | Paul | — |
| P5-T3 — bascule de T3 | Annonce T-24 h, hors heures de pointe (U9-a) ; `taskora-upstream set BOARD_T3_UPSTREAM=board:8080` (§5.2 de board-migration.md) | Manuel | **oui**, au moment de la lancer |

État au 07/12/2026 : T1 basculée le 07/12 (surveillance en cours), T2 **non** basculée. P3-T3 à P5-T3 sont donc fermées ; seul le développement est ouvert.

**État du circuit au 07/12/2026 (Paul)** : tests `4f2c9d9` (a), `3dbc18b` (b, référence), `486608b` (style OpenRewrite, autorisé par Paul : 3 lignes `get(0)` → `getFirst()`) ; e2e `4a76eb9` ; CI `51252d1` ; code `b62a1b0` ; revues `070cae4` (BackReviewer, acceptée, 7 mineurs) et `001f539` (FrontReviewer, acceptée, 4 mineurs). Unitaires 2 379/2 379 verts, `-Pquality` et `rewrite:dryRun` propres (JDK 25 hors ligne). **P1-T3 non franchie** : le démon Docker de la machine ne répond plus, donc ni IT (Testcontainers), ni JaCoCo, ni `verify` complet dans le conteneur, ni e2e n'ont tourné.

**Mise à jour du 08/12/2026 (Paul)** : la CI de la PR #27 (run `47851780192`) a révélé 5 tests faux, et aucun défaut de code. Correction `945bcac` (BackTesteur, accord de BackAli, revue BackReviewer boucle 2 `2e517a4` acceptée). Motifs : R5 (`\u00e9` stocké) ; `trim` de PHP qui garde U+00A0 ; sonde `cf` de 24 Ko refusée par FrankenPHP (431) et Tomcat (U22) ; date équivalente rejouée dans le miroir (E26) ; `q` qui ne cherche pas dans la checklist. Le commit `486608b` (style OpenRewrite) est également consigné ici comme commit de test autorisé. En local : `./mvnw -B verify` complet vert dans le conteneur (unitaires 2 379, IT 2 918, identity 737 + 257, 0 échec, 0 ignoré). Passe compat ciblée (tout sur Symfony) sur une pile jetable `taskora-t3-compat`, supprimée ensuite : `CustomValueCompatTest` 281, `T3MirrorCompatibilityTest` 6, `T3RollbackReadCompatTest` 4, tous verts. Restent à constater en CI : les passes 2 à 5 de `board-compat` et la relance complète. Mineur B2-2 de la revue encore ouvert : l'assertion négative `q=Deux` porte sur un élément supprimé.

**Règle de retour arrière LIFO** (comme en T2) : T3 revient sur Symfony **avant** T2, et T2 avant T1. Les configurations « T2 sur Symfony, T3 sur board » et « T1 sur Symfony, T3 sur board » ne sont ni répétées ni autorisées.

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/board-service/src/test/**` | BackTesteur uniquement (hook `protect-tests.sh`) | ajouts seulement, **sauf** le commit (a) `test(board): gardes de contrat ouvertes à T3`, autorisé par Paul le 07/12/2026 et limité aux 5 points de l'ordre de BackAli (`LotDMatrix#isT2` par liste d'ids T2 ; `AccessMatrixIT#matrixCoversContract` à 44 opérations ; `MirrorScopeTest#everyOperationMirrored` et `#everyT2OperationMirroredOrListedAsDivergence` ; lignes T3 déplacées de `RoutingCompatTest#t2NeighboursStaySymfony` vers `#t3Routes`), sans aucun affaiblissement : la publication du contrat T3 rend ces gardes fausses par construction |
| Signatures nouvelles dans `services/board-service/src/main/java/**` (squelette, corps `throw new UnsupportedOperationException("BackCodeur")`) | BackTesteur crée ; BackCodeur implémente | aucune signature publique changée sans l'écrire dans le rapport |
| Reste de `services/board-service/src/main/**`, `services/board-service/pom.xml` (ajout de dépendances seulement) | BackCodeur | seuils JaCoCo, Surefire, Failsafe, profils `compat` et `quality` intouchables |
| Oracle PHP (`services/board-service/src/test/resources/php-oracle/**` et son script de génération) | BackTesteur | généré par le vrai PHP (§2, point 3) ; jamais écrit à la main |
| `docker-compose*.yml`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel | les routes T3 existent déjà dans `nginx.conf` (§5.2) : aucune modification attendue, sauf écart constaté par le test de routage |
| `frontend/e2e/board-*.spec.ts`, `frontend/e2e/support/**` | FrontTesteur | **aucun** fichier de `frontend/src/**` modifié ; toute dérogation demande un écrit de Paul (comme D-T2-F1). Modification autorisée (Paul, 07/12/2026) : `support/cards.ts` (C3, tranche `t3`) et SC-BOARD-022 (`POST labels` passe dans le groupe T3, voisine T4 ajoutée), SC-BOARD-023 étendu à C3, sans affaiblissement |
| `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/backend.md` | BackAli | |
| `docs/ci/requests/frontend.md` | FrontPierre | |
| `docs/specs/**` (dont `traceability.md`) | Paul | |
| `docs/reviews/**` | BackReviewer, FrontReviewer (revues), BackAli (recette), Paul (validation) | |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env`. Aucun secret réel dans le dépôt, les tests, les journaux ou les rapports.
- **Ne jamais interroger ni modifier la base `taskora`**, ni toucher aux conteneurs de la pile `taskora` (aucun `up`, `down`, `restart`, `build` ; jamais `down -v`), ni à `taskora-e2e`, ni aux autres projets Docker. Tests : Testcontainers, ou une pile jetable au nom distinct (`-p taskora-t3-<usage>`), données synthétiques `@exemple.test`, supprimée à la fin.
- Oracle PHP : conteneur jetable depuis une image `api` existante, `--network none`, sans variable d'environnement ni base (méthode de board-migration.md §1.1, point 2).
- board-service n'exécute **aucun DDL** sur `taskora` (B-ADR-1, R1). Aucune migration Doctrine attendue en T3 ; aucun `doctrine:migrations:diff` (R10).
- Aucun appel réseau dans une transaction (B-ADR-4 §5). T3 n'a aucun appel sortant.
- Pas de push, pas de merge, pas d'action en exploitation sans accord de l'utilisateur.

### 1.3 Comportement de Symfony (code du dépôt, fait foi pour la parité)
Sources : `backend/src/Controller/BoardController.php#addLabel`, `ListController.php#updateLabel/deleteLabel`, `CustomFieldController.php`, `CardController.php#addChecklistItem/updateChecklistItem/deleteChecklistItem/setCustomValue/normalizeValue/displayValue`, `ApiController.php#body/requireString/findForMember`, `Service/Presenter.php`, `Entity/{Label,CustomField,CustomFieldValue,ChecklistItem}.php`. Mesures faites le 07/12/2026 par Paul avec PHP 8.4.28 (`serialize_precision = -1`) dans un conteneur jetable `--network none` de l'image `api`. **Correction (07/12/2026)** : les exemples « stockés » du tableau des valeurs ci-dessous sont ceux de `json_encode` sans option ; le stockage réel passe par Doctrine avec `JSON_PRESERVE_ZERO_FRACTION` (§1.4 point 8). Les octets de référence sont ceux de l'oracle PHP (`php-oracle/`), qui fait foi.

**Accès (toutes les routes T3).** Tout membre (`owner`, `admin`, `member`) peut tout faire ; aucun contrôle de rôle.
- `POST /api/boards/{id}/labels` et `POST /api/boards/{id}/custom-fields` : tableau inexistant ou non-membre → 404 `Tableau introuvable.` ; tableau dans la corbeille (membre) → 404 `Ce tableau est dans la corbeille.`
- Routes par enfant (`/labels/{id}`, `/custom-fields/{id}`, `/cards/{id}/…`, `/checklist/{id}`) : inexistant ou non-membre → 404 `Ressource introuvable.` (U8-a) ; carte ou liste dans la corbeille → 404 `Cet élément est dans la corbeille.` ; tableau dans la corbeille → message du tableau ou de l'élément, selon `findForMember`.
- **Carte archivée** : checklist et valeurs restent modifiables (aucun contrôle d'archive).

**Étiquettes.**
| Route | Comportement |
|---|---|
| `POST /boards/{id}/labels` | `name` obligatoire (`trim`, puis 60 points de code au plus) → sinon 400 `Le champ "name" est obligatoire.` ; `color` absente ou `null` → `#6366f1` ; **aucune validation de couleur** (chaîne vide acceptée ; plus de 20 caractères ou type non chaîne → erreur PHP ou SQL, donc 500). 201 `{id, name, color}`. Aucune activité |
| `PATCH /labels/{id}` | `name` et `color` pris seulement s'ils sont présents **et non `null`** (`isset`) ; `name` vide → 400 ; 200 `{id, name, color}`. Aucune activité |
| `DELETE /labels/{id}` | `DELETE FROM card_label WHERE label_id = ?`, puis suppression de l'étiquette. 204. **Aucune activité** `label_removed` sur les cartes |

**Champs personnalisés.**
| Route | Comportement |
|---|---|
| `POST /boards/{id}/custom-fields` | `type` absent ou `null` → `text` ; hors `text, number, date, checkbox, select, url` → 400 `Type de champ invalide.` ; `name` obligatoire, 80 points de code au plus ; `options` : voir « Nettoyage des options » ; `showOnCard` : `(bool)`, absent ou `null` → `true` ; `position` = **nombre** de champs du tableau (E25). 201 `{id, name, type, options, showOnCard, position}` |
| `PATCH /custom-fields/{id}` | `name`, `options`, `showOnCard` pris seulement si présents et non `null` ; `type` **jamais modifiable** (ignoré). Retirer une option **ne touche pas** aux valeurs existantes (valeur orpheline). 200 |
| `DELETE /custom-fields/{id}` | suppression ; les valeurs partent par la cascade InnoDB (`custom_field_value.field_id ON DELETE CASCADE`). 204. Aucune activité |

Nettoyage des options (`cleanOptions`) : `(array) $options` ; pour chaque élément, `label = trim((string) label)` ; libellé vide → élément ignoré ; sinon `{id: (string)(id ?? 8 hexadécimaux aléatoires), label: 60 premiers points de code, color: color ?? '#94a3b8'}`. Les clés en trop sont perdues ; l'ordre est conservé ; ni l'unicité ni le format de `id` ne sont contrôlés (`""` accepté) ; `color` n'est pas validée ; les options sont gardées quel que soit le type du champ. Le JSON stocké dans `custom_field.options` suit R5.

**Checklist.**
| Route | Comportement |
|---|---|
| `POST /cards/{id}/checklist` | `content` obligatoire, 255 points de code au plus après `trim` ; `position` = **nombre** d'éléments de la carte (E25) ; activité `checklist_added {item}`. 201 `{id, content, done, position}` |
| `PATCH /checklist/{id}` | `done` traité **avant** `content` : si `done` est présent (même `null`) et que `(bool) done` diffère de l'état, bascule et activité `checklist_done` ou `checklist_undone` avec **l'ancien** contenu ; `content` présent → `requireString` (vide ou `null` → 400, rien n'est écrit). Renommer ne crée pas d'activité. 200 |
| `DELETE /checklist/{id}` | activité `checklist_removed {item}`, puis suppression. 204 |

**Valeurs (`PUT /cards/{id}/custom-fields/{fieldId}`).** Accès à la carte d'abord ; champ inexistant → 404 `Ressource introuvable.` ; champ d'un autre tableau → 404 `Champ introuvable sur ce tableau.` ; corps vide, `value` absente, `null` ou `""` → effacement. Normalisation (mesurée) :
| Type | Règle PHP | Exemples mesurés |
|---|---|---|
| `number` | `is_numeric($v) ? $v + 0 : 400 Valeur numérique attendue.` | `12`→`12` ; `"12.50"`→`12.5` ; `"1e3"`→`1000` ; `" 12"` et `"12 "`→`12` ; `".5"`→`0.5` ; `"-0"`→`0` ; `"007"`→`7` ; `"9007199254740993"`→`9007199254740993` (entier exact) ; `"-1.5e-7"`→`-1.5e-7` ; `1e20`→`1.0e+20` ; `"0x1A"`, `"1_000"`, `true` → 400 ; `"1e400"` → INF, `json_encode` échoue → **500** |
| `checkbox` | `(bool) $v` | `1`→`true` ; `0`, `"0"`, `[]`→`false` ; `"false"`→`true` |
| `date` | `(new DateTimeImmutable((string) $v))->format('Y-m-d')`, fuseau Paris | `"2026-12-01T10:00:00Z"`→`"2026-12-01"` ; `"2026-12-01T23:30:00-05:00"`→`"2026-12-01"` (date écrite, sans conversion) ; `"01/12/2026"`→`"2026-01-12"` (format américain) ; `"tomorrow"`→ date du lendemain ; `"2026-02-30"`→`"2026-03-02"` ; `"12"`, `"pas-une-date"` → **500** |
| `select` | `in_array($v, ids des options, true)` (égalité stricte de chaîne) | id inconnu ou non chaîne → 400 `Option inconnue.` |
| `url` | `filter_var($v, FILTER_VALIDATE_URL)` | **`javascript:alert(1)` refusée** (400 `URL invalide.`) : l'HYPOTHÈSE de SC-CARD-020 est réfutée ; `data:…`, `exemple.fr`, URL avec espace ou non-ASCII refusées ; `https://exemple.fr`, `http://a`, `mailto:x@y.z`, `ftp://a.b/c`, `http://[::1]/` acceptées |
| `text` | `mb_substr((string) $v, 0, 2000)`, **sans** `trim` | nombre → texte ; `true` → `"1"` ; `false` → `""` stocké |

Historique de `PUT` : **toujours** une entrée (E26), `field_set {field, value}` avec la valeur affichée, ou `field_cleared {field, value:null}` même sans valeur antérieure. Valeur affichée (`displayValue`) : libellé de l'option (ou l'id si orpheline), `Oui`/`Non`, date `d/m/Y`, sinon `mb_strimwidth((string) v, 0, 80, '…')` (largeur d'affichage : un caractère large compte 2 ; un nombre flottant est converti avec `precision = 14`, par exemple `0.1+0.2` → `"0.3"` alors que le JSON stocké est `0.30000000000000004`). Réponse : 200, fiche complète de la carte (`cardDetail`).

**Course connue de Symfony.** Deux `PUT` simultanés sur un couple (carte, champ) sans valeur → violation de la contrainte unique `(card_id, field_id)` → 500 pour l'un. Positions de checklist et de champs par comptage → doublons possibles sous concurrence ou après suppression (E25).

### 1.4 Décisions appliquées (priment sur le comportement de Symfony)
1. **E12** : identifiant non numérique sur une route T3 → 404 `Ressource introuvable.` (y compris `fieldId`).
2. **U13** : corps JSON qui n'est pas un objet → 400 `JSON invalide.` Le corps vide reste `{}` (parité).
3. **E22** (type JSON inattendu → 400, messages de la famille E22, exacts dans le contrat) :
   - `name` (étiquette, champ), `content` (checklist), `color` (étiquette) : chaîne exigée quand ils sont présents et non `null` ;
   - `color` d'étiquette de plus de 20 caractères → 400 `Couleur invalide.` (colonne `label.color` de 20) ; chaîne vide acceptée (parité) ;
   - `type` non chaîne → 400 `Type de champ invalide.` (message existant) ;
   - `options` présent, non `null` et qui n'est pas un tableau JSON → 400 (message E22 fixé par BackAli) ; élément d'options qui n'est pas un objet, ou `id`, `label`, `color` d'option non chaîne quand ils sont présents et non `null` → 400 (HYPOTHÈSE H3) ;
   - `value` : voir H1.
4. **E23** : `showOnCard` et `done` doivent être des booléens JSON quand ils sont présents (`null` compris) → sinon 400 `Le champ "<nom>" doit être un booléen.` Divergence : Symfony accepte `{"done":null}` (décoche).
5. **E25 corrigé** : position d'un nouvel élément de checklist ou d'un nouveau champ = `max(position) + 1` (0 si aucun), sous verrou (pas de doublon sous concurrence) ; lecture triée par `position, id`.
6. **E26 corrigé** : aucune écriture **ni** entrée d'historique si la valeur normalisée, encodée selon R5, est identique au texte stocké ; effacer une valeur absente → 200 sans entrée.
7. **Toute 500 de Symfony devient une 400** dans board-service (règle de SC-CARD-043) : `"1e400"` → 400 `Valeur numérique attendue.` ; date illisible → 400 `Date invalide.` ; `color` invalide → 400 `Couleur invalide.` ; concurrence sur la contrainte unique → aucune erreur (écriture atomique).
8. **R5** : `custom_field_value.value`, `custom_field.options` et `activity.data` écrits octet pour octet comme le type `json` de Doctrine DBAL 4 (`json_encode($v, JSON_THROW_ON_ERROR | JSON_PRESERVE_ZERO_FRACTION)`, `JsonTypeConvert.php`, constat de BackAli confirmé par Paul le 07/12/2026) : `/` → `\/`, non-ASCII → `\uXXXX` minuscules (paires de substitution), **flottant à partie fractionnaire nulle avec `.0`** (`"1e3"` → `1000.0`, `"-0.0"` → `-0.0` ou selon l'oracle), entier PHP sans `.0` (`"12"` → `12`), flottants au format de PHP (`serialize_precision = -1`, ex. `1.0e+20`, `-1.5e-7`, `0.30000000000000004`), `true`/`false`/`null` littéraux, entier au-delà de 2⁵³ exact. `PhpJsonEncoder` (domaine) est étendu aux nombres, booléens et listes ; aucun `double` intermédiaire pour un entier.
9. **Comparaison de chaîne et longueurs en points de code** (comme `mb_substr`) : un emoji compte 1, jamais coupé en deux. `trim` de PHP (espace, `\t`, `\n`, `\r`, `\0`, `\x0B`), pas `String.strip()`.
10. **Pas d'outbox** en T3 (aucune notification, aucun événement de domaine : board-migration.md §5.1 « Sorties : — »).
11. **Verrous** (B-ADR-4) : ordre global `board` → `board_member` → `board_list` → `card` → enfants. Création de champ : verrou sur la ligne `board` ; ajout d'un élément de checklist et écriture d'une valeur : verrou sur la ligne `card`. Reprise sur 1213, 1205 et 1020, 3 fois au plus. Les métriques `board_tx_retry_*` couvrent les cas d'utilisation T3.
12. **Politique d'accès avant l'analyse du corps** sur chaque route T3 (un non-membre reçoit 404 même avec un corps invalide).

### 1.5 Hypothèses (appliquées tant que l'utilisateur ne les a pas tranchées, voir §10)
- **H1 — Types de `value`** : `text` et `url` exigent une chaîne (E22, `Le champ "value" doit être une chaîne de caractères.`) ; `number` accepte un nombre JSON ou une chaîne ; `select` et `date` exigent une chaîne (sinon `Option inconnue.` / `Date invalide.`) ; `checkbox` exige un booléen JSON (E23), ce qui **surcharge** l'exemple « checkbox `1` → `true` » de SC-CARD-020. Le front n'envoie que des chaînes, `true` ou `null` : aucun effet visible.
- **H2 — Dates de valeur** : board-service accepte `AAAA-MM-JJ` et la date-heure RFC 3339 (fraction et décalage facultatifs, `Z` compris) ; la date retenue est celle **écrite** dans la chaîne, sans conversion de fuseau (parité mesurée). Date de calendrier invalide (`2026-02-30`), formats relatifs (`tomorrow`), américains (`01/12/2026`) et horodatages (`@0`) → 400 `Date invalide.` (divergence voulue ; Symfony les accepte avec un sens surprenant). Le front envoie `AAAA-MM-JJ`.
- **H3 — Options** : règles E22 du §1.4 point 3 ; `color` d'option non validée au-delà du type (parité : pas de colonne de 20) ; `id` vide ou en double accepté (parité).
- **H4 — URL** : board-service n'accepte **jamais** une URL que PHP refuse (sens sécurité). Les URL `http`, `https`, `mailto`, `ftp` du corpus sont jugées comme PHP. Un refus de board-service là où PHP accepte n'est permis que s'il est listé dans `INTENTIONAL_DIVERGENCES` avec l'entrée du corpus concernée.
- **H5 — Champ d'un autre tableau** : la distinction de Symfony est conservée (`Ressource introuvable.` si inexistant, `Champ introuvable sur ce tableau.` s'il existe ailleurs). Elle révèle l'existence d'un identifiant de champ (fuite faible, sans contenu).

### 1.6 Divergences voulues de T3 (constante `INTENTIONAL_DIVERGENCES`)
Celles de T1 et T2 restent en place (constante inchangée) ; celles de T3 vont dans `T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES` (clés fixées par BackAli, B-ADR-15), sur les routes T3 seulement, une entrée par cas avec sa référence en commentaire : U13 ; E12 ; E22 (point 3 du §1.4) ; E23 (`showOnCard`, `done`) ; E25 (position après suppression) ; E26 (valeur identique, effacement d'une valeur absente) ; les 500 de Symfony devenues 400 (point 7) ; H1, H2 et, s'il y en a, H4 (entrées du corpus). **Aucune autre exclusion** sans décision consignée dans `decisions.md`. Nombre relu `1000.0` (board-service, octets stockés) contre `1000` (Symfony, flottant réencodé) dans `customValues` : équivalence de valeur JSON, comparée par valeur dans le miroir, sans entrée de divergence (décision Paul, 07/12/2026).

## 2. Étape 0 — BackAli (avant l'étape 1)
1. **Contrat T3** dans `docs/contracts/openapi/board-service.yaml` : les 10 opérations de la ligne T3 (board-migration.md §5.1) ; schémas `Label`, `CustomField` (format de `options` figé), `ChecklistItem`, réponse `CardDetail` de `PUT` ; messages exacts du §1.4 et des hypothèses ; `x-scenarios` par opération. Publication annoncée à FrontPierre.
2. **Choix d'architecture** consignés dans `backend-hexagonal.md` (nouvelle sous-section T3 ou B-ADR) : ports et cas d'utilisation, verrous (§1.4 point 11), écriture atomique des valeurs (`INSERT … ON DUPLICATE KEY UPDATE` ou verrou de carte), extension de `PhpJsonEncoder` (nombres et listes), normalisation des valeurs dans le **domaine**, sans cadriciel. Ajout éventuel d'un invariant `verify` V9 (positions de checklist et de champs sans doublon nouveau) : décision de BackAli, à écrire dans board-migration.md §8.
3. **Oracle PHP** : le script de génération (lancé par BackTesteur) exécute le vrai code de normalisation de Symfony dans un conteneur jetable `--network none` et produit `php-oracle/t3-values.json` (entrée → `value` stockée en octets, valeur affichée, statut) et `php-oracle/t3-options.json`. Corpus minimal : tous les exemples du §1.3 ; nombres (entiers jusqu'à 2⁶³−1 et au-delà, flottants, exposants, `-0`, `-0.0`, blancs, `INF`) ; textes (`/`, accents, emoji, caractères larges, 2 001 points de code, contrôles) ; 60 URL au moins (schémas variés, IPv6, ports, non-ASCII, espaces, `javascript:` sous plusieurs casses) ; dates (formats de H2 et refus). Le script et le JSON sont versionnés ; le test ne relance pas PHP.
4. **Demandes CI** (`docs/ci/requests/backend.md`) : passes T3 de `board-compat` (§5) ; rappel `frontend-e2e-board` C3 (avec FrontPierre).
5. **Liste des commits de tests autorisés** pour BackReviewer : ceux de l'étape 1, et les seuls commits de correction de test acceptés par BackAli (le Codeur n'en écrit aucun).

## 3. Étape 1 — BackTesteur (Java, tests rouges, commit `test(board): tranche T3`)

Nommage : `@DisplayName("SC-… — …")`. Toute réponse d'API est validée contre `board-service.yaml` (`OpenApiValidationFilter`). Concurrence `@Tag("concurrency")`, miroir `@Tag("compat")`. Fixture `board-reference.sql` **étendue sans modifier** ce qu'utilisent T1 et T2 : étiquettes sur plusieurs tableaux ; champs de chaque type dont un `select` à options orphelines ; valeurs héritées écrites par Symfony (entiers, flottants, chaînes, booléens, non-ASCII échappé) ; checklists avec positions en doublon (héritage E25) ; carte archivée, carte dans la corbeille, carte d'une liste dans la corbeille, tableau dans la corbeille.

| Scénario(s) | Classe(s) proposée(s) | Type | Points obligatoires |
|---|---|---|---|
| SC-CARD-011 | `BoardLabelsIT` | API, intégration | 201, 200, 204 ; corps exacts ; `name` 80 → 60 points de code (emoji entier) ; vide → 400 ; `color` absente ou `null` → `#6366f1` ; `PATCH` avec `null` → ignoré ; suppression → plus aucune `card_label`, aucune activité ; E22 (`color` 12, 21 caractères) |
| SC-CARD-012, 046 | `ChecklistIT`, `ChecklistPositionTest` | unitaire, API | activités exactes (`item` = ancien contenu si `done` et `content` ensemble) ; renommer sans activité ; `done` identique → rien ; 300 → 255 ; vide → 400 sans écriture partielle ; E23 (`done:null`, `"true"`, `1`) ; E25 : 3 éléments, suppression du 2ᵉ, ajout → position 3 ; héritage en doublon lu par `position, id` ; `checklistTotal/Done` de l'aperçu et de la fiche |
| SC-CARD-019, 022 | `CustomFieldDefinitionIT`, `CustomFieldOptionsTest` | unitaire, API, intégration | options nettoyées (libellé vide ignoré, `trim`, 60, `id` généré `[0-9a-f]{8}`, couleur par défaut, clés en trop perdues, ordre conservé) ; `type:"json"` → 400 ; type non modifiable ; `showOnCard` (E23) ; position max + 1 (E25) ; retrait d'une option → valeurs inchangées, valeur orpheline lue et affichée par son id ; suppression → 10 valeurs supprimées, aucune activité |
| SC-CARD-020, 044 | `CustomValueNormalizationTest` (paramétré par l'oracle), `PhpJsonEncoderTest` (étendu par de **nouvelles** méthodes), `CustomValueIT`, `CustomValueCompatTest` (`compat`) | unitaire, API, compatibilité | chaque entrée de l'oracle : octets stockés identiques, valeur affichée identique, ou divergence listée (§1.6) ; valeurs héritées relues et filtrées (`cf[...]`) ; `field_set` / `field_cleared` exacts ; réponse = fiche complète ; jamais de 5xx |
| SC-CARD-021, 048 | `T3AccessMatrixIT` (ou extension de `AccessMatrixIT` par de nouvelles méthodes) | sécurité | matrice générée depuis le contrat : opération T3 × {owner, admin, member, non-membre, anonyme} × {ressource d'Alice, id inexistant, id non numérique} ; non-membre ≡ inexistant (statut, corps, en-têtes) ; champ d'un autre tableau → 404 du §1.3 (H5) ; étiquette, champ, élément de checklist d'un autre tableau par leur propre route → 404 ; tableau ou carte dans la corbeille ; carte archivée autorisée ; 0 écriture sur chaque refus ; accès vérifié avant le corps |
| SC-CARD-045, 049 | `LabelFieldDeletionConcurrencyIT`, `CustomValueConcurrencyIT`, `ChecklistConcurrencyIT` | concurrence | suppression de E et F contre `PATCH labelIds:[E]` (route T2) et `PUT` sur F, 100 exécutions : 0 × 5xx, aucune carte avec E ni valeur de F ; 2 `PUT` simultanés sur un couple sans valeur × 100 : 0 × 5xx, une seule ligne, une entrée d'historique par écriture effective ; 10 ajouts de checklist et 10 créations de champs en parallèle → positions distinctes ; `board_tx_retry_exhausted_total` = 0 |
| SC-CARD-047 | `CustomValueHistoryIT` | API | E26 : même valeur (y compris `"12.50"` puis `12.5`) → aucune entrée, aucune écriture ; effacer une valeur absente → aucune entrée |
| SC-CARD-050 | `T3JsonTypesIT` | API (paramétré) | E12, U13, E22, E23 et H1 sur chaque route T3 → 400 ou 404 exacts, aucune écriture partielle, jamais de 5xx ; `ErrorFormatIT` étendu par de nouvelles méthodes (`abc`, `0`, `-1`, `99999999999`) |
| SC-CARD-051 | `T3RollbackReadCompatTest` (`compat`) | compatibilité | écritures de board-service (étiquettes, options non-ASCII, valeurs de chaque type, checklist, activités) relues par Symfony à l'identique : `GET /api/boards/{id}`, `GET /api/cards/{id}`, `GET /api/cards/{id}/activity`, filtres `cf[...]` et `q` ; puis modifiées par Symfony et relues par board-service |
| SC-ACTIVITY-008 (T3) | `MixedActivityCompatTest` (nouvelles méthodes) | compatibilité | `data` des entrées `checklist_*`, `field_*` identiques octet pour octet entre les deux amonts |
| `T3MirrorCompatibilityTest` | (nouvelle classe, `-Dcompat.t3.enabled=true`) | compatibilité | chaque opération T3 jouée sur les deux amonts, corps comparés comme en T2 ; divergences limitées au §1.6 |
| `MirrorScopeTest` | (nouvelles méthodes) | compatibilité | chaque opération T3 du contrat est couverte par le miroir ou listée au §1.6 |
| SC-BOARD-022 (T3) | `RoutingCompatTest` (nouvelles méthodes `#t3Routes`, `#t3NeighboursStaySymfony`) | compatibilité | les 10 routes T3 → amont attendu (marqueur) ; `/api/cards/{id}/comments`, `/api/comments/{id}`, `/api/cards/{id}/attachments`, `/api/attachments/**` toujours sur leur amont ; T1 et T2 inchangées |
| SC-BOARD-023 (T3) | `CrossWritesCompatTest` (nouvelles méthodes) | compatibilité | champ créé par board-service, valeur posée par Symfony, et inversement ; import Trello (fixture) puis étiquettes et champs édités par board-service ; `verify` vert avant et après |
| Non-régression | suites T1 et T2 existantes | — | vertes sans modification, dont `CardLabelsIT`, `CardFilterIT`, `CardDetailCompatTest`, `BoardDbPrivilegesIT` |

Sortie attendue : `./mvnw -B -ntp -pl board-service -am verify` **compile** et échoue sur les seuls tests de T3. Les tests de T1 et T2 restent verts. Rapport : classes, nombre de tests par scénario, commit de référence `<sha-test-board-t3>`.

## 4. Étape 2 — BackCodeur (commit `feat(board): tranche T3`)
Implémenter jusqu'au vert, **sans toucher aux tests** :
1. Cas d'utilisation et adaptateurs des 10 routes T3, hexagonal (ArchUnit vert) ; normalisation et encodage dans le domaine.
2. Verrous et reprise (§1.4 point 11) ; écriture des valeurs atomique ; historique dans **la même transaction** que la modification ; aucun cache (R9).
3. `PhpJsonEncoder` étendu (R5) ; aucune conversion par `double` d'un entier ; formatage des flottants identique à PHP (corpus).
4. Politique d'accès avant le corps ; messages exacts du contrat.
5. Aucun DDL ; si une migration Flyway du schéma `board` est nécessaire, la signaler dans le rapport.
- Vert attendu : `./mvnw -B verify` complet (dont Spotless, Checkstyle, Nullness), `rewrite:dryRun` **sans changement proposé**. Rapport : écarts, tests jugés faux (sans les modifier), dépendances ajoutées.

## 5. Manuel — CI et routage de T3 (dès le commit de l'étape 1)
1. **Routes nginx T3** : déjà présentes dans `frontend/nginx.conf` (`$upstream_board_t3`, clé `BOARD_T3_UPSTREAM`, `api:80` par défaut). Vérifier par `RoutingCompatTest#t3Routes` ; ne rien modifier si le test est vert. Aucune action sur la pile `taskora`.
2. **`board-compat`** : passe 1, toutes les classes `compat` avec `-Dcompat.t3.enabled=true` ; passe 2, T1, T2 **et T3** → `board:8080` ; passe 3, retour de **T3 seule** → `api:80` (T1 et T2 sur board) ; passe 4, retour de T2 (T3 déjà sur Symfony), puis comme aujourd'hui. Garde « tests T3 réellement exécutés » sur le rapport Surefire de la passe 1 (comme pour T2). identity non redémarré.
3. **`frontend-e2e-board`** : ajouter **C3** = T1, T2, T3 `board:8080`. Ordre retenu (Paul, 07/12/2026, D-F-T3-1) : **C1 → C3 → C2 → C0** dans une seule pile (`docs/ci/requests/frontend.md` §10) ; le commit e2e et ce changement de workflow partent dans la même PR (D-F-T3-4) ; `--grep @board` sur chaque configuration ; amonts vérifiés par le marqueur. Si la durée du job devient un problème, proposer à Paul un découpage (aucune configuration retirée sans accord écrit).
4. Commutations uniquement par `taskora-upstream set` dans la pile de CI (lot N2) ; contrôle du marqueur après chaque commutation.

## 6. Étape 3 — BackReviewer (rapport `docs/reviews/<date>-board-t3.md`)
1. **Intégrité des tests** : `git diff <sha-test-board-t3>..HEAD -- services/board-service/src/test` vide, sauf commits autorisés (§2 point 5) ; aucun test de T1 ou T2 modifié (seulement des ajouts dans les classes désignées) ; aucun `@Disabled`, `assume*`, tag exclu, seuil abaissé, exclusion JaCoCo ou Sonar ; l'oracle PHP régénérable par son script à l'identique.
2. Outils : `verify` complet après `clean`, `-Pquality`, `rewrite:dryRun` (aucun changement), Sonar si disponible.
3. Contrôles ciblés : accès avant le corps ; verrous et reprise ; historique dans la même transaction ; encodage R5 (nombres, listes) ; longueurs en points de code et `trim` de PHP ; URL jamais plus permissive que PHP (H4) ; SQL paramétré ; aucun DDL ; `INTENTIONAL_DIVERGENCES` égal au §1.6 ; journaux sans nom d'étiquette, contenu de checklist, ni valeur de champ en `INFO`.
4. Classement bloquant / majeur / mineur ; tout bloquant renvoie au Codeur.

## 7. Frontend — e2e `@board` de T3 (FrontPierre → FrontTesteur, puis FrontReviewer)
Aucune page n'est modifiée. Fichiers `frontend/e2e/board-*.spec.ts`, étiquette `@board`, configuration étendue à **C3** dans `frontend/e2e/support/cards.ts` (C0 à C2 inchangées). Chaque test vérifie l'amont des requêtes qu'il déclenche (marqueur `X-Taskora-Backend`) : T3 sur `api` en C0 à C2, sur `board` en C3.
**Minimum** : SC-CARD-011 (onglet Étiquettes : création, renommage, suppression, l'étiquette disparaît des cartes) ; SC-CARD-012 (checklist : ajout, coche, barre de progression, compteur sur l'aperçu, suppression) ; SC-CARD-019 (onglet Champs : champ `select` à options) ; SC-CARD-020 (fiche : une valeur de chaque type, réaffichée après rechargement, aperçu si `showOnCard`) ; SC-CARD-022 (retrait d'option, suppression du champ) ; SC-CARD-051 (volet front : écritures Symfony en C1 relues par board-service en C3, écritures de C3 relues et modifiées en C2, relecture complète par Symfony en C0 ; état par `E2E_BOARD_STATE_DIR` ; comparaison sur le rendu et les champs T3 des réponses, pas sur les corps complets — D-F-T3-3 et D-F-T3-5 acceptés par Paul).
Acceptation : verts sur C0 à C3 en CI ; `npm run lint` et `npx tsc -p e2e` verts en local. Un passage local sur une pile jetable `-p taskora-t3-e2e` est souhaitable, jamais sur `taskora` ni `taskora-e2e`.

## 8. Répétition RB0–RB9 de T3 (plus tard, porte P3-T3)
Procédure de board-migration.md §7, pile neuve `-p taskora-rehearsal`, mécanisme `taskora-upstream`, T1 et T2 déjà sur board. Spécificités :
- **RB2 / RB7** : `taskora-upstream set BOARD_T3_UPSTREAM=board:8080` seul ; routage conforme ; `web` ni recréé ni redémarré ; identity : mêmes `Id` et `StartedAt` ; coupure au seuil figé (0 × 5xx).
- **RB3** : e2e `@board` en C3, avec écritures de chaque type de valeur, d'options non-ASCII et de checklist.
- **RB4** : `taskora-upstream set BOARD_T3_UPSTREAM=api:80` ; outbox de board inchangée (T3 n'en produit pas).
- **RB5** (§6.2 de board-migration.md, ligne T3) : via Symfony, les valeurs, options et activités écrites en RB3 sont **relues à l'identique** (fiche, tableau, historique, filtres `cf[...]`) et restent modifiables ; une checklist complétée par Symfony après RB3 : ordre `position, id` stable (constat E25 consigné, rien de pire qu'avant).
- **RB6** : `verify=check` vert (V6). V9 non retenu par BackAli (B-ADR-15, board-migration.md §8) : doublons de positions constatés en RB5, sans critère chiffré.
- RB8, RB9 : comme T2.
Compte rendu : `docs/reviews/<date>-board-t3-rollback-rehearsal.md` (nombres seulement).

**État au 11/12/2026 (Paul)** : répétition RB0–RB9 de T3 **réussie** ([compte rendu](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §3) ; **P4-T3 franchie**. P3-T3 et P5-T3 attendent la bascule réelle de T2 et ses contrôles de T+1 h et T+4 h.

## 9. Critères de sortie de T3
1. Scénarios **critiques** `validé` dans la matrice : SC-CARD-020, 021, 044, 048, 051.
2. Scénarios **importants** au moins `vert` : SC-CARD-011, 012, 019, 022, 045, 049, 050 ; SC-ACTIVITY-008 (T3) ; SC-BOARD-022 et 023 (T3). Secondaires : SC-CARD-046, 047.
3. Non-régression T1 et T2 verte, sans test modifié ; SC-CARD-010 et 025 rejoués sur C3.
4. Miroir T3 vert en CI (`board-compat`, passes 1 à 3), divergences limitées au §1.6.
5. e2e `@board` verts sur C0 à C3 en CI.
6. Rapports BackReviewer et FrontReviewer sans bloquant ; intégrité des tests prouvée.
7. Répétition RB0–RB9 de T3 réussie ; `verify` vert ; portes P3-T3 à P5-T3.

## 10. Décisions à soumettre à l'utilisateur
| # | Question | Options | Défaut appliqué (HYPOTHÈSE) |
|---|---|---|---|
| D-T3-1 | Types de `value` (H1), dont `checkbox` | a. coercition PHP (SC-CARD-020 : `1` → `true`) ; b. E22/E23 étendus (booléen pour `checkbox`, chaîne pour `text`/`url`) | **b** (cohérent avec E22/E23 déjà décidés ; aucun effet pour le front) |
| D-T3-2 | Dates de valeur (H2) | a. reproduire le parseur de PHP (formats relatifs, américains, débordement) ; b. ISO seulement, le reste → 400 `Date invalide.` | **b** |
| D-T3-3 | Champ d'un autre tableau (H5) | a. garder les deux messages de Symfony ; b. 404 `Ressource introuvable.` dans les deux cas (aucune fuite d'existence) | **a** (parité ; fuite jugée faible) |
| D-T3-4 | URL (H4) | a. reproduire `FILTER_VALIDATE_URL` à l'identique ; b. jamais plus permissif que PHP, refus supplémentaires listés | **b** |
| D-T3-5 | Suppression d'une étiquette : historique des cartes | a. aucune entrée (parité) ; b. `label_removed` sur chaque carte | **a** |
