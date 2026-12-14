# Ordre de travail — Phase 3, tranche T2 (listes, cartes, archives, corbeille douce, historique)

```
Fonctionnalité : board-service, tranche T2 (listes, cartes, positions, numérotation, assignation, échéance, couverture, archives, corbeille douce, historique)
Spec : docs/specs/phase-3-board-service.md (§2.1 lignes T2, §2.4, §4.3–§4.6, §7.3, §8–§11), lists.md, cards.md (001–010, 013–018, 023–031), archives-trash.md (ARCHIVE-001–007, TRASH-001–004, 009, 010), activity.md, decisions.md (U6–U18, E8, E12, E22, E23, E27–E29, E31, E32)
Contrats : docs/contracts/openapi/board-service.yaml (T2 à publier par BackAli, étape 0), symfony.internal.yaml (/internal/attachments/{id}/thumbnail, /internal/notifications)
Architecture : docs/architecture/backend-hexagonal.md §10 (B-ADR-1 à 13 ; B-ADR-4 positions, B-ADR-7 nettoyage HTML à figer, B-ADR-8, B-ADR-11), docs/architecture/board-migration.md §5–§9
CI : docs/ci/requests/backend.md (board-*), docs/ci/requests/frontend.md (frontend-e2e-board) — Manuel
Service(s) : board-service (services/board-service) + backend Symfony (miniature interne) + frontend (e2e seulement, aucune page modifiée)
Branche : feat/board-t2 depuis main (aucun push sans accord de l'utilisateur)
0. BackAli       — §2 : contrat T2, B-ADR-7 figé, demandes CI ; vérifie les prérequis §1
1. BackTesteur   — §3 (Java) puis §5.1 (PHPUnit miniature) : tests rouges
2. BackCodeur    — §4 (board-service), §5.2 (Symfony) : vert sans toucher aux tests
3. BackReviewer  — §7 ; boucle Codeur ↔ Reviewer (3 boucles max, puis remontée à BackAli)
4. Manuel        — §6.1 (CI T2, frontend-e2e-board) dès l'étape 1 ; §6.2 (lot N2 + m1) après les 48 h de T1
5. FrontTesteur  — e2e @board T2 et SC-BOARD-023 (demande à FrontPierre, §8), en parallèle de l'étape 1 dès le contrat publié
6. Manuel+BackAli — mini-répétition de T1 avec le rechargement nginx, puis répétition RB0–RB9 de T2 (§9)
7. BackAli       — recette (§10), puis Paul — validation ; bascule sur accord explicite de l'utilisateur
```
Auteur : Paul, 02/12/2026, d'après l'[avis de sortie de T1](../reviews/2026-12-01-board-t1-exit-paul.md) (§3 et §5, étapes 3 bis à 11) et la [déclaration « T1 prête »](../reviews/2026-12-02-board-t1-ready-paul.md). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant et que les points obligatoires restent couverts. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés pour le détail.

## 1. Prérequis et portes

Le **développement** de T2 (étapes 0 à 5) commence tout de suite : il n'a aucun effet sur l'exploitation. La **répétition** et la **bascule** ont des portes.

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P1 — avant la répétition de T2 (§9) | Étapes 1 à 3 vertes ; CI verte (`board-service`, `board-security`, `board-compat` avec les passes T2, `backend-phpunit`, **`frontend-e2e-board`**) | BackAli, Manuel | non |
| P2 — avant la répétition de T2 | **m2 livré** : un seul prédicat pour le mode commande ; le test « préfixe seul » (`--board.verify.baseline-file` sans `--board.verify`) ne migre **jamais**. Revue sans bloquant, dans `main` | BackAli (circuit en cours) | non (push et merge : oui) |
| P3 — avant la répétition de T2 | **Lot N2 + m1 livré** (§6.2), puis **mini-répétition de T1** (RB2, RB4, RB7, RB8) avec le nouveau mécanisme, réussie | Manuel, BackTesteur | non |
| P4 — avant la bascule de T2 | Bascule de T1 faite **et** 48 h de surveillance stables (board-migration.md §9) | Manuel, BackAli | — |
| P5 — avant la bascule de T2 | **N1 déployé** en exploitation (recréation de `api`, annoncée), hors de toute fenêtre de bascule | BackAli, Manuel | **oui** (exploitation) |
| P6 — avant la bascule de T2 | Lot N2 + m1 déployé en exploitation | Manuel | **oui** (exploitation) |
| P7 — avant la bascule de T2 | **2ᵉ mesure `board-facts.sql` (U11)**, après la surveillance de T1 : V3, V4, V5, V7 = 0 ; F3–F5 sans hausse depuis la mesure 1 ; F0 et F10 identiques à FA5 et FA6. Résultats recopiés dans board-migration.md §1.4 (nombres seulement) | **Manuel seulement** | **oui, au moment de la lancer** (§1.2) |
| P8 — avant la bascule de T2 | Répétition RB0–RB9 de T2 réussie avec le mécanisme de rechargement (§9), **image `web` contenant `ac469a7`** (D-T2-F1, §1.1) ; critères du §10 tenus ; matrice à jour | Paul | — |
| P9 — bascule de T2 | Annonce T-24 h, hors heures de pointe (U9-a). **`web` d'exploitation construite depuis un commit contenant `ac469a7`** (D-T2-F1), déployée **avant** la fenêtre de bascule (le déploiement recrée `web` : action d'exploitation, accord de l'utilisateur, moment à décider, voir [livraison §6](../reviews/2026-12-03-board-t2-livraison-paul.md)) | Manuel | **oui** (au moment de la lancer) |

**État des portes au 07/12/2026 (Paul, [compte rendu de bascule](../reviews/2026-12-07-bascule-identity-t1.md))** :
- **P4** : bascule de T1 faite le 07/12/2026 à 06:24 UTC (pile locale `taskora`) ; T+1 h vert ; T+24 h (08/12) et T+48 h (09/12) **à venir**. Porte **non franchie**.
- **P5** : N1 (PR #16) est postérieur à `fe15fd5` ; l'image `api` d'exploitation ne le contient pas. **Ouverte**.
- **P6** : lot N2 + m1 non livré. **Ouverte**.
- **P7** : mesure n° 2 prise le 07/12/2026 avec l'accord de l'utilisateur, critères chiffrés tenus ([board-migration.md §1.4](../architecture/board-migration.md)), mais **avant** la bascule de T1, et non après sa surveillance. **Non franchie** tant que l'utilisateur n'a pas tranché (D3 du compte rendu : refaire après P4, ou accepter).
- **P9** : l'image `web` d'exploitation (`fe15fd5`) **ne contient pas `ac469a7`** ; elle doit être reconstruite et déployée avant la fenêtre de T2. La bascule de T1 a eu lieu sans annonce à T-24 h ; pour T2, l'annonce reste exigée sauf dispense explicite de l'utilisateur (D4).

Q4 (retrait d'`INTERNAL_API_SECRET` sur le claim) n'est **pas** un prérequis de T2. Il ne doit pas être déployé dans la fenêtre de bascule de T2 ni pendant sa surveillance.

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/board-service/src/test/**` | BackTesteur uniquement (hook `protect-tests.sh`) | |
| Signatures nouvelles dans `services/board-service/src/main/java/**` (squelette, corps `throw new UnsupportedOperationException("BackCodeur")`) | BackTesteur crée ; BackCodeur implémente | aucune signature publique changée sans l'écrire dans le rapport |
| Reste de `services/board-service/src/main/**`, `services/board-service/pom.xml` (ajout de dépendances seulement, dont OWASP Java HTML Sanitizer) | BackCodeur | seuils JaCoCo, Surefire, Failsafe et profil `compat` intouchables |
| `backend/tests/**`, `backend/phpunit.dist.xml`, `backend/.env.test` | BackTesteur uniquement | **non protégés par le hook** : BackReviewer contrôle à la main |
| `backend/src/**` (endpoint de miniature seulement) | BackCodeur | aucune migration Doctrine attendue en T2 ; si besoin, BackAli décide (R1, R10) |
| `docker-compose*.yml`, `docker/mariadb/**`, `frontend/nginx.conf` (et le fichier monté du lot N2), `.env.example`, `.github/**` | Manuel | |
| `frontend/e2e/board-*.spec.ts`, `frontend/e2e/support/**` | FrontTesteur | aucun fichier de `frontend/src/**` modifié (spec §12), **sauf la dérogation D-T2-F1** ci-dessous |
| `frontend/src/app/pages/board/board.component.ts`, `frontend/src/app/pages/board/card-modal.component.ts` | FrontCodeur (commit `ac469a7` seulement) | **dérogation D-T2-F1** (Paul, 03/12/2026) |
| `docs/contracts/**`, `docs/architecture/**` | BackAli | |
| `docs/specs/**` (dont `traceability.md`) | Paul | |
| `docs/reviews/**` | BackReviewer (revues), BackAli (recette, répétition), Paul (validation) | |

**Dérogation D-T2-F1 (acceptée, 03/12/2026)** — détail et motifs : [`docs/reviews/2026-12-03-board-t2-livraison-paul.md`](../reviews/2026-12-03-board-t2-livraison-paul.md) §2.
- Portée : le seul commit `ac469a7`, qui corrige deux défauts du front prouvés par les e2e (rouges sur `a7362c2` seul, dans les trois configurations) : SC-ARCHIVE-005 (cartes d'une liste restaurée non rechargées) et SC-CARD-028 (fiche d'une carte d'un autre tableau ouverte). Aucune route, aucun corps, aucune page de `pages.md` ne change : le §12 de la spec reste vrai pour le contrat.
- Toute autre modification de `frontend/src/**` dans le circuit T2 demande une nouvelle dérogation écrite par Paul.
- **Conditions** : (1) l'image `web` de la mini-répétition de T1, de la répétition RB0–RB9 et de la bascule de T2 est construite depuis un commit qui **contient `ac469a7`** (contrôle : `git merge-base --is-ancestor ac469a7 <commit de l'image>`, consigné dans le compte rendu) ; (2) les tests de M2 de la revue FrontReviewer (FrontTesteur, nouveau commit de test) sont verts en CI avant que les lignes front de SC-ARCHIVE-005 et SC-CARD-028 passent à `validé`.

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env`. Aucun secret réel dans le dépôt, les tests, les journaux ou les rapports.
- **Ne jamais interroger ni modifier la base `taskora` de la stack de travail, ni aucune stack `taskora-e2e`.** Tests : Testcontainers ou stacks dédiées (`-p taskora-ci-board`, `-p taskora-rehearsal`), données synthétiques `@exemple.test`, puis `down -v`.
- **`board-facts.sql` (P7)** : seul Manuel l'exécute, et seulement après l'**accord explicite de l'utilisateur, demandé et obtenu au moment même de la lancer**. Un accord antérieur, général ou transmis par un autre agent ne vaut pas. Aucun agent de ce circuit ne la lance de lui-même. Le fil principal pose la question à l'utilisateur quand P4 est atteinte.
- board-service n'exécute **aucun DDL** sur `taskora` (B-ADR-1). Aucun `doctrine:migrations:diff` (R10).
- Aucun appel réseau dans une transaction (B-ADR-4 §5). La miniature (SC-CARD-037) est demandée **avant** l'ouverture de la transaction.
- Pas de push, pas de merge, pas d'action en exploitation sans accord de l'utilisateur.

### 1.3 Faits et décisions qui priment sur la spec
1. **Positions** (R7, B-ADR-4 §2) : après la bascule de T2, board-service est le **seul** écrivain de positions de cartes. Il verrouille `board_list` par ids croissants (`FOR UPDATE`), dans l'ordre global `board` → `board_member` → `board_list` → `card`. Création et réordonnancement de listes : verrou sur la ligne `board`. Reprise sur 1213, 1205 et 1020, au plus 3 fois.
2. **Règles de position de Symfony reproduites** (FA8) :
   - création de liste = `max(toutes les listes, archivées et corbeille comprises) + 1` ;
   - restauration de liste = `max(listes ouvertes) + 1` ;
   - carte archivée ou dans la corbeille : position −1, sauf les cartes d'une liste dans la corbeille, qui gardent la leur (V2).
3. **Numérotation** (R6, FA7) : même requête `LAST_INSERT_ID(card_seq + 1)`, dans la transaction de création. Un numéro n'est jamais réutilisé.
4. **Ordres** (R8) : listes et cartes `position, id` ; corbeille et archives : ordre de Symfony constaté par le miroir. Si le miroir contredit le contrat sur des données sans égalité, le miroir a raison et BackAli corrige le contrat (comme au §13 de l'ordre T0–T1).
5. **E31 (B-ADR-11 §2)** : `card.due_date` est lue et écrite en UTC et exposée `…+00:00`. Les filtres `due` comparent à `now` en UTC. Toutes les autres dates sont en heure murale de Paris (`LegacyClock`).
6. **Corrigés** dans board-service :
   - E8 : `dueDate` invalide → 400 `Date invalide.`, sans modification ;
   - E12 : identifiant non numérique → 404 `Ressource introuvable.` ;
   - E22 : types texte, `ids` non tableau, couleur de plus de 20 caractères ;
   - E23 : booléens JSON exigés (`completed`…) ;
   - E27 : liste d'un autre tableau ou inaccessible → 404 ;
   - E28 : assignation d'un utilisateur inexistant ≡ non membre → 400 `Cet utilisateur n'est pas membre du tableau.` ;
   - E32 : `card_due` seulement si la date change ;
   - U13 : un corps JSON qui n'est pas un objet → 400 `JSON invalide.`
7. **Conservé** : E29 (réordonnancement partiel ou avec doublons : première occurrence, tri `position, id`) et E7 (archivage ou restauration répétés → 200 sans changement).
8. **E1 avec U8-a** : un non-membre reçoit 404 des deux côtés. Le miroir **compare** ces cas, ils ne sont pas exclus. L'attendu « 403 » de SC-LIST-008, SC-CARD-030, SC-ACTIVITY-007 et SC-TRASH-009 devient 404 (spec §5.5).
9. **Notifications** : `card_assigned`, `card_moved`, `card_due` composées par board-service, livrées par l'outbox à `POST /internal/notifications`. Jamais l'acteur. Un déplacement dans la même liste ne notifie pas.
10. **Nettoyage HTML (B-ADR-7)** : OWASP Java HTML Sanitizer, politique dérivée de `app.rich_text`, version épinglée par BackAli à l'étape 0. L'équivalence se prouve par comparaison d'arbres sur le corpus partagé (SC-CARD-041).
11. **Lectures** : nombre constant de requêtes SQL (B-ADR-8). BackAli fixe les bornes de `GET /api/lists/{id}/cards`, `GET /api/boards/{id}/cards`, `GET /api/cards/{id}` et `GET /api/cards/{id}/activity` dans le contrat. Volume de mesure : F1 (300 listes, 9 000 cartes par tableau, 501 cartes par liste, 48 activités par carte).
12. **Seuil de commutation** : A7 reste à **≤ 2,0 s sans réponse, 0 × 5xx** (U16) tant que le lot N2 n'est pas livré. Avec le rechargement, la cible est **0 × 5xx et ≤ 5 sondes sans réponse (0,5 s)**. **Figé par Paul le 10/12/2026** : **0 × 5xx et ≤ 5 sondes sans réponse par route** (10 requêtes/s) à chaque commutation par `taskora-upstream set`. Mesure (§6.2 point 5, [répétition du 10/12](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) §3) : 10 commutations, 0 × 5xx et 0 sonde sans réponse sur `/api/boards`, `/api/me`, `/api/health` et `GET /api/lists/{id}/cards`. A7 (≤ 2,0 s) ne vaut plus que pour une recréation de `web`.

### 1.4 Divergences voulues de T2 (exclues du miroir, constante `INTENTIONAL_DIVERGENCES`)
Une entrée par cas, avec sa référence en commentaire. Celles de T1 restent en place, plus les suivantes :
- U13 (corps non objet) et E12 (identifiant non numérique) sur les routes T2 ;
- E22 : `title`, `description`, `color`, `cover`, `ids` ;
- E23 : `completed` ;
- E8 : `dueDate` invalide ;
- E27 : déplacement vers la liste d'un autre tableau ;
- E28 : assignation d'un utilisateur inexistant ;
- E31 : valeur de `dueDate` relue, et filtres `due=overdue|day|week|month` ;
- E32 : même échéance renvoyée.

**Aucune autre exclusion** sans décision consignée dans `decisions.md`.

Divergences voulues **hors miroir** : le miroir ne les joue pas, elles n'entrent donc pas dans `INTENTIONAL_DIVERGENCES` et la liste ci-dessus reste inchangée. Dans ces cas, Tomcat répond 400 avant l'application, là où Symfony répond 200 :
- U19 (P-T2-1, m3) : chaîne de requête indécodable ;
- U22 (P-T2-1, m10, 04/12/2026) : crochets non encodés, ou ligne de requête de plus de 7,8 Ko environ.

`GET /api/boards/{id}/cards?lists=` (vide) : signalé à BackAli le 03/12/2026 (mineur 1 de la revue FrontReviewer). À la lecture du code, Symfony et board-service répondent tous deux `{}` (aucun écart) ; à confirmer par le miroir en CI. Tant que ce n'est pas confirmé, **aucune** entrée n'est ajoutée ici. Détail : [livraison §4](../reviews/2026-12-03-board-t2-livraison-paul.md).
**Constat du 04/12/2026 ([livraison §8.4](../reviews/2026-12-03-board-t2-livraison-paul.md))** : en CI (run `47169124040`), `CardFilterCompatTest#boardEndpointParity` compare `?lists=` (vide) et `lists` absent sur les deux amonts par égalité de `JsonNode` (passe 1 verte, 0 ignoré), et l'e2e SC-LIST-006 exige `toEqual({})` sur Symfony (C0, C1) et sur board-service (C2). Aucun écart : rien à ajouter ici. Le cas « ids tous étrangers » n'est **pas** comparé par le miroir (board-service seul, taille nulle) : point laissé à BackAli (§4.3, demande 1), sans effet sur cette liste.

## 2. Étape 0 — BackAli (avant l'étape 1)
1. **Contrat T2** dans `docs/contracts/openapi/board-service.yaml` :
   - toutes les routes de la ligne T2 de board-migration.md §5.1 ;
   - messages exacts des corrections du §1.3 ;
   - `x-scenarios` par opération ;
   - bornes de requêtes SQL (§1.3, point 11) ;
   - publication annoncée à FrontPierre pour l'étape 5.
2. **B-ADR-7 figé** : version épinglée (vérifiée sur Maven Central), politique et liste des écarts de sérialisation tolérés. **Limite de 200 000 caractères** de la description (SC-CARD-041, « à figer ») : relever le comportement exact de Symfony par un test miroir, puis l'écrire dans le contrat.
3. **Demandes CI** (`docs/ci/requests/backend.md`) :
   - passes T2 de `board-compat` (§6.1) ;
   - rappel de la demande `frontend-e2e-board` (`docs/ci/requests/frontend.md`, avec FrontPierre) ;
   - analyse Sonar sur les poussées vers `main`, si l'utilisateur la retient (déclaration « T1 prête », §2.1).
4. **Liste des commits de tests autorisés** pour le BackReviewer (§7) : ceux de l'étape 1, plus l'adaptation de `NginxClaimListenerStaticTest` du lot N2 (§6.2). Cette adaptation est autorisée pour **durcir** le test, jamais pour l'affaiblir.

## 3. Étape 1 — BackTesteur (Java, tests rouges, commit `test(board): tranche T2`)

Nommage : `@DisplayName("SC-… — …")`. Toute réponse d'API est validée contre `board-service.yaml` (`OpenApiValidationFilter`). Les IT de concurrence portent `@Tag("concurrency")` et le miroir `@Tag("compat")`. Fixture `board-reference.sql` **étendue** (sans modifier ce qu'utilisent les tests de T1) :
- listes ouvertes, archivées et dans la corbeille ;
- 75 cartes dont 10 positions en doublon (SC-LIST-014) ;
- cartes archivées et dans la corbeille, dont celles d'une liste dans la corbeille ;
- tableau importé avec `idShort` manquant (SC-CARD-032) ;
- échéances écrites par Symfony, l'hiver et l'été ;
- pièces jointes, dont une couverture avec miniature, une image sans miniature et un fichier de commentaire ;
- historique avec un acteur externe (Trello) et un acteur supprimé ;
- combinaisons de filtres de SC-CARD-023 à 025.

| Scénario(s) | Classe(s) proposée(s) | Type | Points obligatoires |
|---|---|---|---|
| SC-LIST-001, 002, 012 | `CreateListIT`, `UpdateListIT`, `ListConcurrencyIT` | API, concurrence | position = max(toutes) + 1 ; réponse exacte ; renommage et couleur ; E22 (`color` 12, > 20 caractères) ; 10 créations parallèles → positions distinctes |
| SC-LIST-003, 011 | `ReorderListsIT`, `ListReorderTest` | unitaire, API, concurrence | ordre persistant ; `ids` non tableau → 400 (E22) ; `[A,A,C]` → première occurrence (E29) ; ids inconnus ou d'un autre tableau ignorés ; 2 réordonnancements simultanés → l'un des deux ordres, complet |
| SC-LIST-005, 006, 014 | `ListCardsPageIT`, `CardsQueryCountIT` | API, intégration | pagination par 30 sans doublon ni trou (positions en doublon) ; chargement groupé limité à 20 listes, sans donnée d'un autre tableau (IDOR) ; nombre de requêtes identique pour 1 et 9 000 cartes |
| SC-LIST-007, 013 | `TrashedListIT`, `ListArchiveVsMoveConcurrencyIT` | API, concurrence | 404 partout pour une liste ou un tableau dans la corbeille ; archivage ou corbeille contre déplacement : V1 et V7 verts sur 100 exécutions |
| SC-LIST-008, SC-CARD-030, SC-ACTIVITY-007, SC-TRASH-009 (surchargés E1) | `AccessMatrixIT` (étendu aux opérations T2) | sécurité | matrice générée depuis le contrat : opération T2 × {owner, admin, member, non-membre, anonyme} × {ressource d'Alice, id inexistant} ; non-membre ≡ inexistant (statut, corps, en-têtes) ; 0 écriture, 0 message d'outbox |
| SC-CARD-001, 002, 003, 032 | `CreateCardIT`, `CardNumberingConcurrencyIT`, `CardNumberingCompatTest` (`compat`) | API, concurrence, compatibilité | numéro et position exacts ; 50 créations parallèles, board-service **et** Symfony sur la même base → numéros consécutifs, 0 × 500 ; tableau importé → 250 ; numéro jamais réutilisé après purge simulée ; V3 |
| SC-CARD-004, 039 | `GetCardIT`, `CardDetailCompatTest` (`compat`) | API, compatibilité | corps identiques sur les deux amonts (`attachments[]` avec `commentId`, `attachmentCount`, `coverImage`, `commentCount`, `checklistTotal/Done`, `customValues`) ; pièce jointe ajoutée par Symfony visible à la requête suivante |
| SC-CARD-005, 041 | `UpdateCardIT`, `HtmlSanitizerCorpusTest`, `HtmlSanitizerCompatTest` (`compat`) | unitaire, API, sécurité, compatibilité | corpus partagé (vecteurs XSS de SC-COMMENT-005, sorties Tiptap, Markdown hérité) : 0 différence d'arbre avec Symfony ; aucun `on*`, `javascript:`, `url(`, `iframe`, `svg` ; `rel` et `target` forcés ; `<p></p>` → `null` ; limite de 200 000 caractères selon le contrat |
| SC-CARD-006, 007, 008, 033, 034, 035 | `MoveCardIT`, `PositionShiftTest`, `PositionConcurrencyIT`, `CrossMoveDeadlockIT`, `ConcurrentRestoreIT` | unitaire, API, concurrence | positions contiguës après chaque opération ; 2 `UPDATE` groupés ; 100 opérations mixtes × 20 répétitions → V1 et V2 verts, 0 × 5xx ; déplacements croisés A↔B × 50 → 200 partout ; restaurations simultanées → positions 4 et 5 ; métrique `board_tx_retry_exhausted_total` à 0 |
| SC-CARD-036 | `MoveCardAccessIT` | sécurité, API | E27 : L2 (autre tableau) et L3 (archivée, autre tableau) → 404 `Ressource introuvable.` ; L4 (archivée, même tableau) → 400 inchangé ; aucune écriture |
| SC-CARD-009, SC-BOARD-033 (course réelle) | `AssignMemberIT`, `RemoveVsAssignConcurrencyIT` (rejoué avec la vraie assignation) | API, concurrence | bascule assigner/désassigner ; E28 ; `LOCK IN SHARE MODE` contre retrait exclusif → V5 vert sur 100 exécutions ; l'assignation simulée en SQL de T1 est **remplacée** par l'appel réel, dans un **nouveau** test (l'ancien n'est pas modifié) |
| SC-CARD-010 | `CardLabelsIT` | API, sécurité | étiquette d'un autre tableau refusée (IDOR) ; V6 |
| SC-CARD-013, 014, 015, 016, 017, 042 | `CardDueDateIT`, `DueDateUtcTest`, `CardFieldsIT`, `DueDateCompatTest` (`compat`, divergence E31 citée) | unitaire, API, compatibilité | `2026-12-01T16:00:00.000Z` → `…T16:00:00+00:00` ; échéance écrite par Symfony relue comme UTC ; heure d'été ; `dueDate:null` → `due_removed` ; date invalide → 400 sans modification (E8) ; `completed:"false"` → 400 (E23) ; activités exactes |
| SC-CARD-018, 037 | `CoverImageIT` (WireMock `/internal/attachments/{id}/thumbnail`) | intégration, API, sécurité | appel **avant** la transaction ; `coverImage` = miniature ; Symfony indisponible ou en échec → l'original, 200 ; pièce jointe d'une autre carte ou non image → 400, aucun appel ; couleur effacée ; activité `cover_set` |
| SC-CARD-023, 024, 025, 040 | `CardFilterIT`, `CardFilterSpecTest`, `CardFilterCompatTest` (`compat`), `FilterInjectionIT` | unitaire, intégration, compatibilité, sécurité | oracle calculé en mémoire ; mêmes cartes, ordre, `total`, `hasMore` sur les deux amonts, hors E31 ; `%`, `_`, `#12`, e-mail d'assigné, valeur JSON, accents (collation SQL) ; `q` de 100 caractères ; injection sans effet |
| SC-CARD-031 | `ErrorFormatIT` (étendu) | API | `abc`, `0`, `-1`, `99999999999` sur chaque route T2 → 404 `Ressource introuvable.` ; jamais de 500 |
| SC-CARD-038 | `CardNotificationOutboxIT` | intégration | destinataires et textes exacts de cards.md ; jamais l'acteur ; déplacement dans la même liste → rien ; même échéance → rien (E32) ; requête en erreur → aucun message ; Symfony indisponible → livraison différée |
| SC-CARD-043 | `JsonTypesIT` | API (paramétré) | tous les cas du scénario → 400 avec le message du champ, aucune écriture partielle, **jamais de 5xx** |
| SC-ARCHIVE-001 à 006 | `ArchiveCardIT`, `ArchiveListIT`, `ArchivedSearchIT` | unitaire, API, intégration | positions (−1, puis bas de liste à la restauration) ; E7 ; une carte archivée ne se déplace pas (400) ; liste archivée et ses cartes ; recherche dans les archives |
| SC-TRASH-001 à 004 | `TrashCardIT`, `TrashListIT` | unitaire, API | 404 après la mise à la corbeille ; cascade de la liste ; restauration (position, erreurs) ; `deletedBy`, `purgeAt` (Paris + 30 j) |
| SC-ACTIVITY-001 à 004, 008 | `ActivityDiffTest`, `CardActivityIT`, `MixedActivityCompatTest` (`compat`) | unitaire, intégration, API, compatibilité | aucune entrée si la valeur est identique ; couverture : entrées exclusives ; curseur `before` sur des entrées des deux backends dans la même seconde : sans doublon ni trou ; acteur externe et acteur supprimé ; `data` identique octet par octet (R5) |
| SC-BOARD-022 (T2) | `RoutingCompatTest` (nouvelles méthodes `#t2Routes`, `#t2NeighboursStaySymfony`) | compatibilité | routes T2 → amont attendu (marqueur) ; `/api/cards/{id}/attachments`, `/api/attachments/**`, `/api/boards/{id}/trello-files/**` toujours sur Symfony ; T1 inchangée |
| SC-BOARD-023 (T2) | `CrossWritesCompatTest` (nouvelles méthodes) | compatibilité | carte créée par board-service puis pièce jointe ajoutée par Symfony → compteurs et historique visibles des deux côtés ; tableau importé par Symfony → cartes éditables par board-service ; `verify` vert avant et après |
| `MirrorScopeTest` | (étendu) | compatibilité | chaque opération T2 du contrat est couverte par le miroir ou listée au §1.4 |
| Non-régression (spec §9.4) | suites existantes | — | SC-IDENT-005, SC-ATTACH-001, 011 à 014 (pièces jointes de Symfony sur des cartes gérées par board-service), SC-NOTIF-001, SC-PUSH-005, SC-IMPORT-001, 002 : verts sans modification |

Sortie attendue : `./mvnw -B -ntp -pl board-service -am verify` **compile** et échoue sur les seuls tests de T2. Les tests de T1 restent verts. Rapport : classes, nombre de tests par scénario, commit de référence `<sha-test-board-t2>`.

## 4. Étape 2 — BackCodeur (commit `feat(board): tranche T2`)
Implémenter jusqu'au vert, **sans toucher aux tests**. Contraintes :
1. B-ADR-4 :
   - ordre de verrouillage global ;
   - décalages par `UPDATE` groupés ;
   - reprise du cas d'utilisation entier ;
   - aucun appel réseau en transaction ; la miniature est demandée avant, avec un délai court et un repli sur l'original.
2. B-ADR-8 : lectures JDBC groupées, bornes du contrat, aucun cache (R9).
3. B-ADR-7 : politique de nettoyage HTML ; B-ADR-11 : `due_date` en UTC, le reste via `LegacyClock`.
4. Historique écrit **dans la même transaction** que la modification. Encodage JSON de PHP (R5).
5. Outbox : `card_assigned`, `card_moved`, `card_due` en `NotificationRequested` ; événements de domaine en `HELD`.
6. Politique d'accès **avant** l'analyse du corps sur chaque route T2.
7. **Flyway** : toute nouvelle migration du schéma `board` est signalée dans le rapport. Elle ne peut être déployée qu'**après m2** (P2).
- Vert attendu : `verify` complet (hors `compat`), `-Pquality` à 0 violation, `rewrite:dryRun` vide. Rapport : écarts, tests jugés faux (sans les modifier), versions ajoutées.

## 5. Backend Symfony (miniature interne)
### 5.1 BackTesteur (PHPUnit, rouges, commit `test(backend): miniature interne (T2)`)
`tests/Controller/InternalThumbnailTest.php` (SC-CARD-037), contrat `symfony.internal.yaml` :
- secret `INTERNAL_SECRET_BOARD_TO_SYMFONY` seul (U12) ; autres secrets ou secret vide → 401 ;
- image sans miniature → `thumbKey` créé ; miniature existante → même clé, sans nouvelle génération ;
- non image ou pièce jointe inexistante → `null` ou 404 selon le contrat ;
- échec du stockage → réponse du contrat, jamais de trace.

La suite existante reste verte. `BoardAccess404Test` couvre déjà les routes T2 servies par Symfony (U8-a).
### 5.2 BackCodeur-sur-Symfony (commit `feat(backend): miniature interne (T2)`)
`InternalThumbnailController`, qui réutilise `Uploads::thumbnailFor` et `InternalCaller`. Aucune migration, aucun `diff`.

## 6. Manuel
### 6.1 CI de T2 (dès le commit de l'étape 1)
1. `board-compat` :
   - passe 1 : toutes les classes `compat` ;
   - passe 2 : T1 et T2 → `board:8080` ;
   - passe 3 : retour de **T2 seule** → `api:80` (T1 reste sur board) ;
   - identity non redémarré, comme pour U14 ;
   - la combinaison « T1 sur Symfony, T2 sur board » n'est pas jouée (§9, règle LIFO).
2. **`frontend-e2e-board`**, requis par `ci-gate`. Matrice des amonts, vérifiée par le marqueur :
   - C0 = T1 `api:80`, T2 `api:80` ;
   - C1 = T1 `board:8080`, T2 `api:80` (exploitation après la bascule de T1) ;
   - C2 = T1 `board:8080`, T2 `board:8080`.
   
   `--grep @board` : toutes les suites `@board` (T1 et T2) sur les trois configurations. **Prérequis de la validation de T2** : les lignes e2e ne passent à `validé` qu'une fois verts en CI.
3. Analyse Sonar sur les poussées vers `main` : seulement si l'utilisateur la retient (§2, point 3).
### 6.2 Lot N2 + m1 : rechargement de nginx sans recréation (après les 48 h de T1, avant la répétition de T2)
1. Configuration d'amont dans un **fichier monté**, persistant. Commutation = écriture du fichier, puis `nginx -t`, puis `nginx -s reload`.
2. **Garde contre le retour silencieux à l'ancien amont** après un redémarrage de `web` : au démarrage, la valeur effective vient du fichier persistant. Un contrôle par le marqueur suit chaque commutation et chaque redémarrage.
3. m1 sur l'écoute 8088 : `limit_except POST` (ou 404 sur les autres méthodes) ; `proxy_pass $claim_upstream/internal/invitations/claim;` ; texte de §14.1 A1 aligné.
4. `NginxClaimListenerStaticTest` adapté par BackTesteur **avant** le code. Commit de test autorisé (§2, point 4), qui durcit le test.
5. **Mesure** de la coupure sur 5 commutations au moins (sondes à 10 requêtes/s sur `/api/boards`, `/api/me`, `/api/health`), puis proposition du seuil (§1.3, point 12) à Paul.
6. Procédures de board-migration.md §5.2 et §6 mises à jour (BackAli). Mini-répétition de T1 : RB2, RB4, RB7, RB8 avec le nouveau mécanisme, dans la stack de la répétition de T2 (P3).
7. Le déploiement en exploitation recrée `web` une fois : annoncé, hors fenêtre de bascule (P6).
### 6.3 Mesure `board-facts.sql` n° 2 (P7)
Voir §1.2. Une fois P4 atteinte, le fil principal demande à l'utilisateur son accord **au moment de lancer**. Sans cet accord explicite, rien n'est lancé.

## 7. Étape 3 — BackReviewer (rapport `docs/reviews/<date>-board-t2.md`)
1. **Intégrité des tests** :
   - `git diff <sha-test-board-t2>..HEAD -- services/board-service/src/test` vide, sauf les commits autorisés (§2, point 4) ;
   - même contrôle sur `backend/tests` et `backend/phpunit.dist.xml` ;
   - **aucun test de T1 modifié** ;
   - aucun `@Disabled`, `assumeTrue`, tag exclu, seuil abaissé, ni exclusion JaCoCo ou Sonar ajoutée.
2. Outils : `verify`, `-Pquality` (après `clean`), `rewrite:dryRun`, Sonar, Trivy de l'image.
3. Contrôles ciblés :
   - ordre de verrouillage et reprise (B-ADR-4) ;
   - aucun appel réseau en transaction (miniature) ;
   - politique d'accès avant le corps sur chaque route T2 ;
   - `UPDATE` partiels ;
   - historique dans la même transaction ;
   - encodage JSON de PHP ;
   - nettoyage HTML conforme à B-ADR-7 ;
   - `due_date` en UTC, le reste en heure de Paris ;
   - SQL des filtres paramétré (seuls des noms validés `[a-z_]+` concaténés) ;
   - `INTENTIONAL_DIVERGENCES` égal au §1.4 exactement ;
   - aucun DDL ;
   - journaux sans e-mail en `INFO`, ni titre, ni description.
4. Classement bloquant / majeur / mineur ; tout bloquant renvoie à BackCodeur (3 boucles au plus).

## 8. Frontend — e2e `@board` de T2 et de SC-BOARD-023 (FrontPierre → FrontTesteur, puis FrontReviewer)
Aucune page n'est modifiée (spec §12). Fichiers `frontend/e2e/board-*.spec.ts`, étiquette `@board`, paramétrés par les configurations C0, C1 et C2 (§6.1). Chaque test vérifie **l'amont** des requêtes qu'il déclenche, par le marqueur `X-Taskora-Backend`.

**Minimum obligatoire** : tous les scénarios critiques de T2 qui ont un volet [front] :
- SC-LIST-001, 003, 005, 006 ;
- SC-CARD-001, 004, 006, 007, 009, 013, 023, 024, 042 ;
- SC-ARCHIVE-001, 003, 005 ;
- SC-TRASH-001, 002, 003 ;
- SC-ACTIVITY-003.

S'y ajoutent les importants qui ont un volet [front] (SC-LIST-002, 009 ; SC-CARD-005, 010, 015, 018/037, 025, 026, 028 ; SC-ARCHIVE-006 ; SC-TRASH-004 ; SC-ACTIVITY-005) et le composant `rich-view` sur les sorties de board-service (SC-CARD-041). La liste exacte est fixée par FrontPierre et confirmée dans la matrice.

**SC-BOARD-023 — e2e « accueil → tableau → carte » sur amonts mixtes** (fichier proposé : `frontend/e2e/board-cross-writes.spec.ts`) :
1. **C1** (T1 sur board, T2 sur Symfony) :
   - Alice crée un tableau depuis l'accueil (`POST /api/boards` → `board`) et l'ouvre (`GET /api/boards/{id}` → `board`) ;
   - elle crée une carte dans une liste par défaut (`POST /api/lists/{id}/cards` → `api`) : la carte porte le numéro **1** ;
   - après rechargement, l'accueil (board) affiche les compteurs à jour (1 carte), sans donnée périmée.
2. **C2** (T1 et T2 sur board) :
   - même parcours : la carte est créée par board-service (numéro 1) ;
   - un fichier est joint à la carte par Symfony (`/api/cards/{id}/attachments` → `api`) ;
   - la fiche (board) affiche aussitôt la pièce jointe et `attachmentCount`, et l'historique contient l'entrée `attachment` écrite par Symfony (SC-ACTIVITY-008).
3. **C0** (tout sur Symfony, « dans l'autre sens après un retour arrière ») : les tableaux et cartes créés en C1 et C2 sont lisibles et modifiables ; une nouvelle carte reçoit le numéro suivant, sans collision.
4. L'import Trello (service externe) n'est **pas** joué en e2e. Il est couvert par `CrossWritesCompatTest` avec une fixture.

   HYPOTHÈSE : les étapes 1 à 3 s'enchaînent dans une seule stack, en commutant la configuration entre elles (pas une stack par configuration). Si la CI ne le permet pas, FrontPierre propose avec Manuel une variante en trois jobs, avec des données préparées par l'API.
5. Acceptation : verts sur C0, C1 et C2, en local **et en CI**. La ligne e2e de SC-BOARD-023 passe alors à `validé`, et le scénario n'est plus partiel.
   **Atteint le 04/12/2026** : C1, C2 puis C0 verts en CI (PR #19, run `47169124040`, 59/59 par configuration, 0 ignoré). SC-BOARD-023 `validé`, plus partiel ([livraison §8](../reviews/2026-12-03-board-t2-livraison-paul.md)).

## 9. Répétitions (stack neuve `-p taskora-rehearsal`, mécanisme de rechargement du lot N2)
Procédure : board-migration.md §7, adaptée à T2 par BackAli. Données synthétiques via l'API, jamais `taskora` ni `taskora-e2e`. Compte rendu chiffré `docs/reviews/<date>-board-t2-rollback-rehearsal.md` (BackAli, Manuel).

**Image `web` (D-T2-F1)** : la stack de répétition est construite depuis un commit qui contient `ac469a7` ; le compte rendu cite ce commit et le résultat de `git merge-base --is-ancestor ac469a7 <commit>`. Sans lui, SC-ARCHIVE-005 et SC-CARD-028 échouent en e2e (défauts du front, pas de board-service).

**e2e `@board` pendant la répétition (décision Paul, 03/12/2026, [livraison §3](../reviews/2026-12-03-board-t2-livraison-paul.md))** — séquence C1 → C2 → C1 → C2, **jamais C0** (T1 reste sur board ; un retour de T1 n'est pas dans le périmètre de cette répétition) :
- `E2E_BOARD_CONFIG` vaut la configuration **réelle** de la phase (C1 en RB0–RB1 et RB5–RB6, C2 en RB3 et RB7) ; une valeur fausse fait échouer les contrôles d'amont, ce qui est voulu ;
- **SC-BOARD-023 est joué tel quel** dans chaque passage : branche « écriture » en C1 et en C2. Sa branche C0 (relecture après un retour complet) n'a pas de configuration en répétition : elle n'est **pas jouée** ici, et sa preuve reste celle de la CI (`frontend-e2e-board`, C1 → C2 → C0) ;
- `E2E_BOARD_STATE_DIR` : un dossier **distinct par passage**, hors `reports/` (un passage C1 efface toutes les entrées du fichier d'état, un passage C2 efface celles de C2) ; dossiers supprimés en RB9 (ils contiennent les mots de passe aléatoires des comptes synthétiques) ;
- attendu par passage : 59 tests `@board` exécutés, 0 échec, 0 ignoré ;
- **Précision du 11/12/2026 (Paul, après l'arrêt de la répétition du 11/12 en RB3)** : la suite `@board` à `8ec276d` compte **73** tests (T3 et T4 ajoutés). Deux d'entre eux, **SC-CARD-051** (`e2e/board-t3-rollback.spec.ts`) et **SC-COMMENT-020** (`e2e/board-t4-rollback.spec.ts`), exigent dans un même dossier d'état le cycle **C1 → C4 → C3 → C2 → C0** (D-F-T4-2, `support/t3-rollback.ts`, `support/t4-rollback.ts`). Ce cycle n'existe qu'en CI (`frontend-e2e-board`, saut C1 → C4). Une répétition, avec un dossier par passage et sans C4 ni C3 avant C2, ne peut pas les jouer : ils lèvent une erreur de séquence, sans défaut de board-service (RB3 du 11/12 : 71 verts, 2 erreurs de séquence). **Décision** : comme pour la branche C0 de SC-BOARD-023 ci-dessus, ces deux tests sont **exclus des passages de répétition autres que C1** (`--grep @board --grep-invert "SC-CARD-051|SC-COMMENT-020"`). Attendu : **73 en C1 ; 71 en C2, C3 et C4**, 0 échec, 0 erreur, 0 ignoré. Leur preuve reste la CI (C1 → C4 → C3 → C2 → C0, 73/73). Les tests ne sont pas modifiés ;
- la relecture par Symfony des écritures de SC-BOARD-023 faites en C2 (RB3) est faite en **RB5** par la procédure de BackAli, à partir du fichier d'état du passage RB3 : tableau et carte lisibles via Symfony, `attachmentCount` = 1, carte suivante numérotée 2, positions contiguës.

**Règle de retour arrière LIFO [Paul]** : T2 revient sur Symfony **avant** T1. La configuration « T1 sur Symfony, T2 sur board » n'est ni répétée ni autorisée en exploitation. Un retour arrière de T1 alors que T2 est basculée commence donc par celui de T2.

0. **Mini-répétition de T1** (P3) : RB2, RB4, RB7, RB8 avec le rechargement. Attendus de T1, seuil du §1.3 (point 12).
1. **RB0** : stack neuve, jeu de référence étendu (§3), T1 déjà sur board (configuration C1).
2. **RB1** : `verify=baseline`.
3. **RB2** : bascule de T2 par rechargement. Attendus :
   - routage conforme (T1 et T2 → board, voisins → Symfony) ;
   - coupure au seuil du §1.3 (point 12), 0 × 5xx ;
   - identity : mêmes `Id` et `StartedAt`.
   
   **Charge d'écriture pendant la commutation** : opérations de positions concurrentes (création, déplacement, archivage, corbeille) en continu sur deux listes, puis `verify=check` : **V1 et V2 = 0**. Raison : au moment de la commutation, des requêtes déjà parties vers Symfony (sans verrou) se terminent pendant que board-service écrit déjà.

   **Charge d'écriture : précision du 10/12/2026 (BackAli, après l'échec de RB2 du 10/12, [compte rendu](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) §4.1).** La charge du 10/12 (4 écrivains sans pause, ≈ 450 op/s) a saturé Symfony avant la commutation (70 × 500 par interblocage 1213) : son V1 = 2 est **non concluant** (lecture du code : les doublons naissent de la lecture non verrouillante des positions par Symfony, pas de board-service). La charge suivante la remplace pour RB2, RB4 et RB7 ; les attendus et la règle d'arrêt ci-dessus sont inchangés.
   - *Référence d'usage* : 334 requêtes / 24 h côté `web`, toutes routes (≈ 0,004 req/s) ; 6 comptes réels (vérification d'identity du 07/12/2026). **Hypothèse** de pointe : 3 personnes actives en même temps, une écriture toutes les 5 s chacune, soit 0,6 écriture/s, rarement sur la même liste.
   - *Listes* : **deux listes neuves par phase** (RB2 : L2a, L2b ; RB4 : L4a, L4b ; RB7 : L7a, L7b), dans un tableau de charge dédié, créées par l'API juste avant la phase et remplies de 20 cartes chacune par **un seul** client séquentiel ; contrôle positionnel (ci-dessous) à 0 écart avant de lancer la charge. Une liste n'est jamais réutilisée d'une phase à l'autre.
   - *Écrivains* : **4** (2 par liste), chacun à **cadence fixe de 2 op/s** (une opération toutes les 500 ms, attente = 500 ms − durée de la requête, plus un décalage aléatoire de 0 à 100 ms), soit **8 op/s au total, 4 op/s par liste**. Un écrivain attend la réponse avant l'opération suivante.
   - *Mélange, tiré au hasard à chaque pas* : création en bas de la liste 30 % ; déplacement dans la même liste vers une position aléatoire 30 % ; déplacement vers l'autre liste de la phase (position aléatoire) 10 % ; archivage puis restauration de la même carte 15 % ; mise à la corbeille puis restauration 15 % (chaque paire compte pour 2 opérations, la seconde au pas suivant). La carte visée est tirée parmi les cartes ouvertes connues de l'écrivain ; un 400 ou 404 fonctionnel dû à l'autre écrivain est compté, pas rejoué.
   - *Durée* : **20 s avant** la commande `taskora-upstream set`, **20 s après** sa fin (≈ 320 opérations par phase).
   - *Journal du script, par opération* : horodatage de début et de fin (ms, UTC), route, liste, statut HTTP, amont servant (marqueur de routage). Bilan : nombre d'écritures servies par Symfony qui se terminent **après** le début de la première écriture servie par board-service sur la même liste (chevauchement observé) ; informatif.
   - *Critères* : (1) **0 × 5xx sur la charge** ; un 5xx avant la commutation rend la phase non probante (Symfony seul) et un 5xx après la commutation est un défaut de board-service : dans les deux cas, arrêt et analyse ; (2) `verify=check` : **V1 = V2 = 0 par rapport à la baseline** (aucun compteur en hausse) ; (3) **contrôle positionnel de chaque liste de la phase** (V1 compte des listes et ne voit pas une liste déjà fautive qui s'aggrave) : cartes ouvertes = positions distinctes, minimum 0, maximum = nombre − 1, cartes archivées ou dans la corbeille à −1 ; (4) `board_tx_retry_exhausted_total` = 0 et aucune ligne `Transaction abandonnée` (niveau `WARN`) dans le journal de board ; (5) 4xx comptés et justifiés.
   - *Marge* : 8 op/s = **≈ 2 000 fois** le trafic moyen réel, **≈ 13 fois** la pointe supposée ; 4 op/s par liste ≈ 20 fois une personne qui réordonne sa liste en continu (une écriture toutes les 5 s).
   - *Limite connue* : avec une durée de requête de l'ordre de 50 ms (à mesurer : p50 de la phase Symfony), la probabilité qu'une écriture Symfony soit en vol à l'instant de la commutation est d'environ 20 % par liste ; une charge assez dense pour la rendre certaine ferait de nouveau s'interbloquer Symfony seul. Le chevauchement est donc mesuré (bilan ci-dessus) à chacune des trois commutations RB2, RB4, RB7 ; s'il n'est observé à aucune, le compte rendu le dit, sans invalider la répétition.
   - *Constat pour la décision U9-a* : Symfony seul, sans verrou, produit des doublons de positions sous forte concurrence (RB4 du 10/12 : 415 × 500 et 82 cartes en surnombre sur deux listes) ; c'est un risque connu, antérieur et extérieur à T2, qui demeure tant que Symfony écrit des positions (avant la bascule, après un retour arrière, et pour ses requêtes encore en vol pendant la commutation : probabilité estimée inférieure à 1 sur 100 000 par commutation au trafic réel).

   **Critère D-U9-a-2 (décision de l'utilisateur du 11/12/2026, [decisions.md](decisions.md)) : il remplace les critères (1) à (3) ci-dessus pour RB2, RB4 et RB7 ; charge, listes et durées inchangées.** On juge **ce qui est servi par board-service** ; ce que Symfony sert seul est consigné à part (R-SYM), sans arrêt.
   - *Segments* : chaque phase a un **segment Symfony** et un **segment board**, séparés par la commande `taskora-upstream set` (RB2 et RB7 : Symfony puis board ; RB4 : board puis Symfony). Chaque opération est rattachée à son amont par le marqueur de routage de sa réponse (`BOARD_ROUTING_MARKER=on` dans la répétition).
   - *Contrôle positionnel en trois points, par liste de la phase* (même règle qu'au critère (3)) : **P0** avant la charge (0 écart exigé, sinon la phase ne démarre pas) ; **P1** juste avant la commande `set`, écrivains en marche (instantané en une requête SQL de lecture des deux listes) ; **P2** à la fin de la phase, écrivains arrêtés.
   - *Critère B1 (5xx)* : **0 × 5xx servi par board-service.** Un 5xx dont la réponse porte le marqueur de Symfony est consigné R-SYM (nombre, horodatage, code d'erreur SQL lu dans le journal d'`api`), sans arrêt. Un 5xx **sans marqueur** (nginx, coupure) est traité comme imputable à la commutation : **arrêt**.
   - *Critère B2 (positions)* : RB2 et RB7 : à P2, chaque liste a **au plus les écarts qu'elle avait à P1** (board n'en ajoute aucun ; les écarts de P1 sont R-SYM) ; RB4 : à P1 (fin du segment board), **0 écart** ; à P2, les écarts nés après P1 sont R-SYM. Tout écart non attribuable à un segment Symfony : **arrêt**.
   - *Critère B3 (`verify=check`)* : V1 et V2 ne peuvent augmenter, par rapport à la baseline, **que** du fait de listes consignées R-SYM au critère B2 (liste par liste, par l'identifiant ; jamais une liste de RB3 ou du jeu de référence) ; V3, V4, V5, V7 = 0 ; V8 sans hausse. Une hausse non expliquée : **arrêt**. Les mêmes listes R-SYM sont reportées et tolérées dans les `verify` suivants (RB6, RB7), sans hausse supplémentaire.
   - *Inchangés* : coupure au seuil figé (§1.3 point 12) ; critère (4) (0 ligne `Transaction abandonnée`) ; critère (5) (4xx comptés et justifiés) ; outbox de board sans `FAILED`.
   - *Compte rendu* : pour chaque phase, les nombres du segment board et ceux du segment Symfony **séparés** ; une ligne R-SYM par 500 ou écart de Symfony. Aucun passage ne peut être déclaré réussi en masquant un défaut de Symfony : il est documenté, pas compté contre T2.
   - *Hors critère D-U9-a-2* : un échec e2e, un `verify` en erreur technique, une sonde sans réponse au-delà du seuil ou un défaut d'environnement **arrêtent** le passage comme avant (analyse, sans relance automatique ; seule exception : un refus du garde de configuration e2e peut être relancé une fois, décision du 11/12).
4. **RB3** : e2e `@board` T1 + T2 via board-service, avec écritures (dont SC-BOARD-023 en C2).
5. **RB4** : retour arrière de T2 seule, même charge d'écriture (précision du 10/12/2026 sous RB2 : mêmes paramètres et critères, listes neuves L4a et L4b créées par board-service ; 20 s sur board avant la commutation, 20 s sur Symfony après). Attendus :
   - commutation au seuil ;
   - outbox de board : `PENDING = 0`, `FAILED = 0` ;
   - V1 et V2 = 0, lus selon le critère D-U9-a-2 (B3) : seules des listes consignées R-SYM peuvent les faire monter.
6. **RB5** : via Symfony, lecture et écriture des données de RB3. Attendus :
   - carte créée dans une liste remplie par board-service : numéro suivant, positions contiguës (SC-CARD-032) ;
   - échéance réaffichée avec le décalage de Symfony (E31 : constat consigné, rien de pire qu'avant).
7. **RB6** : `verify=check`. **V3, V4, V5, V7 = 0** ; aucun écart nouveau hors listes consignées R-SYM (critère D-U9-a-2).
8. **RB7** : re-bascule (comme RB2, avec la charge d'écriture : précision du 10/12/2026 sous RB2, listes neuves L7a et L7b, critère D-U9-a-2), e2e `@board`, lecture des écritures de RB5.
9. **RB8** : journaux de `board`, `api`, `web` et identity : 0 jeton, secret, e-mail en `INFO` (N1 déployé dans l'image `api` de la stack) ; 0 × 5xx (L5) ; `board_tx_retry_exhausted_total` = 0.
10. **RB9** : nettoyage, aucune ressource `taskora-rehearsal` restante.

Si V1 ou V2 > 0 après une commutation sous charge, **hors listes consignées R-SYM selon le critère D-U9-a-2** : **arrêt**, analyse par BackAli, puis remontée à l'utilisateur. Revenir sur U9-a pour T2 (gel court des écritures pendant la commutation) est une décision de l'utilisateur.

## 10. Recette BackAli et critères de sortie de T2 (spec §11.1)

**État au 04/12/2026 (Paul, [livraison §8](../reviews/2026-12-03-board-t2-livraison-paul.md))** — points 1 à 5 et 7 : tenus en CI (PR #19 et #18). SC-CARD-040 est `validé` depuis le 04/12/2026 : Q4 tranché, la partie m10 de P-T2-1 est consignée comme divergence voulue (U22, [livraison §9](../reviews/2026-12-03-board-t2-livraison-paul.md)). Le statut `validé` d'une ligne repose sur les tests (CI, revue, intégrité) ; il ne remplace pas les points 6 (mini-répétition de T1 et RB0–RB9), 8 (non-régression complète de la spec §9.4, non revérifiée ici), 9 (portes P4 à P7) et 10, qui restent **ouverts**. La porte P1 est franchie pour la CI ; P2 à P9 sont inchangées.
**État au 07/12/2026 (Paul)** — point 9 : P4 à P7 **non franchies** (voir l'état des portes au §1). Aucun autre point ne change.
**État au 10/12/2026 (Paul)** — point 6 : mesure de coupure N2 faite et seuil figé (§1.3 point 12) ; procédure de recréation de `board` avec T1 dessus répétée (10,9 s, 0 × 5xx) ; **répétition RB0–RB9 de T2 en échec en RB2** (`verify=check` V1 = 2 après la bascule sous charge ; 70 × 500 `DeadlockException` de Symfony avant la commutation, 0 ERROR côté board ; [compte rendu](../reviews/2026-12-10-board-t2-t4-rollback-rehearsal.md) §4). Arrêt conforme au §9 : analyse par BackAli, puis décision de l'utilisateur (U9-a, ou nouvelle RB2 avec une charge réaliste). **P8 non franchie.** P5 et P6 : déployés le 09/12, franchies à la fin de la surveillance (11/12 ~14:09 UTC) si elle reste verte. P7 : décision de l'utilisateur.
**État au 11/12/2026 (Paul)** — point 6 : analyse de RB2 : **charge, pas défaut** (board verrouille `board_list`, Symfony non). Répétition rejouée à 8 op/s ([compte rendu](../reviews/2026-12-11-board-t2-rehearsal-rb2-replay.md)) : aucun défaut de board-service sur 6 commutations, mais aucun passage RB0–RB9 complet (Symfony seul : 500 en 1020 et V1 = 1 en RB4 de RUN6). **P8 non franchie** ; décision U9-a-2 de l'utilisateur attendue (recommandation : juger sur les listes servies par board).
**Décision du 11/12/2026 (D-U9-a-2 = option 1, [decisions.md](decisions.md))** : critère de RB2, RB4 et RB7 sur ce que sert board-service seul (§9, « Critère D-U9-a-2 ») ; R-SYM consigné à part, sans arrêt. Répétition RB0–RB9 à rejouer en un seul passage, puis T3 et T4.
**État au 11/12/2026, après-midi (Paul)** — point 6 : répétition RB0–RB9 de T2 **réussie en un seul passage** sous D-U9-a-2 ([compte rendu](../reviews/2026-12-11-board-t2-t4-rehearsal-u9a2.md) §2) : 0 × 5xx sur toute la charge (Symfony compris), V1–V8 = 0 à chaque `verify`, e2e 73 / 71 / 71, outbox sans `FAILED`. **P8 franchie.** Restent pour la sortie et la bascule : points 8 et 9 (P7), PC et ses contrôles (D-SURV-PC), go de l'utilisateur.
1. Scénarios **critiques** de T2 `validé` dans la matrice :
   - existants rejoués : SC-LIST-001, 003, 005, 006, 008 ; SC-CARD-001, 002, 003, 004, 006, 007, 009, 013, 023, 024, 030 ; SC-ARCHIVE-001, 003, 005 ; SC-TRASH-001, 002, 003, 009 ; SC-ACTIVITY-001, 003, 007 ;
   - nouveaux : SC-CARD-032, 033, 038, 040, 041, 042 ;
   - **SC-BOARD-023**, e2e compris (§8).
2. Scénarios **importants** au moins `vert` : SC-LIST-002, 007, 009, 011, 013 ; SC-CARD-005, 008, 010, 014, 015, 018, 025, 026, 028, 034 à 037, 039, 043 ; SC-ARCHIVE-002, 004, 006 ; SC-TRASH-004 ; SC-ACTIVITY-002, 004, 005, 008 ; SC-BOARD-033 (course réelle).
3. Miroir T2 vert en CI (`board-compat`, passes 1 à 3), divergences limitées au §1.4.
4. e2e `@board` (T1 et T2) verts sur C0, C1 et C2, **en CI** (`frontend-e2e-board`).
5. Rapports BackReviewer et FrontReviewer sans bloquant ; intégrité des tests prouvée.
6. Mini-répétition de T1 et répétition RB0–RB9 de T2 réussies avec le rechargement ; `verify` vert ; outbox sans `FAILED`.
7. PHPUnit verts (miniature interne, non-régression).
8. Non-régression (spec §9.4) verte.
9. Portes P4 à P7 franchies.
10. Latence : suivi (U5) ; L5 (0 × 5xx) exigé.

Bascule réelle de T2 (board-migration.md §6.1) :
- seulement après accord explicite de l'utilisateur, hors heures de pointe, annoncée ;
- sondes de coupure en exploitation, comme pour T1 (U16), au seuil du §1.3 (point 12) ;
- `verify` à T+1 h et T+4 h (D-T2T4-SURV du 10/12/2026, au lieu de T+1 h, T+24 h et T+48 h).

## 11. Ordre d'exécution
1. BackAli, étape 0 (§2). En parallèle, sans effet sur l'exploitation : m2 et N1 (circuits BackAli déjà en cours).
2. BackTesteur §3 et §5.1 ; en parallèle, Manuel §6.1 et FrontTesteur §8 (dès le contrat publié).
3. BackCodeur §4 et §5.2.
4. BackReviewer §7, FrontReviewer (e2e), 3 boucles au plus.
5. Après la bascule de T1 et ses 48 h (P4) :
   - déploiement de N1 (P5), sur accord de l'utilisateur ;
   - lot N2 + m1 (§6.2) et mini-répétition de T1 (P3) ;
   - déploiement du lot en exploitation (P6), sur accord de l'utilisateur.
6. Mesure `board-facts.sql` n° 2 (P7), **sur accord explicite de l'utilisateur au moment de la lancer**.
7. Répétition RB0–RB9 de T2 (§9).
8. Recette (§10), validation par Paul, puis bascule sur accord de l'utilisateur (P9).
