# Revue BackReviewer — attachment-service, tranche T0 (boucle 1 sur 3)

- Branche : `feat/attachment-t0` (worktree dédié). Commits revus : `4d74cdc` (étape 0), `ca6dbdb` (tests, référence d'intégrité), `39f57af`, `6e9c686`, `cadec7d`, `10cd024` (infra et CI, Manuel), `07019a8` (code, BackCodeur), `2025730` (correction de tests autorisée par Paul). `6a1b63d` (Manuel, arrivé pendant la revue) ne touche que `.github/workflows/attachment-compat.yml` (4 lignes).
- Périmètre : `services/attachment-service/**`, profil et propriétés ajoutés à `services/pom.xml` (A-ATT-8), regard sécurité sur l'infra de Manuel (Dockerfile, droits SQL, `.env.example`, compose).
- Références : ordre de travail T0 §3, §6, §8 ; `backend-hexagonal.md` §11 (A-ATT-1 à 10) et A16 ; `attachment-migration.md` §4.4 et §12 ; contrats `docs/contracts/openapi/attachment-service*.yaml`.

## 1. Verdict

**REFUSÉ**, avec **1 point bloquant** (§3). Il porte sur l'analyse statique : 7 bugs et 2 vulnérabilités Sonar restent ouverts. Je les ai tous revus. Ce sont des faux positifs, ou des écarts déjà voulus par une ADR. Mais l'ADR A16 et le §11 interdisent de les laisser ouverts ou de les masquer sans ADR. Le code est par ailleurs conforme :
- verify complet vert ;
- outils de format, de style, de nullité et OpenRewrite sans écart ;
- ArchUnit vert ;
- intégrité des tests prouvée ;
- droits SQL identiques au §4.4 ;
- aucun secret dans le dépôt.

Après correction du bloquant, la boucle 2 pourra être courte : nouvelle analyse Sonar et contrôle des réécritures.

## 2. Résultats des outils

Tous les outils tournent en conteneur `eclipse-temurin:25-jdk` sous le verrou Docker partagé. Le verrou est libéré à la fin de chaque étape.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Tests et couverture, **tous modules** | `./mvnw -B clean verify` (sans `-pl`) | **vert**, `BUILD SUCCESS` en 11 min 38 s | 0 échec, 0 erreur, 0 ignoré (détail ci-dessous) |
| Formatage (GJF) | `-Pquality -pl attachment-service verify` | vert | `Spotless.Java … 92 files clean - 0 needs changes` |
| Style (Checkstyle Google) | idem | vert | `You have 0 Checkstyle violations` |
| Nullité (Checker Framework, `NullnessChecker`) | `-Pquality,sonar -f attachment-service/pom.xml verify` sur copie propre (javac forké, 59 sources recompilées) | vert | 0 erreur. 1 avertissement de dépréciation, voir M1 |
| Refactorings et dépréciations | `-pl attachment-service rewrite:dryRun` (Spring Boot 4.0, Java 25, CommonStaticAnalysis) | vert | `Applying recipes would make no changes` |
| Analyse statique | SonarQube 26.10 Community jetable (`taskora-att-t0-sonar`, supprimé après usage), scanner Maven 5.9, sur une copie sans `.git` | **rouge** | 7 bugs, 2 vulnérabilités, 0 hotspot, 2 code smells. Porte de qualité OK. Couverture 87,7 %. Duplication 0 %. 2 282 lignes. Voir B1 |
| Architecture (SC-ATTACH-032) | `ArchitectureTest` | vert | 24/24 (17 règles, `toString` sans valeur, 6 bibliothèques absentes du classpath) |
| JaCoCo | `jacoco:check` (seuils A12 0,80 / 0,90 / 0,80, **inchangés** dans `services/pom.xml`) | vert | attachment : lignes 0,899, branches 0,829, instructions 0,928 ; `All coverage checks have been met` (identity, board, attachment) |
| Dépendances | OWASP Dependency-Check (profil `security-scan`) | **non rejoué en local** | aucune base NVD dans le volume Maven, et la clé `NVD_API_KEY` n'est disponible qu'en CI (job `attachment-security`). Palliatif : interrogation d'OSV pour les dépendances nouvelles (`s3`, `apache-client` 2.60.1, `tika-core` 4.2.0, `icu4j` 79.1) et leurs transitives (`httpclient` 4.5.13, `httpcore` 4.4.16, `httpclient5` 5.6.5, `httpcore5` 5.4.4, `commons-codec` 1.22.1, `commons-io` 2.22.0, `commons-secure-xml` 1.1.0, `commonmark` 0.31.0, `crt-core`, `sdk-core`, `snakeyaml` 2.7) : **0 vulnérabilité connue**. Le job CI `attachment-security` doit être vert avant fusion |

**Compteurs du verify complet** (`clean verify`, sans `-pl`, au commit `2025730`) :

| Module | Surefire (unitaires) | Failsafe (intégration) | JaCoCo | Durée |
|---|---|---|---|---|
| taskora-services (parent) | — | — | — | 1 s |
| identity-service | 737 / 0 échec | 257 / 0 échec | seuils atteints | 3 min 28 s |
| board-service | 2 393 / 0 échec | 2 918 / 0 échec | seuils atteints | 6 min 58 s |
| attachment-service | 1 347 / 0 échec | 78 / 0 échec | seuils atteints | 1 min 10 s |

Intégration d'attachment-service :
- `ConfigurationGuardIT` 8 ;
- `LogHygieneIT` 3 ;
- `TaskoraSchemaUntouchedIT` 2 ;
- `AttachmentDbPrivilegesIT` 22 ;
- `LocalObjectStorageIT` 7 ;
- `S3ObjectStorageIT` 31 ;
- `StorageCheckCommandIT` 5.

Les tests `@Tag("compat")` sont exclus du verify par conception : `AttachmentRoutingCompatTest` (SC-018) et `StorageInteropCompatTest` (SC-025). Ils tournent sur la pile jetable de Manuel, comme `attachment-compose-check` (SC-033). Ils n'ont pas été rejoués par cette revue.

**A-ATT-8, preuves rejouées** :
- (a) dépôt complet, `./mvnw -B validate` : le réacteur liste `Taskora services`, `identity-service`, `board-service`, `attachment-service`. `BUILD SUCCESS`.
- (b) `pom-check.sh` : copie de `services/` sans `attachment-service/` (« présent dans la copie : non »), puis `-pl board-service -am validate`. Le réacteur ne contient que `Taskora services` et `board-service`. `BUILD SUCCESS`. Le profil `attachment-module` reste inactif.

## 3. Points bloquants

### B1 — Sonar : 7 bugs et 2 vulnérabilités ouverts, sans exclusion ni réécriture

Ce sont tous des faux positifs ou des écarts voulus par une ADR. Mais A16 et le §11 (« aucune exclusion Sonar sans nouvelle ADR ») exigent un traitement déclaratif, par règle et par fichier, ou une réécriture.

| Fichier:ligne | Règle | Analyse du relecteur | Correction attendue |
|---|---|---|---|
| `services/attachment-service/src/main/java/com/taskora/attachment/config/SecurityConfig.java:30` | `java:S4502` (CRITICAL, vulnérabilité) | Faux positif : l'API est sans état, sans cookie ni session, et tout est `denyAll` en T0 (jeton porteur en T1). Même cas qu'identity `e1` et board `b11` | **BackAli** : ADR (extension d'A16, ou point du §11) et entrée `sonar.issue.ignore.multicriteria` limitée à `**/com/taskora/attachment/config/SecurityConfig.java` |
| `services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/storage/LocalObjectStorage.java:35` | `java:S2612` (MAJOR, vulnérabilité) | Voulu : `rwxrwxr-x` reproduit `mkdir 0775` (A-ATT-2 point 4). Le masque du processus s'applique, et aucun autre uid ne tourne dans le conteneur | **BackAli** : ADR et exclusion limitée à ce fichier. Autre option : décider `rwxrwx---` (aucun lecteur « autres » n'est nécessaire : `api` tourne en root, nginx ne sert pas `/uploads` en statique) et le noter comme divergence |
| `services/attachment-service/src/main/java/com/taskora/attachment/domain/model/PhpJsonEncoder.java:40`, `:58` | `java:S2259` (MAJOR, bug) | Faux positif déjà accepté pour l'original de board (`b8`, `case null` de `switch`). La copie doit rester identique (A-ATT-5) | **BackAli** : étendre `b8` à `**/com/taskora/attachment/domain/model/PhpJsonEncoder.java` (ADR) |
| `services/attachment-service/src/main/java/com/taskora/attachment/domain/model/PhpFloatFormat.java:76`, `:104` | `java:S3518` (CRITICAL, bug) | Faux positif : `1.0 / value` sur un `double` nul est voulu, pour détecter `-0.0` (aucune exception en Java). La copie doit rester identique à board | **BackAli** : ADR et exclusion limitée à ce fichier (ou aux deux copies) |
| `services/attachment-service/src/main/java/com/taskora/attachment/domain/model/DeliveryRules.java:38`, `:41` | `java:S2583` (MAJOR, bug) | Faux positif : `Map.get` rend bien `null` pour `svg`, `bin` et une clé sans extension (couvert par `DeliveryRulesOracleTest`) | **BackCodeur** : réécriture sans test de nullité, par exemple `INLINE.getOrDefault(ext, MEDIA.get(ext))` avec un `Optional`, ou un `containsKey` explicite. Comportement inchangé, oracle vert |
| `services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/DatabaseStartupCheck.java:25-26` | `java:S2259` (MAJOR, bug) | Faux positif : `optional().orElse("")` n'est jamais nul. Sonar suit le paramètre de type nullable de `JdbcClient` | **BackCodeur** : `query(String.class).optional().filter(Objects::nonNull).orElse("")`, ou `Objects.requireNonNullElse(…, "")` |

Critère de levée : une nouvelle analyse Sonar sur attachment-service avec 0 bug et 0 vulnérabilité ouverts. Chaque exclusion doit être adossée à une ADR et limitée à une règle et un fichier. Pas de « Safe » dans l'interface, pas de `// NOSONAR`.

## 4. Points majeurs

### M1 — API dépréciée dans du code neuf : `ApacheHttpClient` (AWS SDK 2.60)

`services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/storage/S3ObjectStorage.java:104` : `software.amazon.awssdk.http.apache.ApacheHttpClient … has been deprecated` (`-Dmaven.compiler.showDeprecation=true`). Ce client tire HttpClient **4.5.13**, branche 4.x en maintenance. De plus, `apache5-client` et `httpclient5` 5.6.5 sont déjà sur le classpath d'exécution, par transitivité de `s3`, sans être utilisés.

Correction attendue :
- **BackAli** révise A-ATT-2 point 3 (« client HTTP `apache-client` ») ;
- **BackCodeur** passe à `software.amazon.awssdk.http.apache5.Apache5HttpClient` (mêmes délais : connexion 5 s, socket 60 s), remplace la dépendance `apache-client` par `apache5-client` dans `services/attachment-service/pom.xml:88`, et garde l'exclusion de `netty-nio-client` (`pom.xml:82`).

`S3ObjectStorageIT` (WireMock et s3mock) doit rester vert, délais et coupures compris.

## 5. Points mineurs

1. **Cause des erreurs de stockage conservée**. Fichiers : `StorageUnavailableException.java:25-35` et `S3ObjectStorage.java:302-305`. Le message est propre, mais la cause du SDK contient la clé, le bucket et parfois l'URL signée. En T0, rien ne journalise la pile : la commande `storage-check` n'écrit que le message, et `LogHygieneIT` est vert. En T1, une exception non gérée remontée par un contrôleur serait journalisée avec la chaîne des causes par Tomcat ou Spring.

   Correction attendue (T1) :
   - un gestionnaire d'erreurs qui ne journalise que `operation`, `keyCount` et `errorCode` ;
   - `LogHygieneIT` étendu au chemin web.
2. **`GOTENBERG_URL` non contrôlée**. Fichier : `ConfigurationGuard.java:92-98`. Le message dit « doit être une URL absolue », mais `new URI(...)` accepte une URI relative. Correction : réutiliser `absoluteUrl(...)`, ou aligner le message (T3).
3. **Ordre Flyway / `sql_mode`**. Fichier : `PersistenceConfig.java:45-50`. `DatabaseStartupCheck` n'est pas ordonné avant Flyway : sur un serveur sans `STRICT_TRANS_TABLES`, les migrations V1 à V3 peuvent passer avant le refus. Le DDL reste limité au schéma `attachment`. Correction : contrôle dans un `FlywayMigrationStrategy`, ou `@DependsOn`, pour refuser avant toute migration.
4. **Écart de forme avec A-ATT-7**. Fichier : `AttachmentProperties.java:31`. C'est un `record` construit par `ConfigurationGuard`, pas un `@ConfigurationProperties`. La garde ArchUnit vise donc les classes nommément, ce qui est équivalent et plus strict. Correction : BackAli note l'écart dans A-ATT-7.
5. **Portée de la règle ArchUnit réseau**. Fichier : `ArchitectureTest.java:190-211` (test, propriété de BackTesteur). `txWithoutNetwork` ne contrôle que les dépendances directes d'`application.tx`. Un service d'`application.service` appelé depuis `tx` et utilisant `ObjectStoragePort` passerait. Sans objet en T0, puisque `tx` est vide. Correction : règle transitive avant T2, par BackTesteur sur demande écrite de BackAli.
6. **Test sans assertion explicite**. Fichier : `AttachmentDbPrivilegesIT.java:249-261` (Sonar `java:S2699`, BLOCKER, code smell). Le test est valable, puisqu'une `SQLException` le fait échouer. Correction : envelopper par `assertThatCode(...).doesNotThrowAnyException()`, par BackTesteur, avec un écrit.
7. **Expression à retour arrière**. Fichier : `PhpUrlPath.java:37-39` (Sonar `java:S8786`). L'analyse donne un coût linéaire : `lookingAt` est ancré, et l'alternative `[^/?#]+:` ne revient en arrière qu'une fois sur la longueur. Correction : ajouter à T1 un test de temps borné sur une URL longue (8 Kio de `a:`), quand `/uploads` sera servi.
8. **`deleteMany` local**. Fichier : `LocalObjectStorage.java:114-119`. Il s'arrête à la première erreur (`keyCount` = 1), alors que la version S3 agrège toutes les erreurs. Correction : agréger, ou documenter (T4, `release`).
9. **Javadoc trompeuse**. Fichier : `PhpString.java:3`. Elle annonce « A-ATT-5 : copie », alors que la classe est une implémentation propre (107 lignes différentes de celle de board). En revanche, `PhpJsonEncoder` et `PhpFloatFormat` sont identiques à board hors ligne `package`, et `LegacyClock` ne diffère que par `month()`, comme annoncé. Correction : corriger la Javadoc.
10. **Branche en retard sur `origin/main`**. PR #30 (board T4) a été fusionnée. Sur `main`, `LegacyClock` de board implémente désormais `CommentClockPort`, sans changement de comportement. Correction : rebaser avant la PR. Le job `attachment-quality` signalera la différence des copies, sans bloquer.
11. **Valeur d'exemple de `INTERNAL_SECRET_BOARD_TO_ATTACHMENT`**. Fichier : `.env.example:78`. La valeur factice fait au moins 32 caractères, donc elle passe la garde : un `.env` copié sans changement démarrerait avec un secret public. Correction : refuser au démarrage les valeurs contenant `change_me`, ou raccourcir l'exemple sous 32 caractères.
12. **Sortie vers S3 ouverte sur Internet**. Fichier : `docker-compose.attachment-s3.yml:10-14`. Le réseau `storage_egress` est un bridge non interne : la limite est documentée, et un mandataire limité au point d'accès S3 est à décider après Q1. À reprendre à P3-T0.
13. **Trace de l'autorisation de Paul**. Elle n'existe que dans le message du commit `2025730`. Correction : la reporter dans `traceability.md` ou dans la PR, au titre du critère de sortie 5.

## 6. Contrôles manuels

- **Architecture hexagonale** : `domain` est en Java pur, `application` ne dépend que de `domain`, et il n'y a ni JPA, ni Hibernate, ni Spring Data REST. Les confinements suivants sont vérifiés par ArchUnit (règles vertes) :
  - AWS SDK dans `adapter.out.storage` et `config` ;
  - Tika dans `adapter.out.detection` ;
  - ICU dans `adapter.out.text` ;
  - JDBC dans `adapter.out.persistence` et `config`.
- **`StorageKey`, seul chemin vers le port** :
  - toutes les méthodes d'`ObjectStoragePort` prennent un `StorageKey` ;
  - la garde du motif est dans le constructeur compact du `record` (`StorageKey.java:16-20`) ;
  - aucun adaptateur n'expose de méthode à clé `String` ;
  - le seul `StorageKey.of` hors domaine est `StorageCheckService.java:56` (`0000/00/<hex>.png`, conforme).
- **Aucun appel réseau dans `application.tx`** : le paquet est vide en T0 (`package-info.java`). `inTransaction` n'est appelé de nulle part (`allowEmptyShould`). Voir le mineur 5 pour la portée transitive.
- **Sécurité HTTP (T0)** :
  - tout est en `denyAll`, en 404, sauf `/error` et la santé ;
  - l'actuator n'expose que `health` sur le port de gestion 8091 ;
  - erreurs sans trace ni message ;
  - marqueur `X-Taskora-Backend` seulement si `ATTACHMENT_ROUTING_MARKER=on` ;
  - aucun `getRequestURI`, `getServletPath` ni `getPathInfo`.
- **Journaux (SC-ATTACH-028)** :
  - aucun appel de journalisation dans `src/main`, hormis la sortie standard de `storage-check` ;
  - `software.amazon.awssdk` en `WARN` ;
  - `toString()` sans valeur pour `AttachmentProperties` et `S3StorageSettings` ;
  - `ConfigurationFailureAnalyzer` sans valeur ;
  - masquage `X-Amz-Signature`, `X-Amz-Credential` et `X-Amz-Security-Token` (DV-4) ;
  - `LogHygieneIT` vert, désormais réellement sur le pilote S3 (voir §7).
- **Secrets (A-ATT-7)** : `git grep` des affectations de `ATTACHMENT_DB_PASSWORD`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `ATTACHMENT_AWS_*`, `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` et `JWT_PASSPHRASE`. Je n'ai trouvé que des valeurs factices ou des références `${…}`, dans `.env.example`, `docker-compose*.yml`, les workflows et les tests. Les sentinelles de test sont générées à l'exécution. Aucune clé `AKIA…` réelle ni clé privée. `.env` n'a pas été lu.
- **Oracle PHP (§12)** :
  - en-têtes présents dans les 14 sorties (générateur, image `sha256:489b2ad2…` = ID actuel de `taskora-api:latest`, PHP 8.4.28, libmagic 545, GD, ICU 78.1, versions Symfony, fuseau) ;
  - un seul jeu d'en-tête commun ;
  - les 12 sha256 de sources gardées sont **identiques** à `backend/` du worktree ;
  - `oracleSha256` et `casesSha256` correspondent aux fichiers versionnés ;
  - `generate.sh` lance un conteneur `--network none --read-only --cap-drop ALL --user 65534:65534`, sans `-e`, et garde les sources avant de générer ;
  - `t0-oracle.php` appelle le vrai code (réflexion). O10 et O11 sont extraits par `token_get_all`, puis évalués. Aucune règle recopiée : les seules expressions locales sont des contrôles de forme de la sortie de O3.
- **Listes de divergences (A-ATT-10)** :
  - `DV1_DIVERGENCES` est vide : parité, conforme à DV-1 ;
  - `SLUG_DIVERGENCES` ne contient que des écritures non latines et des emoji, conforme à DV-2. L'extension finale reste vérifiée même pour ces noms ;
  - `TYPE_DIVERGENCES` ne contient que des types non affichables : `xlsx`, `docx`, `json`, vide et `mp4`, conforme à DV-7. Le test refuse tout écart sur un type affichable, et `divergencesNeverDisplayable` le garantit. `mp4` n'est pas dans `INLINE` : aucun effet sur l'extension.
- **Droits SQL (§4.4)** : le bloc ajouté à `docker/mariadb/initdb.d/10-taskora-init.sh` est **identique** au §4.4 :
  - même ordre : `CREATE`, `ALTER USER`, `REVOKE ALL`, 8 droits sur `attachment.*` ;
  - droits sur `taskora` seulement si les 7 tables et les 24 colonnes existent ;
  - mot de passe échappé par `sql_escape` et jamais affiché ;
  - aucun droit sur `comment`, `notification`, `trello_import_file` ni en écriture sur `card`.

  `AttachmentDbPrivilegesIT` (22 tests) est vert, avec l'égalité stricte des listes.
- **Dockerfile** :
  - multi-étapes, images épinglées par digest ;
  - uid et gid 10003 non root ;
  - aucun secret ni `ENV` sensible (seulement `JWT_PUBLIC_KEY_PATH` vers la clé publique) ;
  - santé sur 8091 sans dépendre du stockage ;
  - seules les sources d'attachment-service sont copiées.

  Compose : `read_only`, `cap_drop: ALL`, `no-new-privileges`, `/tmp` sur volume disque, aucun port publié hors surcouche `attachment-dev` (127.0.0.1), réseaux `backend` et `converter`.
- **nginx** : les emplacements d'attachment sont déclarés vers `$upstream_attachment_t1…t3` (défaut `api:80`). `/uploads/` garde `X-Content-Type-Options: nosniff` et la CSP `default-src 'none'; img-src 'self'`.
- **Contrats** : `ContractCoverageTest` est vert. Aucune route servie en T0 (`x-tranches` T0 vide).
- **Périmètre interdit** : aucune modification sous `services/board-service/**` depuis la base de branche (`a6f8dd9`). Aucun seuil JaCoCo, ni Surefire, ni Failsafe modifié.

## 7. Intégrité des tests

- Référence : `ca6dbdb`. `git log ca6dbdb..HEAD -- 'services/**/src/test/**'` ne liste **qu'un** commit : `2025730`, la correction autorisée par écrit par Paul. Aucun autre commit, ni `07019a8` (code) ni ceux de Manuel, ne touche `src/test`.
- Contenu de `2025730` (10 fichiers, +73 / −39), relu ligne à ligne :
  - **Ordre des `@DynamicPropertySource`** :
    - `AttachmentContextTestBase` n'enregistre plus rien lui-même ;
    - `registerProperties(r, overrides)` fusionne les valeurs par défaut (identiques à `ca6dbdb`) avec les surcharges, et enregistre chaque nom une seule fois ;
    - les trois sous-classes (`ConfigurationGuardIT`, `LogHygieneIT`, `TaskoraSchemaUntouchedIT`) en déclarent chacune un, et il n'y a pas d'autre sous-classe.

    Effet : `ConfigurationGuardIT` voit bien les identifiants AWS vides et le pilote vide, comme le scénario l'exige, et `LogHygieneIT` tourne enfin sur S3. C'est un **renforcement** : avant, le test passait sur le pilote local, à tort.
  - **XML d'erreur S3** : seul `&` → `&amp;` change dans le corps simulé. Après analyse XML, le message contient l'URL signée exacte, donc l'exposition aux sentinelles est la même. Le SDK lit désormais `<Code>`, et l'assertion `errorCode = AccessDenied` porte sur la vraie valeur.
  - **Recettes OpenRewrite**, sans effet sur ce qui est vérifié :
    - `errors.get(0)` → `getFirst()` ;
    - `waitFor(60, SECONDS)` → `waitFor(Duration.ofMinutes(1))` ;
    - `waitFor(timeout, SECONDS)` → `Duration.ofSeconds` ;
    - littéral à gauche d'`equals` ;
    - lambda → `KeyPattern::matches` ;
    - `Paths.get` → `Path.of` ;
    - `UTF_8` explicite retiré, l'encodage par défaut étant UTF-8 depuis Java 18.
- **Aucune assertion supprimée ni affaiblie** : les valeurs attendues sont inchangées. Les assertions sur les sentinelles, le bucket, la clé et l'URL dans `LogHygieneIT` sont intactes.
- **Aucune autre forme d'affaiblissement** : aucun `@Disabled`, `assume*` ni `@EnabledIf`, seulement `@Tag("compat")` d'origine. Aucune exclusion Surefire ou Failsafe. Seuils JaCoCo inchangés. Aucun code de production conditionné aux tests.
- **Conclusion** : intégrité **prouvée**. La correction de `2025730` n'affaiblit aucune assertion.

---

# Boucle 2 (2026-12-09)

Périmètre : 6d2a432, b191e3a, 10694ce. Branche rebasée sur origin/main 8ec276d. Tous les outils tournent en conteneur sous le verrou Docker partagé (verrou libéré, piles jetables supprimées).

## 1. Verdict boucle 2

**REFUSÉ**, avec **2 points bloquants**, tous deux introduits par 10694ce et petits à corriger :
- **B2** : le Nullness Checker échoue sur `ConfigurationGuard.java:95` (erreur de compilation du profil `quality`) ;
- **B1 (reste)** : Sonar signale encore 1 bug, `java:S2259`, sur la réécriture de `DatabaseStartupCheck.java:29`.

Tout le reste est conforme : exclusions a1–a4 effectives, Apache 5, mineurs 2, 3, 9 et 11, intégrité des tests, `clean verify` complet, Spotless, Checkstyle, OpenRewrite. C'est la boucle 2 sur 3 : une boucle 3 courte suffira (compilation Checker + Sonar).

## 2. Résultats des outils

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Tests et couverture, **tous modules** | `./mvnw -B -ntp clean verify -Dmaven.compiler.showDeprecation=true` (sans `-pl`) | **vert**, `BUILD SUCCESS` (parent 4,7 s, identity 4 min 58 s, board 11 min 24 s, attachment 1 min 5 s) | 0 échec, 0 erreur, 0 ignoré ; JaCoCo « All coverage checks have been met » (identity, board, attachment) |
| Formatage et style, attachment | `-Pquality -pl attachment-service spotless:check checkstyle:check` | vert | Spotless 92 fichiers propres, 0 à corriger ; Checkstyle 0 violation |
| Profil `quality` complet | `-Pquality clean verify -DskipTests -DskipITs -Djacoco.skip=true` | identity et board verts (Spotless, Checkstyle, Checker) ; attachment rouge | voir B2 |
| Nullité (Checker Framework) | idem, **avec `clean`** (sans `clean`, la compilation est sautée car à jour : le « vert » de 10694ce ne prouve donc rien) | **rouge** | 1 erreur : `ConfigurationGuard.java:[95,43] incompatible argument for parameter arg0 of Objects.requireNonNull. found @Nullable URI, required @NonNull URI` |
| Refactorings et dépréciations | `rewrite:dryRun` (tous modules) | vert | `Applying recipes would make no changes` ; aucune dépréciation à la compilation d'attachment (`showDeprecation=true`, aucun `WARNING` sur les 59 sources) |
| Analyse statique | SonarQube 26.10 Community jetable (`taskora-att-t0-sonar`, supprimé), scanner Maven, copie sans `.git`. Pour permettre l'analyse malgré B2, la copie (et elle seule) a reçu un `if (… == null) throw` à la place du `requireNonNull`, avec Spotless et Checkstyle sautés | **rouge** | 1 bug ouvert, 0 vulnérabilité, 0 security hotspot, 2 code smells (`PhpUrlPath` S8786 et `AttachmentDbPrivilegesIT` S2699, déjà connus). Porte de qualité OK. Couverture 87,8 %, duplication 0 %, 2 288 lignes. Voir B1 |
| Dépendances | arbre Maven ; OWASP non rejoué en local (même raison qu'en boucle 1, job CI `attachment-security`) | voir §5 | aucun artefact 4.x en `compile` |

**Compteurs du `clean verify` complet** :

| Module | Surefire | Failsafe | JaCoCo |
|---|---|---|---|
| identity-service | 737 / 0 échec | 257 / 0 échec | seuils atteints |
| board-service | 4 948 / 0 échec | 3 257 / 0 échec | seuils atteints |
| attachment-service | 1 347 / 0 échec | 78 / 0 échec | seuils atteints |

Board a progressé (2 393 / 2 918 en boucle 1) : la PR #30 (board T4) est désormais dans la base. Aucun fichier de board n'a été modifié depuis 8ec276d.

## 3. Points bloquants

### B2 — Nullness Checker : erreur de compilation dans `ConfigurationGuard`
`services/attachment-service/src/main/java/com/taskora/attachment/config/ConfigurationGuard.java:95` : `Objects.requireNonNull(absoluteUrl(...))`. `absoluteUrl` est `@Nullable` (elle rend `null` pour une valeur vide), et la signature de `requireNonNull` vue par le Checker exige un argument non nul, d'où l'erreur. Le contrôle de BackCodeur ne l'a pas vue : `-Pquality verify` sans `clean` ne recompile pas (classes à jour).
Correction attendue (sans `@SuppressWarnings`, sans `NOSONAR`) : une méthode `requiredUrl(String, String)` à résultat non nul, qui appelle `absoluteUrl` puis lève `ConfigurationException(message)` si le résultat est nul, ou un `if (url == null) throw …` explicite. Message inchangé, `ConfigurationGuardTest` vert. Preuve : `-Pquality clean verify` (avec `clean`) à 0 erreur.

### B1 (reste) — Sonar : 1 bug `java:S2259` sur la réécriture de `DatabaseStartupCheck`
`services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/DatabaseStartupCheck.java:29` : « `sqlMode` is nullable here » (`sqlMode.split(",")`). `Objects.requireNonNullElse(… .orElse(null), "")` ne lève pas l'alerte : Sonar tient le résultat pour nullable.
Correction attendue : la variante prévue par l'ordre de BackAli, `….optional().filter(Objects::nonNull).orElse("")`, à condition que le Checker reste à 0 erreur ; sinon un test explicite de nullité. Critère de levée : Sonar à 0 bug ET Checker à 0 erreur sur le même commit.

## 4. Points majeurs
Aucun.

## 5. Contrôle des corrections de 10694ce, b191e3a et 6d2a432

- **Exclusions a1–a4 (A-ATT-11)** : `services/pom.xml:86` liste exactement `e1,e2,b1…b11,a1,a2,a3,a4`, chaque exclusion limitée à une règle et un fichier. Sur la nouvelle analyse, les 4 occurrences visées (S4502 SecurityConfig, S2612 LocalObjectStorage, S2259 PhpJsonEncoder ×2, S3518 PhpFloatFormat ×2) ne sont plus signalées, et **aucune autre exclusion nouvelle** n'existe. Aucun `NOSONAR`, aucun `@SuppressWarnings` ajouté. Bilan Sonar : 7 bugs et 2 vulnérabilités en boucle 1, 1 bug et 0 vulnérabilité maintenant.
- **DeliveryRules** (`:36-38`) : réécriture conforme à l'ordre. Priorité INLINE puis MEDIA conservée ; aucune valeur des tables n'est vide, donc la chaîne vide ne se confond pas avec un type. `DeliveryRulesOracleTest` (51) vert ; plus de S2583.
- **DatabaseStartupCheck** : comportement inchangé (ligne absente ou nulle donne `""`, donc refus), mais B1 reste.
- **Apache 5 (M1 levé)** : `S3ObjectStorage.java:38` et `:105` utilisent `Apache5HttpClient`, mêmes délais (5 s, 60 s). Javadoc et `application.yml` (`org.apache.hc: WARN`) conformes. Aucune dépréciation. `S3ObjectStorageIT` 31/31 vert, `ArchitectureTest` 24/24 vert. Arbre de dépendances en portée `compile` : `apache5-client` 2.60.1, `httpclient5` 5.6.5, `httpcore5` 5.4.4. **Ni `apache-client`, ni `httpclient` 4.x, ni `netty-nio-client`.** Pas de dépendance directe à `httpclient5`.
  - **httpclient 4.x en portée test (qualifié)** : `org.apache.httpcomponents:httpclient:4.5.14`, `httpcore:4.4.16` et `httpmime:4.5.14`, portée `test`, tirés par `io.rest-assured:rest-assured:6.3.0`. Ils n'entrent ni dans le jar exécutable ni dans l'image. **Non bloquant** ; à surveiller par le job CI `attachment-security`. Aucune action de BackCodeur.
- **Mineur 2 (GOTENBERG_URL)** : `ConfigurationGuard.java:93-95` réutilise `absoluteUrl` (http(s) avec hôte), message et défaut `http://converter:3000` inchangés. `ConfigurationGuardTest` (41) et `ConfigurationGuardIT` (8) verts. Seul défaut : B2.
- **Mineur 3 (Flyway après `sql_mode`)** : `PersistenceConfig.java:53-68` ajoute un `FlywayMigrationStrategy` (`org.springframework.boot.flyway.autoconfigure`, paquet de Spring Boot 4) qui exécute `check.verify()` puis `flyway.migrate()`. **Jugement sur l'écart signalé** : la stratégie reçoit la `DataSource` et construit son propre `DatabaseStartupCheck` via `JdbcClient.create(dataSource)`. **Acceptable** : le bean `JdbcClient` dépend de Flyway (cycle de beans sinon), le contrôle reste le même code et le même message, le coût est une requête `SELECT @@sql_mode` de plus au démarrage, et le bean `databaseStartupCheck` garde son appel (contrôle même sans Flyway). Le contexte `--attachment.storage-check` n'est pas modifié (`StorageCheckCommandIT` 5/5 vert).
- **Mineur 9** : Javadoc de `PhpString.java:3-6` corrigée.
- **Mineur 11** : `.env.example:76-79` : valeur d'exemple de 29 caractères, refusée par la garde (`< 32`), précédée du commentaire demandé. Seul fichier modifié par b191e3a, aucune valeur secrète.
- **Passe compat de Manuel** (018 3/3, 025 s3 3/3, 025 local 3/3) : non rejouée par moi (pile compat hors de ma portée) ; elle s'appuie sur 7b0f47a, contrôlé ci-dessous.

## 6. Points mineurs restants
Inchangés par rapport à la boucle 1 : 4 (note A-ATT-7, faite dans 6d2a432), 5 et 6 (T2 et T1, sur demande écrite), 7, 8, 12 (P3-T0), 13. Le mineur 10 (rebase) est levé : la branche est sur 8ec276d.
- Nouveau : joindre `clean` à la commande de preuve du profil `quality` dans les rapports de BackCodeur, sinon le Checker est sauté.

## 7. Contrôle d'intégrité des tests (boucle 2)

- `git log f1367c5..HEAD -- services/attachment-service/src/test` : exactement **873cca1** et **7b0f47a** (10 fichiers, 141 insertions, 60 suppressions au total). Aucun autre commit.
- **7b0f47a n'affaiblit rien** : un seul fichier de ce commit, `StorageInteropCompatTest` (tag `compat`). Les assertions deviennent plus fortes : l'uid d'api est lu dynamiquement (`id -u`, exigé numérique) au lieu de `www-data` (qui n'écrit pas dans le volume : `backend/Dockerfile` sans `USER`) ; sens 1 : écriture dans AAAA/MM par l'uid 10003 et par l'uid d'api ; sens 2 : un sous-dossier créé par 10003 doit accepter fichier et sous-dossier créés par l'uid d'api ; sondes supprimées en `finally` et absence vérifiée. Pas de `@Disabled`, pas de seuil abaissé, aucun code de production conditionné aux tests.
- Seuils JaCoCo (A12 : 0,80 / 0,90 / 0,80), exclusions Surefire et Failsafe : inchangés (10694ce ne touche `services/pom.xml` que pour a1–a4).
- `git diff 8ec276d..HEAD -- services/board-service` : **vide**.

Verdict final de la boucle 2 : **REFUSÉ** (B2, B1 reste), levée attendue en boucle 3.

---

# Boucle 3 (2026-12-09) — verdict final

Revue de HEAD (correctif 000d034 sur 8c08a2e). Aucune modification du code, des tests ni du `pom.xml` par le reviewer.

## Verdict : **ACCEPTÉ**

Aucun point bloquant, aucun point majeur. B2 et B1 (reste) sont levés.

## 1. Résultats des outils

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Profil `quality`, tous modules, **avec `clean`** | `clean -Pquality verify -DskipTests -DskipITs` (sans `-pl`) | vert, `BUILD SUCCESS` (parent, identity, board, attachment) | Checker : compilation de 97, 299 et 59 sources sans erreur ; Spotless 0 à corriger (attachment : 92 fichiers propres) ; Checkstyle 0 violation dans les 4 modules |
| Tests et couverture, tous modules | `clean verify` (sans `-pl`) | vert, `BUILD SUCCESS` (identity 3 min 23, board 7 min 47, attachment 1 min 00) | 0 échec, 0 erreur, 0 ignoré ; JaCoCo « All coverage checks have been met » ×3 |
| Refactorings et dépréciations | `rewrite:dryRun` | vert | `Applying recipes would make no changes` |
| Analyse statique | SonarQube 26.10 Community jetable `taskora-att-t0-sonar` (supprimé : conteneur et réseau), scanner Maven, copie sans `.git`, **sans aucune retouche du code** | vert, porte de qualité OK | **0 bug, 0 vulnérabilité, 0 security hotspot**, 2 code smells connus (`PhpUrlPath.java:38` S8786, `AttachmentDbPrivilegesIT.java:249` S2699). Couverture 87,8 %, duplication 0 %, 2 292 lignes |
| Dépendances | arbre vérifié en boucle 2 (aucun changement de dépendance depuis) ; OWASP en CI (`attachment-security`) | inchangé | voir boucle 2, §5 |

**Compteurs du `clean verify` complet** :

| Module | Surefire | Failsafe | JaCoCo |
|---|---|---|---|
| identity-service | 737 / 0 échec | 257 / 0 échec | seuils atteints |
| board-service | 4 948 / 0 échec | 3 257 / 0 échec | seuils atteints |
| attachment-service | 1 347 / 0 échec | 78 / 0 échec | seuils atteints |

## 2. Contrôle des correctifs de 000d034

Le commit ne touche que deux fichiers (9 insertions, 5 suppressions).
- **B2 levé** : `ConfigurationGuard.java` remplace `Objects.requireNonNull(absoluteUrl(...))` par un `if (gotenbergUrl == null) throw new ConfigurationException(...)` au message inchangé ; l'import `Objects` inutile est retiré. Le Checker passe à 0 erreur avec `clean`.
- **B1 levé** : `DatabaseStartupCheck.java` utilise `.optional().filter(Objects::nonNull).orElse("")`. Comportement inchangé (ligne absente ou nulle donne `""`, donc refus). Sonar : 0 bug. Le Checker reste à 0 erreur sur le même commit.
- Exclusions Sonar : toujours `e1,e2,b1…b11,a1,a2,a3,a4`, aucune nouvelle. Aucun `NOSONAR` ni `@SuppressWarnings` en code de production (les `@SuppressWarnings` restants sont dans les tests, hérités et déjà admis).

## 3. Points bloquants et majeurs
Aucun.

## 4. Points mineurs restants (non bloquants)
- 4 (note A-ATT-7, faite dans 6d2a432), 5 et 6 (T2 et T1, sur demande écrite), 7, 8, 12 (P3-T0), 13 : inchangés.
- Code smells Sonar connus : `PhpUrlPath` S8786 (`PhpUrlPath.java:38`) et S2699 sur `AttachmentDbPrivilegesIT.java:249` (test, hors périmètre de modification de BackCodeur ; à traiter via BackTesteur).
- httpclient 4.x en portée `test` (rest-assured) : à surveiller par le job CI `attachment-security`.
- Passe compat de Manuel (018, 025) non rejouée par le reviewer.
- Preuve des prochaines tranches : toujours joindre `clean` à la commande du profil `quality`.

## 5. Contrôle d'intégrité des tests (boucle 3)
- `git log f1367c5..HEAD -- services/attachment-service/src/test` : exactement **873cca1** et **7b0f47a**. Aucun autre commit ; 000d034 ne touche aucun test.
- Aucun `@Disabled` ajouté, seuils JaCoCo, exclusions Surefire et Failsafe inchangés.
- `git diff 8ec276d..HEAD -- services/board-service` : **vide**.

Verdict final : **ACCEPTÉ**.
