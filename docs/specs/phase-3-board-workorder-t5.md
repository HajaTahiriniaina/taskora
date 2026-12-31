# Ordre de travail — Phase 3, tranche T5 (suppression définitive et purge automatique)

```
Fonctionnalité : board-service, tranche T5 (DELETE /api/trash/{cards,lists,boards}/{id}, purge planifiée à 30 jours, libération des fichiers par l'outbox)
Spec : docs/specs/phase-3-board-service.md (§2.1 ligne T5, §2.3 ligne « purge », §4.4 ligne T5, §7.6 SC-TRASH-011 à 015, §10, §11.1 point 9), archives-trash.md (SC-TRASH-005, 006, 008 ; 007 et 013 en limite), présent document (SC-TRASH-016 à 019), decisions.md (E1, E12, E30, U7, U8-a, U9, U12)
Contrats : docs/contracts/openapi/board-service.yaml (x-tranches.T5 « listé » : à détailler par BackAli, étape 0), docs/contracts/openapi/symfony.internal.yaml (#releaseStorageKeys, déjà publié, non implémenté)
Architecture : docs/architecture/backend-hexagonal.md (B-ADR-4, B-ADR-5 dont « À faire en T5 » m2, B-ADR-9, B-ADR-11), docs/architecture/board-migration.md §2 (scheduler_lock), §3 (droits), §5.1 ligne T5, §5.2 (route T5), §6 (bascule et RB de T5), §7, §8, §9
CI : docs/ci/requests/backend.md (board-compat, passes T5 ; TRASH_PURGE_ENABLED), docs/ci/requests/frontend.md (frontend-e2e-board, configuration C5) — Manuel
Service(s) : board-service ; backend Symfony : /internal/storage/release (nouveau), interrupteur de la boucle de purge ; frontend : e2e @board T5 seulement
Branche : feat/board-t5 depuis main (9ed2c0a ou plus récent), aucun push sans accord de l'utilisateur
0. BackAli       — §2 : contrat T5, mécanisme de commutation de la purge (D-T5-1), choix d'architecture, oracle PHP, demandes CI ; vérifie §0 et §1.3
1. BackTesteur   — §3 : tests rouges, Java et PHPUnit (commit test(board): tranche T5)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(board): tranche T5)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : interrupteurs, passes T5 de board-compat, C5 de frontend-e2e-board ; dès l'étape 1
5. FrontPierre   — §7 : e2e @board T5 (FrontTesteur → FrontReviewer), dès le contrat publié, en parallèle de l'étape 1
6. BackAli       — recette (§9), puis Paul — validation ; répétition RB0–RB9 et bascule plus tard, portes §1
```
Auteur : Paul, 09/12/2026. Modèles : [ordre de travail T4](phase-3-board-workorder-t4.md) et [T3](phase-3-board-workorder-t3.md). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés.

## 0. Bilan : ce qui est déjà couvert, ce qui manque

**T5 n'est pas une tranche de clôture.** Les documents la décrivent comme une vraie tranche (board-migration.md §5.1, spec §2.1, B-ADR-9), et rien n'en est développé. Le retrait du code Symfony et des amonts par défaut est **hors phase 3** : spec §11.2 point 6 (« le code Symfony du périmètre reste en place jusqu'à la phase 4 ; son retrait est une décision ultérieure ») et board-migration.md §10. Il n'est donc pas inclus ici (voir D-T5-5).

### 0.1 Déjà en place sur `main` (vérifié le 09/12/2026, lecture seule)
| Élément | Où | Remarque |
|---|---|---|
| Table `board.scheduler_lock` | `V2__create_scheduler_lock.sql` | créée dès T0 pour figer le schéma |
| Propriété `board.purge.enabled` ← `BOARD_PURGE_ENABLED` (défaut `off`) | `application.yml`, `BoardProperties#Purge` ; `docker-compose.yml` (`"off"`) | propriété seule, aucun planificateur |
| Destination d'outbox `symfony-storage` | prévue au schéma (`outbox_message.destination`) et dans B-ADR-5 | aucun producteur ni relais pour elle |
| Route nginx T5 `^/api/trash/(cards\|lists\|boards)/[^/]+$` → `$upstream_board_t5`, clé `BOARD_T5_UPSTREAM` (`api:80`) | `frontend/nginx.conf`, `taskora-upstream` | table de routage de CI : chaque expression T1–T5 déjà jouée (backend.md, 55 chemins) |
| Droits `DELETE` sur `board`, `board_list`, `card` ; cascades InnoDB sans droit sur les tables filles (FA10) | board-migration.md §3 | aucun droit nouveau attendu |
| Contrat `POST /internal/storage/release` | symfony.internal.yaml | publié, **implémenté nulle part** (C-AF30) |
| Table `internal_event_receipt` (Symfony) | migration T1 | réutilisée pour l'idempotence de `release` |
| `purgeAt` = `deletedAt` + 30 jours (Paris) | T1/T2 : `DateCompatibilityIT#purgeAcrossDst`, `BoardTrashIT#purgeAtOf*` | calcul d'affichage seulement |
| E30 décidé : **conservé** (cascade documentée) | decisions.md | SC-TRASH-015 = option a |
| Écrans du front (« Supprimer définitivement », confirmation « irréversible ») | `board-settings.component.*`, `dashboard.component.*`, `api.service.ts` (`DELETE /trash/…`) | aucune page à modifier |

### 0.2 Manque (périmètre de T5)
1. **board-service** : les 3 routes `DELETE /api/trash/{cards,lists,boards}/{id}` ; les cas d'utilisation de purge ; `TrashPurgeScheduler` (B-ADR-9) ; le message `StorageKeysReleased` et le relais vers `symfony-storage` ; le bail vérifié de l'outbox (B-ADR-5 « À faire en T5 », m2) ; `BoardPurged`, `ListPurged`, `CardPurged` en `HELD`.
2. **Symfony** : `POST /internal/storage/release` (C-AF30) ; interrupteur de la boucle de `backend/docker/entrypoint.sh`, qui tourne **sans condition** aujourd'hui (C-AF29), et dont la sortie part dans `/dev/null` (aucune preuve d'exécution possible, voir §1.3 point 7).
3. **Contrat** : chemins et réponses des 3 opérations T5 (aujourd'hui seulement listées).
4. **Tests** : aucun. Matrice : SC-TRASH-005, 006, 008, 011 à 015 « à écrire ».
5. **CI** : passes T5 de `board-compat`, configuration C5 de `frontend-e2e-board`, variable `TRASH_PURGE_ENABLED` pour `api`.

### 0.3 État des bascules (rappel)
T1 basculée le 07/12/2026, surveillance de 48 h terminée sans incident (plan de Manuel du 09/12). T2, T3, T4 développées et fusionnées, **non** basculées. T5 ne dépend que de T2 (board-migration.md §5.1) : son **développement** est ouvert, sa **bascule** attend T2 basculée et stable 48 h.

## 1. Prérequis et portes

Le développement (étapes 0 à 5) commence dès la décision D-T5-1 prise (elle change le code de l'interrupteur) : routes T5 sur `api:80` par défaut, `BOARD_PURGE_ENABLED=off`, boucle Symfony active ; aucun effet sur l'exploitation.

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P0-T5 — départ | D-T5-1 tranchée (les autres décisions ont un défaut appliqué, §10) | Paul | **oui** (décision) |
| P1-T5 — fin du circuit de développement | Étapes 1 à 5 vertes en local ; `./mvnw -B verify` complet vert dans le conteneur (Spotless, Checkstyle, Nullness, OpenRewrite `dryRun` sans changement) ; PHPUnit vert ; revues sans bloquant ; intégrité des tests prouvée | Paul | non |
| P2-T5 — CI | CI verte sur la PR : `backend` (PHPUnit), `board-service`, `board-security`, `board-quality`, `board-compat` (passes T5), `frontend`, `frontend-e2e-board` (C0 à C5) | Manuel, Paul | push et PR : **oui** |
| P3-T5 — avant la répétition | **T2 basculée** et 48 h stables ; image `api` contenant `/internal/storage/release` et l'interrupteur déployée en exploitation ; environnement cible confirmé (question Q7/D5 du plan de déploiement du 09/12) | Manuel, BackAli | déploiement : **oui** |
| P4-T5 — avant la bascule | Répétition RB0–RB9 de T5 réussie (§8), dont SC-TRASH-012 prouvé (bascule **et** retour arrière de la purge, spec §11.1 point 9) ; critères du §9 tenus ; matrice à jour | Paul | — |
| P5-T5 — bascule | Annonce T-24 h ; dans **une seule opération** : purge Symfony désactivée, purge board-service activée, `BOARD_T5_UPSTREAM=board:8080` (board-migration.md §6.1 point 3) | Manuel | **oui**, au moment de la lancer |

**Retour arrière LIFO** : T5 revient sur Symfony avant T2. T5 ne dépend pas de T3 ni de T4 : « T1, T2, T5 sur board ; T3, T4 sur Symfony » est une configuration **autorisée** et répétée (passe de `board-compat`, §5).

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/board-service/src/test/**`, `backend/tests/**` | BackTesteur uniquement (hook `protect-tests.sh`) | ajouts seulement, **sauf** un commit (a) `test(board): gardes de contrat ouvertes à T5`, autorisé par Paul, limité aux gardes que la publication du contrat T5 rend fausses par construction (listes d'opérations, `MirrorScopeTest`, routes T5 déplacées des « voisines » vers `#t5Routes`), chacune listée dans le message de commit, sans affaiblissement |
| Signatures nouvelles dans `services/board-service/src/main/java/**` et `backend/src/**` (squelettes `UnsupportedOperationException("BackCodeur")` / `\LogicException('BackCodeur')`) | BackTesteur crée ; BackCodeur implémente | aucune signature publique changée sans l'écrire dans le rapport |
| Reste de `services/board-service/src/main/**`, `pom.xml` (ajouts seulement), `backend/src/**`, `backend/config/**`, `backend/docker/entrypoint.sh` | BackCodeur | seuils JaCoCo, Surefire, Failsafe, profils `compat` et `quality` intouchables ; **aucune migration** Doctrine ni Flyway (la table `scheduler_lock` existe) |
| Oracle PHP (`services/board-service/src/test/resources/php-oracle/t5-*` et son script) | BackTesteur | généré par le vrai PHP ; jamais écrit à la main |
| `docker-compose*.yml`, `docker/mariadb/**`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel | route T5 déjà présente : modification seulement si un test le révèle ou selon D-T5-1 |
| `frontend/e2e/**`, `frontend/e2e/support/cards.ts` | FrontTesteur | **aucun** fichier de `frontend/src/**` modifié en T5 |
| `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/backend.md` | BackAli | |
| `docs/ci/requests/frontend.md` | FrontPierre | |
| `docs/specs/**` (dont `traceability.md`, `decisions.md`) | Paul | |
| `docs/reviews/**` | BackReviewer, FrontReviewer, BackAli (recette), Paul (validation) | |
| `services/attachment-service/**`, `docs/specs/phase-4-*` | **personne en T5** | |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env`. Aucun secret réel dans le dépôt, les tests, les journaux ou les rapports.
- **Ne jamais interroger ni modifier la base `taskora`**, le volume `uploads` ou le bucket réels, ni toucher aux conteneurs de la pile `taskora` ni d'aucun autre projet Docker (`taskora-e2e`, `scoplan-*`, `traefik`, `ubix`, `tef-prep`…). Tests : Testcontainers, ou une pile jetable au nom distinct (`-p taskora-t5-<usage>`), données synthétiques `@exemple.test`, supprimée à la fin avec ses volumes.
- **Docker — règle impérative** (incident du 07/12 ; machine très chargée) : toute commande Docker lourde (build Maven avec Testcontainers, pile jetable, e2e, oracle PHP) s'exécute **sous le verrou partagé**, dans un même `bash -c` :
  ```
  L=/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock
  until mkdir "$L" 2>/dev/null; do sleep 30; done; trap 'rmdir "$L"' EXIT
  timeout 20 docker version >/dev/null || { echo "docker ne répond pas"; exit 3; }
  # … commande docker …
  ```
  Si `timeout 20 docker version` échoue : s'arrêter et le signaler. Disque de l'hôte presque plein (relevé du 09/12) : vérifier l'espace libre avant toute construction, supprimer ses propres conteneurs, images intermédiaires et volumes à la fin, sans toucher aux autres.
- Oracle PHP : conteneur jetable depuis l'image `taskora-api:latest`, `--network none`, sans variable d'environnement ni base (board-migration.md §1.1 point 2).
- board-service n'exécute **aucun DDL** sur `taskora` (R1), aucun `doctrine:migrations:diff` (R10).
- **Aucun appel réseau dans une transaction** (B-ADR-4 point 5) : la libération des fichiers passe **uniquement** par l'outbox, jamais par un appel direct au stockage.
- Pas de push, pas de merge, pas d'action en exploitation sans accord de l'utilisateur.

### 1.3 Comportement de Symfony (code du dépôt, fait foi pour la parité)
Sources : `backend/src/Controller/TrashController.php` (`purgeCard`, `purgeList`, `purgeBoard`, `trashed`, `ownedTrashedBoard`), `Service/Trash.php` (`purgeCard`, `purgeList`, `purgeBoard`, `purgeExpired`, `purgeRows`), `Service/BoardAccess.php#member`, `Service/Uploads.php#deleteKeys`, `Command/TrashPurgeCommand.php`, `docker/entrypoint.sh`, `docker/php.ini` (`date.timezone = Europe/Paris`).

1. **`DELETE /api/trash/cards/{id}`** et **`/lists/{id}`** (dans l'ordre) : élément inexistant, **pas lui-même** dans la corbeille (une carte d'une liste supprimée n'est pas « dans la corbeille »), ou utilisateur non membre → 404 `Cet élément n’est pas dans la corbeille.` (U8-a) ; tableau de l'élément dans la corbeille → 404 `Ce tableau est dans la corbeille.` (`BoardAccess::member`) ; rôle `member` → 403 `Seuls les administrateurs du tableau peuvent supprimer définitivement.` ; sinon purge, 204 sans corps.
2. **`DELETE /api/trash/boards/{id}`** : tableau inexistant, pas dans la corbeille, ou non-membre → 404 `Ce tableau n’est pas dans la corbeille.` ; membre non propriétaire → 403 `Seul le propriétaire du tableau peut le restaurer ou le supprimer.` ; sinon purge, 204.
3. **Purge d'une carte** : clés `storage_key`, `thumb_key`, `preview_key` de **toutes** ses pièces jointes (commentaires compris) lues avant ; `cover_attachment_id` remis à `NULL` ; suppression (cascades : commentaires, checklist, valeurs, étiquettes, assignés, activités, pièces jointes, notifications) ; puis `deleteKeys` (après validation, erreurs du stockage **ignorées sans journal**, AF25).
4. **Purge d'une liste ou d'un tableau** (`purgeRows`) : clés de toutes les cartes de la liste (ou du tableau), **y compris** celles mises à la corbeille individuellement (E30) ; **une transaction** : couvertures à `NULL`, suppression ; puis `deleteKeys`. Les images du texte riche (AF28) ne sont jamais supprimées. *(Comportement de Symfony ; depuis le 31/12/2026, voir [SC-TRASH-020 et 021](archives-trash.md).)*
5. **Purge automatique** (`purgeExpired`, défaut 30 jours) : seuil = `new DateTimeImmutable("-30 days")` en heure murale de **Paris** (jours calendaires) ; sélection `deleted_at < seuil` (**strict**) ; ordre : tableaux, puis listes, puis cartes, chacun purgé comme ci-dessus ; rapport `Corbeille purgée : n tableau(x), n liste(s), n carte(s) supprimés définitivement.` Un tableau purgé emporte ses listes et cartes : elles ne sont pas recomptées.
6. **Boucle** (`entrypoint.sh`) : 300 s après le démarrage d'`api`, puis toutes les 21 300 s (6 h au total), **sans condition**, sortie dans `/dev/null`.
7. **Conséquence pour la preuve de SC-TRASH-012** : aujourd'hui, rien ne permet de constater qu'une passe de Symfony a eu lieu ou a été sautée. L'interrupteur doit écrire une ligne de journal (nombres seulement) à chaque passe, exécutée ou sautée.

### 1.4 Décisions appliquées (priment sur le comportement de Symfony)
1. **E12** : identifiant non numérique sur une route T5 → 404 `Ressource introuvable.`
2. **E1 / U8-a** : non-membre indiscernable d'un élément inexistant (déjà aligné dans Symfony).
3. **Atomicité et fichiers** (spec §4.4, B-ADR-5) : lignes supprimées et message `StorageKeysReleased {eventId, keys[]}` (destination `symfony-storage`) écrits dans **la même transaction** ; aucune clé libérée pour une transaction annulée ; stockage indisponible → 204 quand même, objets supprimés au rejeu. Divergence voulue : Symfony perdait silencieusement les erreurs du stockage, board-service les rejoue.
4. **Clés** : dédoublonnées, `NULL` exclues, ordre stable (id de pièce jointe, puis original, miniature, aperçu) ; **au plus 5 000 clés par message** (contrat `maxItems`) : au-delà, plusieurs messages dans la même transaction.
5. **Seuil de la purge automatique** : celui de Symfony (point 5), calculé par `LegacyClock` (B-ADR-11) ; aucune purge d'un élément dont `deleted_at` n'est pas **strictement** antérieur au seuil, y compris au passage de l'heure d'été et d'hiver.
6. **Concurrence** (B-ADR-4, B-ADR-9) : chaque élément purgé relit `deleted_at` **dans sa transaction**, sous verrou de ligne ; un élément restauré entre-temps est ignoré (SC-TRASH-013) ; ordre global des verrous ; reprise sur 1213 et 1205, 3 fois au plus.
7. **Une seule purge active** (SC-TRASH-012) : selon D-T5-1 ; en plus, et dans tous les cas, verrou `trash-purge` de `board.scheduler_lock` entre instances de board-service.
8. **E30 conservé** : un conteneur purgé emporte ses éléments plus récents.
9. **Journaux** : jamais de clé de stockage, de nom de fichier ni de titre en `INFO` ; rapport de purge en nombres seulement (SC-BOARD-026).

### 1.5 Hypothèses (appliquées tant que l'utilisateur ne les a pas tranchées, §10)
- **H1-T5 — Taille des lots de la purge planifiée** : un élément (tableau, liste ou carte) par transaction, au plus 100 éléments par passage de lot, comme B-ADR-9 ; un grand tableau reste **une** transaction (atomicité exigée par SC-TRASH-006 et SC-TRASH-013). BackAli confirme à l'étape 0, chiffres de SC-TRASH-014 à l'appui.
- **H2-T5 — Purge d'une carte d'un tableau dans la corbeille** : parité (404 `Ce tableau est dans la corbeille.`), à confirmer par le miroir.
- **H3-T5 — Clés hors motif à la libération** : supprimées comme les autres (parité avec `deleteKeys`, SC-TRASH-017). **Révisé le 31/12/2026** : board-service ne les publie plus (usage ailleurs invérifiable, SC-TRASH-020) ; attachment-service les ignorait déjà (DV-6).

### 1.6 Divergences voulues de T5
Dans `T5MirrorCompatibilityTest.T5_INTENTIONAL_DIVERGENCES` (une entrée par cas, référence en commentaire) : E12 ; erreurs du stockage rejouées au lieu d'être perdues (§1.4 point 3, effet visible seulement sur le stockage) ; découpage en messages de 5 000 clés (invisible par l'API). Celles de T1 à T4 restent inchangées. **Aucune autre exclusion** sans décision consignée dans `decisions.md`.

## 2. Étape 0 — BackAli (avant l'étape 1)
1. **Contrat T5** dans `board-service.yaml` : `purgeTrashedCard`, `purgeTrashedList`, `purgeTrashedBoard` (statut `x-tranches.T5` → publié) ; 204 sans corps ; messages exacts du §1.3 ; `x-scenarios`. Vérifier `symfony.internal.yaml#releaseStorageKeys` (secret `INTERNAL_SECRET_BOARD_TO_SYMFONY`, bornes 1–5 000 clés de 255 caractères, `eventId`, 500 rejouable, 400/401 non rejouables) et le compléter si besoin. Publication annoncée à FrontPierre.
2. **Mécanisme d'interrupteur** selon D-T5-1 (avec Manuel) : comment l'opération unique de P5-T5 désactive l'une et active l'autre, comment `show` (ou équivalent) l'affiche, comment l'état survit à un redémarrage et à une recréation, et la règle d'alignement de `.env`.
3. **Choix d'architecture** (sous-section T5 de `backend-hexagonal.md`, en complément de B-ADR-9) : cas d'utilisation de purge partagés par les routes et le planificateur ; lecture des clés dans la transaction ; découpage des messages ; bail vérifié de l'outbox (m2) ; H1-T5 confirmée ou corrigée.
4. **Oracle PHP** : `php-oracle/t5-generate.sh` + `t5-oracle.php` (lancés par BackTesteur, sous le verrou Docker) : seuil de `purgeExpired` (`new DateTimeImmutable("-$days days")` avec `date.timezone = Europe/Paris`, horloge fixée) pour un jeu de dates : changements d'heure de mars et d'octobre 2026 et 2027, 29 février 2028, heure ambiguë `02:30` d'octobre, fin d'année ; sortie : seuil, et pour chaque `deleted_at` du jeu, purgé ou non.
5. **Point de cohérence Q-T0-2** (decisions.md, 09/12) : l'heure ambiguë d'octobre (`2026-10-25 02:30`) donne `+01:00` dans l'oracle d'attachment-service et `+02:00` dans SC-BOARD-028. Mesurer avec le même oracle ce que Symfony rend pour `deletedAt` et `purgeAt` d'un élément de la corbeille à cette heure ; consigner l'écart s'il existe et le signaler à Paul (aucun test T1–T4 modifié sans accord écrit).
6. **Demandes CI** : passes T5 de `board-compat` (§5) avec un objectif de durée ; C5 de `frontend-e2e-board` (avec FrontPierre) ; `api` reçoit l'interrupteur de purge.
7. **Liste des commits de tests autorisés** pour BackReviewer.

## 3. Scénarios de T5 et tests (BackTesteur, commit `test(board): tranche T5`)
Les scénarios SC-TRASH-005, 006, 008, 011 à 015 sont rédigés dans [archives-trash.md](archives-trash.md) et la spec §7.6 ; ils s'appliquent avec les précisions du §1. Nouveaux scénarios :

### SC-TRASH-016 — Contrôles d'accès de la suppression définitive (critique)
Étant donné Alice propriétaire, Carla admin, Bob membre, Eve non-membre d'un tableau ; une carte et une liste dans la corbeille ; une carte d'une liste supprimée (pas elle-même supprimée) ; un deuxième tableau dans la corbeille contenant une carte supprimée
Quand chacun appelle `DELETE /api/trash/cards/{id}`, `/lists/{id}`, `/boards/{id}` sur ces éléments, sur un identifiant inexistant et sur `abc`
Alors exactement les statuts et messages du §1.3 (points 1 et 2) et de §1.4 point 1 ; Eve reçoit des réponses identiques (statut, corps, en-têtes) à celles d'un identifiant inexistant ; aucune écriture ni message d'outbox sur un refus ; un admin ne peut pas purger un tableau (403), le propriétaire peut purger cartes, listes et tableau
Limites : jeton absent ou expiré → 401 au format Lexik ; jeton émis par identity-service et par Symfony acceptés ; deux purges simultanées du même élément → une 204 et une 404, jamais 5xx
Validation : sécurité (matrice route × rôle générée depuis le contrat), API, compatibilité [back] — Acceptation : 0 accès indu, 0 écart non listé au §1.6

### SC-TRASH-017 — Libération des objets par Symfony (critique)
Étant donné `POST /internal/storage/release` (symfony.internal.yaml) et un stockage enregistreur (`RecordingFileStorage`)
Quand board-service l'appelle avec `INTERNAL_SECRET_BOARD_TO_SYMFONY`, un `eventId` et 1 à 5 000 clés, puis rejoue le même `eventId`
Alors 200 `{"released": n}` ; objets supprimés (dédoublonnés, lots de 1 000) ; objet absent = succès ; reçu `internal_event_receipt` écrit **après** la suppression réussie de toutes les clés ; rejeu → 200 sans nouvel appel au stockage ; erreur du stockage → 500 `Erreur interne du serveur.`, aucun reçu (le rejeu suivant supprime) ; autre secret ou secret absent (`INTERNAL_API_SECRET`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`) → 401 ; corps invalide (0 ou 5 001 clés, clé non chaîne ou de plus de 255 caractères, `eventId` absent ou non UUID, champ inconnu) → 400 ; aucune clé ni nom en `INFO`
Limites : clé hors motif `Uploads::KEY_PATTERN` → supprimée comme les autres (HYPOTHÈSE: parité avec `Uploads::deleteKeys`, qui ne filtre pas ; les clés viennent de la base et non d'un utilisateur, et des clés anciennes hors motif existent peut-être, mesure M3 d'attachment-migration.md §9.2 ; BackAli confirme ou corrige le contrat à l'étape 0) ; deux livraisons simultanées du même `eventId` → deux 200, objets supprimés une fois au moins, aucun 5xx
Validation : PHPUnit (`backend/tests/Controller/InternalStorageReleaseTest.php`) [back] ; intégration WireMock du client board (`SymfonyStorageReleaseClientIT`) [back] — Acceptation : contrat respecté, idempotence prouvée

### SC-TRASH-018 — Clés à libérer : collecte, déduplication, découpage (important)
Étant donné un tableau dans la corbeille avec 2 000 cartes portant 3 pièces jointes chacune (original, miniature, aperçu), dont des pièces jointes de commentaire, une miniature partagée par deux lignes (V-ATT2) et des clés `NULL`
Quand le propriétaire le purge
Alors toutes les clés non nulles des cartes sont publiées, chacune une fois, en messages de 5 000 clés au plus, tous écrits dans la transaction de la purge ; la somme des clés publiées égale le nombre de clés distinctes lues avant la suppression ; les images du texte riche (aucune ligne) ne sont pas publiées **(révisé le 31/12/2026 : les fichiers cités par les textes emportés sont publiés, ceux qui servent encore ailleurs ne le sont pas, [SC-TRASH-020, 021](archives-trash.md))**
Validation : intégration [back] — Acceptation : égalité exacte des ensembles de clés

### SC-TRASH-019 — Bail de l'outbox vérifié (important)
Étant donné deux relais d'outbox et un message `StorageKeysReleased` dont la livraison dépasse le bail (30 s, Symfony lent simulé)
Quand le second relais reprend le message après l'expiration du bail, puis que le premier reçoit enfin sa réponse
Alors le premier relais ne modifie plus la ligne (`markDelivered`/`reschedule` sans effet, 0 ligne, abandon silencieux) ; le message finit `DELIVERED` une seule fois ; `attempts` cohérent ; aucune erreur journalisée en `ERROR`
Validation : intégration (horloge injectée, WireMock lent) [back] — Acceptation : B-ADR-5 « À faire en T5 » (m2) prouvé ; aucun test T1–T4 modifié

### 3.1 Classes proposées
Nommage `@DisplayName("SC-… — …")` ; réponses validées contre `board-service.yaml` (`OpenApiValidationFilter`) ; concurrence `@Tag("concurrency")` ; miroir `@Tag("compat")`. Symfony simulé par WireMock dans les IT. Fixture étendue **sans modifier** ce qu'utilisent T1–T4 : éléments de la corbeille datés de part et d'autre du seuil (dates écrites en SQL dans la base Testcontainers), pièces jointes avec miniature et aperçu, pièces jointes de commentaire, couverture.

| Scénario(s) | Classe(s) proposée(s) | Type | Points obligatoires |
|---|---|---|---|
| SC-TRASH-005 | `PurgeCardIT` | API, sécurité, intégration | 403 pour un membre ; admin → 204 ; aucune ligne restante (carte, commentaires, checklist, valeurs, étiquettes, assignés, activités, pièces jointes, notifications) ; couverture détachée avant la cascade ; un message `StorageKeysReleased` avec les clés exactes ; stockage en panne → 204, message rejoué |
| SC-TRASH-006 | `PurgeListIT`, `PurgeBoardIT` | intégration | 50 cartes avec fichiers ; une transaction ; toutes les clés publiées ; cartes de la liste mises à la corbeille individuellement emportées (E30) ; tableau : listes, membres, invitations, étiquettes, champs emportés |
| SC-TRASH-008 | `TrashPurgeSelectionTest` (paramétré par l'oracle `t5-threshold.json`), `TrashPurgeSchedulerIT` | unitaire, intégration | sélection exacte (tableau à 31 j, liste à 30 j + 1 min purgés, carte à 29 j gardée) ; rapport `1 tableau(x), 1 liste(s), 0 carte(s)` ; seuil strict ; changements d'heure |
| SC-TRASH-011 | `PurgeOutboxAtomicityIT` | intégration (panne injectée) | panne après la suppression et avant la validation → rien supprimé, aucun message ; panne de Symfony → messages `PENDING` puis livrés ; 400/401 → `FAILED` et `ERROR` sans clé |
| SC-TRASH-012 | `TrashPurgeSchedulerIT`, `TrashPurgeSwitchIT` ; contrôle de démarrage dans `board-compat` | intégration, CI | premier passage 5 min après l'activation, puis 6 h (horloge injectée) ; deux instances → un seul exécutant (`scheduler_lock`) ; purge désactivée → aucun passage ; mécanisme de D-T5-1 : jamais les deux purges actives, état visible |
| SC-TRASH-013 | `PurgeRestoreConcurrencyIT` | concurrence | 50 exécutions ; état final cohérent ; jamais une carte restaurée sans ses pièces jointes ; jamais 5xx |
| SC-TRASH-014 | `LargeBoardPurgeIT` (`@Tag("volume")`) | intégration (volume) | 300 listes, 9 000 cartes avec fichiers ; requêtes concurrentes sur d'autres tableaux : 0 × 5xx, 0 délai de verrou ; durée consignée (suivi, U5) |
| SC-TRASH-015 | `PurgeCascadeIT` | intégration | option a d'E30 |
| SC-TRASH-016 | `T5AccessMatrixIT`, `PurgeCardIT#concurrentPurge` | sécurité, concurrence | voir le scénario |
| SC-TRASH-017 | `backend/tests/Controller/InternalStorageReleaseTest.php` ; `SymfonyStorageReleaseClientIT` | PHPUnit, intégration | voir le scénario |
| SC-TRASH-018 | `PurgeKeysIT` | intégration | voir le scénario |
| SC-TRASH-019 | `OutboxLeaseIT` (nouvelles méthodes, aucun test existant modifié) | intégration | voir le scénario |
| Interrupteur Symfony | `backend/tests/…` selon D-T5-1 (ou test du script) | PHPUnit / script | désactivé → passe sautée et journalisée ; activé → passe exécutée et rapport journalisé (nombres) |
| `T5MirrorCompatibilityTest`, `MirrorScopeTest` | nouvelle classe (`-Dcompat.t5.enabled=true`), nouvelles méthodes | compatibilité | chaque opération T5 jouée sur les deux amonts sur des éléments jumeaux ; état de la base comparé après coup (lignes restantes) ; divergences limitées au §1.6 |
| SC-BOARD-022 (T5) | `RoutingCompatTest#t5Routes`, `#t5NeighboursStayOnTheirTranche` | compatibilité | 3 routes T5 → amont attendu ; `POST /api/trash/{cards,lists}/{id}/restore` suivent T2, `POST /api/trash/boards/{id}/restore` et `GET /api/trash/boards` suivent T1 ; pièces jointes et `/uploads/**` toujours Symfony |
| SC-BOARD-023 (T5) | `CrossWritesCompatTest` (nouvelles méthodes) | compatibilité | élément mis à la corbeille par Symfony puis purgé par board-service, et inversement ; `verify` vert avant et après |
| SC-BOARD-026 (T5) | `LogHygieneIT` (nouvelles méthodes) | sécurité | aucune clé, aucun nom de fichier, aucun titre en `INFO` pendant une purge |
| Non-régression | suites T1–T4 | — | vertes sans modification, dont `BoardDbPrivilegesIT` (aucun droit nouveau) |

Sortie attendue : `./mvnw -B verify` **compile** et échoue sur les seuls tests de T5 ; PHPUnit échoue sur les seuls tests de `release` et de l'interrupteur. Rapport : classes, nombre de tests par scénario, commit de référence `<sha-test-board-t5>`.

## 4. Étape 2 — BackCodeur (commit `feat(board): tranche T5`)
1. Cas d'utilisation et adaptateurs des 3 routes T5, hexagonal (ArchUnit vert) ; contrôles dans l'ordre du §1.3.
2. `TrashPurgeScheduler` (B-ADR-9), verrou `trash-purge`, interrupteur de D-T5-1, lots de H1-T5, relecture de `deleted_at` dans la transaction.
3. `StorageKeysReleased` dans la transaction ; relais `symfony-storage` (règles de B-ADR-5) ; bail vérifié (m2).
4. Symfony : `InternalStorageController::release` (ou équivalent), secret `INTERNAL_SECRET_BOARD_TO_SYMFONY` (mécanisme d'`InternalCaller`), reçu après suppression ; interrupteur de `entrypoint.sh` avec journal d'une ligne par passe.
5. Aucun DDL, aucune migration. Éviter le motif Sonar S2259 (ordre de travail T4 §0 point 5).
- Vert attendu : `./mvnw -B verify` complet dans le conteneur, `rewrite:dryRun` sans changement, PHPUnit vert. Rapport : écarts, tests jugés faux (sans les modifier), dépendances ajoutées.

## 5. Manuel — CI, interrupteurs et routage (dès le commit de l'étape 1)
1. **Route T5** : déjà présente. Vérifier par `RoutingCompatTest#t5Routes` ; ne rien modifier si vert.
2. **Interrupteurs** (selon D-T5-1) : `api` reçoit `TRASH_PURGE_ENABLED` (défaut `on`) ; `board` garde `BOARD_PURGE_ENABLED` (défaut `off`) ; contrôle au démarrage des deux conteneurs ; dans la pile de CI, la commutation se fait par le même mécanisme qu'en exploitation.
3. **`board-compat`** — passes T5 : passe 1 avec `-Dcompat.t5.enabled=true` (tout sur Symfony) ; une passe T1–T5 → `board:8080` (purge board active, Symfony inactive) ; une passe « retour de T5 seule » ; une passe T1, T2, T5 sur board et T3, T4 sur Symfony ; garde « tests T5 réellement exécutés » ; preuve « exactement un exécutant » par les journaux des deux conteneurs. Durée : objectif chiffré (le job était à 5,5–7,5 min) ; **aucune passe retirée** sans accord écrit de Paul. Contrôle de fuite : motif `t5-secret-` et `uploads/` absents des lignes `INFO` de `board` et des lignes d'`api` contenant `/internal/storage/release`.
4. **`frontend-e2e-board`** : ajouter **C5** = T1 à T5 sur `board:8080` ; ordre proposé **C1 → C5 → C4 → C3 → C2 → C0** (C5 → C4 = retour de T5 seule), à confirmer par FrontPierre.
5. Stockage de `api` dans la pile de CI : pilote **local** (volume `uploads`) ; la suppression effective des objets est vérifiée par comptage de fichiers dans le volume de la pile jetable.

## 6. Étape 3 — BackReviewer (rapport `docs/reviews/<date>-board-t5.md`)
1. **Intégrité des tests** : `git diff <sha-test-board-t5>..HEAD -- services/board-service/src/test backend/tests` vide, sauf commits autorisés ; aucun test de T1–T4 modifié ; aucun `@Disabled`, `assume*`, tag exclu, seuil abaissé ; oracle régénérable à l'identique.
2. Outils : `verify` complet après `clean`, `-Pquality`, `rewrite:dryRun`, Sonar si disponible.
3. Contrôles ciblés : aucun appel réseau dans une transaction ; atomicité (lignes + outbox) ; relecture de `deleted_at` sous verrou ; seuil strict en heure de Paris ; verrou `trash-purge` ; interrupteur (jamais les deux actifs) ; bail vérifié ; SQL paramétré ; aucun DDL ; `T5_INTENTIONAL_DIVERGENCES` égal au §1.6 ; journaux sans clé ni nom ; Symfony : secret comparé en temps constant, reçu écrit après la suppression.
4. Classement bloquant / majeur / mineur ; tout bloquant renvoie au Codeur.

## 7. Frontend (FrontPierre → FrontTesteur → FrontReviewer)
Aucune page ne change (spec §12). e2e `@board` T5 dans `frontend/e2e/board-*.spec.ts`, configuration **C5** dans `frontend/e2e/support/cards.ts` (C0 à C4 inchangées). Minimum : SC-TRASH-005 (confirmation « irréversible », carte purgée introuvable, bouton absent ou refus pour un membre selon l'écran actuel), SC-TRASH-006 (liste et tableau purgés depuis les écrans existants), SC-TRASH-016 (volet front : 403 d'un admin sur un tableau affiché par le toast actuel), volet SC-BOARD-023 (élément mis à la corbeille en C2, purgé en C5). Amont vérifié par le marqueur : T5 sur `api` en C0 à C4, sur `board` en C5.
**Décision de Paul (10/12/2026, `frontend.md` §12.8 point 1)** : le volet SC-BOARD-023 se joue C1 → C5, C5 → C4 et C2 → C0 (`board-t5-rollback.spec.ts`) ; la forme « mis à la corbeille en C2, purgé en C5 » est abandonnée, car elle exigerait une septième passe. Le 403 « Seul le propriétaire… » d'un admin sur un tableau est vérifié par l'API (l'écran ne liste que les tableaux possédés, SC-TRASH-007).
Acceptation : `npm run lint`, `npx tsc -p e2e` verts en local ; e2e verts en CI ; passage local sur pile jetable `-p taskora-t5-e2e` seulement sous le verrou Docker et si la machine le permet.

## 8. Répétition RB0–RB9 de T5 (plus tard, porte P3-T5)
Procédure de board-migration.md §7, pile neuve `-p taskora-rehearsal`. Spécificités :
- **RB0** : jeu de référence plus des éléments de la corbeille **antidatés** de part et d'autre du seuil (dates écrites en SQL dans la base **de la pile de recette**, données synthétiques), avec fichiers réels dans le volume de la pile ; comptage initial des objets.
- **RB2/RB7** : opération unique de P5-T5 (purge Symfony désactivée, purge board activée, `BOARD_T5_UPSTREAM=board:8080`) ; contrôle des deux interrupteurs et de `show`.
- **RB3** : e2e `@board` C5 ; passage de la purge planifiée observé (premier passage 5 min après l'activation) : éléments échus purgés, objets supprimés (comptage), rapport en nombres dans le journal de `board`, **aucune** passe exécutée dans le journal d'`api`.
- **RB4** : retour arrière dans une seule opération ; outbox `symfony-storage` : `PENDING = 0`, `FAILED = 0` ; journal d'`api` : passe suivante exécutée, journal de `board` : passes sautées.
- **RB5** : Symfony purge par la route et par sa boucle les éléments restants ; numéros et positions intacts.
- **RB6** : `verify=check` vert.
Compte rendu : `docs/reviews/<date>-board-t5-rollback-rehearsal.md` (nombres uniquement).

## 9. Critères de sortie de T5
1. Critiques `validé` : SC-TRASH-005, 006, 008, 011, 012, 016, 017.
2. Importants au moins `vert` : SC-TRASH-013, 014, 018, 019 ; SC-BOARD-022, 023 et 026 (T5). Secondaire : SC-TRASH-015.
3. Non-régression T1–T4 verte, sans test modifié (hors commit (a) autorisé).
4. Miroir T5 vert en CI ; divergences limitées au §1.6.
5. e2e `@board` verts sur C0 à C5 en CI.
6. Rapports BackReviewer et FrontReviewer sans bloquant ; intégrité des tests prouvée.
7. Répétition RB0–RB9 de T5, dont SC-TRASH-012 (bascule et retour arrière de la purge) ; portes P3-T5 à P5-T5.

## 10. Exigences non fonctionnelles
- Performance : aucune route de T5 n'attend le stockage ; SC-TRASH-014 sans 5xx ni délai de verrou ailleurs ; durées en suivi (U5).
- Sécurité : purge réservée aux gestionnaires (tableau : propriétaire) ; secret dédié par appelant (U12) ; journaux sans clé, nom ni titre.
- Fiabilité : aucune clé libérée pour une transaction annulée ; rejeu idempotent par `eventId` ; un seul exécutant.
- Accessibilité : inchangée (aucune page modifiée).

## 11. Décisions à soumettre à l'utilisateur
| # | Question | Options | Recommandation de Paul (défaut appliqué) |
|---|---|---|---|
| D-T5-1 | Comment commuter la purge planifiée en même temps que la route T5 ? B-ADR-9 prévoit deux variables d'environnement (`TRASH_PURGE_ENABLED` pour `api`, `BOARD_PURGE_ENABLED` pour `board`) : elles ne sont lues qu'au démarrage, donc chaque bascule ou retour arrière **recréerait `api` et `board`** (502 sur les routes servies, contraire au principe du lot N2 « commuter sans recréer ») | a. variables d'environnement telles quelles, recréation des deux conteneurs à chaque commutation ; b. interrupteurs **lus à chaque passe**, commutés à chaud par une commande dans la même opération que `taskora-upstream set`, état persistant et affichable, plus un verrou nommé MariaDB commun aux deux implémentations (`GET_LOCK`, sans droit particulier) comme filet pendant la commutation | **b** (aucune recréation, retour arrière en secondes, jamais deux purges simultanées même en cas d'oubli). Bloquante pour démarrer l'étape 1 |
| D-T5-2 | Erreur du stockage lors de la libération | a. rejeu par l'outbox jusqu'au succès (objets supprimés tôt ou tard) ; b. parité : erreur ignorée, orphelins | **a** (spec §4.4, SC-TRASH-011 ; divergence invisible par l'API) |
| D-T5-3 | Adresse du port de stockage dans T5 : `StorageKeysReleased` part vers Symfony par `SYMFONY_INTERNAL_URL` ; attachment-service le reprendra en T4 de la phase 4 par `STORAGE_INTERNAL_URL=http://web:8088` (D-ATT-5, A-ATT-12), ce qui recréera board-service une fois de plus | a. T5 inchangée (Symfony direct), `STORAGE_INTERNAL_URL` introduite en T4 d'attachment comme prévu ; b. introduire dès T5 `STORAGE_INTERNAL_URL` et les emplacements 8088 vers `api:80`, avec l'amendement autorisé du test U14-T2 de board : une recréation de board en moins plus tard, mais T5 s'élargit au port de stockage | **a** (A-ATT-12 maintenu, T5 reste centrée sur le risque destructif) ; b reste possible si l'utilisateur préfère économiser une recréation |
| D-T5-4 | H1-T5 : grand tableau purgé en une transaction | a. une transaction par élément (atomique, SC-TRASH-013) ; b. lots de cartes, tableau en dernier (non atomique : une restauration pendant la purge rendrait un tableau partiellement vidé) | **a**, sous réserve des mesures de SC-TRASH-014 |
| D-T5-5 | Clôture de la phase 3 (retrait du code Symfony du périmètre, des amonts `api:80` par défaut, des endpoints internes) | a. hors T5, décision ultérieure (spec §11.2 point 6), après T1–T5 basculées et 7 jours sans route servie par Symfony (§11.2 point 3) ; b. tranche de clôture planifiée maintenant | **a** (le code Symfony est la voie de retour arrière ; attachment-service en dépend encore pour la diffusion et le stockage) |
