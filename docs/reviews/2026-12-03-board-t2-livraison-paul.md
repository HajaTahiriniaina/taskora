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
| Matrice | lignes T2 renseignées, **aucune** à `validé` (§5) |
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
| Q4 | Rappel, `decisions.md` : la partie m10 de P-T2-1 (crochets non encodés, ligne de requête de plus de 7,8 Ko : 400 HTML de Tomcat contre 200 chez Symfony) **reste à arbitrer** | (a) divergence voulue ; (b) aligner les crochets (`relaxed-query-chars`) | à trancher avant RB0 (§1.4 : aucune exclusion sans décision) |

## 7. Ce qui n'a pas été fait
- Aucune pile Docker lancée, aucun test exécuté par Paul : les statuts reprennent les revues citées.
- Aucun push ni aucune PR. `board-facts.sql` n'a été ni lu ni lancé.
- `frontend/`, `.github/` et `docs/ci/` n'ont pas été touchés (travaux en parallèle de FrontPierre et de Manuel).
