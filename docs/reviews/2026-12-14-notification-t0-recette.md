# Recette BackAli — notification-service, tranche T0 (14/12/2026)

- Branche : `feat/notification-t0`, tête `846747d` (poussée), PR #45. Base de la branche : `a13659d` ; `origin/main` : `bcadf79`.
- Références : ordre de travail T0 §9 ; [revue BackReviewer](2026-12-14-notification-t0.md), boucles 1 et 2 (boucle 2 : **ACCEPTÉ**) ; [rapport d'infrastructure de Manuel](2026-12-14-notification-t0-infra.md) ; demande CI NT6 et NT8 ; `notification-migration.md` §5.
- Méthode : lecture et `git`, sans passe Maven (les résultats d'exécution sont ceux de BackReviewer sur `51339eb` et de Manuel sur `4e19ab8`). `846747d` ne diffère de `51339eb` que par le rapport de revue ; de `4e19ab8`, côté infrastructure, que par `memswap_limit` (compose et `notification-compose-check`).

## 1. Verdict

**Code et tests recettés ; sortie de T0 non prononcée.** Les critères 1, 3, 5 et 7 sont tenus. Les critères 2 et 4 ne le sont qu'en partie :

- **Critère 4 : bloquant pour P2-T0.** La CI n'a pas tourné : PR #45 `CONFLICTING` / `DIRTY` (`gh pr checks 45` : aucun check ; aucune exécution sur la branche). Il y a des conflits avec `main` dans `.github/workflows/ci.yml` (Manuel), `docs/architecture/backend-hexagonal.md` et `docs/ci/requests/backend.md` (BackAli). Depuis la base de la branche, `main` a reçu T1 d'attachment (#42) : `frontend/nginx.conf` (fusion automatique, nouveau `map` de `/api/attachments/{id}/content`), `docker-compose.attachment-ci.yml` et `docker/compat-runner/*`, qui font partie de la configuration exacte de `notification-compat`. La preuve de routage de Manuel (`4e19ab8`) est donc antérieure à cet état de `main`. Il faut la refaire en CI **après** la fusion de `main`.
- **Critère 2 : à consigner par Paul.** L'oracle est régénérable et a été régénéré. En revanche, aucune trace écrite ne montre que Paul a relu la liste des divergences (EN5, EN6, plus N-DV-1 à 3 et EN9 portés par les tests).

## 2. Critère 1 — scénarios → tests

Aucun `@Disabled`, aucune hypothèse (`assume*`) dans `src/test`. Le seul tag exclu par défaut est `compat` (`NotificationRoutingCompatTest`), exécuté par `-Pcompat`.
Exécutions de référence : BackReviewer, boucle 2, sur `51339eb` (1 174 unitaires et 102 IT, 0 échec, 0 ignoré) ; Manuel, sur `4e19ab8` (`NotificationRoutingCompatTest` : 4 exécutés, 0 échec, 0 ignoré).
Chemins relatifs à `services/notification-service/src/test/java/com/taskora/notification/`.

| Scénario | Crit. | Tests (fichier#méthode) | État |
|---|---|---|---|
| SC-NOTIF-008 | **critique** | `compat/NotificationRoutingCompatTest#t0AllOnSymfony`, `#internalNotExposed`, `#othersUnchanged`, `#markerActiveOnDirectPort` ; `adapter/in/web/RoutingMarkerFilterTest` ; `config/ConfigurationGuardTest#marker` ; `contract/ContractCoverageTest` (2 cas SC-NOTIF-008) | vert sur pile jetable (`4e19ab8`) ; **CI à constater** |
| SC-NOTIF-009 | **critique** | `integration/NotificationDbPrivilegesIT#userPrivileges`, `#schemaPrivileges`, `#tablePrivileges`, `#columnPrivileges`, `#refusals`, `#technicalSchema`, `#allowedWrites`, `#deviceUpsert`, `#cascades` ; `integration/TaskoraSchemaUntouchedIT#taskoraSchemaUnchanged`, `#flywayInNotificationSchema` | vert |
| SC-NOTIF-010 | important | `domain/model/NotificationViewOracleTest#sameTreeAsPresenter`, `#corpusSize`, `#atom` | vert |
| SC-NOTIF-011 | **critique** | `domain/model/PushPayloadOracleTest#sameAsNotifier`, `#testNotification`, `#corpus`, `#typeValue`, `#encryptedSizeBound` ; `domain/model/PhpPushJsonTest` | vert |
| SC-NOTIF-012 | **critique** | `domain/model/EndpointAllowlistOracleTest#sameAsSymfony`, `#neverMorePermissive`, `#corpus` ; `domain/model/EndpointAllowlistTest` (corpus anti-SSRF, navigateurs, borne de 2 000 octets) ; `domain/model/PhpParseUrlOracleTest` ; `domain/model/EndpointHashOracleTest` | vert |
| SC-NOTIF-013 | **critique** | `adapter/out/push/Rfc8291VectorTest#rfcVector`, `#independentDecryptorMatchesRfc`, `#invalidKey`, `#tooLarge` ; `adapter/out/push/VapidJwtTest#exactForm`, `#audienceKeepsHostCase`, `#expiryRange`, `#publicKeyUnchanged`, `#invalid`, `#noPath` ; `adapter/out/push/WebPushOracleInteropTest#sameRecordAsPhp`, `#sameJwtAsPhp`, `#refusedAsPhp`, `#corpus` ; `domain/push/PaddingRuleTest` | vert |
| SC-NOTIF-014 | **critique** | `integration/PushGatewayIT#delivered`, `#request`, `#ttlAndUrgency`, `#expired`, `#refused`, `#retryAfterHeader`, `#redirectRetryAfterIgnored`, `#redirect`, `#timeout`, `#closedConnection`, `#connectionRefused`, `#silentServer`, `#badCertificate`, `#blockedAddress`, `#notAllowed`, `#invalidSubscription`, `#slowDnsWithinDeadline`, `#silentAddressesWithinDeadline`, `#concurrencyLimitWithinDeadline`, `#payloadTooLarge`, `#payloadAtLimit` ; `adapter/out/push/PublicAddressDnsResolverTest` ; `domain/push/PushRetryPolicyTest` | vert |
| SC-NOTIF-015 | important | `domain/model/SubscriptionRulesOracleTest#sameAsPhp`, `#corpus` ; `domain/model/NotificationRequestedRulesTest#accepted`, `#lowerCasedEventId`, `#optionalFields`, `#refusals`, `#notAnObject`, `#bounds` | vert |
| SC-NOTIF-016 | **critique** | `config/ConfigurationGuardIT#processRefuses`, `#startsWithoutVapid` ; `config/ConfigurationGuardTest#valid`, `#dbPassword`, `#internalSecret`, `#internalSecretMinimum`, `#forbidden`, `#bothKeysEmpty`, `#oneKeyOnly`, `#invalidKeys`, `#badSubject`, `#goodSubject`, `#toStringWithoutValues` ; `adapter/out/push/HttpPushGatewayTest#notConfigured` | vert |
| SC-NOTIF-017 | **critique** | `security/LogHygieneIT#noSecretInLogs`, `#startupLogsClean`, `#wireLogsOff`, `#actuatorOnlyOnManagementPort` ; `adapter/out/push/HttpPushGatewayTest#logWithoutEndpoint` ; `architecture/ArchitectureTest#rule` (règle `sensitiveNeverStringified`), `#toStringWithoutValues` | vert |
| SC-NOTIF-018 | **critique** | `architecture/ArchitectureTest#rule` (20 règles, dont `domainIsPure`, `pushBehindPort`, `clockBehindPort`, `inTransactionOnlyFromTx`, `txWithoutNetwork`, `securityDecidesOnRoutedPath`, `allowlistWithoutConfiguration`, `noJpa`, `noDataRest`), `#allowlistClosed`, `#noAllowlistProperty`, `#forbiddenLibrariesAbsent` | vert (28 cas) |
| SC-NOTIF-019 | important | `infrastructure/NotificationComposeStaticTest#hardening`, `#network`, `#secrets` ; `.github/scripts/notification-compose-check.sh` (job `notification-compose-check`) | vert en local (150 contrôles) ; **CI à constater** |

Chaque scénario de SC-NOTIF-008 à 019 a au moins un test dont le titre commence par son identifiant. Les 9 critiques sont couverts. SC-NOTIF-008 n'a été prouvé que sur pile jetable ; sa preuve en CI relève du critère 4.

## 3. Critères 2 à 7

| # | Critère | Constat | État |
|---|---|---|---|
| 2 | Oracle généré par le vrai PHP, versionné, régénérable ; divergences relues par Paul | `src/test/resources/php-oracle/` : `generate.sh`, `t0-oracle.php` et 7 JSON. Régénération par BackReviewer (boucle 1 §2) : O1 à O5 identiques octet pour octet, O6 différent comme attendu (clés et sels aléatoires). Garde sha256 de 13 sources verte. Divergences portées par les constantes `INTENTIONAL_DIVERGENCES` d'`EndpointAllowlistOracleTest` (N-DV-1 à 3), de `SubscriptionRulesOracleTest` (EN5, EN6, N-DV-6) et de `NotificationRequestedRulesTest` (EN9), conformes à notification-migration.md §5 ; chaque constante est vérifiée par un test `corpus`. **Aucune trace écrite de la relecture par Paul** ; EN9, EN10, EN11, N-DV-6, N-DV-9 et N-DV-10 sont encore « à confirmer » (cadrage l. 85, notification-migration.md §6) | **partiel** : relecture à consigner par Paul |
| 3 | Contrats publiés, garde de couverture verte ; N-ADR-1 à 8 | `notification-service.yaml` (10 opérations) et `notification-service.internal.yaml` (1) ; `ContractCoverageTest` vert. `backend-hexagonal.md` §12 : N-ADR-1 à 8, plus N-ADR-9 (exclusion Sonar `n1`) et N-ADR-10 (arbitrages de la boucle 1) ; m5 et m6 corrigés | **tenu** |
| 4 | Routage tout sur Symfony en CI ; board, attachment, identity inchangés | Pile jetable `taskora-notif-t0-compat` (`4e19ab8`) : 4 tests verts, `taskora-upstream show` = `NOTIFICATION_T1..T3_UPSTREAM=api:80`, `BOARD_*`, `ATTACHMENT_*` et `IDENTITY_UPSTREAM` à `api:80`, valeurs hors liste refusées sans rechargement, migration (a) à (k) réussie. **CI : non exécutée** (PR en conflit, §1) | **non tenu** |
| 5 | Revue sans bloquant ; intégrité des tests | Revue boucle 2 : 0 bloquant, 0 majeur. `git log f27e960..846747d -- 'services/**/src/test/**'` : `e44c30b`, `4e19ab8`, `fc705c3`, tous trois autorisés et consignés dans NT6. `fc705c3` ne retire que des lignes prolongées par des ajouts, plus l'expression d'`ArchitectureTest.java:350`, qui reste équivalente ou plus stricte (accord de Paul, NT6). Aucun test modifié par un commit de code | **tenu** |
| 6 | `traceability.md` | Lignes SC-NOTIF-008 à 019 encore « à écrire » (`docs/specs/traceability.md` l. 440 à 452). Cette table de tests peut servir de source | à faire par Paul |
| 7 | EN1 mesuré sur pile jetable, consigné | `phase-5-notification-cadrage.md` l. 73 : EN1 **confirmé** (500 `TypeError` au marquage et à la suppression des notifications sans carte ; témoin avec carte 200/204) ; signalé à l'utilisateur | **tenu** |
| 8 | P3-T0 | Hors validation du code ; accord de l'utilisateur requis | sans objet |

## 4. Revue boucle 2 m8 et m9

- **m8 levé** : NT6 inscrit `fc705c3`, l'accord de BackAli sur `SLOW_DNS_BIS` (durcissement : sans lui, la limite de 8 envois simultanés n'est pas éprouvée), et l'accord de Paul sur `ArchitectureTest.java:350`.
- **m9 ouvert** : le cas « pool saturé puis envois réussis » est à ajouter à `PushGatewayIT` avant T3 (BackTesteur, ajout seulement). Il est noté dans NT6.

## 5. Réserves

| # | Réserve | Destinataire | Échéance |
|---|---|---|---|
| R1 | Fusionner `origin/main` dans `feat/notification-t0` (conflits : `ci.yml` à résoudre par Manuel ; `backend-hexagonal.md` et `backend.md` par BackAli, en gardant les deux suites de sections), pousser, puis constater les 4 checks de P2-T0 verts, dont `notification-compat` (SC-NOTIF-008 rejoué sur le nginx et l'`attachment-ci` de T1 d'attachment), `notification-compose-check` et `notification-security` (Dependency-Check, condition de BackReviewer). Les jobs de board, identity et attachment doivent rester verts | Paul (décision, push), Manuel, BackAli | avant P2-T0 |
| R2 | Consigner la relecture de la liste des divergences (EN5, EN6, N-DV-1 à 3, EN9) et trancher EN9, EN10, EN11, N-DV-6, N-DV-9 et N-DV-10 | Paul | avant validation de T0 (EN9) ; avant T2 et T3 pour les autres |
| R3 | `traceability.md` : lignes SC-NOTIF-008 à 019 | Paul | validation de T0 |
| R4 | m9 : test « pool saturé puis envois réussis » | BackTesteur | avant T3 |
| R5 | SC-NOTIF-019 : la sortie brute de `docker inspect` n'a pas été conservée. Elle est à joindre lors de P3-T0, ou à défaut à remplacer par `notification-compose-check` vert en CI | Manuel | P3-T0 |
| R6 | Remesurer la mémoire avec `memswap_limit` (mesure faite avant ce réglage), et contrôler la comparaison en temps constant du secret interne (sans objet en T0, aucun endpoint interne) | Manuel, BackReviewer | T3 |
