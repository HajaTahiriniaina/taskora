# Revue front — e2e `@board` de la tranche T2 et correctif associé

- Date : 03/12/2026
- Auteur : FrontReviewer
- Branche : `feat/board-t2-e2e`, de `bcf1ed0` à `1e9ab65`
- Commits revus : `a7362c2` (tests), `ac469a7` (correctif front), `1e9ab65` (demande CI)
- Références : ordre de travail T2 §1.3, §1.4, §6.1, §8 ; specs listes, cartes, archives et corbeille, activité ; contrat `board-service.yaml` ; job de Manuel `a144ac4` (lecture seule)

## 1. Verdict

**ACCEPTÉ.** Aucun point bloquant. Deux points majeurs (traçabilité du correctif, preuve insuffisante de ses nouvelles branches) et des points mineurs.

Réserve : cette revue porte sur des exécutions locales. Selon l'ordre de travail §8.5, SC-BOARD-023 et les lignes e2e ne passent à `validé` qu'une fois verts en CI (`frontend-e2e-board`, non fusionné à ce jour).

## 2. Résultat des outils

Tout est lancé dans l'image `mcr.microsoft.com/playwright:v1.65.1-noble` (Node 26.13.1 ; la CI de `a144ac4` utilise Node 24).

| Contrôle | Résultat |
|---|---|
| `ng lint` (angular-eslint et perfectionist, `src` et `e2e`) | 0 erreur, 761 avertissements (ligne de base CI : 761). Sur `bcf1ed0` : 0 erreur, 761. `board.component.ts` (80) et `card-modal.component.ts` (75) inchangés ; aucun avertissement dans les e2e T2 |
| `prettier --check .` | conforme |
| `tsc --noEmit` : `tsconfig.app.json`, `tsconfig.spec.json`, `e2e/tsconfig.json` | 0 erreur (3 sur 3) |
| `ng test --watch=false` | 7 fichiers, 38 tests verts |
| `npm run build` | réussi, aucun avertissement de budget ; lot initial 437,95 kB (111,61 kB transférés, contre 111,58 sur `bcf1ed0`) |
| `npm audit --omit=dev` | 0 vulnérabilité |
| `playwright --list` | 55 tests `@board` (18 T1, 37 T2), 23 `@identity` ; la collecte sans variable `E2E_BOARD_*` réussit (78 tests) |
| e2e `@board`, C1 puis C2 puis C0 (pile jetable `taskora-t2-e2e`) | **C1 55/55, C2 55/55, C0 55/55** ; 0 échec, 0 ignoré ; 144 à 149 s par configuration ; gabarit rendu : `board:8080` présent 2, 3 puis 0 fois |
| SC-LIST-009 répété 3 fois (C0, 1 worker) | 3/3, 13,7 à 16,7 s pour 60 s |
| Garde-fous de SC-BOARD-023 et des configurations | C0 sans état : échec explicite ; dossier sous `reports/` : refusé ; variable absente : échec explicite ; « T1 Symfony, T2 board » : refusé |
| Fuites dans `frontend/reports/` (après C0, rapport HTML décompressé) | aucun jeton, aucun mot de passe de l'état de SC-BOARD-023 |
| État de SC-BOARD-023 après C0 | fichier en `0600`, entrées C1 et C2, adresses synthétiques `@exemple.test`, aucun jeton |

Non rejoué : l'état rouge de `a7362c2` seul (53/55, déclaré au §9.5 de la demande CI). Les e2e locaux passent par `http://web` ; la CI passera par `127.0.0.1` (origine sûre), non vérifié ici, notamment pour le presse-papiers simulé de SC-CARD-028.

La pile jetable est laissée en configuration **C0**. Aucune autre pile n'a été touchée.

## 3. Points bloquants

Aucun.

## 4. Points majeurs

### M1 — Pages modifiées alors que l'ordre de travail l'exclut

- `frontend/src/app/pages/board/board.component.ts:621-646`, `frontend/src/app/pages/board/card-modal.component.ts:196-270` ; `docs/specs/phase-3-board-workorder-t2.md:49` (« aucun fichier de `frontend/src/**` modifié (spec §12) ») et §8.
- Le correctif répond à deux défauts réels des scénarios SC-ARCHIVE-005 (critique) et SC-CARD-028. Il est justifié, mais l'écart à l'ordre de travail n'est consigné que dans la demande CI.
- Correction attendue (FrontPierre, puis BackAli et Paul) : consigner la dérogation dans la recette ou la matrice, et signaler que l'image `web` de la répétition et de la bascule de T2 doit contenir `ac469a7`.

### M2 — Nouvelles branches du correctif non protégées par un test

- `card-modal.component.ts:262-270` : les deux chemins qui **acceptent** une carte dont la liste n'est pas à l'écran (liste archivée du même tableau ; liste créée depuis le chargement) n'ont aucun test, ni e2e ni unitaire. Une régression qui refuserait ces fiches laisserait les 55 tests verts.
- `board.component.ts:630-634` : le chemin d'échec de l'archivage d'une liste n'est pas testé.
- `e2e/board-cards.spec.ts:706-721` : la limite « carte d'un autre tableau » accepte n'importe quelle alerte (`:720`). Elle ne prouve ni le message identique à celui d'une carte introuvable (absence de fuite d'existence) ni le retrait de `?card=` de l'URL.
- Vérification de revue : quatre tests jetables, hors dépôt, joués en C0, sont verts (carte d'une liste archivée du même tableau ouverte ; carte d'une liste récente ouverte ; carte d'une liste archivée d'un autre tableau refusée avec « Ressource introuvable. » et URL nettoyée ; liste et carte réaffichées après un archivage en échec). **Aucun défaut constaté.**
- Correction attendue (FrontTesteur, nouveau commit de test) : ajouter ces cas ; exiger le toast exact et l'URL sans `card` dans SC-CARD-028.

## 5. Points mineurs

1. `e2e/board-lists.spec.ts:326` : pour `lists=` vide, `Object.keys` accepte `{}` comme `[]`. Une régression de board-service vers `[]` passerait, contrairement au contrat. Attendu : paramétrer par l'amont (`{}` sur board). L'écart `[]` de Symfony ne figure pas au §1.4 : à signaler à BackAli.
2. `e2e/board-lists.spec.ts:353-427` (SC-LIST-009) : 600 cartes au lieu de 9 000 (densité d'une page, expliquée) ; le seuil de 600 px n'est pas mesuré ; bornes avec marge (`MAX_NODES` à 4 400, colonne partielle comptée en plus). À reporter tel quel dans la matrice. Le délai de 60 s est justifié.
3. `e2e/support/cards.ts:484,514` et `e2e/board-activity.spec.ts:26` : délais d'attente explicites (30 s, 30 s, 10 s) au-dessus du défaut de 5 s. Ils couvrent l'outbox asynchrone et la seconde suivante ; les deux premiers égalent le délai du test et ne servent donc pas de borne propre.
4. `e2e/board-card-filters.spec.ts:173` (SC-CARD-023) : la recherche sur les valeurs de champs est affirmée sensible à la casse, conforme au contrat `FilterQ`, alors que le scénario dit « insensible à la casse ». Paul devrait préciser le scénario.
5. `e2e/board-activity.spec.ts:102` (SC-ACTIVITY-003) : à l'écran, seule la couverture est vérifiée, pas l'ordre (vérifié à l'API, raison écrite).
6. `e2e/board-card-fields.spec.ts:219` : SC-CARD-037 n'apparaît qu'en second identifiant du titre ; la matrice doit référencer ce test. Son repli en cas de panne de Symfony reste couvert côté back seulement.
7. `e2e/board-home.spec.ts:164` (SC-BOARD-022) : le titre parle encore de la seule tranche T1. La voisine `POST /api/boards/{id}/labels` (`:206`) appartient à T3 : le commentaire « quelle que soit la configuration » devra évoluer avec T3.
8. Les suites T1 (non modifiées) ne vérifient pas par le marqueur les requêtes T2 que leurs pages déclenchent ; la preuve repose sur les 37 tests T2. Piste pour un prochain commit de test : y adopter la fixture `upstreams`.
9. `e2e/board-cross-writes.spec.ts:202-218` : si C0 échoue entre le renommage et `updateEntry`, une relance de C0 seule ne retrouve plus la carte. Sans effet avec `retries: 0` et une pile neuve. `e2e/support/cross-writes.ts:34,48` : le refus de `reports/` est textuel (liens symboliques non résolus) et le dossier est créé sans mode restreint (le fichier est bien en `0600`).
10. `docs/ci/requests/frontend.md:223` : SC-LIST-009 annoncé de 9 à 16 s ; mesuré à 18,0 s en C1 pendant la revue (marge toujours large). `docs/ci/requests/backend.md` §B8 décrit encore une matrice `(symfony|board)` : à aligner par BackAli sur le §9 de la demande front. Toute commande qui joue `--grep @board` doit désormais fournir `E2E_BOARD_CONFIG` et `E2E_BOARD_T2_BACKEND`.
11. Antérieur au correctif, non aggravé : `board.component.ts:649-664` (`deleteList`) retire la liste sans traiter l'échec (retour au rafraîchissement suivant) ; une liste archivée puis restaurée par un autre utilisateur peut rester vide jusqu'au rafraîchissement suivant (30 s).

## 6. Intégrité des tests

| Contrôle | Résultat |
|---|---|
| `git diff a7362c2..HEAD` sur `frontend/e2e`, `playwright.config.ts`, `vitest.config.ts`, `tsconfig.spec.json`, `*.spec.ts` | vide |
| `package.json`, `package-lock.json`, `angular.json`, configurations de test depuis `bcf1ed0` | inchangés |
| `ac469a7` | ne touche que les deux composants ; aucun test |
| `skip`, `fixme`, `only`, `xit`, `retries` | aucun ajout (`retries: 0` inchangé) |
| Délai de test relevé | seul SC-LIST-009 (60 s, commenté) ; voir mineur 3 pour les attentes |
| Attendus affaiblis dans les tests existants | aucun |

**SC-BOARD-022 (modification autorisée par FrontPierre)** : la preuve n'est pas réduite. Les quatre routes T1 sont inchangées. Les routes T2 suivent désormais l'amont T2 (marqueur présent si et seulement si T2 est sur board), avec une écriture en plus. Quatre voisines (pièces jointes de la carte, étiquettes, notifications, `/api/me`) restent sans marqueur, statut exact exigé, et ont été vertes en C1, C2 et C0. L'assertion retirée sur `E2E_BOARD_BACKEND` est englobée par `boardConfig()`, plus stricte.

## 7. Couverture

- Tous les scénarios de la liste fixée ont au moins un test dont le titre commence par leur identifiant (SC-CARD-037 : voir mineur 6) : critiques SC-LIST-001, 003, 005, 006 ; SC-CARD-001, 004, 006, 007, 009, 013, 023, 024, 042 ; SC-ARCHIVE-001, 003, 005 ; SC-TRASH-001, 002, 003 ; SC-ACTIVITY-003 ; importants SC-LIST-002, 009 ; SC-CARD-005, 010, 015, 018/037, 025, 026, 028 ; SC-ARCHIVE-006 ; SC-TRASH-004 ; SC-ACTIVITY-005 ; SC-CARD-041 (`rich-view`) ; SC-BOARD-023.
- Amont : les 37 tests T2 vérifient le marqueur. La fixture automatique `upstreams` contrôle chaque requête `/api` et `/uploads` du navigateur ; les appels d'API passent par `call`, `api`, `uploadFile` ou une vérification explicite. Les expressions T1 et T2 de `support/cards.ts` sont identiques à celles de `frontend/nginx.conf`.
- Divergences E27, E28, E31 et E32 : paramétrées par `byT2`, avec renvoi en commentaire.
- SC-BOARD-023 conforme au §8 : un test par configuration (`[C1]`, `[C2]`, `[C0]`), parcours accueil, tableau, carte ; numéro 1, pièce jointe par Symfony et historique en C2 ; relecture, modification et numéro suivant en C0 ; état dans `E2E_BOARD_STATE_DIR`, sans jeton.

## 8. Sécurité, accessibilité, qualité du correctif

- Aucun secret, jeton, mot de passe ni identifiant de démonstration en dur ; mots de passe de test aléatoires ; données `@exemple.test`.
- Aucun `innerHTML` ni `bypassSecurityTrust*` nouveau. Aucun jeton persisté dans les fichiers de test.
- Contrat : le correctif n'appelle que des routes existantes (`GET /api/boards/{id}`, `GET /api/boards/{id}/archived-lists`).
- Refus d'une carte d'un autre tableau : même texte qu'une carte introuvable, fiche jamais alimentée. C'est une règle d'affichage ; le contrôle d'accès reste au serveur.
- Réactivité : `onCleanup` désabonne la lecture précédente quand `cardId` change ou à la destruction (corrige aussi une réponse tardive) ; état par signals ; lectures de `board()` hors du suivi de l'effet ; en cas d'erreur, l'intercepteur affiche le message et la fiche se ferme.
- `board.component.ts` : l'oubli de l'état de la liste à l'archivage, à l'échec et à la restauration est cohérent avec le chargement paresseux.
- Accessibilité : aucun élément d'interface nouveau ; le refus est annoncé par un toast `role="alert"`. Le cadre de la fiche reste visible, vide, pendant la vérification supplémentaire.
- Performance : au plus une requête de plus, seulement quand la liste de la carte n'est pas à l'écran.

## 9. Demande CI (`1e9ab65`)

Le §9 de `docs/ci/requests/frontend.md` concorde avec les specs et avec `a144ac4` : ordre C1, C2, C0 ; variables lues ; occurrences de `board:8080` ; aucun accès aux ports 8081, 8083 ou 8088 ; état hors de `reports/` ; 55 tests (18 et 37). Le complément « 0 test ignoré » (§9.3) est pertinent, car `a144ac4` n'exige qu'au moins un test exécuté.

## 10. Complément du 03/12/2026 : tests de M2 et mineur 1

- Branche : `feat/board-t2-m2-tests`, base `feat/board-t2-livraison` (`99cac87`)
- Commits revus (FrontTesteur) : `4a47099` (tests de M2), `623a40c` (mineur 1)

### 10.1 Verdict

**ACCEPTÉ.** Aucun point bloquant ni majeur. **M2 est levé. Le mineur 1 est levé.** M1 et les autres mineurs du §5 sont hors de ce périmètre et n'ont pas été réexaminés.

### 10.2 M2

| Attendu de M2 | Preuve |
|---|---|
| Carte d'une liste archivée du même tableau : fiche ouverte | `card-modal.component.spec.ts:132` ; `e2e/board-cards.spec.ts:765` |
| Carte d'une liste créée depuis le chargement : fiche ouverte | `card-modal.component.spec.ts:146` ; `e2e/board-cards.spec.ts:789` |
| Échec de l'archivage d'une liste | `board.component.spec.ts:146` et `:172` ; `e2e/board-archives.spec.ts:280` |
| Carte d'un autre tableau : toast exact, comme pour une carte inexistante, et URL sans `card` | `e2e/board-cards.spec.ts:706` (renforcé) et `:740` ; `card-modal.component.spec.ts:157-178` |

En complément : carte à l'écran sans requête de vérification (`card-modal.component.spec.ts:123`) et vérification en échec (`:180`). La fiche et son historique restent vides tant que le tableau n'est pas confirmé.

**Preuve par mutation** (copie jetable de `623a40c` dans le dossier temporaire ; aucun fichier de `frontend/src` modifié dans le dépôt) :

| Variante du code | Unitaires (46) | e2e ciblés en C2 (`SC-CARD-028`, `SC-ARCHIVE-005`, 8 tests) |
|---|---|---|
| Sans `ac469a7` | 7 échecs (les 8 nouveaux sauf « carte à l'écran ») | 4 échecs : restauration (existant), archivage interrompu, carte d'un autre tableau (renforcé), liste archivée d'un autre tableau ; les 2 ouvertures passent, ce qui est attendu |
| Refus de toute carte hors écran | 5 échecs | 2 échecs : les 2 ouvertures |
| Acceptation de toute carte hors écran | 2 échecs | non joué |
| Refus sans toast | 2 échecs | non joué |
| Toujours relire le tableau, même pour une liste archivée | 3 échecs | non joué |
| Sans le second `setState` (`board.component.ts:633`) | 1 échec : `board.component.spec.ts:172` seul | non joué |
| Avec le correctif | 46 verts | 8/8 |

Les résultats déclarés par FrontTesteur sur ces points sont confirmés.

### 10.3 Mineur 1

`e2e/board-lists.spec.ts:326` exige désormais `toEqual({})` : `[]` est refusé. Vert sur board-service (C2) et sur Symfony (C0).

**La phrase du mineur 1 « L'écart `[]` de Symfony ne figure pas au §1.4 : à signaler à BackAli » est infirmée.** Symfony renvoie `{}` : `backend/src/Controller/BoardController.php:98` force `(object) $out`, et l'assertion stricte passe en C0. Il n'y a ni écart à signaler à BackAli, ni attendu à paramétrer par amont. L'ancien commentaire du test, repris à tort par la revue, était faux.

### 10.4 Résultat des outils

Image `mcr.microsoft.com/playwright:v1.65.1-noble` (Node 26.13.1), `npm ci` sur une copie de `623a40c`.

| Contrôle | Résultat |
|---|---|
| `ng lint --max-warnings=761` | 0 erreur, 761 avertissements (plafond CI : 761) ; aucun message dans les specs ni les e2e |
| `prettier --check .` | conforme |
| `tsc --noEmit` (`tsconfig.app.json`, `tsconfig.spec.json`, `e2e/tsconfig.json`) | 0 erreur (3 sur 3) |
| `ng test --watch=false` | 9 fichiers, 46 tests verts (38 avant) ; 10 passes de plus, 10/10 vertes |
| `npm run build` | réussi ; lot initial 437,95 kB (111,61 kB transférés), inchangé |
| `npm audit --omit=dev` | 0 vulnérabilité |
| `playwright --list` | 59 tests `@board` (55 avant), 23 `@identity`, 82 au total |
| Réponses simulées des deux specs, validées contre `board-service.yaml` (ajv 2020-12) | conformes : `Board`, `List`, `CardDetail`, `BoardCardPages`, `ActivityPage`, `Error` (témoin négatif bien refusé) |
| e2e `@board` complets en C2 | **59/59** (2,4 min) |
| e2e ciblés en C2, `--repeat-each=5` | 40/40 |
| e2e ciblés en C0 (`SC-CARD-028`, `SC-ARCHIVE-005`, `SC-LIST-006`) | 9/9 |

Non rejoué : C1, la passe complète en C0 et `frontend-e2e-board` en CI. Pile jetable `-p taskora-t2-m2r` (fichier d'environnement vide, ports `127.0.0.1`), supprimée avec ses volumes et ses images locales. Aucune autre pile touchée.

Déterminisme :
- E2E « liste créée depuis le chargement » (`board-cards.spec.ts:789`) : la navigation par `pushState` et `popstate` passe par le routeur sans recharger le document, ce que le test vérifie. Seul le rafraîchissement périodique (30 s) pourrait faire apparaître la colonne avant la dernière assertion ; le test dure environ 2,5 s.
- E2E « archivage interrompu » (`board-archives.spec.ts:280`) : aucune réponse fabriquée. L'attente de 10 s est une borne volontaire sous les 30 s, commentée ; le test dure environ 3 s.
- Unitaires : `vi.waitFor` (1 s par défaut) couvre la file de 90 ms ; aucune instabilité observée.

### 10.5 Points bloquants et majeurs

Aucun.

### 10.6 Points mineurs (non conditionnels)

1. `board.component.ts:625` et `:641` : retirer isolément l'un de ces deux `setState` laisse les 46 unitaires verts. Les parcours restaurer et archiver dans la même session sont couverts par la paire, pas les cas croisés (liste archivée par moi puis restaurée par un autre ; l'inverse). Attendu, au prochain commit de test : un cas par ligne.
2. `card-modal.component.ts:216` : retirer le désabonnement laisse les 46 unitaires verts. Attendu : changement de `cardId` pendant la vérification, la réponse tardive ne doit ni alimenter ni fermer la nouvelle fiche.
3. `docs/ci/requests/frontend.md:223` et §9.3 annoncent 55 tests `@board` (37 de T2) ; il y en a désormais 59 (41 de T2). À actualiser par le propriétaire du document. Aucun total en dur relevé dans `.github/`.

### 10.7 Intégrité des tests

| Contrôle | Résultat |
|---|---|
| Fichiers modifiés par `git diff 99cac87..HEAD` | 3 fichiers `frontend/e2e/*.spec.ts` et 2 nouveaux `*.spec.ts` sous `frontend/src` ; rien d'autre |
| Code de production, support e2e, configurations de test, `package*.json`, `.github`, `docs`, `services` | inchangés |
| Lignes retirées | deux : un import (étendu) et l'ancienne assertion de `lists=` avec son commentaire, remplacée par une assertion plus stricte |
| Assertions existantes retirées ou relâchées | aucune |
| `skip`, `fixme`, `only`, `xit`, `retries`, délai global, `eslint-disable` | aucun ajout |
| Délais ajoutés | une attente explicite de 10 s (`board-archives.spec.ts`), voir 10.4 |
| Conventions | titres commençant par l'identifiant du scénario ; e2e étiquetés `@board` |
