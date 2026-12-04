# Livraison de T2 — dérogation front, e2e en répétition, traçabilité, signalement à BackAli

- Date : 03/12/2026
- Auteur : Paul
- Branche : `docs/board-t2-livraison`, depuis `feat/board-t2-livraison` (`99cac87`)
- Entrées : [revue FrontReviewer des e2e T2](2026-12-03-frontend-board-t2-e2e.md) (M1, mineur 1), [revue BackReviewer de T2](2026-12-02-board-t2.md) (boucle 4), [ordre de travail T2](../specs/phase-3-board-workorder-t2.md), `docs/ci/requests/frontend.md` §9 (lecture seule)
- Fichiers modifiés : `docs/specs/phase-3-board-workorder-t2.md` (§1.1, §1, §1.4, §9), `docs/specs/traceability.md`, `docs/specs/cards.md` (SC-CARD-023)

## 1. Résumé

| Point | Décision |
|---|---|
| Dérogation au §1.1 (`ac469a7`, `frontend/src/**`) | **acceptée** sous le nom D-T2-F1, avec deux conditions (§2) |
| SC-BOARD-023 en répétition RB (C1 → C2 → C1 → C2) | **joué tel quel** en C1 et en C2 ; branche C0 non jouée en répétition, sa preuve reste la CI (§3) |
| Écart `lists=` vide | signalé à BackAli : à la lecture du code, il n'y a pas d'écart (les deux répondent `{}`). Confirmation par le miroir en CI demandée (§4) |
| Matrice | lignes T2 renseignées, **aucune** à `validé` (§5) ; **mise à jour du 04/12/2026** : 98 lignes T2 et les volets T2 de SC-BOARD-022 et 023 à `validé`, SC-CARD-040 non validé (§8) ; **04/12/2026, après U22** : SC-CARD-040 `validé` (§9) |
| Questions pour l'utilisateur | 4 (§6) |

## 2. Dérogation D-T2-F1 : `ac469a7` modifie `frontend/src/**`

### 2.1 Faits vérifiés
- `git show --stat ac469a7` : deux fichiers seulement, `frontend/src/app/pages/board/board.component.ts` (+9/−1) et `frontend/src/app/pages/board/card-modal.component.ts` (+42/−9). Aucun test ni aucune configuration de test touchés.
- Les deux défauts sont prouvés : sur `a7362c2` seul, 53/55 dans chaque configuration, et ce sont les deux mêmes échecs partout, **C0 compris** (`docs/ci/requests/frontend.md` §9.5). Ce sont donc des défauts du front, présents aussi avec Symfony seul, et non des effets de board-service :
  - SC-ARCHIVE-005 (critique) : les cartes d'une liste restaurée ne sont pas redemandées, parce que l'état « chargée » survit à l'archivage ;
  - SC-CARD-028 (important) : `?card=` ouvre la fiche d'une carte d'un autre tableau dont l'utilisateur est membre. La limite du scénario attend « message d'erreur, tableau affiché ».
- Avec `ac469a7` : C1, C2 et C0 à 55/55. FrontReviewer : correctif conforme, n'appelle que des routes existantes du contrat, aucun nouvel élément d'interface, aucune fuite d'existence (même message qu'une carte introuvable), et le contrôle d'accès reste au serveur.

### 2.2 Décision
**Acceptée.** Motifs : le §1.1 (« aucun fichier de `frontend/src/**` modifié ») traduisait le §12 de la spec, « aucune page ne change : mêmes routes, mêmes corps ». Ce correctif ne change ni route, ni corps, ni page de `pages.md` : il rend le front conforme à deux scénarios existants. Refuser la dérogation reviendrait à livrer T2 avec un scénario critique rouge, ou à affaiblir un test, ce qui est interdit.

Portée : le seul commit `ac469a7`. Toute autre modification de `frontend/src/**` dans le circuit T2 demande une nouvelle dérogation écrite. Le mineur 11 (`deleteList` sans traitement d'échec, préexistant) n'est **pas** couvert par cette dérogation (voir Q3).

### 2.3 Conditions
1. **Image `web`** : la mini-répétition de T1, la répétition RB0–RB9 et la bascule de T2 utilisent une image `web` construite depuis un commit qui contient `ac469a7`. Le contrôle `git merge-base --is-ancestor ac469a7 <commit>` est consigné dans le compte rendu de répétition. Le service `web` est construit depuis `./frontend`, et une commutation d'amont ne le reconstruit pas : en exploitation, il faut un déploiement de `web`, donc une action d'exploitation soumise à l'accord de l'utilisateur (Q1). Consigné dans l'ordre de travail aux portes **P8** et **P9** et au §9.
2. **Tests de M2** : FrontTesteur ajoute, dans un nouveau commit de test, les cas de M2 : fiche acceptée pour une liste archivée du même tableau et pour une liste créée depuis le chargement ; échec de l'archivage d'une liste ; dans SC-CARD-028, toast exact « Ressource introuvable. » et URL sans `card`. Les lignes front de SC-ARCHIVE-005 et SC-CARD-028 ne passent à `validé` qu'une fois ces tests verts en CI. Ce commit durcit les tests et ne modifie aucun attendu existant.

Ordre de travail mis à jour : §1.1 (ligne et encadré D-T2-F1), P8, P9, §9.

## 3. SC-BOARD-023 pendant la répétition RB (C1 → C2 → C1 → C2, jamais C0)

### 3.1 Constat (lecture de `frontend/e2e/board-cross-writes.spec.ts` et `support/cross-writes.ts`)
- Un seul test, dont le corps dépend de `E2E_BOARD_CONFIG` :
  - en C1 et en C2, il écrit (accueil → nouveau tableau → carte n° 1 ; en C2, il ajoute une pièce jointe par Symfony et vérifie l'historique) ;
  - en C0, il relit les entrées de C1 et de C2, puis modifie et numérote la suite.
- C1 et C2 ne dépendent d'aucun état antérieur. `E2E_BOARD_STATE_DIR` est exigé dans toutes les configurations.
- `discardEntries('C1')` vide tout le fichier d'état, et `discardEntries('C2')` retire les entrées de C2.
- La branche C0 contrôle les marqueurs d'une configuration où T1 est sur Symfony : elle ne peut pas tourner en C1.

### 3.2 Décision
**Joué tel quel, non exclu.** En répétition, la branche « écriture » s'exécute en C1 et en C2. Elle prouve, sur la stack de répétition et sous le mécanisme de rechargement, le parcours sur amonts mixtes (C1) et l'écriture par board-service relue après une écriture de Symfony (C2). Exclure le test ferait perdre cette preuve sans rien gagner.

La branche C0 n'est **pas jouée** en répétition : C0 (T1 revenue sur Symfony) n'est pas dans le périmètre d'une répétition de T2 (règle LIFO, §9). Ce n'est pas une exclusion du scénario. Sa preuve reste exigée en CI (`frontend-e2e-board`, C1 → C2 → C0), et la ligne e2e ne passe à `validé` qu'avec elle.

Règles, consignées au §9 de l'ordre de travail :
- `E2E_BOARD_CONFIG` = configuration réelle de chaque passage ;
- un `E2E_BOARD_STATE_DIR` distinct par passage, hors `reports/`, supprimé en RB9 ;
- 59 tests exécutés (55 avant les tests de M2), 0 échec, 0 ignoré par passage ;
- la relecture par Symfony des écritures C2 de RB3 se fait en **RB5** par la procédure de BackAli (API), à partir de l'état de RB3. Attendus : lisibles via Symfony, `attachmentCount` = 1, carte suivante n° 2, positions contiguës. Ce sont déjà les attendus de RB5.

HYPOTHÈSE : la procédure de répétition joue les e2e `@board` à chaque passage (C1, C2, C1, C2), comme le demande le circuit. Si BackAli et Manuel ne les jouent qu'en RB3 et RB7 (C2), la décision est inchangée.

## 4. Signalement à BackAli : `GET /api/boards/{id}/cards?lists=` vide (mineur 1)

**Destinataire : BackAli** (propriétaire du contrat et de `INTENTIONAL_DIVERGENCES`). Copie à FrontPierre pour le durcissement du test.

### 4.1 Signalement reçu
`frontend/e2e/board-lists.spec.ts:326` accepte `{}` comme `[]` par `Object.keys`, et son commentaire affirme que « PHP encode un tableau associatif vide en `[]` ». FrontReviewer en conclut un écart de Symfony, `[]`, non listé au §1.4.

### 4.2 Lecture du code par Paul (non exécutée)
- Symfony (`backend/src/Controller/BoardController.php:89-98`) renvoie `return $this->json((object) $out);`. `symfony/serializer` n'est ni dans `composer.json` ni dans `composer.lock`, donc `AbstractController::json` construit une `JsonResponse` (`json_encode`), et `(object) []` s'encode `{}`. Le commentaire de l'e2e ne tient pas compte de ce transtypage.
- board-service (`ReadJsonViews.pages`, `LinkedHashMap` vide) répond `{}`, conformément au contrat (`board-service.yaml`, « `{}` si aucune liste retenue »).
- Le miroir compare déjà ce cas : `CardFilterCompatTest#boardEndpointParity` joue `?lists=` et `?lists=0,<id>,abc,99999999` sur les deux amonts et compare des `JsonNode` (un `ArrayNode` vide n'égale pas un `ObjectNode` vide). La passe 1 a été verte 6 fois sur 6 en local (boucle 4). C'est cohérent avec `{}` des deux côtés.

### 4.3 Demandes
1. **BackAli** : confirmer sur le premier run CI de `board-compat` (passe 1, T2) que `CardFilterCompatTest#boardEndpointParity` est vert, et vérifier qu'aucun chemin de Symfony ne renvoie `[]` pour cette route : `lists` absent, `lists=` vide, ids tous étrangers, et ids filtrés à vide par `array_intersect`.
   - **Si c'est confirmé** : pas d'écart, rien à ajouter au §1.4 ni à `INTENTIONAL_DIVERGENCES`, contrat inchangé.
   - **Si un `[]` est observé** : c'est une divergence hors §1.4. BackAli propose soit un alignement, soit une divergence voulue, et la décision est consignée dans `decisions.md` **avant RB0** (§1.4, « aucune autre exclusion »).
2. **FrontPierre → FrontTesteur** (nouveau commit de test, qui durcit) : remplacer `Object.keys(…)` par `toEqual({})` sur les deux amonts (ou paramétrer par l'amont si BackAli constate `[]`), et corriger le commentaire.

## 5. Matrice de traçabilité

Mise à jour dans `docs/specs/traceability.md` (puce « Phase 3, T2 », synthèse, matrice détaillée) :
- 67 scénarios T2 renseignés depuis le code (`@DisplayName` et titres e2e qui commencent par l’identifiant) : 65 lignes back et 34 lignes front, dont 4 lignes ↳ ajoutées ; plus les volets T2 de SC-BOARD-022 et 023 ;
- aucun scénario du périmètre T2 n'est sans test ;
- **aucune ligne n'est passée à `validé`** : ni `board-compat` (passes T2) ni `frontend-e2e-board` n'ont encore eu de passage vert en CI. Statuts : « vert (local, **non** `validé`) », avec ce qui manque ;
- notes reportées : M2 (SC-ARCHIVE-005, SC-CARD-028), mineurs 1, 2, 4, 5 et 6 ;
- SC-BOARD-023 reste **partiel**.

Précision de spec : SC-CARD-023 (`cards.md`). Selon le comportement existant et le contrat `FilterQ`, la recherche dans les valeurs de champs est sensible à la casse et aux accents (mineur 4). Changer ce comportement relève du produit (Q2).

## 6. Questions pour l'utilisateur (non tranchées par Paul)

| # | Question | Options | Effet |
|---|---|---|---|
| Q1 | **Quand déployer `ac469a7` en exploitation ?** Le défaut existe déjà en production, avec Symfony seul. Le déploiement recrée `web`. | (a) avec le lot N2 + m1 (P6), qui recrée `web` de toute façon : une seule recréation ; (b) plus tôt, à part, pour corriger le défaut sans attendre ; (c) juste avant la bascule de T2, hors fenêtre | P9 exige `ac469a7` dans `web` avant la bascule. Dans tous les cas, c'est une action d'exploitation, faite sur votre accord |
| Q2 | Recherche par mot-clé dans les **valeurs de champs personnalisés** : sensible à la casse aujourd'hui (Symfony et board-service) | (a) conserver (parité) ; (b) rendre insensible, après la bascule (changement de produit, nouvelle spec) | aucun effet sur T2 si (a) |
| Q3 | Mineur 11 (préexistant) : un échec de « Supprimer la liste » n'est pas traité, et une liste restaurée par un autre utilisateur peut rester vide jusqu'à 30 s | (a) corriger dans T2 (nouvelle dérogation front, test d'abord) ; (b) reporter après T2 | aucun scénario critique en jeu |
| Q4 | Rappel, `decisions.md` : la partie m10 de P-T2-1 (crochets non encodés, ligne de requête de plus de 7,8 Ko : 400 HTML de Tomcat contre 200 chez Symfony) **reste à arbitrer** | (a) divergence voulue ; (b) aligner les crochets (`relaxed-query-chars`) | à trancher avant RB0 (§1.4 : aucune exclusion sans décision). **Tranchée le 04/12/2026 : (a), divergence voulue, U22** (§9) |

## 7. Ce qui n'a pas été fait
- Aucune pile Docker lancée, aucun test exécuté par Paul : les statuts reprennent les revues citées.
- Aucun push ni aucune PR. `board-facts.sql` n'a été ni lu ni lancé.
- `frontend/`, `.github/` et `docs/ci/` n'ont pas été touchés (travaux en parallèle de FrontPierre et de Manuel).

## 8. Validation après la PR #19 (Paul, 04/12/2026)

Branche `docs/board-t2-valide`, depuis `main` (`dfdb4b1`, fusion de la PR #19). Preuves relues par `gh run view --log` (lecture seule) ; aucune pile lancée, aucun test exécuté par Paul.

### 8.1 Run de la PR #19 : `47169124040`
- Tête `7f3f55d`. Le commit réellement testé est `03c4529` (fusion de `7f3f55d` dans `1b86f5f`) ; son arbre (`72cf0d4`) est **identique** à celui de `dfdb4b1` sur `main`.
- `frontend-e2e-board` : C1 (T1 `board`, T2 `symfony`), C2 (T1 et T2 `board`), puis C0 (T1 et T2 `symfony`) dans la même pile. Pour chacune : marqueurs d'amont vérifiés avant les tests (`/api/boards`, `/api/cards/999999`, `/api/notifications`), identity non redémarré, **« 59 passed »**, et le contrôle du job sur le JUnit : « 59 tests @board, 0 ignorés, 59 listés ». Aucun test `flaky` ni en échec. Les 59 comprennent les tests de M2 (`4a47099`) et le durcissement du mineur 1 (`623a40c`). SC-BOARD-023 a tourné en « [C1] », « [C2] » puis « [C0] ».
- `board-compat` : passe 1, `-Dcompat.t2.enabled=true`, T1 et T2 sur `api:80` : **259 tests, 0 échec, 0 ignoré** (13 classes, dont `T2MirrorCompatibilityTest` 6, présent comme l'exige le garde-fou du job). Passes 2 (T1 et T2 `board:8080`), 3 (retour de T2 seule) et 4 (retour de T1) : `RoutingCompatTest` 4/4 et `ClaimFixedAddressCompatTest` 6/6 chacune, identity non redémarré.
- `frontend-unit` (dont `card-modal.component.spec.ts` 6/6 et `board.component.spec.ts` 2/2 de M2), `frontend-quality`, `frontend-build`, `frontend-image`, `frontend-e2e-identity` (identity, symfony), `ci-gate` : verts.
- **Sautés** : `board-service`, `board-security`, `backend`, `identity-*` (aucun fichier de `services/` ni de `backend/` dans la PR).

### 8.2 Preuves back reprises d'un run antérieur, sur du code inchangé
- Run `47131639537` (PR #18, `ccab50c`) : `board-build` (unitaires 1 588, IT 2 077, 0 échec, 0 ignoré), `board-quality`, `board-image`, `board-security`, `backend-phpunit` (OK, 198 tests), `board-compat` (sans passes T2 à ce moment-là), `ci-gate` : verts.
- Code inchangé : `git diff ccab50c dfdb4b1 -- services backend docs/contracts` **vide** ; `board-service.yml`, `board-security.yml` et `ci.yml` identiques (la PR #19 ne modifie que `board-compat.yml` et `frontend.yml`). Les 60 classes de test citées dans les lignes back de T2 figurent toutes dans le `board-build` de ce run ou dans la passe 1 du miroir du run `47169124040`.
- Corroboration : run `47096031378` (PR #17, `ce85b3b`, mêmes `src/` et tests ; seul l'outillage Maven de la PR #18 diffère) vert sur les mêmes jobs ; `board-build` vert sur `main` à `1b86f5f` (run `47142825180`).
- La CI de `main` sur `dfdb4b1` (run `47273876910`) était en cours : **elle n'est pas une preuve** de cette validation.

### 8.3 Intégrité des tests
- Back : `git diff 6baa11a..dfdb4b1 -- services/board-service/src/test backend/tests backend/phpunit.dist.xml` = 6 fichiers, **1 088 lignes ajoutées, 0 supprimée** : `b83471d` (test de M1 demandé par BackReviewer, ajout seul, non relu après coup), `a767ec4`, `cf3b0a4` (m2) et `f52a140` (N1), relus dans leurs circuits (`2026-12-02-board-m2-command-mode.md`, `2026-12-02-board-n1-security-logs.md`). Code de production modifié depuis la boucle 4 : m2 et N1 seulement, relus.
- Front : `git diff a7362c2..dfdb4b1 -- frontend/e2e` = `4a47099` (ajouts) et `623a40c` (une assertion remplacée par une plus stricte, `toEqual({})`) ; relus par FrontReviewer (`b4db831`) ; `playwright.config.ts` inchangé. Le job vérifie lui-même « 0 ignoré » et « exécutés = listés ».

### 8.4 `GET /api/boards/{id}/cards?lists=` vide (suite du §4)
- **Exercé par `board-compat`** : `CardFilterCompatTest#boardEndpointParity` appelle `sameFiltered(alice, "…/cards?lists=")` et `…/cards` (sans `lists`), qui comparent les deux réponses par égalité de `JsonNode` (après retrait de `dueDate` seulement) : un `[]` d'un côté et un `{}` de l'autre échoueraient. La classe a tourné en passe 1 (4/4, 0 ignoré).
- La parité seule ne dit pas **lequel** des deux est renvoyé. C'est l'e2e SC-LIST-006 (`623a40c`) qui exige `toEqual({})` : la route est T2, donc servie par Symfony en C0 et C1, par board-service en C2, verte dans les trois.
- **Non couvert** : « ids tous étrangers » (`?lists=<liste d'un autre tableau>`) n'est vérifié que sur board-service (taille nulle, ce qui ne distingue pas `[]` de `{}`) ; « ids filtrés à vide par `array_intersect` » n'est pas joué tel quel (`lists=0,<id>,abc,99999999` garde un id valide). La demande 1 du §4.3 à BackAli reste ouverte pour ces deux chemins.
- Conclusion : aucun écart constaté ; rien à ajouter au §1.4 ni à `INTENTIONAL_DIVERGENCES`.

### 8.5 Règle de statut rectifiée
La matrice du 03/12 subordonnait `validé` à RB0–RB9. Je rectifie : `validé` reste défini par les tests (vert en CI sur le code livré, revue sans bloquant, intégrité prouvée, validation Paul), comme pour T1 et comme dans les règles de validation finale. RB0–RB9 et la mini-répétition de T1 restent **exigées** pour la sortie de T2 (§10, point 6) et pour la bascule (porte P8) : aucune garde de bascule n'est levée. Si l'utilisateur préfère l'ancienne règle, il suffit de remettre ces lignes à « vert (CI) » jusqu'à RB9.

### 8.6 Décisions
| Élément | Statut | Raison |
|---|---|---|
| 64 lignes back T2 (hors SC-CARD-040) | `validé` | §8.1 à 8.3 |
| 34 lignes front T2 | `validé` | §8.1, §8.3 ; condition (2) de D-T2-F1 remplie pour SC-ARCHIVE-005 et SC-CARD-028 (tests de M2 verts en CI) |
| Volets T2 de SC-BOARD-022 (back et e2e) | `validé` | passes 1 à 4 et e2e verts en CI |
| SC-BOARD-023 | `validé`, **n'est plus partiel** | `CrossWritesCompatTest` 5/5 en passe 1 ; e2e C1 → C2 → C0 vert en CI (ordre de travail §8, point 5) ; RB3 → RB5 → RB7 de T2 restent exigés pour P8 |
| SC-CARD-040 (critique, back) | `vert` en CI, **non validé** | la partie m10 de P-T2-1 (crochets non encodés, ligne de requête de plus de 7,8 Ko) n'est pas arbitrée (Q4) : la parité exacte des filtres n'est pas établie pour ces entrées. **Remplacé par le §9 : `validé` le 04/12/2026** |
| Sortie de T2 (§10) | **non atteinte** | SC-CARD-040 (levé au §9) ; points 6, 8, 9, 10 ouverts ; P2 à P9 inchangées |

Hors périmètre, à reprendre : les lignes e2e `@board` de T1 (SC-BOARD-001 à 034) ont tourné en CI dans le même run, mais leur statut n'a pas été réexaminé ici (dont SC-BOARD-019, partiel « e2e seul »).

## 9. Q4 tranchée : décision U22 et SC-CARD-040 (Paul, 04/12/2026)

Branche `docs/board-t2-ecart-crochets`, depuis `main` (`45fdaa5`). Lecture seule du code et de la CI ; aucun test exécuté, aucune pile lancée.

### 9.1 Décision
L'utilisateur accepte la partie m10 de P-T2-1 comme divergence voulue (`decisions.md`, **U22**). Pour une requête avec des crochets non encodés, ou une ligne de requête de plus de 7,8 Ko environ, board-service (Tomcat) répond 400 là où Symfony répond 200. `relaxed-query-chars` n'est pas posé. La description est reprise telle quelle de la revue boucle 4 (§8, m10) : même périmètre et même seuil que la question posée. L'accord ne tranche ni Q1, ni Q2, ni Q3.

### 9.2 Requêtes de filtre du front
- **Crochets : encodés.** `ApiService.filterParams` (`frontend/src/app/core/api.service.ts:303-317`) construit `cf[<id>]` dans un `HttpParams`. Avec Angular 22.3.0 (`package-lock.json`), `HttpUrlEncodingCodec` encode clé et valeur par `encodeURI`, puis `& + #`. `encodeURI` encode `[` et `]`, ce qui donne `cf%5B12%5D`. Preuve d'exécution : en C2 (T2 servi par board-service), l'e2e SC-CARD-025 a coché des options de champ dans le panneau Filtre, et elle est verte (run `47169124040`). Une clé non encodée aurait reçu 400. Aucun test n'affirme la forme encodée elle-même : `filterRequest` compare les paramètres décodés.
- **Taille : bornée en usage normal, sauf le mot-clé.** `lists` est découpé par lots de 20 (`BATCH`). `members`, `labels`, `due` et les cases à cocher n'envoient que des identifiants : quelques centaines d'octets. Une option `select` coûte environ 9 octets (identifiant de 8 caractères hexadécimaux, plus une virgule). Il faudrait donc des centaines d'options cochées pour approcher la limite. **Le mot-clé `q` n'est pas borné par le front** : le champ `#board-search` n'a pas de `maxlength`, la valeur est envoyée entière, et seul le serveur la tronque à 100 caractères. Un texte collé d'environ 7 800 caractères ASCII dépasse le seuil, comme environ 1 300 caractères accentués (6 octets encodés chacun) ou environ 650 emojis (12 octets). Le seuil de 7,8 Ko a été mesuré avec les en-têtes du rejeu de la revue. La limite de Tomcat (8 Kio par défaut, non configurée dans `application.yml`) porte sur la ligne de requête **et** les en-têtes ensemble ; avec les en-têtes d'un navigateur et le jeton, le seuil réel est un peu plus bas. Ce n'est pas un usage normal, mais rien ne l'empêche. Dans ce cas, board-service répond 400 et la colonne échoue, là où Symfony filtrait sur les 100 premiers caractères.

### 9.3 SC-CARD-040
- Preuves inchangées : runs `47131639537` (tête `ccab50c`) et `47169124040` (tête `7f3f55d`, arbre `72cf0d4` = `dfdb4b1`), relus par `gh run view` : jobs cités verts. `git diff dfdb4b1 45fdaa5 -- services backend frontend docs/contracts .github` est vide : seul `docs/` a changé. L'intégrité (§8.3) tient donc toujours.
- Critère de la matrice : « `validé` dès la décision consignée (et, en cas d'alignement, son test vert en CI) ». La divergence est acceptée et rien n'est aligné, donc aucun test d'alignement n'est requis.
- Revue BackReviewer boucle 4 : ses conditions P-T2-1, P-T2-2 et P-T2-3 sont toutes tranchées (U19 à U22), B5 est tenue (passes T2 en CI) et aucun point bloquant ne reste.
- **Statut : `validé`.**

### 9.4 Points ouverts (non bloquants pour `validé`)
- **Demande à BackAli (BackTesteur)** — **faite (04/12/2026, voir §9.5)** : les trois cas ci-dessous sont figés par `services/board-service/src/test/java/com/taskora/board/security/TomcatQueryDivergenceIT` (24 cas sur les deux routes), revue ACCEPTÉE (`docs/reviews/2026-12-04-board-ecarts-tomcat.md`), vert en CI (run `47330894857`). Texte d'origine : aucun test ne fige la divergence. Tous les tests envoient les crochets encodés, et `extremeInputsNeverFiveHundred` reste sous la limite (`q` de 5 000 octets). À ajouter, sans changement de production, en IT sur Tomcat réel, `GET /api/lists/{id}/cards` et `GET /api/boards/{id}/cards` :
  1. `cf[1]=b` brut : 400, jamais de 5xx, aucune écriture ;
  2. ligne de requête au-delà de 8 Kio : 400, jamais de 5xx, et le service répond encore ensuite ;
  3. le cas U19 (chaîne indécodable) : 400 `{"error":"Paramètre invalide."}`, dont le message n'est affirmé nulle part aujourd'hui.

  Ces tests ne sont pas une condition de `validé`, puisque le critère consigné ne les exige qu'en cas d'alignement. Ils protègent contre une régression vers une 5xx (L5). La divergence elle-même ne peut que se réduire (par `relaxed-query-chars`).
- **Proposition à FrontPierre** (pas une décision) — **faite (04/12/2026, voir §9.5)** sous la forme d'une troncature avant envoi (`frontend/src/app/core/search-keyword.ts`, 101 points de code au plus), sans `maxlength`. Texte d'origine : `maxlength="100"` sur `#board-search`, ou une troncature à 100 caractères avant l'envoi, comme le serveur. Le mot-clé ne pourrait plus atteindre la limite de Tomcat. La troncature doit compter comme `mb_substr` (points de code), pas en unités UTF-16.

### 9.5 Suite du §9.4 (Paul, 04/12/2026)

PR #21 fusionnée dans `main` en `75f186c` (`git diff 545dc1e 75f186c` vide : même arbre que la tête de la PR). Revues : [front](2026-12-04-frontend-recherche-100.md) (boucle 2 ACCEPTÉE, aucun point bloquant ni majeur) et [back](2026-12-04-board-ecarts-tomcat.md) (ACCEPTÉE, aucun point bloquant).

**Preuves CI** relues par `gh` (lecture seule), run `47330894857` (événement `pull_request`, tête `545dc1e`, conclusion `success`) : 22 contrôles réussis, 4 sautés.
- `board-service / board-build (verify)` : `Running com.taskora.board.security.TomcatQueryDivergenceIT`, puis `Tests run: 24, Failures: 0, Errors: 0, Skipped: 0` pour cette classe ; totaux : unitaires 1 588 et IT 2 101, 0 échec, 0 ignoré (2 077 IT au run `47131639537`, plus ces 24).
- `frontend / frontend-unit (ng test, Vitest)` : `search-keyword.spec.ts` 18 tests, `api.service.spec.ts` 20 tests (10 × 2 endpoints), total `Tests 84 passed (84)` sur 11 fichiers, aucun ignoré. Ces nombres correspondent au décompte des `it` dans les fichiers.
- `frontend / frontend-e2e-board (C1, C2, C0)` : `59 passed` à chacun des trois passages, dont `board-card-filters.spec.ts:82` (SC-CARD-023, mot-clé de 100 caractères), vert après la troncature du front. Les revues front avaient laissé cet e2e à jouer en CI : c'est fait.
- **Jobs sautés** : `backend` (PHPUnit Symfony), `identity-compat`, `identity-security` et `board-security` (OWASP Dependency-Check de board-service). Ils dépendent des filtres de chemins du job `changes` de `ci.yml`. La PR ne touche ni `backend/`, ni identity-service, ni aucun `pom.xml`. Le saut de `board-security` est donc attendu : ce job n'exécute pas `TomcatQueryDivergenceIT`, qui tourne dans `board-build`.

**Intégrité des tests** : `git diff f62d5b4 75f186c -- 'frontend/**/*.spec.ts' frontend/e2e` et `git diff 6ec9afa 75f186c -- 'services/**/src/test/**'` sont vides. Depuis `dfdb4b1`, les seuls changements de tests sont quatre fichiers **ajoutés** (`search-keyword.spec.ts`, `api.service.spec.ts`, `TomcatQueryDivergenceIT.java`, `RawHttp.java`), soit 708 lignes, sans aucune suppression.

**Traçabilité** : SC-CARD-023 reçoit une ligne unitaire front (`validé`). Dans la ligne SC-CARD-040, la mention « aucun test ne fige encore ces deux divergences » est remplacée par les quatre méthodes de `TomcatQueryDivergenceIT`. Les statuts déjà `validé` ne changent pas.

**Commande de rejeu ciblé (correction)**. Pour lancer `TomcatQueryDivergenceIT` seule, depuis `services/`, la commande de l'ordre de travail (reprise avec une ellipse dans la revue back, §2) doit inclure `-Dfailsafe.failIfNoSpecifiedTests=false`. Avec `-am`, le POM parent `taskora-services` est construit lui aussi, et failsafe y est lié par l'exécution déclarée dans `services/pom.xml`. Ce POM n'a aucun test, et failsafe 3.6.1 échoue alors avec `No tests matching pattern "TomcatQueryDivergenceIT" were executed!`. Vérifié en local sur le POM parent seul (`-N`, `-Denforcer.skip=true` faute de JDK 25 local) : échec sans l'option, succès avec. `-Dtest=NONE` exige de même `-Dsurefire.failIfNoSpecifiedTests=false` dans board-service, qui a des tests unitaires. Le profil `compat` ne pose que la propriété surefire. Commande corrigée :

```
./mvnw -B -ntp -pl board-service -am clean verify \
  -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=TomcatQueryDivergenceIT -Dfailsafe.failIfNoSpecifiedTests=false \
  -Djacoco.skip=true
```

Le nom `failsafe.failIfNoSpecifiedTests` est celui de failsafe 3.6.1 (`it.failIfNoSpecifiedTests` y est déprécié). La commande complète n'a pas été rejouée ici, faute de JDK 25 et de Docker dans cette session ; le CI de la classe reste la preuve.

**Points ouverts (consignés, non tranchés)** :
1. **Recherche dans les archives sans limite** (revue front, §8). Le champ « Rechercher dans les archives » (`frontend/src/app/pages/board/board-settings.component.ts`, `ApiService.archivedCards`) envoie un `q` non borné, en dehors de `filterParams`. Symfony (`BoardController.php`) et board-service (`ArchiveSearch.java`) le trimment **sans le tronquer**. Une troncature côté front changerait donc les résultats. Sans borne, un texte très long dépasse la limite de Tomcat (400 sur board-service, 200 sur Symfony, U22). C'est un choix de produit : **question à l'utilisateur**, ni décision ni demande de code à ce stade.
2. **`clear()` du panneau Filtre** (revue front, §8, défaut antérieur à la PR #21). `clear()` (`frontend/src/app/pages/board/filter-panel.component.ts:116-120`) n'annule pas `keywordTimer`. Un « effacer » dans les 300 ms qui suivent une frappe peut réappliquer le mot-clé. Signalé à FrontPierre pour qualification (scénario et test à écrire avant tout correctif), sans décision ici.

**Non prouvé** : aucune CI sur `main` après la fusion (`gh run list --commit 75f186c` est vide) ; la preuve repose sur la tête `545dc1e`, de même arbre. Symfony et Tomcat réels n'ont pas reçu le `q` tronqué par le front, hors e2e (l'équivalence a été contrôlée par des scripts PHP/Java, revue front §3.2 et B2.3). RB0–RB9 et la bascule restent hors du périmètre de cette validation.
