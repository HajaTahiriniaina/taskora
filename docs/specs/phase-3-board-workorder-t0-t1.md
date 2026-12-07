# Ordre de travail — Phase 3, tranches T0 (socle) et T1 (tableaux, membres, invitations)

```
Fonctionnalité : board-service, socle + tableaux/membres/invitations/corbeille des tableaux
Spec : docs/specs/phase-3-board-service.md (§2–§7, §10, §11), docs/specs/boards-members.md, docs/specs/archives-trash.md, docs/specs/decisions.md (U6–U13)
Contrats : docs/contracts/openapi/board-service.yaml (T0+T1), board-service.internal.yaml, symfony.internal.yaml
Architecture : docs/architecture/backend-hexagonal.md §10 (B-ADR-1 à 12, A9 révisée), docs/architecture/board-migration.md
CI : docs/ci/requests/backend.md, partie « board-service (phase 3) » (Manuel)
Service(s) : board-service (nouveau, services/board-service) + backend Symfony (U8-a, /internal/notifications) + identity-service (INVITATION_CLAIM_URL)
Branche : feat/board-service (aucun push sans accord de l'utilisateur)
0. Manuel        — §6.1 (réponse B4, puis stack) ; en parallèle de l'étape 1 ; mesure board-facts.sql avant RB0 sur accord explicite de l'utilisateur (U11)
1. BackTesteur   — §2 (Java) puis §4.1 (PHPUnit) et §5.1 (identity) : tests rouges
2. BackCodeur    — §3 (board-service), §4.2 (Symfony), §5.2 (identity) : vert sans toucher aux tests
3. BackReviewer  — §7 ; boucle Codeur ↔ Reviewer (3 boucles max, puis remontée à BackAli)
4. Manuel        — §6.2 (workflows CI) dès que l'étape 1 est commitée
5. FrontTesteur  — e2e @board T1 (demande à FrontPierre, §6.3)
6. BackAli+Manuel — répétition RB0–RB9 de T1 (§8)
7. BackAli       — recette (§9), puis Paul — validation
```
Auteur : BackAli, 27/11/2026. Exécuté par le fil principal (BackAli sans outil Agent dans ce run : le fil principal lance chaque étape dans l'ordre). Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés pour le détail.

## 1. Règles communes

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/board-service/pom.xml`, ajout du module dans `services/pom.xml` | **BackTesteur** crée (étape 1) ; BackCodeur peut **ajouter** des dépendances | BackCodeur ne touche ni aux seuils JaCoCo, ni à Surefire/Failsafe (inclusions, tags `compat`, `concurrency`), ni au profil `compat` |
| Squelette de compilation (§2.2) dans `services/board-service/src/main/java/**` | **BackTesteur** crée les signatures (corps `throw new UnsupportedOperationException("BackCodeur")`) ; BackCodeur les implémente | aucune signature publique changée sans l'écrire dans le rapport (BackAli tranche) |
| `services/board-service/src/test/**` | BackTesteur uniquement (hook `protect-tests.sh`) | |
| `backend/tests/**`, `backend/phpunit.dist.xml`, `backend/.env.test` | BackTesteur uniquement | **non protégés par le hook** : BackReviewer contrôle à la main |
| `services/identity-service/src/test/**` | BackTesteur uniquement | une seule addition (§5.1) |
| Reste de `services/board-service/src/main/**`, `services/board-service/Dockerfile`, `backend/src/**`, `backend/config/**`, `backend/migrations/**` (migration §4.2 seulement), `services/identity-service/src/main/**` (§5.2 seulement) | BackCodeur | |
| `docker-compose*.yml`, `docker/mariadb/**`, `frontend/nginx.conf`, `.env.example`, `.github/**`, `backend/docker/entrypoint.sh` | Manuel | |
| `frontend/e2e/board-*.spec.ts` | FrontTesteur | |
| `docs/reviews/**` | BackReviewer (revues), BackAli (recette, répétition) | |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env` ; aucune clé, passphrase, mot de passe ou secret réel dans le dépôt, les tests, les journaux, les rapports.
- **Ne jamais interroger ni modifier la base `taskora` de la stack de travail ni aucune stack `taskora-e2e`** (données personnelles, démonstration client, autre agent). Les tests utilisent Testcontainers ou une stack dédiée `-p taskora-ci-board` / `-p taskora-rehearsal` avec des données synthétiques `@exemple.test`, puis `down -v`.
- board-service n'exécute **aucun DDL** sur `taskora` (B-ADR-1) ; aucun `doctrine:migrations:diff` (R10).
- Maven depuis `services/` : `./mvnw -B -ntp …` (sans Java 25 local : image `maven:3.10.2-eclipse-temurin-25`, socket Docker pour Testcontainers, comme en phase 1).
- Jamais de tests sur des classes compilées avec `-Pquality` ; toujours `clean` entre les deux (A12).

### 1.3 Faits et décisions qui priment sur la spec
Détail : board-migration.md §1 et ADR B-ADR-1 à 12.
1. **E31 confirmé** (FA1–FA3) : `card.due_date` est en heure murale UTC dans les données ; board-service la traitera en UTC (T2, pas en T1).
2. Toutes les autres dates : heure murale `Europe/Paris`, ATOM avec décalage, secondes entières (B-ADR-11).
3. Droits MariaDB minimaux **vérifiés** (FA10) : cascades sans droit sur les tables filles ; `SELECT` par colonne sur `user` sans `password`.
4. Pas de JPA : `JdbcClient` (B-ADR-1). Pas de Spring Data REST (B-ADR-8).
5. Accès : 404 indiscernable pour un non-membre, contrôle **avant** l'analyse du corps (B-ADR-3) ; E12 → 404 `Ressource introuvable.`
6. Corps vide = `{}` ; corps non JSON ou JSON valide **non objet** (tableau compris : `[]`, `[1]`, `"x"`, `42`, `true`, `null`) → 400 `JSON invalide.` (**U13**, E16 étendu à board-service).
7. E22/E23/E28 corrigés en T1 (messages exacts dans le contrat) ; E24 et E13 conservés.
8. `PATCH /api/boards/{id}` répond avec `listCount`/`cardCount` à 0 (reproduit, FA11).
9. Ordres : accueil `created_at DESC, id ASC`, membres par `user_id`, étiquettes par `id`, listes `position, id`, corbeille `deleted_at DESC, id ASC` (corrigés au §13 d'après le miroir SC-BOARD-029 ; si Symfony diffère sur des données sans égalité, c'est le miroir qui a raison et BackAli corrige le contrat).
10. Notifications : messages composés par board-service, livrés par l'outbox à `POST /internal/notifications` (Symfony).
11. **U12** : secrets internes par appelant (B-ADR-5 §6) : board-service vérifie `INTERNAL_SECRET_IDENTITY_TO_BOARD` et envoie `INTERNAL_SECRET_BOARD_TO_SYMFONY` ; Symfony vérifie `INTERNAL_API_SECRET` sur le claim seulement et `INTERNAL_SECRET_BOARD_TO_SYMFONY` sur ses nouveaux endpoints ; identity envoie `INVITATION_CLAIM_SECRET`. **Modifié par le §14 (U14)** : identity envoie toujours `INTERNAL_SECRET_IDENTITY_TO_BOARD` à l'adresse fixe `http://web:8088` ; Symfony l'accepte aussi sur le claim.
12. **U10** : 503 de B-ADR-6 accepté (T4, hors de cet ordre de travail) ; SC-COMMENT-013 à ajuster par Paul avant T4.
13. **U11** : `board-facts.sql` lancé par Manuel seulement, sur accord explicite de l'utilisateur au moment de l'exécution, après la démo, avant RB0 de T1 puis avant T2.

### 1.4 Divergences voulues (exclues du miroir, constante `INTENTIONAL_DIVERGENCES`)
Une entrée par cas, avec sa référence en commentaire : U13 (corps JSON non objet : `[]`, `[1]`, `"x"`) ; E12 (id non numérique) ; E22 (types texte : `title`, `description`, `email`) ; E23 (`withDefaults`, `showCardNumbers`) ; E28 (membre visé inexistant, invitation d'un autre tableau) ; adhésions/invitations concurrentes (409 au lieu de 500). **E1 n'est pas exclu** : U8-a aligne Symfony, le miroir compare donc les cas de non-membre (statut et corps).

## 2. Étape 1 — BackTesteur (Java, tests rouges, commit `test(board): socle T0 et tranche T1`)

### 2.1 Module
- `services/board-service/pom.xml` (parent `services/pom.xml`, module ajouté) : `spring-boot-starter-webmvc`, `spring-boot-starter-jdbc`, `spring-boot-starter-security`, `spring-boot-starter-actuator`, `spring-boot-starter-validation`, `spring-boot-starter-flyway` + `flyway-mysql`, `spring-boot-starter-restclient`, `mariadb-java-client`, `spring-security-oauth2-jose` (Nimbus) (noms Boot 4, comme identity : D5 du §10) ; tests : `spring-boot-starter-test`, `spring-boot-starter-webmvc-test`, `spring-boot-starter-security-test`, `testcontainers-mariadb`, `testcontainers-junit-jupiter`, `archunit-junit5`, `rest-assured`, `openapi-request-validator-restassured` (contre `docs/contracts/openapi/board-service.yaml`), `wiremock-standalone`, **`net.ttddyy:datasource-proxy`** (version à vérifier sur Maven Central et à inscrire au §7 de l'architecture). **Interdits** : `spring-boot-starter-data-jpa`, `spring-boot-starter-data-rest`, `hibernate-*`.
- Surefire `*Test` ; Failsafe `*IT` ; tag `compat` exclu par défaut (profil `-Pcompat`) ; tag `concurrency` inclus ; JaCoCo A12 ; profils `quality` et `security-scan` hérités.

### 2.2 Squelette de compilation (signatures seulement)
Paquets et types de B-ADR-12. Corps : `throw new UnsupportedOperationException("BackCodeur")`. Records de domaine et de commande avec leurs champs ; exceptions de domaine avec message exact ; `ErrorMessages` (constantes de tous les messages du contrat T1). `BoardServiceApplication` démarre (contexte) une fois BackCodeur passé.

### 2.3 Tests à écrire (rouges), par scénario
Nommage : `@DisplayName("SC-… — …")`. Toute réponse d'API est validée contre `board-service.yaml` (`OpenApiValidationFilter`).

| Scénario(s) | Classe(s) | Type | Points obligatoires |
|---|---|---|---|
| Architecture | `HexagonalArchitectureTest` | ArchUnit | 5 règles du §3 ; `JdbcClient`/`java.sql` seulement dans `adapter.out.persistence` ; pas de `jakarta.persistence`, `org.hibernate`, `org.springframework.data.rest` sur le classpath ; `domain`/`application` sans Spring |
| SC-BOARD-020 | `JwtResolutionTest` (unitaire), `JwtSecurityIT` (API), `TokenVectors` (paire générée à l'exécution, chiffrée comme Lexik) | unitaire, sécurité | jeton identity (`uid`) et Symfony (sans `uid`) → même liste ; expiré, `alg:none`, HS256 avec la clé publique, autre clé, `iat` futur, en-tête absent, `uid`/`username` incohérents, compte disparu, `username` absent → corps Lexik exacts + `WWW-Authenticate: Bearer` ; le contexte ne contient **ni** clé privée **ni** passphrase (`BoardSecretsConfigTest`) |
| SC-BOARD-021 | `AccessMatrixIT` | sécurité | matrice générée depuis le contrat : chaque opération T1 × {owner, admin, member, non-membre, anonyme} × {ressource d'Alice, id inexistant} × {corps valide, invalide, non JSON} ; non-membre ≡ inexistant (statut, corps, **tous** les en-têtes) ; **0 écriture** (empreinte des tables) et 0 message d'outbox ; membre retiré → 404 dès la requête suivante |
| SC-BOARD-021 (politique) | `BoardAccessPolicyTest` | unitaire | toutes les branches de B-ADR-3 |
| SC-BOARD-024 | `ErrorFormatIT` | API | non JSON → `JSON invalide.` ; corps vide sur `favorite` = `{}` ; **U13** : `[]`, `[1]`, `"x"`, `42`, `true`, `null` sur `POST /boards`, `PATCH /boards/{id}`, `POST …/members`, `PATCH …/members/{userId}` → 400 `JSON invalide.` sans écriture (et, pour un non-membre, 404 d'abord) ; `abc`, `0`, `-1`, `99999999999` → 404 `Ressource introuvable.` ; 500 simulé → `Erreur interne du serveur.` sans trace ; trim PHP et troncature 160/180 en points de code (emoji) |
| SC-BOARD-025 | `NotificationOutboxIT` (WireMock `/internal/notifications`) | intégration | ajout d'un membre : `board_invite` + `member_joined` aux bons destinataires, textes exacts, jamais l'acteur ; Symfony KO 2 min (WireMock 503) → réponse 201 puis livraison ; rejeu même `eventId` ; requête en 409 → aucun message ; WireMock 401 → `FAILED`, journal `ERROR`, pas de boucle ; corps conforme au schéma `NotificationRequested` |
| SC-BOARD-026 | `LogHygieneIT` | sécurité | journaux capturés d'un parcours T1 : 0 jeton, secret, mot de passe ; 0 e-mail en `INFO` |
| SC-BOARD-027 | `ProfileFreshnessIT` | intégration | changement de `name`/`avatar_color` dans `taskora.user` entre deux requêtes → visible dans `members` |
| SC-BOARD-028 | `LegacyClockTest`, `DateCompatibilityIT` | unitaire, intégration | horloge injectée, fuseaux de test, heure ambiguë d'octobre, heure inexistante de mars ; `joinedAt`, `createdAt`, `deletedAt`, `purgeAt` = `deletedAt` + 30 j (Paris) ; écriture board-service relue en SQL brut = heure murale Paris |
| R1/R2 (FA10) | `BoardDbPrivilegesIT`, `TaskoraSchemaUntouchedIT` | intégration | compte `board` créé avec **exactement** board-migration.md §3 ; `ALTER TABLE taskora.card` refusé ; `SELECT password` refusé ; cascade `DELETE FROM board` vers `attachment`/`notification` ; empreinte `information_schema` de `taskora` identique avant/après démarrage ; Flyway ne crée que `board.*` |
| SC-BOARD-001 | `CreateBoardIT`, `DefaultBoardContentTest` | API, unitaire | contenu par défaut exact (titres, couleurs, positions) ; `withDefaults:false` ; `background` hors liste ignoré ; `description` stockée brute ; owner ; 201 conforme ; une transaction (panne injectée → rien) |
| SC-BOARD-002, 008 | `ListMyBoardsIT` | API | tri `created_at DESC, id DESC` (égalités de `created_at`) ; compteurs (listes archivées/corbeille, cartes archivées/corbeille exclues) ; favori par membre ; tableaux dans la corbeille absents |
| SC-BOARD-003, 004, 018 | `GetBoardIT` | API | coquille complète ; listes ouvertes `position, id` ; `trelloFiles` (statuts ≠ `done`) ; invitations visibles par un simple membre ; inexistant → `Tableau introuvable.` ; corbeille → `Ce tableau est dans la corbeille.` (membre) |
| SC-BOARD-005 | `UpdateBoardIT` | API | champs absents inchangés ; `description` `""`/`"0"` → `null` ; compteurs à 0 dans la réponse ; E22/E23 (§1.4) sans écriture partielle |
| SC-BOARD-006 (surchargé E1) | dans `AccessMatrixIT` | sécurité | 404 `Tableau introuvable.` |
| SC-BOARD-007, SC-TRASH-007 (lecture, restauration) | `TrashBoardIT` | API | propriétaire seul (403 message exact) ; liste de corbeille du propriétaire seulement, tri `deleted_at DESC, id DESC`, `deletedBy`, `purgeAt` ; restauration : non-membre → 404 `Ce tableau n’est pas dans la corbeille.`, admin → 403 ; tableau non supprimé → 404 |
| SC-BOARD-009–013 | `AddMemberIT`, `InvitationEmailTest` | API, unitaire | e-mail trim → troncature 180 → minuscules → `FILTER_VALIDATE_EMAIL` (golden d'identity réutilisé) ; collation (casse, espaces finaux) pour trouver le compte ; `role` → `member` par défaut ; 201/202/409 exacts ; simple membre → 403 ; E24 conservé (invitation `admin` → `member` à la consommation) |
| SC-BOARD-014, 032 | `ChangeMemberRoleIT`, `MembershipRulesTest`, `OwnerInvariantConcurrencyIT` (`@Tag("concurrency")`) | API, unitaire, concurrence | ordre des contrôles du contrat ; `owner` → 400 ; propriétaire visé → 403 ; auto-rétrogradation ; 100 opérations concurrentes → exactement un `owner` (V4) |
| SC-BOARD-015, 016, 033 | `RemoveMemberIT`, `RemoveVsAssignConcurrencyIT` (`concurrency`) | API, concurrence | désassignation de toutes les cartes du tableau ; `member_removed` sauf départ volontaire ; propriétaire → 403 ; course retrait / assignation simulée en SQL (T2 n'existe pas encore : l'assignation concurrente est simulée par une transaction JDBC qui prend `LOCK IN SHARE MODE` puis insère) → V5 vert sur 100 exécutions |
| SC-BOARD-017, 031 | `MembershipConcurrencyIT` (`concurrency`) | concurrence | N ajouts / N invitations simultanés (casses différentes) → 1 ligne, N−1 × 409, 0 × 500 |
| SC-BOARD-012, 035 | `CancelInvitationIT`, `NoAccountEnumerationIT` | API, sécurité | E28 : réponses identiques pour « existant non membre » et « inexistant » |
| SC-BOARD-029 | `BoardQueryCountIT` | intégration | nombre de requêtes SQL **identique** pour 1 tableau et 200 tableaux / 300 listes (`GET /api/boards` ≤ 4 ; `GET /api/boards/{id}` ≤ 9) |
| SC-BOARD-030, SC-IDENT-005 | `ClaimInvitationsIT` | API, intégration | contrat identique à `identity-service.internal.yaml` (validation du schéma) ; 2 tableaux dont un dans la corbeille ; rejeu → `claimed:0` ; secret absent/faux → 401 ; utilisateur absent → 404 ; e-mail différent → 409 ; déjà membre → invitation supprimée sans notification ; `board_invite` par l'outbox avec l'inviteur comme acteur (ou « Quelqu'un ») |
| A18, U12 (secrets) | `InternalSecretRequiredTest`, `InternalSecretPerCallerIT` | config, sécurité | `INTERNAL_SECRET_IDENTITY_TO_BOARD` ou `INTERNAL_SECRET_BOARD_TO_SYMFONY` vide, ou les deux égaux → le contexte ne démarre pas (message citant la variable, jamais la valeur) ; `/internal/invitations/claim` refuse (401 `Accès interne refusé.`) `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `INTERNAL_API_SECRET` et un secret aléatoire, accepte seulement `INTERNAL_SECRET_IDENTITY_TO_BOARD` ; `SymfonyNotificationClient` envoie `INTERNAL_SECRET_BOARD_TO_SYMFONY` (WireMock vérifie l'en-tête) ; aucune variable `INTERNAL_API_SECRET` lue par board-service |
| `verify` | `VerifyInvariantsIT` | intégration | V1–V8 sur jeux sains et corrompus ; `baseline` puis `check` ; code de sortie 0/2/1 ; sortie = nombres seulement |
| Outbox | `OutboxRelayIT` | intégration | `SKIP LOCKED` avec deux relais ; backoff ; classement 200/400/401/404/409/5xx/délai ; purge des `DELIVERED` > 30 j |
| Miroir (`@Tag("compat")`) | `BoardMirrorCompatibilityTest`, `MirrorScopeTest`, `CrossWritesCompatTest` (SC-BOARD-023), `CrossClaimCompatTest` (SC-BOARD-030 rejeu croisé), `RoutingCompatTest` (SC-BOARD-022) | compatibilité | mêmes requêtes contre Symfony (8081) et board-service (8083) sur la **même base** de la stack `taskora-ci-board` ; JSON sémantique ; `INTENTIONAL_DIVERGENCES` (§1.4) ; `MirrorScopeTest` vérifie que chaque opération T1 du contrat est couverte par le miroir ou listée en divergence |

- Fixture versionnée `src/test/resources/fixtures/board-reference.sql` : données **synthétiques** du §9.2 de la spec restreintes à T1 (3 tableaux dont un importé et un dans la corbeille, 4 rôles, invitations, listes ouvertes/archivées/corbeille, cartes pour les compteurs, fichiers Trello en attente, horodatages égaux pour éprouver les tris), comptes `@exemple.test`, hashes factices.
- Schéma `taskora` des IT : fichier généré depuis les migrations Doctrine selon la réponse de Manuel à B4 (§6.1) ; tant qu'elle n'est pas là, BackTesteur s'arrête après l'écriture des tests et le signale.
- Sortie attendue : `./mvnw -B -ntp -pl board-service -am verify` **compile** et échoue (tests rouges, aucune erreur de compilation). Rapport : liste des classes, nombre de tests par scénario, commit de référence `<sha-test-board>`.

## 3. Étape 2 — BackCodeur (board-service, commit `feat(board): socle T0 et tranche T1`)
Implémenter le squelette jusqu'au vert, **sans toucher aux tests**. Contraintes :
1. Hexagone de B-ADR-12 ; cas d'utilisation Java purs ; transactions par `UnitOfWorkPort` ; reprise sur interblocage (B-ADR-4 §4).
2. `JdbcClient` partout, SQL paramétré, `UPDATE` des seules colonnes modifiées ; requêtes de lecture groupées (B-ADR-8) ; aucun cache.
3. Politique d'accès avant l'analyse du corps (`RawJsonBody` + `RequestBodyParser`) ; `PathIdConverter` (E12).
4. Verrous : adhésion visée `FOR UPDATE` ; index uniques traduits en 409 ; mise à jour conditionnelle `role <> 'owner'`.
5. Outbox (`board.outbox_message`, Flyway V1, V2) ; livraison asynchrone après validation + relais 5 s ; `SymfonyNotificationClient` (`RestClient`, délais 1 s / 3 s).
6. `LegacyClock` (Paris) ; `PhpString` et validation d'e-mail portées d'identity (copie, pas de dépendance entre modules).
7. Sécurité : filtre Lexik dupliqué d'identity (B-ADR-2), clé publique seule ; `InternalSecretFilter` sur `/internal/**` ; CSRF désactivé (API sans état, même justification qu'A16) ; démarrage refusé si secret vide ou `sql_mode` sans `STRICT_TRANS_TABLES`.
8. `BoardCliRunner` : `--board.verify=baseline|check`, `--board.outbox-drain`.
9. Marqueur `X-Taskora-Backend: board` seulement si `BOARD_ROUTING_MARKER=on`.
10. Journaux : jamais de jeton, secret, e-mail en `INFO`, titre ou description ; niveaux SQL du pilote à `OFF` pour les erreurs qui citent des valeurs (comme A18).
11. `Dockerfile` multi-étapes (digests épinglés, non root, 8080/8091), copié du modèle d'identity.
- Vert attendu : `verify` complet (hors `compat`), `-Pquality` à 0 violation, `rewrite:dryRun` vide. Rapport : écarts, tests jugés faux (sans les modifier), versions ajoutées.

## 4. Backend Symfony (U8-a et `/internal/notifications`)

### 4.1 BackTesteur (PHPUnit, rouges, commit `test(backend): accès 404 et notifications internes`)
| Test | Scénarios | Points |
|---|---|---|
| `tests/Controller/BoardAccess404Test.php` | SC-BOARD-021 (U8-a), SC-BOARD-006, SC-BOARD-034 | même matrice que `AccessMatrixIT` sur les routes **T1 et T2–T5 encore servies par Symfony**, y compris pièces jointes et fichiers Trello : non-membre → 404 avec le message du §5.3 de la spec (`Tableau introuvable.` pour `/api/boards/{id}/**`, `Ressource introuvable.` pour les ressources enfants, `Cet élément n’est pas dans la corbeille.` / `Ce tableau n’est pas dans la corbeille.` pour `/api/trash/**`) ; non-membre + élément dans la corbeille → message du non-membre (plus de fuite « dans la corbeille ») ; membre : messages actuels ; gestion → 403 inchangé |
| `tests/Controller/InternalNotificationsTest.php` | SC-BOARD-025 | contrat `symfony.internal.yaml` ; secret absent/faux/vide côté serveur → 401 ; jamais l'acteur ; doublons ; destinataire inconnu ignoré ; `boardId`/`cardId` inexistant → `created:0` ; rejeu `eventId` → `created:0` sans push ; push mis en file avec titre/URL/étiquette actuels ; transaction (panne → ni notification ni reçu) |
| `tests/Controller/InternalSecretPerCallerTest.php` | U12 | `/internal/notifications` : refuse `INTERNAL_API_SECRET` (secret d'identity) et un secret aléatoire, accepte `INTERNAL_SECRET_BOARD_TO_SYMFONY` ; `/internal/invitations/claim` : refuse `INTERNAL_SECRET_BOARD_TO_SYMFONY`, accepte `INTERNAL_API_SECRET` ; les deux variables égales ou l'une vide → 401 partout où elle protège |
| `tests/Migrations/InternalEventReceiptMigrationTest.php` | R1, R10 | `migrate` puis `doctrine:schema:validate` vert ; `down()` réversible ; aucune autre table modifiée |
| Non-régression | — | suite existante verte (claim, etc.) |
Commit de référence `<sha-test-backend>`.

### 4.2 BackCodeur-sur-Symfony (commit `feat(backend): accès 404 (U8-a) et notifications internes`)
- `BoardAccess` : non-membre → `NotFoundHttpException` ; message selon le contexte (`member()` pour `/api/boards/{id}/**` → `Tableau introuvable.` ; nouvelle méthode pour les ressources enfants → `Ressource introuvable.`) ; tableau dans la corbeille : `Ce tableau est dans la corbeille.` **seulement** pour un membre.
- `ApiController::find()` : le contrôle « dans la corbeille » passe **après** le contrôle d'accès (nouvelle méthode `findForMember()` utilisée par les 31 appels) ; `TrashController::trashed()` et `ownedTrashedBoard()` : non-membre → 404 du §5.3.
- `InternalNotificationController` (`POST /internal/notifications`) + entité/migration `internal_event_receipt` écrite à la main (board-migration.md §2.1) ; secret **`INTERNAL_SECRET_BOARD_TO_SYMFONY`** (U12), vérifié par un service commun `InternalCaller` (`hash_equals`, refus si vide ou égal à l'autre secret) ; `InternalInvitationController` garde `INTERNAL_API_SECRET` seul.
- Interdit : modifier `backend/tests/**`, générer un diff Doctrine, stager `backend/src/Service/TrelloImporter.php` s'il porte une modification sans rapport.

## 5. identity-service (`INVITATION_CLAIM_URL`)
### 5.1 BackTesteur (commit `test(identity): URL de consommation des invitations`)
`InvitationClaimUrlConfigTest` : défaut URL = `SYMFONY_INTERNAL_URL`, défaut secret = `INTERNAL_API_SECRET` ; `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` explicites utilisés **ensemble** par `SymfonyInvitationClaimClient` (WireMock sur deux ports, chacun n'acceptant que son secret : un message envoyé à la mauvaise cible avec le mauvais secret → 401 → `FAILED`) ; secret de claim vide → refus de démarrer ; aucun autre comportement modifié (suite existante verte).
### 5.2 BackCodeur (commit `feat(identity): URL de consommation des invitations configurable`)
Propriétés `identity.invitations.claim-url` (`INVITATION_CLAIM_URL`, défaut `${SYMFONY_INTERNAL_URL}`) et `identity.invitations.claim-secret` (`INVITATION_CLAIM_SECRET`, défaut `${INTERNAL_API_SECRET}`, U12), lues au moment de l'envoi ; rien d'autre. Changement minimal : **la bascule d'identity n'est pas retardée** ; si ce commit arrive après la bascule d'identity, il suit la procédure normale (revue, CI).

## 6. Manuel
### 6.1 Avant et pendant l'étape 1
1. Répondre à la question **B4** (schéma `taskora` des IT généré depuis les migrations Doctrine, contrôlé en CI) dans `docs/ci/requests/backend.md` §B6.
2. Stack : trois secrets internes distincts par appelant (U12, demande CI §B3 point 5 bis) ; service `board` (profil `board`), `docker-compose.board-dev.yml` (127.0.0.1:8083), init `board` + droits exacts (board-migration.md §3), variables nginx `BOARD_T1_UPSTREAM`…`T5` avec les expressions du §5.2, `INVITATION_CLAIM_URL` pour identity, `.env.example`. Le service `board` reste non démarrable tant que l'image n'existe pas (profil).
### 6.2 Dès le commit de l'étape 1
Workflows `board-service.yml`, `board-security.yml`, `board-compat.yml`, zones `changes`, `ci-gate` (demande §B1–B5). Les jobs sont rouges jusqu'à l'étape 2 : c'est attendu.
### 6.3 Demande à FrontPierre (via Paul)
e2e `@board` T1 (`frontend/e2e/board-*.spec.ts`) : accueil, création, coquille, favori, membres (ajout, invitation, rôle, retrait, départ), corbeille des tableaux, inscription d'un invité (SC-IDENT-005), toast « Tableau introuvable. » pour un non-membre ; matrice `BOARD_T1_UPSTREAM` = `api:80` / `board:8080`.

## 7. Étape 3 — BackReviewer (rapport `docs/reviews/<date>-board-t0-t1.md`)
Périmètre : `services/board-service/**`, `services/pom.xml`, `backend/src/**` et `backend/migrations/**` touchés, `services/identity-service/src/main/**` touchés.
1. **Intégrité des tests** : `git diff <sha-test-board>..HEAD -- services/board-service/src/test`, `git diff <sha-test-backend>..HEAD -- backend/tests backend/phpunit.dist.xml backend/.env.test`, idem identity : **vides**, sauf les commits de BackTesteur autorisés au §10 (D1 schéma régénéré, D7 test du push), dont le contenu est contrôlé selon le §10. Aucun `@Disabled`, `assumeTrue`, tag exclu, seuil baissé, exclusion JaCoCo/Sonar ajoutée.
2. Outils : `verify`, `-Pquality` (après `clean`), `rewrite:dryRun`, Sonar si disponible, `dependency-check` si la clé NVD est disponible en CI, Trivy de l'image.
3. Contrôles ciblés : aucun DDL ni `doctrine:migrations:diff` ; droits du compte `board` = §3 ; pas de clé privée ni passphrase dans board-service ; pas de JPA ni Spring Data REST ; politique d'accès avant le corps dans **chaque** cas d'utilisation ; `UPDATE` partiels ; ordre de verrouillage ; aucun appel réseau dans une transaction ; journaux sans données personnelles ; SQL sans concaténation de valeur (seuls des noms validés `[a-z_]+`) ; `INTENTIONAL_DIVERGENCES` = §1.4 exactement.
4. Symfony : 404 du §5.3 sur toutes les routes (y compris pièces jointes), aucune régression de la suite existante, migration additive à la main.
5. Classement bloquant / majeur / mineur ; tout bloquant renvoie à BackCodeur (3 boucles max).

## 8. Répétition du retour arrière de T1 (RB0–RB9)
Procédure : board-migration.md §7. Stack neuve `-p taskora-rehearsal` (ports libres en 127.0.0.1, secrets éphémères jamais affichés), données synthétiques via l'API Symfony, **jamais** `taskora` ni `taskora-e2e`. Prérequis : étapes 1–3 vertes, CI `board-*` et `backend-phpunit` verts, e2e `@board` T1 disponibles, U8-a déployé dans l'image Symfony de la stack. Compte rendu chiffré `docs/reviews/<date>-board-t1-rollback-rehearsal.md` (BackAli, Manuel). Points propres à T1 : RB2/RB4 commutent **aussi** `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` (U12) ; RB3 vérifie qu'un appel au claim de board-service avec `INTERNAL_API_SECRET` est refusé (401) ; RB5 inscrit un invité avec le claim servi par Symfony puis RB7 avec board-service ; `verify` en RB1, RB6 et après RB7.

## 9. Recette BackAli et critères de sortie T0 + T1 (spec §11.1)
1. Scénarios critiques T0/T1 `validé`, importants au moins `vert` (matrice `docs/specs/traceability.md`, mise à jour par Paul).
2. Miroir T1 vert contre les deux amonts en CI (`board-compat`), divergences limitées au §1.4.
3. e2e `@board` T1 verts sur les deux amonts.
4. Rapport BackReviewer sans bloquant ; intégrité des tests prouvée.
5. Répétition RB0–RB9 réussie ; `verify` vert ; outbox sans `FAILED`.
6. PHPUnit verts (U8-a, `/internal/notifications`) ; identity pointe vers board-service en recette, SC-IDENT-005 vert.
7. Faits F0–F13 mesurés (board-migration.md §1.4) **avant** RB0, par Manuel, sur accord explicite de l'utilisateur donné au moment de l'exécution (U11) ; seconde mesure avant T2 ; un écart à FA5/FA6 renvoie à BackAli.
8. Latence : suivi (U5) ; L5 (0 × 5xx) exigé.
Bascule réelle de T1 : seulement après accord explicite de l'utilisateur, hors heures de pointe, annoncée (U9-a), U8-a déployé **avant** ou **dans la même opération**.

## 10. Décisions après l'étape 1 (BackAli, 27/11/2026)
Contexte : étape 1 terminée par BackTesteur (`7cc304c` board-service, `1bec312` PHPUnit, `a183598` identity). Résultats rouges attendus : board unitaires 233 (206 rouges), IT 371 (362 rouges, faute d'`application.yml` et de Flyway), PHPUnit 108 (85 rouges), identity 9 (7 rouges). Commits de référence pour BackReviewer : `<sha-test-board>` = `7cc304c`, `<sha-test-backend>` = `1bec312`, `<sha-test-identity>` = `a183598` (plus les commits autorisés par D1 et D7 ci-dessous). Aucun point ci-dessous ne revient à l'utilisateur : chacun est tranché par la spec, une décision existante ou le code Symfony.

| # | Question | Décision | Qui fait quoi |
|---|---|---|---|
| D1 | `taskora-schema.sql` dérivera après la migration `internal_event_receipt` | **Reste sous la règle des tests** (pas d'exception au hook ni à l'intégrité). Raisons : c'est la référence sur laquelle tournent toutes les IT (un Codeur qui le touche pourrait affaiblir une contrainte) ; une exception rendrait la règle « `src/test/**` intouchable » moins simple à contrôler ; le coût est un commit d'une commande. | **BackCodeur** : commit `feat(backend)` avec la migration ; ne lance **pas** `taskora-schema.sh` (le script écrit dans `src/test/**`). **BackTesteur** : juste après, `docker/mariadb/tools/taskora-schema.sh` puis commit `test(board): schéma taskora régénéré` de ce seul fichier. **BackReviewer** : `taskora-schema.sh --check` = 0 ; le diff du fichier ne contient que l'en-tête (nombre de migrations, dernière version) et `DROP`/`CREATE TABLE internal_event_receipt` ; auteur du commit = BackTesteur. Entre les deux commits, `--check` est rouge en CI : attendu. |
| D2 | Recette B6 : `MARIADB_USER` et digest | Noté, rien à trancher. Les IT fixent `MARIADB_USER=taskora` et passent l'image par digest seul (`mariadb@sha256:e1d5…` + `asCompatibleSubstituteFor("mariadb")`, Testcontainers refuse « étiquette + digest ») ; Manuel corrige B6 et l'init en parallèle. | **Manuel** : B6 et `10-taskora-init.sh`. Le digest est dupliqué dans `BoardDatabase.IMAGE` : toute montée du digest de `docker-compose.yml` demande un commit de BackTesteur (Manuel peut ajouter un contrôle d'égalité dans `board-build`, facultatif). |
| D3 | `listCount` de `POST /api/boards` : Symfony 4, contrat « compteurs à 0 » | **Symfony a raison, le contrat était faux** (`Presenter::board` reçoit les listes créées avec 0 carte : `listCount` = nombre de listes, `cardCount` = 0). Ce n'est pas une décision produit : on reproduit l'existant, comme pour tout le contrat. La règle « compteurs à 0 » (FA11) ne concerne **que** `PATCH /api/boards/{id}`. | **BackAli** : contrat corrigé (`createBoard`). **BackTesteur** : rien (`CreateBoardIT` attend déjà 4, et 0 avec `withDefaults:false`). **BackCodeur** : `listCount` = nombre de listes créées, `cardCount` 0, chaque liste `cardCount: 0`. |
| D4 | Bornes SC-BOARD-029 et résolution du jeton | **Confirmé** : les bornes ≤ 4 / ≤ 9 portent sur le cas d'utilisation ; la résolution de l'utilisateur par le filtre (B-ADR-2) ajoute exactement 1 requête (bornes mesurées 5 et 10, comme `BoardQueryCountIT`). Écrit dans B-ADR-8 point 4. | **BackCodeur** : 1 seul `SELECT` sur `taskora.user` dans le filtre ; toute autre lecture compte dans la borne du cas d'utilisation ; même nombre de requêtes pour non-membre et inexistant. |
| D5 | Démarreurs Spring Boot 4 | **Accepté** : `spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-restclient` (modularisation de Boot 4, mêmes noms qu'identity). | **BackAli** : §2.1 corrigé. Rien d'autre. |
| D6 | Message « dans la corbeille » sur `/api/boards/{T}/archived` (membre) | **Le test a raison** : §5.3 (« Membre, tableau dans la corbeille → `Ce tableau est dans la corbeille.` ») s'applique à toutes les routes `/api/boards/{id}/**` ; U8-a impose les messages du §5.3. Aujourd'hui seules `archived`, `archived-lists` et `trello-files` (qui passent par `ApiController::find()`) répondent `Cet élément est dans la corbeille.` ; les autres routes du tableau répondent déjà `Ce tableau…`. Uniformisation couverte par U8-a, pas une nouvelle décision produit. | **BackAli** : §5.3 précisé (ambiguïté « comme aujourd'hui » retirée). **BackTesteur** : rien. **BackCodeur (Symfony)** : `findForMember()` appliqué au tableau sur ces trois routes → membre : `Ce tableau est dans la corbeille.` ; non-membre : `Tableau introuvable.` ; ressources enfants inchangées (`Cet élément est dans la corbeille.` pour un membre). board-service fera de même en T2. |
| D7 | Clés VAPID absentes : `testPushQueued` en `markTestIncomplete` | **Refusé en l'état** : un test incomplet est un affaiblissement (§7 point 1). De plus le test est faux même avec VAPID : `PushFlushSubscriber` vide la file sur `kernel.terminate`, que le client de test déclenche ; la file lue après la requête est donc toujours `[]` (et l'assertion « aucun push au rejeu » de `testReplayIsIdempotent` ne prouve rien). | **BackTesteur**, avant BackCodeur, commit `test(backend): push des notifications internes vérifiable` : (1) poser dans `ApiTestCase` une paire VAPID **générée à l'exécution** (`Minishlink\WebPush\VAPID::createVapidKeys()`), comme les secrets factices, restaurée en `tearDown`, jamais commitée ; (2) capturer la file **avant** le vidage (écouteur `KernelEvents::TERMINATE` de priorité > 0 ajouté au répartiteur du conteneur de test, ou double de `PushSender` dans le conteneur de test) ; (3) supprimer `markTestIncomplete` ; (4) appliquer la même capture au test de rejeu (file vide attendue). Aucun appel réseau : Dora n'a pas d'abonnement push. **BackReviewer** : vérifie que ce commit ne retire aucune assertion. **BackCodeur** : rien de plus (`PushSender::queue` existant). |
| D8 | `backend/.env.test` non lu ; secrets factices posés par les tests | **Accepté** : c'est plus explicite (chaque test choisit ses valeurs, y compris vide et égales pour U12) et ne dépend pas du chargement de dotenv. Conditions : valeurs visiblement factices, restaurées en `tearDown` ; aucun secret ajouté à `backend/.env.test` ; le code de production ne doit pas compter sur `.env.test`. | **Manuel** : la phrase de B3 point 5 bis « valeurs factices distinctes dans `backend/.env.test` » est caduque pour les nouveaux secrets ; garder l'`unset` des variables réelles dans `backend-phpunit`. |
| D9 | `datasource-proxy` 1.11.1 au §7 | **Fait** : vérifiée sur Maven Central (dernière release), ajoutée au §7 de `backend-hexagonal.md` (et nom exact du validateur OpenAPI, `openapi-request-validator-*` 3.0.0). | — |
| D10 | `MirrorScopeTest` non tagué `compat` ; secrets lus par les tests `compat` | **Accepté** : `MirrorScopeTest` est statique (contrat + constantes du miroir, sans stack), il doit tourner dans `verify` comme celui d'identity. Les tests `compat` lisent `INTERNAL_API_SECRET`, `INTERNAL_SECRET_IDENTITY_TO_BOARD`, `INTERNAL_SECRET_BOARD_TO_SYMFONY` dans l'environnement et échouent explicitement (nom de la variable, jamais la valeur) s'ils manquent. | **Manuel** (`board-compat`) : exporter les trois secrets éphémères (les mêmes que ceux de la stack, masqués) dans l'environnement de l'étape Maven `-Pcompat`. |

### Fusion `b5a8b49` (docs/ci/requests/backend.md)
Vérifiée : par rapport au côté `feat/board-service` (`e56b2d0`), la fusion n'ajoute que les suites de la recette identity venues de `main` (N2, N7, ligne OWASP et m10 mises à jour) ; par rapport à `main` (`9946d1e`), elle ne retire aucune ligne. La demande board-service (B1–B6) est reprise mot pour mot. **OK**, rien à corriger.

### Consignes pour BackCodeur (en plus des §3, §4.2, §5.2)
- Attendre le commit D7 de BackTesteur avant de lancer la suite PHPUnit de référence.
- D1 : ne jamais exécuter `taskora-schema.sh` ; signaler dans le rapport le commit de la migration pour que BackTesteur régénère le schéma.
- D3, D4, D6 : comportements ci-dessus.

## 11. Décisions après l'étape 2 (BackAli, 27/11/2026)
Contexte : étape 2 terminée par BackCodeur (`0434d8f` board-service, `a62f2c4` identity, `43c03c1` Symfony avec la migration `Version20261128000100`). Intégrité vérifiée (aucun fichier de test modifié). Résultats : identity vert ; PHPUnit 110/110 ; board unitaires 232/233 ; board IT 358/371 (+1 coupure réseau ponctuelle `CreateBoardIT` → `PoolInitialization` vers `host.docker.internal` : infrastructure, à relancer, aucune action), **avec** les deux contrats corrigés (E1, E2). Chaque point a été vérifié dans le test, la spec et le comportement réel de Symfony/PHP (`backend/vendor`, PHP 8.4.28 dans `dunglas/frankenphp:1-php8.4-alpine`). **Aucun point ne revient à l'utilisateur** : tous sont tranchés par la reproduction de Symfony (A1, B-ADR-2), une ADR ou le contrat.

### 11.1 Contrats (faits par BackAli dans ce commit)
| # | Point | Décision |
|---|---|---|
| E1 | `UserSummary` / `BoardSummary` en `additionalProperties: false`, réutilisés en `allOf` par `Member` / `Board` → toute réponse refusée | **Contrat faux, corrigé** sans perte de rigueur (B-ADR-13) : bases composables `UserFields` et `BoardSummaryFields` sans `additionalProperties` ; schémas finaux `UserSummary`, `Member`, `BoardSummary`, `Board` en `allOf` + `unevaluatedProperties: false`. Vérifié sur conteneur jetable avec le validateur des IT (`openapi-request-validator-core` 3.0.0) : réponses conformes acceptées ; champ en trop refusé dans `Member`, `BoardSummary` (accueil et `PATCH`), `Board`, et dans un `Member` imbriqué ; champ requis manquant refusé. `MirrorScopeTest` 3/3 vert ; IT `GetBoardIT`, `ListMyBoardsIT`, `UpdateBoardIT`, `ChangeMemberRoleIT`, `CreateBoardIT`, `ClaimInvitationsIT`, `NotificationOutboxIT` : 91 tests, seul échec `UpdateBoardIT.description[4]` (E8, test faux). |
| E2 | `NotificationRequested` porte `$schema` et `$id` → `#/components/schemas/NotificationType` résolu contre `https://taskora.local/…`, contrat non chargeable | **Contrat faux, corrigé** : `$schema`/`$id` retirés, version portée par `x-schema-id: taskora.board.NotificationRequested/v1` (B-ADR-13 point 2). Même défaut latent corrigé dans `identity-service.internal.yaml` (`UserRegistered`, `UserProfileUpdated`). Vérifié : `symfony.internal.yaml` → `board-service.internal.yaml` se charge, corps conforme accepté, type inconnu et champ en trop refusés. |

### 11.2 Tests signalés faux par BackCodeur
| # | Test | Verdict et justification | Correction attendue |
|---|---|---|---|
| E3 | `InvitationEmailTest.truncatedThenValidated`, `AddMemberIT.longEmail` | **Test faux.** Symfony : `mb_substr(trim(…), 0, 180)` puis `mb_strtolower` puis `filter_var(FILTER_VALIDATE_EMAIL)`. Le vecteur tronqué (`a×60@b×60.c×58`) est **valide** en PHP 8.4.28 (vérifié) → Symfony répond 202. La spec (SC-BOARD-031 : « tronqué à 180 puis 400 si invalide ») est respectée par le code. | BackTesteur, voir 11.4 (T1, T2). |
| E4 | `JwtSecurityIT.notFound[5]` (`"bearer x"`) | **Test faux.** `AuthorizationHeaderTokenExtractor::extract` compare le préfixe par `strcasecmp` (vérifié dans `backend/vendor`, §8.1) : `bearer x` → jeton `x` extrait → `Invalid JWT Token`. identity fait de même. | 11.4 (T3). |
| E5 | `DateCompatibilityIT.summerWrite`/`winterWrites`, `OutboxRelayIT.backoff`, `AddMemberIT.invite`, `TrashBoardIT.ownerTrashes` | **Test faux (support).** `BoardDatabase.query` fait `rs.getObject(i)` : MariaDB Connector/J rend `java.sql.Timestamp` pour `DATETIME` (3.5.11 et 4.0.0) ; les tests attendent `LocalDateTime`. Correction **unique** dans le support, sans toucher aux assertions. | 11.4 (T4). |
| E6 | `DateCompatibilityIT.purgeAcrossDst` | **Test faux.** Tableau 101 supprimé le 10/10, fixtures 103 et 105 dans la corbeille au 25/11 09:30 ; ordre `deleted_at DESC, id DESC` (§1.3 point 9) → 105, 103, 101 : `.get(0)` lit 105. | 11.4 (T5). |
| E7 | `BoardQueryCountIT.homeConstant`/`shellConstant` | **Test faux.** `INSERT INTO taskora.label … SELECT …, id FROM taskora.board_list` met l'id **de la liste** dans `label.board_id` → violation de `FK_EA750E8E7EC5785`. | 11.4 (T6). |
| E8 | `UpdateBoardIT.description[4]` | **Test faux.** `@CsvSource` retire les espaces d'une valeur non quotée : attendu `garde` au lieu de `  garde  `. Symfony stocke la description telle quelle (`$data['description'] ?: null`). | 11.4 (T7). |
| E9 | `TaskoraSchemaUntouchedIT` (19 tables) | **À mettre à jour avec D1** : la migration `internal_event_receipt` porte `taskora` à 19 tables Doctrine + `doctrine_migration_versions` = 20. | 11.4 (T8, T9). |

### 11.3 Signatures et écarts de BackCodeur
| # | Point | Décision | Consigne |
|---|---|---|---|
| E10 | `BoardRepositoryPort.titleOf(BoardId)` ; `OutboxPort.append(NotificationRequested, BoardId)` ; `UserDirectoryPort.findByIdMatching(UserId, String)` + `MatchedUser` ; `LegacyClock.instantOf` ; `RawJsonBody.of` ; `DomainMessages` ; `@Nullable` type-use ; constructeurs avec ports | **Validés** (B-ADR-12 mis à jour). `findByIdMatching` respecte D4 : une requête, égalité d'e-mail calculée en SQL (collation de la colonne). | BackCodeur : `append(NotificationRequested)` à un argument ne doit plus écrire `aggregate_id = 0` quand `boardId` est nul : `IllegalArgumentException` (seule la surcharge à deux arguments sert pour `member_removed`). |
| E11 | `PhpJsonEncoder` non implémenté | **Validé** : aucune route T1 n'écrit de colonne R5 (`activity.data`, `custom_field.options`, `custom_field_value.value`) ; vérifié dans `BoardController`/`TrashController` Symfony. | Implémentation **en T2** avec golden PHP (prérequis bloquant de T2). Aucun appel en T1 (BackReviewer : `grep`). |
| E12 | Relais : réservation `FOR UPDATE SKIP LOCKED` + bail 30 s, livraison hors transaction | **Validé** (conforme à B-ADR-4 point 5 et B-ADR-5), **avec une borne** : un lot de 50 × (1 s + 3 s) peut durer 200 s, au-delà du bail. | BackCodeur : le relais cesse de livrer son lot dès que 25 s se sont écoulées depuis la réservation (les messages restants reviennent à l'expiration du bail) ; le bail ne compte ni comme tentative ni comme `last_error` ; la tentative asynchrone post-validation passe par la même réservation. Écrit dans B-ADR-5 point 2. |
| E13 | MariaDB 11.8 : erreur 1020 (`innodb_snapshot_isolation`) traitée comme un interblocage, rejeu ≤ 3 | **Validé** : c'est une lecture verrouillante d'une ligne modifiée depuis l'instantané ; rejouer le cas d'utilisation entier dans une nouvelle transaction est la bonne réponse. Même compteur (≤ 3), même attente, même métrique `board_tx_retry_exhausted_total`. Écrit dans B-ADR-4 point 4. | Rien de plus. |
| E14 | `exp` en chaîne : refusé par board, accepté par identity | **Aligner board sur Symfony, donc sur identity** (A1 point 3 : « reproduit exactement l'algorithme » ; B-ADR-2 point 2 : copies équivalentes). `lcobucci/jwt` `Parser::convertDate` accepte toute valeur `is_numeric` pour `iat`/`nbf`/`exp` (vérifié dans `backend/vendor`) : `"1767225600"` est une date valide, `"demain"` → `Invalid JWT Token`. Le test `JwtSecurityIT.rejected["exp chaîne"]` est donc faux. Mais identity est trop large : `Double.valueOf` accepte `NaN`, `Infinity`, `0x1p3`, `1d` (`exp: "NaN"` ne expirerait jamais). §8.1 et A1 précisés. | **BackCodeur** (board **et** identity, même code) : `numericDate` = nombre JSON, ou chaîne conforme à la grammaire `is_numeric` de PHP 8 : `^[ \t\n\r\x0B\f]*[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?[ \t\n\r\x0B\f]*$`, sinon `INVALID`. BackTesteur : 11.4 (T10, T11). |
| E15 | Migration Doctrine : `executeStatement()` dans `up()`/`down()` au lieu d'`addSql()` | **Refusé.** Avec `executeStatement`, `doctrine:migrations:migrate --dry-run` **exécute** le DDL (le `DbalExecutor` 3.10.0 n'applique `isDryRun()` qu'à la file `addSql`) et `--write-sql` ne l'écrit pas : risque en production pendant la bascule. Le gel (`FrozenMigration`) ne survient que parce que le test rejoue migrate puis migrate `<version>` dans **le même noyau** (instances de migration réutilisées), ce qui n'arrive jamais en exploitation (un processus par commande). C'est le test qu'il faut rendre réaliste. Écrit dans board-migration.md §2.1. | **BackTesteur d'abord** (T12), **puis BackCodeur** : `up()` → `$this->addSql('CREATE TABLE internal_event_receipt …')`, `down()` → `$this->addSql('DROP TABLE internal_event_receipt')` ; commentaire sur le gel retiré. |

### 11.4 BackTesteur — corrections de tests (avant BackCodeur)
Commits : `test(board): corrections après l'étape 2 (E3–E9, E14)` puis `test(board): schéma taskora régénéré` (D1, **ce seul fichier**), `test(backend): migration rejouée dans un noyau neuf (E15)`, `test(identity): exp en chaîne numérique (E14)`. Aucune assertion supprimée, aucun seuil baissé.

| # | Fichier (`services/board-service/src/test/java/com/taskora/board/…` sauf mention) | Test | Correction attendue |
|---|---|---|---|
| T1 | `domain/model/InvitationEmailTest.java` | `truncatedThenValidated` | Vecteur de **200** caractères, valide entier mais invalide une fois tronqué (vérifié en PHP 8.4.28 : entier `true`, tronqué `false`, finit par `.`) : `"a".repeat(60) + "@" + "b".repeat(60) + "." + "c".repeat(57) + "." + "d".repeat(15) + ".test"` ; `assertThat(email).hasSize(200)` ; attente inchangée (`ValidationException`, `Adresse e-mail invalide.`). **Ajouter** `truncatedThenAccepted` : l'ancien vecteur (`a×60@b×60.c×60.exemple.test`) → `value()` = ses 180 premiers caractères. |
| T2 | `api/AddMemberIT.java` | `longEmail` | Même vecteur de 200 caractères que T1 → 400 `Adresse e-mail invalide.`, `dataFingerprint` inchangé. **Ajouter** `longEmailTruncated` : l'ancien vecteur (`…c×60.fr`) → 202, une ligne `taskora.invitation` dont `email` = les 180 premiers caractères (comportement Symfony). |
| T3 | `security/JwtSecurityIT.java` | `notFound` | Retirer `"bearer x"` du `@ValueSource`. **Ajouter** `lowercasePrefix` : en-tête `bearer x` → 401 `Invalid JWT Token` + `WWW-Authenticate: Bearer` ; en-tête `bearer <jeton valide d'Alice>` → 200 (préfixe insensible à la casse, §8.1). |
| T4 | `support/BoardDatabase.java` | `query` (support : DateCompatibilityIT, OutboxRelayIT, AddMemberIT, TrashBoardIT) | Pour chaque colonne : `Types.TIMESTAMP` → `rs.getObject(i, LocalDateTime.class)`, `Types.DATE` → `rs.getObject(i, LocalDate.class)`, sinon `rs.getObject(i)`. Pas de passage par `Timestamp.toLocalDateTime()` (dépend du fuseau de la JVM aux heures de changement d'heure). Aucune assertion des tests concernés modifiée. |
| T5 | `integration/DateCompatibilityIT.java` | `purgeAcrossDst` | Lire l'entrée d'`id` 101 (filtre sur `id`), pas `.get(0)` ; **ajouter** l'ordre attendu des ids : `[105, 103, 101]` (`deleted_at DESC, id DESC`). Assertions `deletedAt` / `purgeAt` inchangées. |
| T6 | `integration/BoardQueryCountIT.java` | `growEveTo200Boards` (homeConstant, shellConstant) | `INSERT INTO taskora.label (name, color, board_id) SELECT CONCAT('L', id), '#000000', board_id FROM taskora.board_list WHERE board_id = 104`. Bornes inchangées. |
| T7 | `api/UpdateBoardIT.java` | `description[4]` | Colonne attendue quotée : `"\"  garde  \"|'  garde  '"`. |
| T8 | `integration/TaskoraSchemaUntouchedIT.java` | empreinte | `isEqualTo(20)`, libellé `19 tables Doctrine + doctrine_migration_versions` ; **ajouter** que `internal_event_receipt` fait partie des tables. Dans le commit T1–T7. |
| T9 | `src/test/resources/schema/taskora-schema.sql` | D1 | `docker/mariadb/tools/taskora-schema.sh` (sur `43c03c1` ou après), commit séparé de **ce seul fichier** ; en-tête : 13 migrations, dernière `Version20261128000100`. |
| T10 | `security/JwtSecurityIT.java`, `support/TokenVectors.java` | `rejected` | Retirer le cas `exp chaîne` (numérique) des refus. **Ajouter** : `exp` chaîne numérique valide (`"<now+TTL>"`) → 200 ; `exp` chaîne non numérique (`"demain"`) → `Invalid JWT Token` ; `exp` `"NaN"` et `"<now+TTL>d"` → `Invalid JWT Token` ; `exp` chaîne numérique **passée** → `Expired JWT Token`. |
| T11 | `services/identity-service/src/test/…/NimbusTokenVerifierTest.java` (ou l'IT de sécurité d'identity) | nouveaux cas | Les mêmes cinq cas que T10 (le vecteur `TokenFactory.expAsString` existe et n'est pas utilisé) : la table de cas reste identique dans les deux services (B-ADR-2 point 2). |
| T12 | `backend/tests/Migrations/InternalEventReceiptMigrationTest.php` | `console()` | Chaque commande dans un noyau neuf, comme en exploitation : `self::ensureKernelShutdown(); self::bootKernel();` puis nouvelle `Application` (`setAutoExit(false)`) et connexion relue, avant chaque `run`. Aucune assertion modifiée. **Ajouter** `testDryRunWritesNothing` : depuis `BEFORE`, `doctrine:migrations:migrate --dry-run` → code 0, `internal_event_receipt` **absente** après. |

### 11.5 BackCodeur — corrections (après 11.4)
1. E10 : `OutboxPort.append(NotificationRequested)` refuse un `boardId` nul.
2. E12 : arrêt de la livraison d'un lot réservé après 25 s ; bail hors tentatives ; même réservation pour la tentative post-validation.
3. E14 : `numericDate` selon la grammaire `is_numeric` dans `board-service` **et** `identity-service` (`NimbusTokenVerifier`), commit `fix(identity): exp en chaîne selon is_numeric` séparé.
4. E15 : migration `Version20261128000100` en `addSql()` (après le commit T12).
5. Puis suites complètes : board unitaires et IT (contrats du dépôt, plus aucune copie corrigée montée), identity, PHPUnit ; rapport avec les comptes.

### 11.6 BackReviewer — commits de tests autorisés en plus de `7cc304c`, `1bec312`, `a183598`, `92aa2d6`
Les commits de 11.4 (auteur BackTesteur), vérifiés un à un : aucune assertion retirée ni affaiblie, seulement les corrections décrites ; T9 conforme à D1 (`taskora-schema.sh --check` = 0). Vérifier aussi : `PhpJsonEncoder` jamais appelé en T1 (E11) ; aucun `executeStatement` dans `backend/migrations` (E15) ; même grammaire `numericDate` dans les deux services (E14).

## 12. Décisions après la revue, boucle 1 (BackAli, 27/11/2026)
Contexte : rapport `docs/reviews/2026-11-27-board-t0-t1.md` (HEAD revu `b4c9a39`, verdict **REFUSÉ**, B1 et B2 bloquants, mineurs 1–7). Les deux bloquants sont confirmés à la lecture du code (`InternalSecretFilter.shouldNotFilter` sur `getRequestURI()` brute ; `Trash::isTrashed` → `false` pour `Label`/`CustomField`, `memberOfChild` sans contrôle de `board.deleted_at`). Aucun test ne les couvre : BackTesteur les ajoute **avant** la boucle 2 (rouges attendus), puis BackCodeur corrige. **Aucun point ne revient à l'utilisateur** (mineur 5 compris : question d'exploitation tranchée par la spec, pas de décision produit).

### 12.1 Recensement des ressources enfants (B2)
Parcours de `backend/src/Controller/**` et `backend/src/Entity/**` : `findForMember()` est appelé sur `Board`, `BoardList`, `Card`, `Label`, `CustomField`, `Comment`, `ChecklistItem`, `Attachment`.
| Entité | `Trash::isTrashed` voit le tableau dans la corbeille ? | État |
|---|---|---|
| `BoardList` | oui (`getBoard()->isDeleted()`) | conforme (`Cet élément est dans la corbeille.` pour un membre) |
| `Card`, `Comment`, `ChecklistItem`, `Attachment` | oui (carte → liste → tableau) | conforme (idem) |
| **`Label`** (`PATCH`/`DELETE /api/labels/{id}`) | **non** (`default => false`) | **B2** |
| **`CustomField`** (`PATCH`/`DELETE /api/custom-fields/{id}`) | **non** | **B2** |
| `BoardMember`, `Invitation`, `Notification`, `TrelloImportFile`, `CustomFieldValue` | sans objet : jamais chargés par `findForMember` (`Invitation` après `manager($board)`, `CustomFieldValue` via la carte, `TrelloImportFile` via le tableau) | conforme |
Aucune route `GET` propre aux étiquettes et champs : leur lecture passe par `GET /api/boards/{id}` (déjà couverte). Messages de référence (avant `43c03c1`, `find()` puis `member($x->getBoard())`) : membre (tout rôle, propriétaire compris) → 404 `Ce tableau est dans la corbeille.` ; non-membre (U8-a) → 404 `Ressource introuvable.`.

### 12.2 BackTesteur — tests à ajouter (rouges attendus là où indiqué), avant BackCodeur
Aucune assertion existante modifiée ni retirée ; aucune donnée personnelle réelle ; secrets factices des tests existants.

**B1 — board-service** (`services/board-service/src/test/java/com/taskora/board/…`). Les requêtes « chemin brut » passent par `java.net.http.HttpClient` avec `URI.create("http://localhost:" + port + chemin)` (aucune normalisation ni réencodage ; pas de filtre de contrat OpenAPI, le chemin n'est pas celui du contrat). Ajouter dans `support/ApiTestBase.java` un assistant `rawInternal(String method, String rawPath, @Nullable String secret, @Nullable String bearer, String body)` (même principe que `raw(...)`, en-tête `X-Internal-Secret` posé seulement s'il est non nul). Si `URI.create` refuse un chemin, le test échoue (jamais d'ignorance silencieuse). Corps : celui de `InternalSecretPerCallerIT.body()` (2 invitations en attente pour `invite@exemple.test`).

| # | Fichier | Test | Cas | Attendu |
|---|---|---|---|---|
| TB1 | `security/InternalSecretPerCallerIT.java` | `encodedInternalPathRequiresSecret` (paramétré : chemin × secret) | chemins **décodés en `/internal/invitations/claim`** : `/%69nternal/invitations/claim`, `/i%6eternal/invitations/claim`, `/%69%6E%74%65%72%6E%61%6C/invitations/claim`, `/%69nternal/%69nvitations/%63laim`, `/internal/%69nvitations/claim`, `/internal/invitations/%63laim` ; secrets : absent, `""`, `BOARD_TO_SYMFONY_SECRET`, `IDENTITY_TO_SYMFONY` (`INTERNAL_API_SECRET`), aléatoire, `IDENTITY_TO_BOARD_SECRET.substring(1)` | **exactement** 401 `{"error":"Accès interne refusé."}` ; après la boucle : `BoardDatabase.dataFingerprint()` inchangé, `outbox()` inchangé, 2 invitations restantes. **Rouge** aujourd'hui (200 sur `/%69nternal/…`) |
| TB2 | idem | `encodedInternalPathIgnoresJwt` | `/%69nternal/invitations/claim` avec `Authorization: Bearer <jeton valide d'Alice>` et sans secret | 401 `Accès interne refusé.`, 0 écriture (jamais de JWT sur `/internal/**`, même encodé). **Rouge** |
| TB3 | idem | `nonNormalizedInternalPathNeverAccepted` (paramétré, secret absent **et** `BOARD_TO_SYMFONY_SECRET`) | `//internal/invitations/claim`, `/internal//invitations/claim`, `/./internal/invitations/claim`, `/internal/./invitations/claim`, `/internal/../internal/invitations/claim`, `/x/../internal/invitations/claim`, `/internal;x=1/invitations/claim`, `/;x=1/internal/invitations/claim`, `/internal/invitations/claim;jsessionid=1`, `/%2Finternal/invitations/claim`, `/internal%2Finvitations/claim`, `/internal%2finvitations/claim`, `/%2e/internal/invitations/claim`, `/%2e%2e/internal/invitations/claim`, `/internal%5Cinvitations/claim`, `/%25%36%39nternal/invitations/claim` (double encodage), `/internal/invitations/claim%00` | statut ∈ {400, 401} (400 attendu aujourd'hui : `StrictHttpFirewall`), **jamais** 2xx ni 5xx, corps sans `claimed`, 0 écriture. Garde-fou : ces cas sont verts aujourd'hui et doivent le rester si le pare-feu est un jour assoupli |
| TB4 | idem | `otherSpellingsNeverAccepted` (secret absent) | `/INTERNAL/invitations/claim`, `/Internal/invitations/claim`, `/%49nternal/invitations/claim`, `/internal/invitations/claim/` (barre finale), `/internal/invitations/claim.json` | statut ∈ {401, 404}, jamais 2xx, 0 écriture |
| TB5 | `security/JwtSecurityIT.java` | `encodedApiPrefix` | `GET /%61pi/boards/101` et `GET /%61%70%69/boards/101` : (a) jeton valide d'Alice ; (b) `Bearer x` ; (c) sans en-tête ; (d) jeton expiré | (a) **même statut et même corps** que `GET /api/boards/101` (200) ; (b) 401 `Invalid JWT Token` + `WWW-Authenticate: Bearer` ; (c) 401 `JWT Token not found` ; (d) 401 `Expired JWT Token`. **Rouge** pour (a), (b), (d) (le filtre JWT ne s'applique pas au chemin encodé) |
| TB6 | `architecture/HexagonalArchitectureTest.java` | `securityDecidesOnRoutedPath` | règle ArchUnit : aucune classe de `..adapter.in.web.security..` ni de `..config..` n'appelle `HttpServletRequest.getRequestURI()`, `getServletPath()` ou `getPathInfo()` | aucune violation. **Rouge** (deux appels aujourd'hui) |

**B2 — Symfony** (`backend/tests/Controller/BoardAccess404Test.php`). Dans `setUp()`, sur le tableau dans la corbeille `$t` (avant `$t->trash()`), **ajouter** (sans toucher aux objets existants) : `$labelT = new Label($t, 'Ancienne', '#000000')`, `$fieldT = new CustomField($t, 'Ancien champ', 'text', 0)`, `$itemT = new ChecklistItem($cardOfTrashedBoard, 'Ancien point', 0)`, `$commentT = new Comment($cardOfTrashedBoard, $this->carla, '<p>Ancien</p>')`, `$attachmentT = new Attachment($cardOfTrashedBoard, $this->alice, 'ancien.pdf', 'uploads/test/ancien.pdf', 'application/pdf', 10)` ; identifiants `LbT`, `FT`, `IT`, `CoT`, `AT`.

| # | Test | Cas | Attendu |
|---|---|---|---|
| TB7 | `testMemberCannotTouchLabelOrFieldOfTrashedBoard` (fournisseur : route × utilisateur `alice` propriétaire, `bob` admin, `carla` membre) | `PATCH /api/labels/{LbT}` `{"name":"x","color":"#000000"}`, `DELETE /api/labels/{LbT}`, `PATCH /api/custom-fields/{FT}` `{"name":"x"}`, `DELETE /api/custom-fields/{FT}` | 404 `{"error":"Ce tableau est dans la corbeille."}` ; `fingerprint()` inchangé ; l'étiquette et le champ existent toujours (`countSql`) avec leur nom d'origine. **Rouge** (200/204 aujourd'hui) |
| TB8 | `testNonMemberLabelOrFieldOfTrashedBoard` (`nadia`) | les 4 routes de TB7 | 404 `{"error":"Ressource introuvable."}` ; réponse ≡ identifiant inexistant `999999` (statut, corps, type) ; `fingerprint()` inchangé. Vert aujourd'hui (garde-fou du correctif) |
| TB9 | `testCardChildrenOfTrashedBoardUnchanged` (fournisseur, `carla` puis `nadia`) | `PATCH`/`DELETE /api/checklist/{IT}`, `DELETE /api/comments/{CoT}`, `PATCH`/`DELETE /api/attachments/{AT}`, `GET /api/attachments/{AT}/content`, `GET /api/attachments/{AT}/preview`, `PUT /api/cards/{CT}/custom-fields/{FT}` `{"value":"x"}`, `PATCH /api/cards/{CT}`, `PATCH`/`DELETE /api/lists/{LT}`, `POST /api/lists/{LT}/archive`, `POST /api/lists/{LT}/restore`, `POST /api/lists/{LT}/cards` `{"title":"x"}` | membre : 404 `Cet élément est dans la corbeille.` (D6 : ressources enfants inchangées) ; non-membre : 404 `Ressource introuvable.` ; `fingerprint()` inchangé. Vert aujourd'hui (garde-fou : le correctif de B2 ne doit pas changer ces messages) |
| TB10 | `testCreateOnTrashedBoard` (`carla`, puis `nadia`) | `POST /api/boards/{T}/labels` `{"name":"x","color":"#000000"}`, `POST /api/boards/{T}/custom-fields` `{"name":"x","type":"text"}` | membre : 404 `Ce tableau est dans la corbeille.` ; non-membre : 404 `Tableau introuvable.` ; `fingerprint()` inchangé. Vert aujourd'hui (garde-fou) |

**Mineurs corrigés maintenant (§12.3)** :
| # | Fichier | Test | Attendu |
|---|---|---|---|
| TB11 | `backend/tests/Controller/InternalNotificationsTest.php` | `testConcurrentDuplicateReceiptAnswersCreatedZero` | Simule la course réelle : une **seconde connexion DBAL** (`DriverManager::getConnection($this->em->getConnection()->getParams())`) insère et valide la ligne `internal_event_receipt` du même `eventId` (UUID neuf) depuis un écouteur Doctrine `preFlush` à usage unique ajouté au gestionnaire d'événements du conteneur de test (exécuté dans la transaction du contrôleur, avant l'`INSERT` du reçu). Attendu : 200 `{"created":0}`, aucune ligne `notification` créée, file Web Push capturée vide (capture D7), aucun journal `ERROR`. Ligne supprimée par la seconde connexion en `tearDown`. **Rouge** (500 aujourd'hui) |
| TB12 | `services/board-service/src/test/java/com/taskora/board/adapter/out/messaging/OutboxDeliveryExecutorIT.java` (nouveau) | `afterCommitQueueBounded` | `SymfonyStub.answerAfter(200, 2000)` ; 30 ajouts de membres validés en rafale (chacun écrit une notification) ; pendant la rafale, l'exécuteur obtenu **par son nom** `outboxDeliveryExecutor` (contexte Spring), converti en `ThreadPoolExecutor`, a `getQueue().size() <= 1` à chaque échantillon (toutes les 10 ms) ; puis, `await` ≤ 30 s : toutes les notifications de l'outbox `DELIVERED` (aucun réveil perdu). **Rouge** (`Executors.newFixedThreadPool` : file `LinkedBlockingQueue` non bornée, la file dépasse 1 pendant la rafale) |
| TB13 | `services/identity-service/src/test/java/com/taskora/identity/config/InvitationClaimUrlConfigTest.java`, classe `Startup` | `invalidClaimUrlRefused` (paramétré) | `claim-url` = `""`, `" "`, `"board:8080"`, `"ftp://board:8080"`, `"http://"`, `"http:///x"` → démarrage refusé, message nommant `INVITATION_CLAIM_URL`, aucune valeur de secret dans la sortie capturée ; `validClaimUrlAccepted` : `http://board:8080`, `http://api:80`, `https://board.exemple.test` → démarrage. **Rouge** pour les refus. Le `runner(...)` prend l'URL en paramètre (surcharge), sans changer les cas existants |

Commits (auteur BackTesteur, dans cet ordre) : `test(board): chemins /internal/** et /api/** encodés (B1)` (TB1–TB6), `test(backend): enfants d'un tableau dans la corbeille (B2)` (TB7–TB10), `test(backend): reçu concurrent du même eventId (mineur 1)` (TB11), `test(board): file de livraison de l'outbox bornée (mineur 3)` (TB12), `test(identity): INVITATION_CLAIM_URL validée au démarrage (mineur 5)` (TB13). Rapport : comptes rouges/verts par test, avec la cause de chaque rouge (doit être celle annoncée ci-dessus).

### 12.3 Décision par point mineur
| # | Point | Décision | Où c'est noté |
|---|---|---|---|
| m1 | Reçu concurrent du même `eventId` → 500 | **Corrigé maintenant** (coût faible, évite un 500 et un `ERROR` à chaque course). Sûr : sous InnoDB, l'`INSERT` concurrent attend le verrou de la clé ; la violation n'arrive que si l'autre livraison a **validé**, donc `created:0` ne perd rien. Test TB11 | §12.4 ; B-ADR-5 point 3 |
| m2 | Bail non vérifié à `markDelivered`/`reschedule` | **Reporté à T5** (destination `symfony-storage`, où un rejeu tardif a un coût) ; sans effet en T1 (idempotence `eventId`, E12). En T5 : `UPDATE … WHERE id = ? AND available_at = <bail posé>` (ou jeton de bail), 0 ligne → abandon silencieux | B-ADR-5 point 2 ; ordre de travail T5 |
| m3 | File de l'exécuteur non bornée | **Corrigé maintenant** (avant T2, qui multiplie les notifications). Test TB12 | §12.4 ; B-ADR-5 point 2 |
| m4 | Taille du corps non bornée (`RawJsonBody`) | **Reporté à T2** : nginx borne le chemin public ; `/internal/**` est authentifié et non routé. La limite applicative (statut, message, valeur) touche le contrat et doit être décidée avec les corps de T2 (descriptions, commentaires) | B-ADR-12 (« à traiter en T2 ») ; ordre de travail T2 |
| m5 | identity : `claimUrl` non validée ; URL + secret lus à la construction | **Validation corrigée maintenant** (TB13). **Lecture à la construction : conforme, aucune modification.** Relecture de la spec : le but de « lus au moment de l'envoi » (B-ADR-5 §6, §5.2) est qu'un message d'outbox en attente parte vers la cible **courante** avec le secret **courant** (retour arrière sans perte) ; c'est garanti parce que l'outbox d'identity ne stocke ni URL ni secret et que la commutation se fait **toujours** par `docker compose up -d identity` (redémarrage ; board-migration.md §5, RB2/RB4). Ce n'est pas une décision produit. Formulation précisée dans B-ADR-5 §6 et ci-dessous | B-ADR-5 point 6 ; §5.2 (cette note) |
| m6 | N+1 à faible volume (`InternalNotificationController`, `InvitationClaimService.consume`) | **Accepté, aucune correction** : hors des chemins mesurés par SC-BOARD-029 (≤ 500 destinataires, invitations d'une seule adresse) ; à reconsidérer seulement si une mesure de latence (U5) le désigne | §12 (ici) |
| m7 | `CardController::move` : `listId` d'un autre tableau inexistant / dans la corbeille / existant discernables | **Hors périmètre T1, exigence pour T2** : board-service répond **le même 404** pour une liste cible inexistante, d'un tableau dont l'appelant n'est pas membre, ou dans la corbeille d'un tableau dont il n'est pas membre (statut et corps identiques, aucune écriture). Le comportement Symfony n'est pas corrigé (U8-a ne le couvre pas) : le miroir T2 l'exclura comme divergence voulue | B-ADR-3 ; ordre de travail T2 (miroir, `INTENTIONAL_DIVERGENCES`) |
Autre constat (BackAli, en relisant B1) : `identity-service` `LexikCompatibleJwtFilter.shouldNotFilter` décide aussi sur `getRequestURI()` (préfixe public `/api/auth/`). Le défaut joue dans le sens **sûr** (un chemin encodé est filtré, jamais exempté) : aucune action dans cette boucle ; harmonisation au prochain changement d'identity (noté dans A18).

### 12.4 BackCodeur — boucle 2 (après les commits de §12.2)
1. **B1 (board-service, `config/SecurityConfig.java`, `adapter/in/web/security/**`)** :
   - Deux `SecurityFilterChain` : `internalSecurity` `@Order(1)` avec `securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/internal/**"))` (chemin décodé et normalisé, celui du routage MVC) ; `apiSecurity` `@Order(2)` pour le reste.
   - `internalSecurity` : `InternalSecretFilter` **sans** `shouldNotFilter` (il s'applique à toute requête de cette chaîne) ; en cas de succès il pose une authentification `PreAuthenticatedAuthenticationToken` d'autorité `ROLE_INTERNAL_IDENTITY` ; règle `anyRequest().hasRole("INTERNAL_IDENTITY")` (**refus par défaut**, plus de `permitAll`) ; point d'entrée et refus d'accès → 401 `{"error":"Accès interne refusé."}` ; aucun filtre JWT dans cette chaîne. Même configuration sans état que l'autre chaîne (pas de session, CSRF, formulaire, cache de requête).
   - `apiSecurity` : `/internal/**` retiré du `permitAll` ; `LexikCompatibleJwtFilter.shouldNotFilter` = `!API.matches(request)` avec `PathPatternRequestMatcher` `/api/**` (plus de `getRequestURI()`).
   - Ne pas assouplir `StrictHttpFirewall` (aucun `HttpFirewall` personnalisé).
2. **B2 (Symfony, `backend/src/Controller/ApiController.php`)** : dans `findForMember`, **après** le contrôle `Trash::isTrashed($o)` existant (inchangé : cartes, listes et objets d'une carte gardent `Cet élément est dans la corbeille.`), ajouter : si `self::boardOf($o)?->isDeleted()` → `NotFoundHttpException(BoardAccess::BOARD_IN_TRASH)` (ne peut plus atteindre que les enfants rattachés directement au tableau : étiquettes, champs). Ne **pas** modifier `Trash::isTrashed` (utilisé par `find()`, la corbeille et la restauration). TB7–TB10 verts.
3. **m1 (Symfony, `InternalNotificationController`)** : autour de `wrapInTransaction`, intercepter `UniqueConstraintViolationException` ; relire par la connexion DBAL (`SELECT 1 FROM internal_event_receipt WHERE event_id = ?`, l'EntityManager est fermé après l'échec) ; si la ligne existe → `discardSince($mark)` puis 200 `{"created":0}` (journal `INFO` sans donnée) ; sinon relancer. Aucune autre modification du contrôleur.
4. **m3 (board-service, `config/PersistenceConfig.java`)** : `outboxDeliveryExecutor` devient un `ThreadPoolExecutor(2, 2, 0, ms, new ArrayBlockingQueue<>(1), fabrique actuelle, new ThreadPoolExecutor.DiscardPolicy())` déclaré en type `ThreadPoolExecutor` (ou `ExecutorService` dont l'instance est ce `ThreadPoolExecutor`). Écarter une demande est sûr : une tâche en file n'a pas encore réservé son lot et verra le message validé ; le relais de 5 s reste le filet. Aucun journal par demande écartée.
5. **m5 (identity, `IdentityProperties.Invitations`)** : valider `claimUrl` dans le constructeur compact : non blanche, `URI` absolue de schéma `http` ou `https` avec hôte, sinon `IllegalStateException("INVITATION_CLAIM_URL doit être une URL http(s) absolue.")` (jamais la valeur du secret dans le message). Commit `fix(identity): INVITATION_CLAIM_URL validée au démarrage` séparé. Rien d'autre dans identity.
6. Commits : `fix(board): /internal/** et /api/** décidés sur le chemin routé (B1)`, `fix(backend): enfants d'un tableau dans la corbeille (B2)`, `fix(backend): reçu concurrent du même eventId (m1)`, `fix(board): file de livraison de l'outbox bornée (m3)`, `fix(identity): …` (m5). Aucun fichier de test touché.
7. Suites complètes : board unitaires + IT (hors `compat`), `-Pquality` après `clean`, `rewrite:dryRun`, identity, PHPUnit ; rapport avec les comptes.

### 12.5 BackReviewer — boucle 2
- Commits de tests autorisés **en plus** de ceux du §11.6 : les cinq commits du §12.2 (auteur BackTesteur) ; contrôler qu'ils n'**ajoutent** que les tests décrits (TB1–TB13), plus l'assistant `rawInternal` et l'ajout de fixtures de TB7–TB10, sans assertion existante retirée ni modifiée.
- Vérifier : plus aucun `getRequestURI()` dans la sécurité de board-service (TB6) ; `permitAll` sans `/internal/**` ; `Trash::isTrashed` inchangé ; aucun `HttpFirewall` personnalisé.
- Reste de votre §9 : Sonar, Dependency-Check, Trivy et `board-compat` à lire en CI (Manuel), non bloquant pour la boucle 2 mais exigé à la recette (§9 point 4).

## 13. Décisions après board-compat (BackAli, 27/11/2026)
Contexte : job CI `board-compat`, passe 1 (T1 servie par Symfony) : 4 échecs sur 14, reproduits en local par Manuel (`CrossWritesCompatTest.transitiveTrash`, `BoardMirrorCompatibilityTest.reads`, `boardWrites`, `memberWrites`), plus le signalement de FrontTesteur sur l'ordre des `members`. Règle appliquée : on reproduit Symfony, sauf divergence voulue déjà décidée. **Aucun point ne revient à l'utilisateur** : les quatre décisions ci-dessous reproduisent le comportement actuel de Symfony (rien ne change pour l'utilisateur au moment de la bascule) ou corrigent un test faux.

| # | Constat | Décision | Qui fait quoi |
|---|---|---|---|
| C1 | `transitiveTrash` attend `Ce tableau est dans la corbeille.` sur `GET /api/lists/{id}/cards` et `GET /api/cards/{id}` ; Symfony répond `Cet élément est dans la corbeille.` | **Le test est faux ; la spec se contredisait.** La matrice §5.3 (ligne « ressource enfant… par sa liste / son tableau »), D6 (§10 : « ressources enfants inchangées ») et §12.1/TB9 (garde-fou vert : listes, cartes, checklist, commentaires, pièces jointes → `Cet élément…`) priment ; SC-BOARD-034 avait été écrit avant D6. Seules les routes `/api/boards/{id}/**`, les étiquettes et les champs (B2) répondent `Ce tableau…`. C'est aussi le comportement actuel de Symfony : aucun changement visible. | **BackAli** (ce commit) : SC-BOARD-034 réécrit selon §5.3 ; description de `trashBoard` dans le contrat précisée. **BackTesteur** : C1-T ci-dessous. **BackCodeur** : rien (ni Symfony ni board-service). En T2, board-service reproduira la même répartition des messages. |
| C2 | `GET /api/boards` : deux tableaux créés dans la même seconde. Symfony (`BoardRepository::findForUser`, `ORDER BY b.createdAt DESC` seul) rend `[9,10]` puis `[6,7,8]` ; board-service (`created_at DESC, id DESC`) rend `[10,9,8,7,6]` | **Le miroir réfute l'hypothèse R8/FA9 ; on reproduit Symfony : `created_at DESC, id ASC`.** Constaté sur deux groupes d'égalité distincts. Même forme de requête pour la corbeille (`trashedOwnedBy`, `deletedAt DESC` seul) : **`deleted_at DESC, id ASC`** (à confirmer par le miroir, C2-T). Écart résiduel accepté : Symfony n'a pas de clé secondaire, l'ordre de ses égalités suit l'ordre de lecture des adhésions ; pour un tableau rejoint après un autre créé dans la même seconde, il peut différer de `id ASC`. Cas non reproductible de façon déterministe, sans enjeu (même seconde), noté ici. | **BackAli** (ce commit) : R8, SC-BOARD-029, FA9, §1.3 point 9 et contrat (`listMyBoards`, `listTrashedBoards`, en-tête) corrigés. **BackCodeur** : C2-C ci-dessous. **BackTesteur** : C2-T. |
| C2 bis | Membres (FrontTesteur) : Symfony ne trie pas par id d'adhésion ; un membre d'identifiant d'utilisateur inférieur à celui du propriétaire passe avant lui | **On reproduit Symfony : `members` triés par identifiant d'utilisateur.** `Board::$members` n'a pas d'`OrderBy` ; le chargement `WHERE board_id = ?` passe par l'index unique `(board_id, user_id)`, d'où l'ordre `user_id` constaté (FA9 supposait l'index `board_id`, donc `id` : faux). Données **sans égalité** (un utilisateur au plus par tableau) : la règle du §1.3 point 9 s'applique, le miroir a raison et le contrat est corrigé. Le miroir ne l'a pas vu car, dans tous ses jeux, l'ordre des identifiants d'utilisateurs coïncide avec l'ordre d'adhésion (Alice < Bob < Carla, ajoutés dans cet ordre) ; même chose dans `board-reference.sql`. | **BackAli** (ce commit) : contrat (`members` : « triés par id (identifiant d'utilisateur) »), R8, FA9. **BackCodeur** : C2-C. **BackTesteur** : C2-T. |
| C3 / C4 | `boardWrites:228` et `memberWrites:239` (`twin:183`) : `normalized()` remplace textuellement tout `"id":<idDuJumeau>`, y compris l'`id` d'un utilisateur égal par hasard à l'id du tableau (base neuve en CI : ids 6–10 partagés par `user` et `board`) | **Test faux** (faux échecs systématiques en CI ; les corps comparés sont identiques hors ce remplacement, cf. `pass1.log`). Normalisation **structurelle**. | **BackTesteur** : C3-T. **BackCodeur** : rien. |

### 13.1 BackTesteur — corrections de tests (avant BackCodeur), commits dans cet ordre
Aucune autre assertion modifiée ou retirée ; aucune donnée personnelle réelle.

**C3-T — commit `test(board): normalisation structurelle des jumeaux du miroir (C3)`** (`compat/BoardMirrorCompatibilityTest.java`, `compat/MirrorScopeTest.java`)
- `normalized(JsonNode n, int twinId)` devient package-private et **structurelle** : copie profonde ; si la racine est un objet dont `id` (entier) vaut `twinId`, la remplacer par `"<jumeau>"` ; aucun autre `id` touché (ni `members[*].id`, ni `member.id`, ni rien d'imbriqué) ; dates : remplacement inchangé (chaînes ATOM → `"<date>"`, à faire sur les nœuds texte plutôt que par regex sur le JSON sérialisé si c'est plus simple) ; mise à zéro des `id` de `lists`, `labels`, `invitations` inchangée.
- Garde-fou statique dans `MirrorScopeTest` (tourne dans `verify`, sans stack) : `normalizedTouchesOnlyRootId` : pour `{"id":7,"members":[{"id":7},{"id":8}]}` et `twinId` 7 → racine `"<jumeau>"`, `members[0].id` = 7 ; pour `{"status":"added","member":{"id":7}}` → inchangé.

**C1-T — commit `test(board): messages de corbeille transitive selon §5.3 (C1)`** (`compat/CrossWritesCompatTest.java`)
- `transitiveTrash` : message attendu **par route** : `/api/lists/{list}/cards` et `/api/cards/{card}` → `Cet élément est dans la corbeille.` ; `/api/boards/{board}/archived` → `Ce tableau est dans la corbeille.` (statut 404 partout, inchangé). Ajouter au parcours `PATCH /api/labels/{id}` (étiquette du tableau, `{"name":"x","color":"#000000"}`) → `Ce tableau est dans la corbeille.` (B2), id lu dans `GET /api/boards/{board}` avant la mise à la corbeille. `@DisplayName` mis à jour (« messages du §5.3 »). La suite (restauration, 200) inchangée.

**C2-T — commit `test(board): ordres de Symfony (accueil, corbeille, membres) (C2)`** — **rouges attendus** jusqu'à C2-C, sauf mention
- `api/ListMyBoardsIT.listAndOrder` : `containsExactly(Fixture.LAUNCH, Fixture.IMPORTED)` (101 puis 102, même `created_at`) ; `@DisplayName` « created_at DESC puis id ASC ». **Rouge.**
- `api/ListMyBoardsIT.summary` : `@DisplayName` « membres par identifiant d'utilisateur » (assertions inchangées : dans la fixture, les deux ordres coïncident).
- Nouveau `api/ListMyBoardsIT.membersOrderedByUserId` (SC-BOARD-029) : Ève (7, propriétaire de 104) ajoute Bruno (`role` admin) **puis** Alice (membre) par `POST /api/boards/104/members` ; `GET /api/boards/104` (Ève) et l'entrée 104 de `GET /api/boards` (Ève **et** Alice) → `members[*].id` = `[1, 2, 7]` (et non l'ordre d'adhésion `[7, 2, 1]`). **Rouge.**
- `api/TrashBoardIT.trashList` : `containsExactly(101, Fixture.OLD_TRASHED, Fixture.DRAFT_TRASHED)` ; l'assertion `deletedBy` nul porte sur l'élément d'id `DRAFT_TRASHED` (105, `deleted_by_id` NULL), celle de `deletedAt`/`purgeAt` 2026-11-25 sur l'index 1 ou 2 (identiques) ; `@DisplayName` « deleted_at DESC puis id ASC ». **Rouge.**
- `integration/DateCompatibilityIT.purgeAcrossDst` : `containsExactly(103, 105, 101)` et commentaire « deleted_at DESC, id ASC ». **Rouge.**
- `resources/fixtures/board-reference.sql` : commentaire d'en-tête seulement (« accueil : id ASC », « corbeille : id ASC ») ; aucune donnée modifiée.
- `compat/CrossWritesCompatTest.symfonyThenBoardService` : remplacer `home.get(0).get("id") == board` par la recherche de l'élément d'id `board` (présent, `listCount` 4) : avec `id ASC`, un tableau créé dans la même seconde par un autre test peut le précéder ; l'ordre est couvert par le miroir. Vert.
- Nouveau `compat/BoardMirrorCompatibilityTest.tieOrders` (SC-BOARD-029) : (a) Alice crée sur **Symfony** deux tableaux d'affilée, jusqu'à obtenir deux `createdAt` égaux (au plus 10 paires, sinon échec explicite « égalité non obtenue ») ; `same(alice, GET /api/boards)` **et** assertion explicite que, dans la réponse de Symfony, le plus petit id précède l'autre ; (b) Alice met ces tableaux (ou d'autres créés pour l'occasion) à la corbeille sur Symfony jusqu'à deux `deletedAt` égaux (même borne) ; `same(alice, GET /api/trash/boards)` et même assertion explicite ; (c) Carla crée sur Symfony un tableau, y ajoute Bob (admin) **puis** Alice (membre) ; `same` pour Carla, Bob et Alice sur `GET /api/boards/{id}` et `GET /api/boards`, et assertion explicite que les `members[*].id` de Symfony sont croissants. Corps nouveaux éventuels ajoutés à `MIRROR_BODIES` (contrôlés par `MirrorScopeTest`). **Rouge** côté board-service pour (a), (b) et (c) jusqu'à C2-C. Si l'assertion explicite échoue côté **Symfony**, le test est rouge pour une autre raison : le signaler à BackAli (hypothèse « id ASC » à revoir), ne rien modifier.

Rapport : comptes rouges/verts par test et cause de chaque rouge (doit être celle annoncée).

### 13.2 BackCodeur — C2-C (après C2-T), commit `fix(board): ordres de Symfony pour l'accueil, la corbeille et les membres (C2)`
`adapter/out/persistence/read/JdbcBoardReadModel.java` seulement :
- accueil (l. 69) : `ORDER BY b.created_at DESC, b.id ASC` ;
- membres de l'accueil (l. 79) : `ORDER BY m.board_id, m.user_id` ;
- corbeille (l. 180) : `ORDER BY b.deleted_at DESC, b.id ASC` ;
- membres d'un tableau (l. 209) : `ORDER BY m.user_id`.
Tout autre endroit qui **expose** une liste de membres dans une réponse suit le même ordre (vérifier ; `JdbcMembershipRepository.memberIds` ne sert pas une réponse et reste tel quel s'il ne fait que choisir des destinataires). Bornes de requêtes (D4) inchangées. Aucun fichier de test touché ; suites board unitaires + IT, `-Pquality` après `clean`.

### 13.3 Manuel
Relancer `board-compat` (passes 1 et 2) après C2-C ; attendu : 15 tests (14 + `tieOrders`), 0 échec.

### 13.4 BackReviewer — commits de tests autorisés en plus des §11.6 et §12.5
Les trois commits du §13.1 (auteur BackTesteur) : `test(board): normalisation structurelle des jumeaux du miroir (C3)`, `test(board): messages de corbeille transitive selon §5.3 (C1)`, `test(board): ordres de Symfony (accueil, corbeille, membres) (C2)`. Contrôler qu'ils ne modifient **que** les assertions listées ci-dessus (ordres, messages de C1, `home.get(0)`, `normalized`), et n'ajoutent que `membersOrderedByUserId`, `tieOrders`, `normalizedTouchesOnlyRootId` et le cas étiquette de C1 ; aucune donnée de fixture modifiée.

### 13.5 Pour le front (FrontTesteur, via Paul)
Ordre des `members` : par identifiant d'utilisateur, des deux côtés (Symfony constaté, board-service après C2-C). Les e2e ne doivent pas supposer d'ordre entre deux tableaux créés dans la même seconde au-delà de `id` croissant.

## 14. Avenant U14 (01/12/2026) : adresse fixe du claim des invitations (BackAli, avec Manuel pour l'infra)
Contexte : la répétition du 01/12 ([compte rendu](../reviews/2026-12-01-board-t1-rollback-rehearsal.md)) a échoué sur **B1**. Commuter `INVITATION_CLAIM_URL` et `INVITATION_CLAIM_SECRET` oblige à recréer identity : 156 × 502 sur `GET /api/me`, pour 6,9 à 7,6 s de coupure à chaque commutation, alors que L5 exige 0 × 5xx. Décision de l'utilisateur **U14** (`decisions.md`, section « répétition du retour arrière de T1 ») : identity appelle une adresse fixe, que nginx achemine vers l'amont de T1. Ne pas la confondre avec la **U14 du 27/11** (E16 étendu à board-service), citée aux §1.3 et §1.4.

Branche : `feat/board-t1-claim-routing`. Pour T1, ce paragraphe **remplace** les passages du §1.3 point 11, du §5.2 (secret par défaut) et du §8 qui commutent `INVITATION_CLAIM_URL` ou `INVITATION_CLAIM_SECRET`.

### 14.1 Décisions
| # | Sujet | Décision |
|---|---|---|
| A1 | Adresse fixe | **`http://web:8088`** : second bloc `server` de nginx, dans le conteneur `web` existant. Il écoute sur le port 8088 du conteneur et n'a **aucune** entrée `ports:` dans `docker-compose.yml`. Seuls les réseaux Docker de `web` y accèdent (`backend` pour identity). **POST seul, 404 sinon ; URI fixe** (lot N2 + m1, 07/12/2026) : seul `POST /internal/invitations/claim` est relayé ; toute autre méthode sur ce chemin, et tout autre chemin, reçoit 404 JSON `{"error":"Ressource introuvable."}`. L'amont reçoit toujours l'URI fixe (`proxy_pass $claim_upstream/internal/invitations/claim`), sans la chaîne de requête du client. Le port n'est publié, sur `127.0.0.1:${WEB_INTERNAL_PORT:-8088}`, **que** dans `docker-compose.board-dev.yml` (développement et CI), comme le 8083 de board. |
| A2 | Écoute publique (port 80) | `location ^~ /internal/ { default_type application/json; return 404 '{"error":"Ressource introuvable."}'; }`, placée **avant** les `location ~`. Aujourd'hui, `/internal/**` tombe sur l'application Angular (405 en POST, `index.html` en GET) ; le refus devient explicite. `/api/internal/**` passe toujours par `location /api/` vers Symfony, qui n'a pas de route à ce chemin : 404. |
| A3 | Commutation | Le relais interne utilise la **même** variable nginx `$upstream_board_t1` que les routes de T1 (`set $claim_upstream "http://$upstream_board_t1"`). Il n'y a pas de seconde variable. Depuis le lot N2 + m1 (07/12/2026), cette variable est définie par le **fichier inclus** `/etc/nginx/taskora-upstreams/upstreams.conf` (clé `BOARD_T1_UPSTREAM`, volume `web_upstreams`), et non plus par un gabarit `envsubst`. La commutation est `docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=<amont>`, suivie de `show` et du contrôle de l'amont : un seul rechargement de nginx, **sans recréation ni redémarrage de `web`**. Les deux écoutes basculent donc ensemble, de façon atomique (board-migration.md §5.2). |
| A4 | identity | Défauts compose : `INVITATION_CLAIM_URL` = `${INVITATION_CLAIM_URL:-http://web:8088}` ; `INVITATION_CLAIM_SECRET` = `${INVITATION_CLAIM_SECRET:-${INTERNAL_SECRET_IDENTITY_TO_BOARD:-${INTERNAL_API_SECRET:-}}}`. On peut toujours les surcharger (développement hors Docker), mais **aucune procédure ne les modifie**. Règle de compose : le service `identity` ne référence **aucune** variable modifiée par une bascule (`BOARD_Tn_UPSTREAM`, `IDENTITY_UPSTREAM`…), si bien qu'un `docker compose up -d` sans nom de service ne le recrée pas non plus. **Code d'identity inchangé** (`application.yml`, `IdentityProperties`, `SymfonyInvitationClaimClient`) : les défauts Spring restent `SYMFONY_INTERNAL_URL` et `INTERNAL_API_SECRET` pour le développement hors compose. |
| A5 | Secret | Le secret d'identity pour le claim est **`INTERNAL_SECRET_IDENTITY_TO_BOARD`**, quelle que soit la destination. **board-service ne change pas** : il n'accepte que ce secret, refuse `INTERNAL_API_SECRET` (RB3) et refuse de démarrer si le secret est vide ou égal à `INTERNAL_SECRET_BOARD_TO_SYMFONY`. **Symfony** reçoit la variable (service `api`) et l'accepte sur le claim **en plus** de `INTERNAL_API_SECRET`, qui reste le secret historique d'identity pendant la transition (§14.2). Ces deux secrets appartiennent à identity : U12 est respecté. `/internal/notifications` et les endpoints suivants n'acceptent toujours que `INTERNAL_SECRET_BOARD_TO_SYMFONY`. Détail au §14.4. |
| A6 | Attendus chiffrés (RB2, RB4, RB7, RB8) | **0 × 5xx** sur toutes les sondes, `/api/me` et `/api/auth/**` compris. identity garde le même `Id` et le même `State.StartedAt` de RB0 à RB9, avec `RestartCount` = 0. Commutation de T1 (commande + premier appel servi par le nouvel amont) ≤ 5 s. Outbox d'identity : `FAILED` = 0, et `PENDING` = 0 au plus tard 120 s après chaque commutation. Micro-coupure : voir A7. |
| A7 | N2 : micro-coupure à la recréation de `web` | **Supprimée par le lot N2 + m1 (07/12/2026)**, sous réserve de la mesure de Manuel (workorder T2 §6.2, point 5) : la commutation recharge nginx sans recréer `web`, et les requêtes en cours finissent sur les anciens workers. Tant que Paul n'a pas figé le nouveau seuil (cible proposée : 0 × 5xx et ≤ 5 sondes sans réponse, soit 0,5 s), la règle de recette ci-dessous (≤ 2,0 s, 0 × 5xx) reste applicable. Texte d'origine, conservé pour l'historique : **tolérée pour T1** : 1,5 à 1,7 s sans réponse sur **toutes** les routes de `web` (pas seulement T1), sans aucune 5xx. Seuil de recette : ≤ 2,0 s par commutation, soit ≤ 20 sondes sans réponse à 10 requêtes/s. Elle respecte L5 (0 × 5xx) et U9-a (bascule annoncée, hors heures de pointe), et la phase 1 l'avait déjà acceptée. Un claim d'identity qui tombe dans cette fenêtre échoue sur le réseau : c'est rejouable, et l'outbox le livre au rattrapage suivant. La supprimer avec `nginx -s reload` exigerait une source de configuration **persistante** (fichier monté au lieu de l'environnement du conteneur). Régénérer le gabarit par `exec -e …` serait perdu au prochain redémarrage de `web` (`restart: unless-stopped`), qui reviendrait sans bruit à l'ancien amont. Ce changement de mécanisme touche `IDENTITY_UPSTREAM` et `BOARD_T1…T5_UPSTREAM` : **reporté** à un lot Manuel distinct, avant T2, si Paul le demande. |
| A8 | Alternative écartée : alias réseau Docker | Tableau ci-dessous. |

| Critère | Écoute interne nginx (retenue) | Alias réseau Docker (`invitations-claim` porté par `api` ou par `board`) |
|---|---|---|
| Commutation | Même variable et même rechargement (`taskora-upstream set`, lot N2) que T1 : atomique, sans recréation de `web` (avant N2 : même recréation, mesurée à ≤ 2,1 s) | Déplacer l'alias d'un conteneur à l'autre impose de **recréer `api` ou `board`** ; recréer `api` coupe tout Symfony au lieu de la seule identity |
| Cohérence avec T1 | Garantie par construction (un seul gabarit) | Deux opérations distinctes ; entre les deux, l'alias peut exister sur les deux conteneurs (DNS à tour de rôle) |
| Cache DNS | nginx résout à chaque requête (`resolver 127.0.0.11 valid=10s`) | Cache DNS de la JVM d'identity (30 s par défaut) et connexions maintenues : l'ancienne cible reste servie après la commutation |
| Retour arrière | La même commande, en sens inverse | Nouvelle recréation de `api` ou `board` |
| Coût | Un bloc `server` et un port interne | Aucun code, mais aucune des garanties ci-dessus |

### 14.2 Procédure révisée (remplace les passages correspondants de board-migration.md §6 et §7)
- **Déploiement du lot (une seule fois, en dehors de toute bascule)**, dans cet ordre obligatoire :
  1. `api` : Symfony accepte les deux secrets d'identity et reçoit la nouvelle variable ;
  2. `web` : écoute 8088 ;
  3. **identity**, pour prendre les nouveaux défauts compose de l'URL et du secret.

  Pour identity, un 401 est **définitif** (`FAILED`). Symfony doit donc accepter le nouveau secret **avant** qu'identity ne l'envoie, et continuer d'accepter l'ancien tant qu'identity n'a pas été recréé.
  - En recette (stack neuve) : rien de particulier.
  - En exploitation : identity est recréé **en dernier**, dans le même déploiement que l'image d'identity qui porte déjà le §5.2 (pas encore en exploitation), annoncé et hors heures de pointe. Voir la question Q2 du rapport.
- **§6.1 étape 3, T1** : `docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=board:8080`, puis `taskora-upstream show` et contrôle de l'amont (marqueur en recette ; journal de l'écoute 8088 et routes en exploitation) ; ensuite, `.env` aligné sur `show`. `web` n'est ni recréé ni redémarré (lot N2 + m1, board-migration.md §5.2). On ne touche plus à identity. Ne **jamais** commuter par `.env` puis `docker compose up -d web` : sans effet depuis le lot N2 (un `WARN` seulement).
  - Contrôles avant T0 (empreintes calculées dans les conteneurs, aucune valeur affichée) :
    - `INVITATION_CLAIM_URL` d'identity = `http://web:8088` ;
    - empreinte SHA-256 de `INVITATION_CLAIM_SECRET` (identity) = celle de `INTERNAL_SECRET_IDENTITY_TO_BOARD` (api, board) ;
    - `Id` et `StartedAt` d'identity relevés.
- **§6.2, T1** : `docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=api:80`, puis `show`, contrôle de l'amont et `.env` aligné sur `show`. Rien à remettre côté identity. Les claims `PENDING` d'identity sont livrés à l'amont du moment ; les deux implémentations sont idempotentes (SC-BOARD-030).
- **RB2, RB4 et RB7** : on ne commute que `web`, par `taskora-upstream set`. Contrôles :
  - `taskora-upstream show` : `BOARD_T1_UPSTREAM=board:8080` après une bascule, `api:80` après le retour arrière ; `web` garde le même `Id` et le même `StartedAt` ;
  - identity : même `Id`, même `StartedAt`, `RestartCount` = 0 ;
  - sondes de la répétition du 01/12, plus `POST http://web:8088/internal/invitations/claim` envoyé depuis le conteneur `api` avec le secret d'identity et un `userId` inconnu : attendu 404 `Utilisateur introuvable.` de l'amont courant, jamais de 5xx (depuis le lot N2, aucune fenêtre de recréation).
  - Une commutation ne recrée plus `web` : l'export de ses journaux n'est exigé qu'avant une **recréation** (déploiement d'une nouvelle image) ; celui d'identity n'est plus nécessaire.
- **RB3** : inchangé. Le claim de board-service avec `INTERNAL_API_SECRET` répond 401, en direct (`board:8080`) **et** par `web:8088` quand T1 est sur board.
- **RB8** : inchangé (0 × 5xx). Les journaux de l'écoute 8088 sont analysés avec ceux de `web`.
- **Rejeu exigé** sur une stack `taskora-rehearsal` neuve : au minimum RB2, RB4, RB7 et RB8 (§9 du compte rendu). BackAli recommande RB0–RB9 en entier, puisque le déploiement du lot change la stack.

### 14.3 BackTesteur : tests rouges d'abord (commits dans cet ordre)
Valeurs de secret factices générées à l'exécution ; aucune valeur affichée ni journalisée.

**U14-T1 — `test(backend): secret d'identity accepté par le claim de Symfony (U14)`** (`backend/tests/Support/ApiTestCase.php`, `backend/tests/Controller/InternalSecretPerCallerTest.php`)

`ApiTestCase` : `INTERNAL_SECRET_IDENTITY_TO_BOARD` rejoint la liste des secrets posés, vidés et restaurés, comme les deux autres. Les tests existants restent verts avec cette variable vide par défaut.

Nouveaux cas, avec les trois secrets distincts et non vides :
- **S1** (rouge) : le claim accepte `INTERNAL_SECRET_IDENTITY_TO_BOARD` (200, ou 404 `Utilisateur introuvable.` avec un `userId` inconnu ; jamais 401).
- **S2** : le claim accepte toujours `INTERNAL_API_SECRET`.
- **S3** : le claim refuse `INTERNAL_SECRET_BOARD_TO_SYMFONY`, un secret aléatoire et l'absence d'en-tête (401 `Accès interne refusé.`, aucune écriture).
- **S4** : `/internal/notifications` refuse `INTERNAL_SECRET_IDENTITY_TO_BOARD` et `INTERNAL_API_SECRET`, et accepte `INTERNAL_SECRET_BOARD_TO_SYMFONY`. Vert aujourd'hui ; il protège d'une implémentation naïve.

Configurations particulières :
- **S5** : `INTERNAL_SECRET_IDENTITY_TO_BOARD` vide → claim exactement comme aujourd'hui (seul `INTERNAL_API_SECRET` est accepté).
- **S6** (rouge) : `INTERNAL_API_SECRET` vide → le claim accepte `INTERNAL_SECRET_IDENTITY_TO_BOARD` et refuse un en-tête vide.
- **S7** : les deux secrets d'identity vides → 401 sur le claim, journal `ERROR` qui nomme les deux variables ; `/internal/notifications` reste servi.

Collisions entre valeurs non vides :
- **S8** (rouge) : `INTERNAL_SECRET_IDENTITY_TO_BOARD` = `INTERNAL_API_SECRET` → 401 sur le claim quelle que soit la valeur envoyée, journal `ERROR` sans valeur ; `/internal/notifications` reste servi. Sans ce refus, board-service accepterait la valeur d'`INTERNAL_API_SECRET`, ce qui casse RB3.
- **S9** (rouge) : `INTERNAL_SECRET_IDENTITY_TO_BOARD` = `INTERNAL_SECRET_BOARD_TO_SYMFONY` → 401 sur **les deux** endpoints, comme la règle actuelle quand `INTERNAL_API_SECRET` = `INTERNAL_SECRET_BOARD_TO_SYMFONY`.
- **S10** : aucune des trois valeurs dans les journaux capturés.

`#[TestDox]` préfixés `U14 —`. Aucun test existant n'est modifié, en dehors de l'ajout de la variable dans `ApiTestCase`.

**U14-T2 — `test(board): claim par l'adresse fixe de nginx (U14)`** (`services/board-service/src/test/java/com/taskora/board/…`)

*Test statique* `config/NginxClaimListenerStaticTest` (hors `compat`, lancé par `verify`). Il lit `../../frontend/nginx.conf` et reste rouge tant que le gabarit n'est pas modifié. Il exige :
- un bloc `server` avec `listen 8088` ;
- dans ce bloc :
  - une seule `location` relayée, exactement `location = /internal/invitations/claim`, dont le `proxy_pass` est une variable construite sur `${BOARD_T1_UPSTREAM}` (texte d'origine ; depuis le lot N2 + m1, le test durci exige `proxy_pass $claim_upstream/internal/invitations/claim`, `$claim_upstream` = `http://$upstream_board_t1`, et POST seul : [revue N2](../reviews/2026-12-07-board-n2-nginx-reload.md) §6) ;
  - une `location /` qui répond 404 ;
  - `proxy_connect_timeout` ≤ 1 s et `proxy_read_timeout` ≥ 4 s ;
- dans tout le fichier, aucune occurrence de `$http_x_internal_secret`, de `$request_body`, de `$http_` dans un `log_format`, ni de `proxy_set_header X-Internal-Secret` ;
- `location ^~ /internal/` → 404 dans le bloc `listen 80` ;
- `BOARD_T1_UPSTREAM` référencé exactement 2 fois (depuis le lot N2 : `$upstream_board_t1` référencée exactement 2 fois, aucun motif `envsubst`).

*Nouveau test* `compat/ClaimFixedAddressCompatTest` (`@Tag("compat")`), lancé à chaque passe. Propriétés : `compat.claim.url` (défaut `http://localhost:8088`) et `compat.board.t1` (`api` ou `board`).
- **F1**, inscription réelle par identity : un propriétaire crée un tableau et invite `uniqueEmail`. L'invité s'inscrit par `WEB` `POST /api/auth/register`, routé vers identity (`IDENTITY_UPSTREAM=identity:8080` dans le job). Il doit apparaître dans les `members` du tableau en ≤ 15 s (sondage toutes les 500 ms). Ce test prouve, à chaque passe, qu'identity passe bien par l'adresse fixe.
- **F2**, routage du claim : `POST {compat.claim.url}/internal/invitations/claim` avec `INTERNAL_SECRET_IDENTITY_TO_BOARD`, un corps valide et le `userId` d'un compte existant sans invitation → 200 `{"claimed":0,"boardIds":[]}`. `X-Taskora-Backend: board` est présent **si et seulement si** `compat.board.t1=board`.
- **F3**, discriminant RB3 : même appel avec `INTERNAL_API_SECRET` → 401 si `compat.board.t1=board` ; si `compat.board.t1=api`, autre chose que 401 (200).
- **F4** : `INTERNAL_SECRET_BOARD_TO_SYMFONY`, un secret aléatoire ou l'absence de secret → 401, quelle que soit la passe.
- **F5**, écoute 8088 : 404 avec le corps JSON de nginx, sans relais (donc sans marqueur), pour `GET /`, `POST /internal/notifications`, `GET /api/boards`, `POST /internal/invitations/claim/` et `GET /actuator/health`.
- **F6**, écoute publique (`compat.web.url`) : `GET` et `POST /internal/invitations/claim`, et `POST /internal/notifications` → 404 JSON, jamais relayés (pas de marqueur, corps `Ressource introuvable.` de nginx). `POST /api/internal/invitations/claim` → 404.

*Correction autorisée* de `compat/CrossClaimCompatTest.secretsPerCaller` : « Symfony refuse `INTERNAL_SECRET_IDENTITY_TO_BOARD` » devient « Symfony accepte `INTERNAL_SECRET_IDENTITY_TO_BOARD` (≠ 401) ». Le refus de `INTERNAL_API_SECRET` et de `INTERNAL_SECRET_BOARD_TO_SYMFONY` par board-service ne change pas. `@DisplayName` mis à jour (« U12/U14 »). C'est la seule assertion modifiée.

**U14-T3 — `test(board): verify et outbox-drain sans migration Flyway (N3)`**

IT Testcontainers dans le module (pas `compat`). La base est au schéma courant, plus une migration de test `V999__pending_probe.sql`, ajoutée par `--spring.flyway.locations=classpath:db/migration,classpath:db/pending-probe` :
- `--board.verify=check` → code de sortie **1** ; `board.flyway_schema_history` inchangé (même nombre de lignes, même `MAX(installed_rank)`) ; table de la sonde absente ;
- même attendu pour `--board.outbox-drain` ;
- sans la sonde, `--board.verify=baseline` → 0, et `flyway_schema_history` reste inchangé.

Rouge aujourd'hui : Flyway applique la sonde. Le démarrage HTTP normal migre toujours (test existant vert).

**Rien pour identity** : code inchangé, `InvitationClaimUrlConfigTest` inchangé et vert. Le défaut compose (A4) est vérifié par le contrôle de configuration de Manuel (§14.5 point 4).

Rapport : rouges et verts par test, avec la cause de chaque rouge.

### 14.4 BackCodeur (après U14-T1 à T3, sans toucher aux tests)
**U14-C1 — `feat(backend): le claim accepte le secret d'identity partagé avec board-service (U14)`**

`backend/src/Service/InternalCaller.php` reçoit un troisième paramètre : `#[Autowire('%env(default::INTERNAL_SECRET_IDENTITY_TO_BOARD)%')] ?string $identityClaimSecret = null`.

`requireIdentity()` :
- candidats : les valeurs non vides parmi `INTERNAL_SECRET_IDENTITY_TO_BOARD` et `INTERNAL_API_SECRET` ;
- aucun candidat → `ERROR` qui nomme les deux variables, puis 401 ;
- un candidat égal à `INTERNAL_SECRET_BOARD_TO_SYMFONY`, ou deux candidats égaux → `ERROR` sans valeur, puis 401 ;
- sinon, `hash_equals` contre **chaque** candidat, sans sortie anticipée ; l'appel est accepté si l'un correspond.

`requireBoard()` : refuse aussi si `INTERNAL_SECRET_BOARD_TO_SYMFONY` = `INTERNAL_SECRET_IDENTITY_TO_BOARD`.

À côté :
- PHPDoc de `InternalCaller` et de `InternalInvitationController` mis à jour (U14, renvoi au §14) ;
- `backend/.env.dist` : `INTERNAL_SECRET_IDENTITY_TO_BOARD=`, vide et commenté.

Rien d'autre : pas d'autre fichier, pas de voter, pas de refus de démarrer. Symfony garde son comportement actuel : 401 à l'appel.

**U14-C2 — `fix(board): verify et outbox-drain valident le schéma sans le migrer (N3)`**

Un bean `FlywayMigrationStrategy`, actif seulement en mode ligne de commande (`--board.verify`, `--board.outbox-drain` ; même détection que `BoardServiceApplication`), appelle `flyway.validate()` au lieu de `migrate()`. Si la validation échoue (migration en attente, somme de contrôle différente), le code de sortie est 1, avec un message sans valeur. Le mode HTTP ne change pas. Rien d'autre.

**Inchangés** :
- board-service côté sécurité : `InternalSecretFilter`, chaîne `/internal/**`, `ROLE_INTERNAL_IDENTITY`, refus de démarrer ;
- identity-service.

### 14.5 Manuel (en parallèle de U14-T, avant le rejeu), commit `chore(infra): adresse fixe du claim dans nginx et compose (U14)`
1. **`frontend/nginx.conf`** : A1 et A2.
   - `resolver 127.0.0.11 valid=10s ipv6=off;` remonte au niveau `http` du gabarit : une seule définition pour les deux `server`.
   - `log_format claim_internal '$remote_addr [$time_local] "$request" $status $body_bytes_sent upstream=$upstream_addr/$upstream_status $request_time';` : ni en-tête ni corps.
   - Bloc (version du lot U14, **historique** ; depuis le lot N2 + m1 du 07/12/2026, `nginx.conf` n'est plus un gabarit : la `location` vaut `set $claim_upstream "http://$upstream_board_t1";`, n'accepte que `POST` (404 JSON sinon) et relaie par `proxy_pass $claim_upstream/internal/invitations/claim;`, voir A1 et A3 et le fichier `frontend/nginx.conf`) :
     ```
     server {
         listen 8088;
         server_name _;
         access_log /var/log/nginx/access.log claim_internal;
         client_max_body_size 16k;
         client_body_buffer_size 16k;
         client_body_timeout 5s;
         send_timeout 5s;
         keepalive_timeout 15s;

         location = /internal/invitations/claim {
             set $claim_upstream "http://${BOARD_T1_UPSTREAM}";
             proxy_pass $claim_upstream;
             proxy_http_version 1.1;
             proxy_set_header Connection "";
             proxy_connect_timeout 1s;
             proxy_send_timeout 5s;
             proxy_read_timeout 5s;
             proxy_next_upstream off;
             proxy_intercept_errors off;
             proxy_max_temp_file_size 0;
         }

         location / {
             default_type application/json;
             return 404 '{"error":"Ressource introuvable."}';
         }
     }
     ```
   - En-têtes : comportement par défaut de nginx, qui transmet `X-Internal-Secret` tel quel. Aucun `proxy_set_header` ne le touche, pas de `proxy_pass_request_headers off`, pas de variable `$http_x_internal_secret`.
   - Le corps (≤ 16 Kio) reste en mémoire, jamais dans un fichier temporaire. Les erreurs de l'amont (401, 404, 409) sont relayées telles quelles : contrat préservé.
   - Délais : identity se connecte en 1 s et lit en 3 s ; nginx lit en 5 s. C'est donc identity qui décide du rejeu ; un 502 de nginx est rejouable pour identity.
   - Commentaires d'en-tête mis à jour.
2. **`frontend/Dockerfile`** : `EXPOSE 80 8088` (documentaire) ; `ENV` inchangé.
3. **Compose et variables** :
   - `docker-compose.yml` :
     - `api` : `INTERNAL_SECRET_IDENTITY_TO_BOARD: ${INTERNAL_SECRET_IDENTITY_TO_BOARD:-}` ;
     - `identity` : A4 (URL et secret), avec le commentaire « adresse fixe, jamais commutée » ;
     - `web` : pas de `ports:` pour 8088, commentaire sur l'écoute interne ;
     - en-tête : secrets (U12/U14).
   - `docker-compose.board-dev.yml` : `web` publie `${WEB_INTERNAL_BIND:-127.0.0.1}:${WEB_INTERNAL_PORT:-8088}:8088`.
   - `.env.example` : retirer les consignes de commutation de `INVITATION_CLAIM_*` (à laisser vides) ; ajouter `WEB_INTERNAL_PORT`.
4. **`.github/workflows/board-compat.yml`** :
   - Démarrage : `--profile identity` ajouté à `COMPOSE` ; `IDENTITY_UPSTREAM: identity:8080` ; attente d'identity `healthy`.
   - Contrôle de configuration avant le démarrage, rouge tant que compose n'est pas modifié, sans afficher de valeur :
     - `docker compose config --hash identity` identique pour `BOARD_T1_UPSTREAM=api:80` et `board:8080` ;
     - dans `config --format json`, `INVITATION_CLAIM_URL` d'identity = `http://web:8088` ;
     - empreinte SHA-256 de `INVITATION_CLAIM_SECRET` = celle de `INTERNAL_SECRET_IDENTITY_TO_BOARD` ; = celle de `INTERNAL_API_SECRET` si `INTERNAL_SECRET_IDENTITY_TO_BOARD` est vidé ;
     - `api` reçoit `INTERNAL_SECRET_IDENTITY_TO_BOARD` ;
     - `web` ne publie pas 8088 (`docker-compose.yml` seul).
   - `Id`, `State.StartedAt` et `RestartCount` d'identity relevés après le démarrage, puis après les passes 2 et 3 : ils doivent être **égaux**, avec `RestartCount` = 0, sinon échec.
   - Passes :
     - passe 1 : toute la suite `compat`, avec `-Dcompat.claim.url=http://127.0.0.1:8088` ;
     - passes 2 et 3 : commutation de `web` **seulement** (`up -d --no-build --no-deps web`), puis `-Dtest=RoutingCompatTest,ClaimFixedAddressCompatTest` avec la même propriété.
   - Gabarit rendu de `web` après chaque commutation : `board:8080` présent 2 ou 0 fois.
   - Les trois secrets éphémères restent distincts (contrôle existant).
5. **Autres workflows qui démarrent identity** (`identity-compat.yml`, `frontend.yml`) : `web` y est démarré, et sans `INTERNAL_SECRET_IDENTITY_TO_BOARD` le secret retombe sur `INTERNAL_API_SECRET`, accepté par Symfony. Vérifier seulement qu'ils restent verts. Si le job e2e `@board` exporte `INTERNAL_SECRET_IDENTITY_TO_BOARD`, la variable atteint aussi `api` (même `.env`).
6. **Rejeu** RB0–RB9 (§14.2) avec BackAli, après le vert de 14.3, de 14.4 et de la CI.

**FrontCodeur et FrontTesteur : rien.** `nginx.conf` relève de Manuel (§1.1). Les e2e `board-invite-signup` passent par l'adresse fixe sans modification.

### 14.6 Points relevés pendant la répétition
| # | Décision |
|---|---|
| N1 | **Proposition**, à trancher par Paul (bloque-t-elle T1 ?) : en `when@prod`, dans le gestionnaire `main` (`fingers_crossed`), ajouter `"!security"` à `channels` et `400, 401, 403, 409, 422` à `excluded_http_codes`. Comportement préexistant, pas une régression de board-service. Hors de ce lot, sauf décision contraire. |
| N2 | Toléré pour T1 (A7). Rechargement sans recréation : reporté à un lot Manuel avant T2, si Paul le demande. **Livré le 07/12/2026** (lot N2 + m1, PR #25) : commutation par `taskora-upstream set` et rechargement de nginx, sans recréation de `web` (A3, A7, board-migration.md §5.2). |
| N3 | **Dans ce lot** (U14-T3, U14-C2) : ferme l'écart « lecture seule » du §8 de board-migration.md avant le rejeu. |
| N4 | **Reporté** à la fin de la cohabitation (board-migration.md §10), qui supprime de toute façon le claim transitoire. Pour un simple libellé, renommer `symfony-invitations` coûterait une migration de données, du code, des tests et une recréation d'identity. En attendant, §9 de board-migration.md : cette destination désigne « le claim par l'adresse fixe, servi par l'amont de T1 ». |

### 14.7 BackReviewer : commits de tests autorisés en plus des §11.6, §12.5 et §13.4
Commits autorisés :
- **U14-T1** : ajout de la variable dans `ApiTestCase` et cas S1–S10, rien d'autre.
- **U14-T2** : `NginxClaimListenerStaticTest` et `ClaimFixedAddressCompatTest` (nouveaux), et la **seule** assertion modifiée de `CrossClaimCompatTest.secretsPerCaller` (§14.3).
- **U14-T3** : nouvelle IT et ressource `db/pending-probe/V999__pending_probe.sql` sous `src/test/resources`.

Contrôles ciblés :
- aucun secret dans `nginx.conf`, ni dans un `log_format` ou un journal ;
- 8088 publié seulement dans `docker-compose.board-dev.yml` ;
- `requireIdentity` compare tous les candidats et ne journalise aucune valeur ;
- board-service inchangé côté sécurité, identity inchangé ;
- stratégie Flyway limitée aux modes ligne de commande.

### 14.8 Ordre d'exécution
1. BackTesteur U14-T1, T2, T3 ; en parallèle, Manuel §14.5 points 1 à 5.
2. BackCodeur U14-C1 et C2.
3. BackReviewer (§14.7), au plus 3 boucles.
4. CI verte, dont `board-compat` avec identity démarré.
5. Rejeu RB0–RB9 (Manuel, BackAli), compte rendu `docs/reviews/<date>-board-t1-rollback-rehearsal-2.md`.
6. Recette (§9).
