# Recette BackAli : attachment-service, tranche T1 (14/12/2026)

- Spécification : [phase-4-attachment-workorder-t1.md](../specs/phase-4-attachment-workorder-t1.md) (SC-ATTACH-034 à 043, portes P1-T1 et P2-T1, critères de sortie §9).
- Branche : `feat/attachment-t1` (worktree isolé, aucun push). HEAD `1967675`. Code recetté : `27704a4` (dernier commit de production) et `8b30973` (dernier commit de test). `git diff --name-only e572b1e HEAD` ne contient que le rapport de revue ; `git diff 8b30973 HEAD -- services/attachment-service services/pom.xml` est vide.
- Sources : [revue boucle 1](2026-12-10-attachment-t1.md) (REFUSÉE) ; [revue boucle 2](2026-12-14-attachment-t1-r2.md) (ACCEPTÉ avec la condition C1) ; lecture des tests (`@DisplayName` et corps), du contrat, des workflows ; commandes `git` en lecture.
- **Aucune passe Maven ni Docker** n'a été lancée pour cette recette (consigne de Paul : machine sur batterie). Les chiffres de tests viennent de la boucle 2 : 2 219 tests (Surefire 1 674, Failsafe 545), 0 échec, 0 ignoré ; `rewrite:dryRun` 0 changement ; Sonar 0 bug, 0 vulnérabilité, 0 mauvaise pratique ; JaCoCo 85,0 % des lignes et 76,9 % des branches.

## 1. Verdict

**RECETTE PRONONCÉE AVEC RÉSERVES.**

Le code et les tests livrés (étapes 1 à 3) sont acceptés : revue sans bloquant ni majeur, intégrité des tests prouvée (§5), contrat et architecture conformes (§3). La tranche **n'est pas encore fusionnable** : les tests compat de T1 n'ont jamais été exécutés (aucune passe T1 dans `attachment-compat`), et les scénarios critiques SC-ATTACH-036, 037 et 038 ne peuvent donc pas être `validé` (critère 1 du §9). Il manque aussi deux couvertures demandées par les scénarios (jeton d'identity-service, écrivains board-service et Trello), et les étapes 4 (CI de Manuel) et 5 (e2e du front) de l'ordre de travail.

| Critère | Statut | Preuve ou manque |
|---|---|---|
| §9.1 Critiques `validé` (006, 017 volet T1, 034, 036, 037, 038, 039, 042) | **partiel** | 006, 017, 034 et 039 verts en IT ; 036, 037 et 038 en compat jamais exécutés (R1) ; 039 sans jeton d'identity de bout en bout (R3) ; 038 partiel (R4) ; 042 relève de la répétition (P3-T1) |
| §9.2 Importants au moins `vert` (007, 009, 015, 035, 040, 041, 043 ; 028 volet T1) | **satisfait sauf 043** | §2 ; 043 est une mesure de Manuel, pas encore faite (R6) |
| §9.3 Non-régression T0, aucun test modifié hors commits autorisés | **satisfait** | §5 |
| §9.4 Miroir T1 vert en CI, deux pilotes | **non fait** | R1 |
| §9.5 Revues sans bloquant, intégrité prouvée | **satisfait** | boucle 2 ACCEPTÉ ; §5 |
| §9.5 Matrice à jour | **à faire (Paul)** | `traceability.md` : lignes 034 à 043 encore « à écrire » ; la table du §2 fournit les tests |
| §9.6 P3-T1 à P5-T1 | hors recette | décisions, mesures M1 à M12, répétition |

## 2. Scénarios, tests et statut

Recherche faite sur les `@DisplayName` et le contenu des tests sous `services/attachment-service/src/test/java`. Chemin abrégé : `…/` = `services/attachment-service/src/test/java/com/taskora/attachment/`. Les classes `ContentContract` et `StreamingContract` sont abstraites et s'exécutent par `LocalContentIT`/`S3ContentIT` et `LocalStreamingIT`/`S3StreamingIT` (deux pilotes).

**Titres mal numérotés** : plusieurs tests portent l'identifiant d'un autre scénario. La table rattache chaque test au scénario dont il prouve le contenu, pas à son titre. Écarts constatés :

| Titre du test | Contenu réel | Exemples |
|---|---|---|
| SC-ATTACH-018 | routage de T1 (SC-ATTACH-036) | `AttachmentRoutingT1CompatTest#t1Routes`, `#t1NeighboursStaySymfony` |
| SC-ATTACH-041 | lecture croisée (SC-ATTACH-038) | `CrossWritersReadCompatTest` (3 méthodes) |
| SC-ATTACH-038 | accès de `/content` (SC-ATTACH-039) | `T1AccessMatrixIT#trashForMember`, `#idorBetweenBoards`, `#oneAccessQuery` |
| SC-ATTACH-017 / 009 | accès et identifiants de `/content` (SC-ATTACH-039) | `T1AccessMatrixIT#nonMemberSeesNothing`, `ContentContract#idOutsideE12` |
| SC-ATTACH-009 | `Content-Length` = taille en base (SC-ATTACH-040) | `ContentContract#smallerObject`, `#largerObject` |
| SC-ATTACH-036 | chemin brut et lecture du drapeau `download` (SC-ATTACH-007 et 006) | `ArchitectureT1Test#requestUriOnlyInWebAdapter`, `#noGetParameter` |

La règle de l'ordre de travail (« au moins un test dont le titre commence par son identifiant ») est tenue à la lettre pour 034 à 041. Sur le fond, elle ne l'est pas pour 036 et 038 : les seuls titres « 036 » et « 038 » désignent d'autres sujets. Aucune exigence n'est affaiblie. Correction proposée : mineur m10 (§4).

| SC | Crit. | Tests (fichier#méthode) | Statut |
|---|---|---|---|
| SC-ATTACH-034 | critique | **`…/adapter/in/web/LocalDeliveryIT`** : `#imageHeaders`, `#pdfWithAccents`, `#typesAreForced`, `#typeNeverSniffed`, `#thumbnailAndPreview`, `#legacyKey`, `#conditionalsIgnored`, `#headIgnoresRange`, `#emptyFile`, `#absentFile`, `#differentCaseFileAbsent`, `#invalidDownload`, `#symlinkFileOutsideRoot`, `#symlinkDirectoryOutsideRoot`, `#traversalNeverLeavesRoot`, `#multiBlockFile`, `#centMio` (100 Mio, `@Tag("volume")`), `#noCspFromService` ; **`…/adapter/in/web/LocalRangeOracleIT`** : `#sameAsSymfony` (oracle O18, `BinaryFileResponse::prepare()`), `#oracleCoversTheMatrix` (≥ 120 combinaisons, 200/206/416), `#rangeBytesAreTheFileBytes` ; `…/adapter/in/web/S3DeliveryIT#otherMethodsAre404` ; `…/application/service/DeliverUploadServiceTest#localFile`, `#objectNotFound` ; `…/domain/model/SymfonyCacheControlTest#idempotent` ; compat pilote local : `…/compat/T1MirrorCompatibilityTest#same` | **vert** (IT) ; miroir local non exécuté (R1). Droits de dossiers créés par `api` (M11) : `StorageInteropCompatTest#sharedDirectoriesWritable` (T0) |
| SC-ATTACH-035 | important | **`…/adapter/out/persistence/DownloadNameQueryIT`** : `#original`, `#preview`, `#thumbnail`, `#legacy`, `#withoutRow`, `#differentCaseFallsIntoThumbnailBranch`, `#sharedThumbnail`, `#backslashInName`, `#exactlyOneParameterizedQuery`, `#noCache` ; `…/application/service/DeliverUploadServiceTest` : `#originalName`, `#previewName`, `#thumbnailName`, `#differentCaseFallsInThumbnailBranch`, `#legacyKey`, `#noRowUsesBasename`, `#exactlyOneNameQuery`, `#slashInNameIsServerError` ; `…/adapter/in/web/LocalDeliveryIT#noRowUsesBasename`, `#slashInNameIs500` ; `…/adapter/in/web/S3DeliveryIT#slashInNameIs500` ; `…/adapter/in/web/S3PublicDeliveryIT#slashInNameStill301` ; `…/architecture/ArchitectureT1Test#declaredClassesExist` | **vert** |
| SC-ATTACH-036 | critique | **`…/compat/AttachmentRoutingT1CompatTest#t1Routes`**, **`#t1NeighboursStaySymfony`** (titrés 018) ; `…/compat/AttachmentRoutingCompatTest#boardAndIdentityUnchanged` (T0) ; `…/compat/T1WebPathCompatTest#throughWeb` ; liste fermée des amonts : étape CI « SC-ATTACH-018 — amonts du fichier persistant et liste fermée » (T0) | **non exécuté** : aucune passe CI ne bascule `ATTACHMENT_T1_UPSTREAM` (R1) |
| SC-ATTACH-037 | critique | **`…/compat/T1MirrorCompatibilityTest#same`**, `#identifierDivergence` (DV-12) ; `…/compat/MirrorScopeTest#everyCaseIsComparedOrNamed`, `#corpusCoversTheOperations` ; hors compat : `…/contract/T1FixturesIdentityTest#sameFileSet`, `#byteForByte`, `#sizesAndDigests`, `#noTrailingNewline` ; `…/adapter/in/web/RedirectBodyOracleTest#longUrlIsCovered` | gardes de pages de référence **vertes** ; miroir **non exécuté** (R1) |
| SC-ATTACH-038 | critique | **`…/compat/CrossWritersReadCompatTest#bytesRoundTrip`**, `#renameIsVisible`, `#deleteIsVisible` (titrés 041) ; absence de cache : `…/adapter/out/persistence/DownloadNameQueryIT#noCache` | **non exécuté** (R1) et **partiel** : ni pièce jointe de commentaire créée par board-service, ni transfert Trello (R4) |
| SC-ATTACH-039 | critique | **`…/adapter/in/web/T1AccessMatrixIT`** : `#membersAccepted`, `#archivedCardAccepted`, `#trashForMember`, `#nonMemberSeesNothing`, `#nonMemberEqualsNonexistent`, `#idorBetweenBoards`, `#oneAccessQuery`, `#refusalLeaksNothing` ; **`…/adapter/in/web/ContentContract`** : `#noToken`, `#lowercaseSchemeIsExtracted`, `#badScheme`, `#invalidTokens`, `#unknownUser`, `#authBeforeId`, `#idOutsideE12` (`abc`, `0`, `-1`, `99999999999`, `01`, `1.5`, `%201`), `#methodNotAllowed` ; `…/adapter/in/web/ContentIdOracleIT#segment`, `#oracleCoversDocumentedCases` ; `…/application/service/AuthenticatedUserResolverTest` (14 tests, dont jeton identity `uid` + `username` et jeton Symfony) | **vert**, avec réserve R3 : le jeton d'identity-service (`uid`) n'est éprouvé qu'en unitaire, ports simulés |
| SC-ATTACH-040 | important | **`…/adapter/in/web/StreamingContract`** (par `LocalStreamingIT` et `S3StreamingIT`, `@Tag("volume")`) : `#hundredMib`, `#twentyConcurrent`, `#clientCut` ; `…/adapter/in/web/StorageFailureIT#cutAfterHeaders` (DV-13) ; `…/adapter/in/web/ContentContract#smallerObject`, `#largerObject` (AF19, AF-T1-12) ; `…/architecture/ArchitectureT1Test#noBufferingInWeb` | **vert**. Mémoire prouvée par le tas ancien de la JVM (≤ 32 Mio au-dessus du niveau initial) ; le pic du conteneur sous `mem_limit` reste à mesurer en répétition (RB3) |
| SC-ATTACH-041 | important | **`…/adapter/in/web/StorageFailureIT`** : `#forbidden`, `#unavailable`, `#serverError`, `#noSuchKey` (DV-11), `#connectionReset`, `#slowStorage`, `#healthStaysGreenWhenStorageStopped` ; `…/adapter/in/web/S3DeliveryIT#noExistenceCheck` ; `…/adapter/in/web/S3PublicDeliveryIT#absentObjectStill301` ; `…/application/service/DeliverUploadServiceTest#storageUnavailablePropagates`, `#nameQueryFailurePropagates` ; journaux : `…/security/LogHygieneWebIT#nothingSensitiveInLogs`, `#error500IsLoggedWithoutDetail` | **vert** |
| SC-ATTACH-042 | critique | aucun test JUnit prévu : répétition RB4 (§8 de l'ordre de travail), [Manuel, BackAli] | **à faire** (P3-T1, P4-T1) |
| SC-ATTACH-043 | important | aucun test JUnit prévu : mesure de latence AT8 point 5, [Manuel] | **à faire** (R6) |

Scénarios repris d'attachments.md, pour mémoire : SC-ATTACH-006 (`S3DeliveryIT`, `S3PublicDeliveryIT`, `DownloadFlagOracleTest`, `DownloadFlagTest`, `RedirectBodyOracleTest`), 007 (`UploadPathSecurityIT`, 9 méthodes ; `PhpUrlPathRawDecodeTest`), 009 (`ContentContract#ok`, `#memberAndArchived`, `#head`, `#rangeAndConditionalsIgnored`, `#absentObject`, `#emptyObject` ; `S3ContentIT#headUsesHeadObject`), 015 (`UploadPublicAccessIT`), 017 volet T1 (`T1AccessMatrixIT`), 028 volet T1 (`LogHygieneWebIT`, `VerifyCommandIT` 10 méthodes, `ArchitectureT1Test#noLoggerWithThrowable`) : tous **verts** en boucle 2.

## 3. Conformité au contrat et à l'architecture

**Contrat** (`docs/contracts/openapi/attachment-service.yaml`, T1 publiée le 09/12) :
- Les trois opérations de T1 (`deliverUpload`, `deliverUploadHead`, `getAttachmentContent`) sont couvertes par des tests d'en-têtes exacts (aucun en-tête hors contrat), de corps exacts (pages HTML de référence identiques octet pour octet, `T1FixturesIdentityTest`) et par les oracles O15 à O19.
- Les divergences DV-9 à DV-13 sont déclarées (`x-divergences`), chacune tenue par un test nommé : DV-9 (`LocalDeliveryIT#symlink*`), DV-11 (`StorageFailureIT#noSuchKey`, `ContentContract#absentObject`), DV-12 (`ContentContract#idOutsideE12`, `T1MirrorCompatibilityTest#identifierDivergence`), DV-13 (`StorageFailureIT#cutAfterHeaders`). DV-10 (D-ATT-13) reste ouverte, défaut b appliqué.
- **Mineur m2 traité** : la description de `getAttachmentContent` (étape 5) consigne que la lecture diffusée S3 (`GET`, `GetObject`, `S3ObjectStorage`, stratégie `doNotRetry`) n'a aucune nouvelle tentative, qu'un échec se voit immédiatement en 500 JSON, et l'écart possible avec Flysystem sous erreur transitoire. `HEAD` (`HeadObject`), le pilote local et `/uploads` ne sont pas concernés. Modification de description seulement : aucun schéma, statut ni en-tête changé ; YAML relu par un analyseur.

**Architecture** (backend-hexagonal.md §11, A-ATT-13 à A-ATT-17) :
- Hexagonal : aucun import de Spring, `jakarta`, `javax.sql` ou AWS dans `domain` et `application` (relu par `grep`) ; `ArchitectureTest` (24) et `ArchitectureT1Test` (7) verts ; la règle d'authentification est revenue dans `AuthenticatedUserResolver` (M1 corrigé), `JdbcUserDirectory` ne fait que lire.
- A-ATT-13 : garde `KeyPattern` avant toute requête SQL ou appel au stockage (`UploadPathSecurityIT` : 0 SQL, 0 stockage) ; une seule requête de nom, paramétrée, sans cache (`DownloadNameQueryIT#exactlyOneParameterizedQuery`, `#noCache`).
- A-ATT-14 : flux par blocs de 64 Kio, aucun tampon complet (`ArchitectureT1Test#noBufferingInWeb`), `abort()` sur coupure ; `GET` par `read`, `HEAD` par `info` (`ReadAttachmentContentService:45-48`) ; accès vérifié avant toute lecture du stockage.
- A-ATT-15 : `verify` en session `READ ONLY`, Flyway `validate()` sans migration (`VerifyCommandIT#readOnlyAndNoWebServer`, `#flywayPending`).
- Aucune écriture en base ni dans le stockage hors objets de test.

## 4. Mineurs restants

| # | Sujet | Décision | Justification |
|---|---|---|---|
| m1 | `RejectedTargetAdapter` dépend de `org.apache.coyote.Adapter` (interne à Tomcat) | **accepté**, à surveiller | `UploadPathSecurityIT` tourne dans chaque `verify` : une montée de Tomcat qui casserait l'adaptateur fait échouer la CI. À ajouter à la liste de contrôle des montées de Spring Boot (avec m8). |
| m2 | Lecture S3 sans nouvelle tentative | **traité** | contrat, §3 |
| m4 | Le 405 de `ContentMethodGateFilter` recopie `Host` et la chaîne de requête | **accepté** | parité exigée par le contrat ; encodage JSON par `PhpJsonEncoder`, `application/json` : aucun risque de script |
| m5 | Couverture de branches faible dans `adapter.out.persistence` (50 %) et `adapter.out.security` (48 %) | **reporté en T2** | aucun seuil sur ces paquets. Le cas le plus exposé, `JdbcUserDirectory` (jeton d'identity), est traité à part en R3, plus tôt |
| m6 | Porte qualité du SonarQube jetable sans condition | **reporté en T2** (Manuel) | le contrôle repose sur le décompte (0/0/0), suffisant pour T1 ; demander une porte avec conditions au projet Sonar de la CI |
| m7 | `ErrorEndpointController` : six méthodes au corps identique | **reporté en T2** | simplification facultative, sans effet observable (le pare-feu rejette les méthodes hors liste) ; Sonar n'y voit pas de duplication |
| m8 | `AttachmentServiceApplication` recopie les filtres de `@SpringBootApplication` | **accepté**, à surveiller | nécessaire pour exclure `VerifyContext` et `StorageCheckContext` ; à revérifier à chaque montée de Spring Boot (même liste que m1) |
| m9 (nouveau) | `StorageFailureIT#unavailable` est titré « 503 (après les nouvelles tentatives du SDK) », alors que la lecture `GET` n'en fait aucune (m2) | **reporté**, avec m10 | titre seulement : l'assertion (500 JSON) est juste |
| m10 (nouveau) | Titres mal numérotés (§2) | **à corriger avant fusion si Paul l'autorise**, sinon en T2 | un commit de test `test(attachment): numéros de scénario des titres de T1`, limité au texte des `@DisplayName` (aucune assertion), relu par BackReviewer ; il évite qu'une matrice tenue par recherche de titres rattache des tests au mauvais scénario |

## 5. Intégrité des tests

- Commit de référence : `5dda68d` (`test(attachment): tranche T1`), précédé du commit (a) `9825dae` (mineur 6, un seul fichier, `assertThatCode(…).doesNotThrowAnyException()`).
- `git log 860b4b0..HEAD -- services/attachment-service/src/test` : `9825dae`, `5dda68d`, `2e721b8`, `c592f85`, `8b30973`, et rien d'autre. Les trois derniers sont autorisés par Paul ; leur contenu a été relu par BackReviewer (boucle 1, §9 ; boucle 2, §7) :
  - `2e721b8` : quatre corrections annoncées, 0 test retiré, 2 ajoutés (`lowercaseSchemeIsExtracted`, `queryStringDoesNotAlterKey`), aucune assertion affaiblie ;
  - `c592f85` : trois lignes OpenRewrite équivalentes (B4.3) et `AuthenticatedUserResolverTest` ajouté (M1) ;
  - `8b30973` : deux `@DisplayName` découpés par concaténation, texte identique (relu en `git diff -w`).
- Intervalles entre ces commits (`5dda68d..2e721b8^`, `2e721b8..c592f85^`, `c592f85..8b30973^`, `8b30973..HEAD`) : 0 fichier de test modifié. `27704a4` (code) ne touche aucun test et `c592f85` en est un ancêtre.
- Aucun `@Disabled`, `assume*`, `EnabledIf`, `DisabledIf`, `NOSONAR` ni `CHECKSTYLE:OFF` sous `services/attachment-service/src` ; `git diff 860b4b0 HEAD -- services/pom.xml` vide (seuils JaCoCo, exclusions, `excludedGroups=compat` inchangés).
- `git diff origin/main HEAD -- services/board-service services/identity-service backend 'docs/specs/phase-3-*'` vide.

Intégrité : **prouvée**.

## 6. Portes P1-T1 et P2-T1

**`./mvnw -B verify` de tous les modules (P1-T1)** : non rejoué en local (batterie). **J'accepte qu'il soit délégué à la CI de la PR**, aux conditions suivantes :
1. les jobs `attachment-service`, `board-service`, `identity-service` (et le `ci-gate`) sont verts sur la PR, au même sha que la recette ou sur un sha qui ne diffère que par des documents ;
2. P1-T1 est consignée « franchie par la CI », pas « en local », dans la validation de Paul.

Raisons : la boucle 2 a rejoué `clean verify` complet du module `attachment-service` (2 219 tests) ; la branche ne modifie ni `services/pom.xml`, ni board, ni identity, ni `backend/` (§5) ; le merge `e572b1e` ne touche pas le périmètre. Le risque d'un module tiers cassé par la branche est donc nul par construction, et la CI le prouvera.

**Ce qui reste pour P2-T1 :**

| # | Élément | Qui | Détail |
|---|---|---|---|
| R1 | **Passes T1 d'`attachment-compat`** | Manuel (demande BackAli) | `.github/workflows/attachment-compat.yml` n'a que les passes de T0 (`AttachmentRoutingCompatTest`, `StorageInteropCompatTest`) : AT8 n'est pas réalisé. À faire : (a) AT8 point 2 (passes s3-302, s3-301, local : `T1MirrorCompatibilityTest`, `MirrorScopeTest`, `CrossWritersReadCompatTest` ; passe `web` : `T1WebPathCompatTest`), points 3 et 4 (garde « tests exécutés », contrôle de fuite étendu) ; (b) **en plus d'AT8**, passes de routage du §5 point 2 de l'ordre de travail, que AT8 avait omises : `ATTACHMENT_T1_UPSTREAM` = `api:80` puis `attachment:8080` puis `api:80` par `taskora-upstream set`, sans recréer `web`, avec `AttachmentRoutingT1CompatTest` à la passe 2 et `AttachmentRoutingCompatTest` aux passes 1 et 3, pour les deux pilotes ; (c) corriger les noms de la garde d'AT8 point 3 : `ContentIT` → `LocalContentIT` et `S3ContentIT`, `ContentStreamingIT` → `LocalStreamingIT` et `S3StreamingIT` ; ajouter `AttachmentRoutingT1CompatTest`. Je consigne (b) et (c) en AT9 dans `docs/ci/requests/backend.md` dès l'accord de Paul (hors du commit demandé ici). |
| C1 | `attachment-security` vert | Manuel, utilisateur | OWASP Dependency-Check, CVSS ≥ 7 bloquant ; secret `NVD_API_KEY` à fournir au dépôt (sinon échec explicite) |
| — | `attachment-service` vert | CI | `verify` complet du module (tag `volume` compris), Sonar avec `SONAR_TOKEN` |
| — | `attachment-quality` vert | CI | Spotless, Checkstyle, Checker Framework, `rewrite:dryRun` (0 changement en boucle 2) |
| — | Jobs board et identity inchangés et verts | CI | `board-service`, `board-security`, `board-compat`, `identity-service`, `identity-security`, `identity-compat`, puis `ci-gate` |
| — | Push et PR | **accord de l'utilisateur** | aucune action externe sans cet accord |

**Autres réserves (hors P2-T1) :**

| # | Réserve | Échéance | Action |
|---|---|---|---|
| R3 | SC-ATTACH-039 : aucun test d'intégration ni compat n'utilise un **jeton d'identity-service** (`uid`). Les IT web n'utilisent que `Jwt.symfony` (`T1Data.token`), et les comptes compat sont inscrits par Symfony. `JdbcUserDirectory#findById` et `#findByIdMatching` (SQL `email = ? AS matches`) ne sont exécutés par aucun test contre MariaDB. Or identity-service émet les jetons en exploitation depuis le 04/12 : c'est le chemin le plus fréquent après la bascule. | **avant P3-T1**, de préférence dans cette PR | BackTesteur, ajout seulement, avec l'autorisation de Paul : `JdbcUserDirectoryIT` (trois méthodes, collation de `email`) et un cas `Jwt.identity` dans `ContentContract` (200 pour le membre, 401 `Invalid JWT Token` si `uid` et `username` divergent) |
| R4 | SC-ATTACH-038 partiel : seule l'écriture de Symfony (ajout, renommage, suppression) est relue. Ni la pièce jointe de commentaire créée par board-service (T4 de board), ni le transfert Trello. La propriété testée (aucun cache, une requête par diffusion) ne dépend pas de l'écrivain, d'où un risque faible, mais le scénario les nomme. | **avant P3-T1** | BackTesteur (ajout) : cas board-service dans `CrossWritersReadCompatTest` (board est dans la pile compat) ; Trello : ligne et objet écrits comme `TrelloFileTransfer` (pas d'appel à Trello), ou contrôle en RB5 de la répétition |
| R5 | Étape 5 de l'ordre de travail (e2e `@attachment`, `frontend/e2e/attachment-read.spec.ts`) : absente, et FrontPierre n'a pas répondu (ni tests, ni liste d'e2e existants qui couvrent ces parcours) | avant la validation de P1-T1 par Paul | FrontPierre |
| R6 | SC-ATTACH-043 (latence, AT8 point 5), SC-ATTACH-042 (répétition RB4), mesures M1 à M12 | P3-T1, P4-T1 | Manuel ; chaque mesure réelle avec l'accord de l'utilisateur au moment de la lancer |
| R7 | `traceability.md` : lignes SC-ATTACH-034 à 043 à reporter depuis le §2 | avant fusion | Paul |

— BackAli
