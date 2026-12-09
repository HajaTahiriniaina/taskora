# Recette BackAli — attachment-service, tranche T0 (09/12/2026)

- Spécification : [phase-4-attachment-workorder-t0.md](../specs/phase-4-attachment-workorder-t0.md), §9 (critères de sortie 1 à 6 ; le critère 7, P3-T0, n'est pas une condition de validation du code).
- Branche : `feat/attachment-t0` (worktree isolé, aucun push). Code recetté : `000d034` (dernier commit de production), revue acceptée au commit `2ec3fb3`.
- Sources de la recette : [revue BackReviewer, boucles 1 à 3](2026-12-08-attachment-t0.md) ; passe compat de Manuel au commit `10694ce` (journal `run5` : routage, interopérabilité s3 et local, `storage-check`, inspection du conteneur) ; relecture du code des tests et commandes `git` en lecture. **Aucune construction Docker** n'a été relancée pour cette recette.
- Écart entre la passe compat et le code recetté : `git diff --stat 10694ce..HEAD` ne montre que `DatabaseStartupCheck.java`, `ConfigurationGuard.java` (commit `000d034`, 9 insertions, 5 suppressions) et le rapport de revue. Ces deux fichiers ne sont pas sur le chemin des tests compat (démarrage et refus de démarrer, couverts par `clean verify` en boucle 3). La passe compat reste donc valable.

## 1. Verdict

**ACCEPTÉE pour le code, avec deux réserves qui relèvent de Paul** (critères 2 et 6).

| Critère du §9 | Statut | Preuve |
|---|---|---|
| 1. SC-ATTACH-018 à 033 couverts, critiques compris, aucun test ignoré | **satisfait** | tableau du §2 ; `clean verify` complet vert en boucle 3 (attachment : 1 347 Surefire, 78 Failsafe, 0 échec, 0 ignoré) ; compat : 018 3/3, 025 s3 3/3 et local 3/3 ; aucun `@Disabled`, `assume*`, `@EnabledIf` ni `@DisabledIf` sous `services/attachment-service/src/test` |
| 2. Oracle généré par le vrai PHP, versionné, régénérable ; divergences relues par Paul | **satisfait pour l'oracle ; relecture de Paul à faire** | §3 |
| 3. Contrats publiés, garde de couverture verte ; ADR A-ATT-1 à 7 | **satisfait** | `docs/contracts/openapi/attachment-service.yaml` (8 routes, 9 opérations avec `HEAD /uploads/{key}`, `x-tranche` T1 à T3) et `attachment-service.internal.yaml` (3 opérations, T4) ; `ContractCoverageTest` vert ; A-ATT-1 à A-ATT-12 dans `backend-hexagonal.md` |
| 4. Routage tout sur Symfony en CI ; board et identity inchangés | **satisfait** | `AttachmentRoutingCompatTest` 3/3 ; `ATTACHMENT_T1` à `T4_UPSTREAM` = `api:80`, valeurs hors liste fermée refusées sans rechargement (0 rechargement) ; job `attachment-compat` ; `git diff origin/main..HEAD -- services/board-service services/identity-service` vide |
| 5. Revue sans bloquant ; intégrité des tests prouvée | **satisfait** | boucle 3 : ACCEPTÉ, 0 bloquant, 0 majeur ; §5 |
| 6. `traceability.md` mis à jour (SC-ATTACH-018 à 033) | **non fait (Paul)** | `docs/specs/traceability.md` ne contient encore que SC-ATTACH-001 à 017 ; le tableau du §2 fournit les titres de test à reporter |
| 7. P3-T0 | hors validation | prérequis de T1, seulement avec l'accord de l'utilisateur |

La tranche peut être présentée à l'utilisateur pour décision de fusion dès que Paul a relu les divergences (§3) et reporté la traçabilité (critère 6). Aucune de ces deux actions ne demande de modifier le code ni les tests.

## 2. Scénarios → tests → statut

Contrôle fait par recherche des `@DisplayName` commençant par l'identifiant dans `services/attachment-service/src/test/java` (102 titres SC-ATTACH-018 à 033). Classe#méthode principale en gras, puis les compléments. Chemin commun : `com.taskora.attachment.*`.

| SC | Crit. | Test principal (classe#méthode) | Compléments | Statut |
|---|---|---|---|---|
| SC-ATTACH-018 | critique | **`AttachmentRoutingCompatTest#t0AllOnSymfony`** (9 opérations publiques, `HEAD /uploads`, 3 internes sur 8088 ; limites `abc/content`, `%2F`, `/uploads/` vide) | `#boardAndIdentityUnchanged`, `#markerActiveOnDirectPort` ; `RoutingMarkerFilterTest` (3) ; `ContractCoverageTest#publicOperations`, `#internalOperations`, `#symfonyReferencesResolve` | vert (compat 3/3 au commit `10694ce`, unitaires en `clean verify`) |
| SC-ATTACH-019 | critique | **`AttachmentDbPrivilegesIT#columnPrivileges`** | `#schemaPrivileges`, `#tablePrivileges`, `#technicalSchema`, `#allowedWrites`, opérations interdites (1142, 1143), `#deleteCoverCascades` ; `TaskoraSchemaUntouchedIT#taskoraSchemaUnchanged`, `#flywayInAttachmentSchema` | vert |
| SC-ATTACH-020 | critique | **`KeyPatternOracleTest#fromUrlLikeSymfony`** (O1) | `#matchesLikeRoute` (O2), `#regexIsSymfonyRequirement`, `#fromUrlOutputsMatch`, `#limits` | vert |
| SC-ATTACH-021 | critique | **`StorageKeyFactoryOracleTest#likeStoreLocal`** (O3) | `#everyKeyMatchesPattern` (10 000 tirages), `#randomHexFromSixteenBytes`, `#parisMonth`, `#limits`, `#nonUtf8InputsAreKnown`, `#slugLikeSymfony` (O14) ; `PhpPathinfoTest#likePhp`, `#mbSubstrCodePoints` ; `LegacyClockTest#month` | vert |
| SC-ATTACH-022 | critique | **`DeliveryRulesOracleTest#likeDelivery`** (O5) | `#activeContentNeverInline`, `#oracleCoversActiveContent` ; `ContentDispositionOracleTest#dispositionLikeSymfony` (O7), `#fallbackLikePhp` (O6), `#sameFallback`, `#symfonyRefusals` | vert |
| SC-ATTACH-023 | important | **`ContentSniffingOracleTest#extensionAndImageNeverDiverge`** (O3) | `#typeLikeFinfo` (O4), `#divergencesNeverDisplayable`, `#contentNotName`, `#unreadableFile` ; `ImageHeaderProbeTest` (4) | vert |
| SC-ATTACH-024 | critique | **`S3ObjectStorageIT#putAndReadBack`** | 18 autres méthodes de `S3ObjectStorageIT` (dont `#infoErrorIsNeverAbsent`, `#deleteManyBatches`, `#deleteManyOnS3Mock` 1 001 clés, `#presigned`, `#publicUrl`, `#hundredMegabytesStreamed`, `#keyGuard`) ; `LocalObjectStorageIT` (7, dont `#localFileDelivery`) | vert |
| SC-ATTACH-025 | critique | **`StorageInteropCompatTest#symfonyWritesAttachmentReads`** | `#attachmentWritesSymfonyServes`, `#sharedDirectoriesWritable` | vert (compat s3 3/3 et local 3/3 au commit `10694ce`) |
| SC-ATTACH-026 | important | **`StorageCheckCommandIT#s3Nominal`** | `#s3WriteRefused`, `#localNominal`, S3 injoignable, détection de l'option ; `StorageCheckServiceTest` (6, dont `#failureAfterWriteStillDeletes`, `#maskSignedUrl`) ; compat : `storage-check` s3 et local code 0 | vert |
| SC-ATTACH-027 | critique | **`ConfigurationGuardIT#refusesToStart`** | `ConfigurationGuardIT#acceptedDefaults` ; `ConfigurationGuardTest` (16 titres, dont `#s3RequiresBucketAndRegion`, `#internalSecret`, `#dbPasswordRequired`, `#driver`, `#emptyCredentialsAccepted`, `#gotenberg`, `#tmpSpace`) | vert |
| SC-ATTACH-028 | critique | **`LogHygieneIT#storageErrorsWithoutSecrets`** | `#startupLogsClean`, `#actuatorOnlyOnManagementPort` ; `ArchitectureTest#configurationToStringWithoutValues` ; compat : « fuites : aucune » | vert |
| SC-ATTACH-029 | important | **`AttachmentViewOracleTest#jsonTreeLikePresenter`** (O12) | `#namingLikeEntity` (O8, O9), `#dstEdges` ; reprises de board : `LegacyClockTest` (5), `PhpJsonEncoderTest` (7) | vert |
| SC-ATTACH-030 | important | **`DownloadNameOracleTest#likeDownloadName`** (O11) | `#coverage` ; `PhpPathinfoTest#pathinfoEdgeCases` | vert |
| SC-ATTACH-031 | important | **`RenameRuleOracleTest#likeSymfony`** (O10) | `#coverage`, `#truncationKeepsParity` ; `PhpPathinfoTest#phpTrimCharacters` | vert |
| SC-ATTACH-032 | critique | **`ArchitectureTest#rule`** (règles ArchUnit sur le code principal) | `#forbiddenLibrariesAbsent` (JPA, Spring Data REST, Netty du SDK, LocalStack) et les autres règles de la classe | vert |
| SC-ATTACH-033 | important | **job CI `attachment-compat` / `attachment-compose-check`** (étape « SC-ATTACH-033 (docker compose config) », script `.github/scripts/attachment-compose-check.sh`) — validation [Manuel], pas de test JUnit prévu par la spec | inspection du conteneur dans la passe compat : uid 10003, racine en lecture seule, `mem_limit` 1 Gio, `cap_drop ALL`, `no-new-privileges`, `/tmp` sur volume disque (aucun `tmpfs`), réseaux `backend` et `converter`, aucun port publié, `public.pem` seule | conforme (inspection) ; exécution du job à constater en CI à la PR |

Les tests compat (`@Tag("compat")`) ne tournent pas dans `verify` : ils sont exécutés par Manuel sur une pile jetable et par le job `attachment-compat`, comme pour board et identity.

## 3. Oracle et divergences à relire par Paul

**Oracle (critère 2)** : `services/attachment-service/src/test/resources/php-oracle/` : `t0-oracle.php`, `generate.sh` et 14 sorties `t0-*.json`, plus le corpus synthétique. Généré par le vrai PHP de l'image `api` (PHP 8.4.28, libmagic 545, ICU 78.1, Symfony 8.1.12, fuseau `Europe/Paris`, en-tête de chaque fichier) dans un conteneur sans réseau ni variable d'environnement. `generate.sh` contrôle d'abord les sha256 des sources Symfony. La CI ne relance pas PHP : le job `attachment-compat` vérifie que ces sha256 sont toujours ceux de `backend/` (garde de dérive). Régénérable : **oui**.

**À soumettre à Paul pour relecture (aucune n'est encore signée)** :

| Réf. | Comportement de Symfony | attachment-service | Où c'est tenu |
|---|---|---|---|
| DV-1 | `keyFromUrl` : le `$` de PCRE accepte un `\n` final | parité ; toute sortie hors motif strict → vide | `KeyPatternOracleTest#limits`, `#fromUrlOutputsMatch` |
| DV-2 | translittération par `AsciiSlugger` (ICU 78.1 de l'image) | ICU4J 79.1 ; écarts tolérés seulement pour `SLUG_DIVERGENCES` | `StorageKeyFactoryOracleTest` |
| DV-3 | `exists` : une 4xx autre que 404 donne faux | exception (jamais « absent ») | `S3ObjectStorageIT#infoErrorIsNeverAbsent` |
| DV-4 | `storage:check` laisse l'objet après un échec et affiche `X-Amz-Credential` | objet toujours supprimé ; signature, identifiant et jeton masqués | `StorageCheckServiceTest#failureAfterWriteStillDeletes`, `#maskSignedUrl` |
| DV-5 | `AWS_S3_PUBLIC_URL` non contrôlée | URL absolue exigée au démarrage | `ConfigurationGuardTest#publicUrlMustBeAbsolute` |
| DV-6 | `release` (T4) transmet toute clé | clés hors motif ignorées et comptées | T4 (aucun test en T0) |
| DV-7 | type MIME des non-affichables par libmagic | type donné par Tika ; extension et `image` identiques | `TYPE_DIVERGENCES` ci-dessous |
| DV-8 | troncature au renommage (l'extension peut se perdre) | **parité stricte en T0** | `RenameRuleOracleTest#truncationKeepsParity` |

`TYPE_DIVERGENCES` (`ContentSniffingOracleTest`, 5 fichiers, aucun affichable, ce que garantit `#divergencesNeverDisplayable`) :

| Fichier | `finfo` (Symfony) | Tika (attachment-service) |
|---|---|---|
| `classeur.xlsx` | `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` | `application/x-tika-ooxml` |
| `document.docx` | `application/vnd.openxmlformats-officedocument.wordprocessingml.document` | `application/x-tika-ooxml` |
| `donnees.json` | `application/json` | `text/plain` |
| `vide.bin` | `application/x-empty` | `application/octet-stream` |
| `video.mp4` | `video/mp4` | `video/quicktime` |

Point d'attention pour Paul : ces types sont stockés en base (`mime`) et renvoyés par `Presenter::attachment` à partir de T2. Pour DOCX et XLSX, `application/x-tika-ooxml` est moins précis que libmagic et peut changer ce que le front choisit d'afficher (visionneuse, icône). Il faut décider avant T2 si l'on accepte l'écart ou si l'on demande à BackTesteur et BackCodeur d'affiner la détection (conteneur OOXML, JSON). Extension et drapeau `image` sont identiques sur tout le corpus.

`SLUG_DIVERGENCES` (`StorageKeyFactoryOracleTest`, 11 noms) : `報告書`, `отчёт`, `Москва`, `שלום`, `東京`, `日本語のファイル名`, `Αθήνα`, `مرحبا`, `한국어`, `emoji 🙂`, `🙂 smile`. Tous à écriture non latine ou à symbole hors table, conformément à DV-2 (D-ATT-9 = a). L'écart ne touche que la partie lisible de la clé : nom affiché, extension et `image` restent identiques.

## 4. Décisions prises par défaut (à confirmer par l'utilisateur ou par Paul)

| Décision | Valeur retenue | Pourquoi c'est réversible | Qui confirme |
|---|---|---|---|
| A-ATT-10 point 1 — **D-ATT-7** (renommage) | parité stricte avec AF11, troncature comprise (DV-8) | la règle corrigée s'ajoute en T2 à côté de la règle de parité | utilisateur, avant T2 |
| A-ATT-10 point 2 — **D-ATT-4** | aucune bascule ; profil `attachment` non activé ; amonts T1 à T4 = `api:80` | rien n'est basculé | utilisateur, avant T1 |
| A-ATT-10 point 3 — **Q1, Q2, Q3** | deux pilotes livrés, aucune surcouche activée ; 301 et 302 tous deux implémentés ; IAM sans `s3:ListBucket` à vérifier à P3-T0 (sinon 403 au lieu de 404 sur un absent) | aucun choix d'exploitation figé | utilisateur, P3-T0 |
| A-ATT-10 point 4 — D-ATT-6, D-ATT-8, E12 | sans objet en T0, parité de référence | aucune route servie | avant T2 / T3 |
| A-ATT-10 point 5 — **D-ATT-12** | échecs de suppression en `WARN` avec un nombre et un code seulement | journalisation seule | avant T2 |
| A-ATT-12 | 3 emplacements 8088 reportés à T4 (`b133a21`), clé `ATTACHMENT_T4_UPSTREAM` gardée ; tests compat dans `docker/compat-runner` ; arbitrage des 13 mineurs | revu par Paul pour 8088 ; le reste est de l'outillage | fait |
| **Heure ambiguë d'octobre** (SC-ATTACH-029) | `createdAt` de la représentation : `2026-10-25 02:30:00` → `+01:00` (décalage le plus récent), **d'après l'oracle Doctrine/PHP** (`AttachmentView`, `withLaterOffsetAtOverlap`) ; la copie de `LegacyClock` (écritures de l'historique) garde la règle de board, décalage le plus ancien (`+02:00`, SC-BOARD-028) | l'oracle fait foi pour la lecture ; SC-BOARD-028 attend `+02:00` | **Paul** : contradiction apparente entre SC-BOARD-028 et le comportement réel de PHP à trancher ; une seule heure par an, sans effet sur l'ordre (`LegacyClockTest#orderAcrossOctoberChange`) |
| **« Mo » : 10⁶ ou 2²⁰** (garde d'espace temporaire, N × 2 × 105 Mo) | le code exige 2 × 105 **Mio** (2²⁰) par téléversement, valeur la plus prudente ; le test accepte les deux lectures (refus sous 10⁶, acceptation à 2²⁰) | il suffit de changer une constante | Paul, à harmoniser avec la limite de 100 Mo de SC-ATTACH-002 (T2) |
| **`ATTACHMENT_UPLOAD_CONCURRENCY`** | défaut 4 ; en T0 seulement le contrôle d'espace au démarrage ; sémaphore en T2 | variable d'environnement | utilisateur avec Manuel, avant T2 (dimensionnement de `/tmp` et de `mem_limit`) |
| **`LEGACY_ZONE`** | défaut `Europe/Paris`, comme identity et board ; un fuseau invalide fait refuser le démarrage | variable d'environnement | aucune action |
| `mem_limit` | 1 Gio (A-ATT-7) ; pic mesuré ≈ 325 Mio au repos sur s3 et 311 Mio en local, 189 Mio pour `storage-check` | réglage compose | Manuel, à remesurer en T2 sous charge (100 Mo + deux images de 60 Mpx : aucune route de téléversement n'existe en T0) |

## 5. Intégrité des tests

- Commit des tests de référence : `f1367c5` (`test(attachment): tranche T0`), ancêtre de `HEAD`.
- `git log f1367c5..HEAD -- services/attachment-service/src/test` : exactement `873cca1` et `7b0f47a`, tous deux autorisés par écrit par Paul, motifs dans le message de commit et dans backend.md AT6.
  - `873cca1` : ordre des `@DynamicPropertySource` (renforcement : `LogHygieneIT` tourne enfin sur S3), XML d'erreur S3 valide, recettes OpenRewrite mécaniques ; aucune valeur attendue changée (relu ligne à ligne par BackReviewer, boucle 1).
  - `7b0f47a` : `StorageInteropCompatTest`, utilisateur effectif d'`api` lu dynamiquement au lieu de `www-data` codé en dur ; le sens 2 est renforcé. Aucun affaiblissement.
- Aucun commit de production depuis la boucle 3 ne touche `src/test` ; `000d034` ne touche que deux fichiers de `src/main`.
- Aucun `@Disabled`, `assume*`, `@EnabledIf` ni `@DisabledIf` ; seuils JaCoCo, exclusions Surefire et Failsafe inchangés (boucle 3).
- `services/board-service/**` et `services/identity-service/**` : aucune différence avec `origin/main`.

Intégrité : **prouvée**.

## 6. Mineurs ouverts (non bloquants)

| # | Sujet | Échéance |
|---|---|---|
| R1 | Relecture par Paul des DV-1 à DV-8, de `TYPE_DIVERGENCES` (OOXML et JSON en particulier) et de `SLUG_DIVERGENCES` (critère 2) | avant fusion |
| R2 | `traceability.md` : lignes SC-ATTACH-018 à 033 à reporter par Paul depuis le §2 (critère 6) | avant fusion |
| R3 | Heure ambiguë d'octobre : `+01:00` (oracle) contre `+02:00` (SC-BOARD-028), à trancher par Paul | avant T2 |
| R4 | Job `attachment-compose-check` (SC-ATTACH-033) : pas de journal d'exécution dans cette passe, seulement l'inspection du conteneur ; à constater vert en CI | PR |
| M1 | Cause des erreurs de stockage (pile du SDK) : gestionnaire d'erreurs web et `LogHygieneIT` sur le chemin web | T1 |
| M5 | Règle ArchUnit réseau transitive pour `application.tx` (demande écrite à BackTesteur) | T2 |
| M6 | `S2699` dans `AttachmentDbPrivilegesIT` (`assertThatCode`) par BackTesteur, avec un écrit | T1 |
| M7 | `S8786` de `PhpUrlPath` : test de temps borné sur une URL longue | T1 |
| M8 | `deleteMany` local : agréger les erreurs comme S3 | T4 |
| M12 | Sortie `storage_egress` ouverte : mandataire limité au point d'accès S3 après Q1 | P3-T0 |
| — | httpclient 4.x en portée test (rest-assured) : surveillé par `attachment-security` | continu |
| — | Mémoire sous charge (100 Mo + deux images de 60 Mpx, seuil = pic + 30 %) | T2 |
| — | Prochaines tranches : toujours joindre `clean` au profil `quality` | continu |

— BackAli
