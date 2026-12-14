# Revue de la tranche T1 d'attachment-service, boucle 1

Date : 2026-12-10. Branche `feat/attachment-t1`, sha relu `6bb7353` (merge d'origin/main). Relecteur : BackReviewer.
Périmètre : `services/attachment-service/**` depuis `860b4b0` (commits 3681b21, a2fbfc5, 9825dae, 5dda68d, 4f34fa2, 2e721b8, 6bb7353).

## 1. Verdict : REFUSÉ

Le code est fonctionnellement conforme (tous les tests passent, couverture au-dessus des seuils, Spotless, Checkstyle, Checker Framework et ArchUnit à zéro). Le refus tient à la qualité « à zéro » :

- SonarQube remonte 2 bugs, 2 vulnérabilités et 1 mauvaise pratique majeure, tous sur du code neuf ;
- `rewrite:dryRun` propose des changements sur du code neuf (2 fichiers de production, 2 fichiers de test).

Une règle métier d'authentification a aussi glissé dans un adaptateur (majeur M1).
Aucun défaut de sécurité exploitable n'a été trouvé (section 5).

## 2. Résultat des outils

Tous les lancements ont eu lieu sous le verrou Docker, dans des conteneurs jetables (`eclipse-temurin:25-jdk`, SonarQube jetable `taskora-att-t1-sonar-*`). `timeout 30 docker version` et `df -h` ont précédé chaque lancement (173 Gio libres). Conteneurs, réseau et verrou ont été supprimés ou libérés à la fin. Aucune pile `taskora` n'a été touchée.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Formatage | `./mvnw -pl attachment-service -Pquality clean verify` (spotless:check, phase verify) | OK | 0 |
| Style | même exécution (checkstyle:check, règles Google) | OK | 0 violation |
| Nullité et typage | même exécution (compilation avec le Checker Framework, profil `quality`) | OK | 0 erreur |
| ArchUnit | `ArchitectureTest` (24) et `ArchitectureT1Test` (7), dans le même `verify` | OK | 0 |
| Tests et couverture | même exécution, `jacoco:check` | OK, BUILD SUCCESS (3 min 14 s) | 0 test rouge, 0 ignoré |
| Refactorings | `./mvnw -pl attachment-service rewrite:dryRun` | PROPOSE 4 changements | voir B4 |
| Analyse statique | SonarQube 26.10 (image du compose) jetable, `sonar:sonar -Psonar -Dsonar.scm.disabled=true` sur une copie `git archive` du sha (le worktree n'a pas de `.git` lisible dans le conteneur) | porte qualité « OK » (aucune condition définie), mais 5 problèmes ouverts | 2 bugs, 2 vulnérabilités, 1 mauvaise pratique ; 0 security hotspot ; couverture Sonar 82,1 % ; duplication 0,6 % |
| SonarLint | plugin d'IDE sans CLI | non lancé | moteur et règles identiques à SonarQube, couverts ci-dessus |
| Dépendances | OWASP Dependency-Check (profil `security-scan`) | non exécuté | voir R1 |

Compteurs de tests (un seul `verify` complet) :

| Phase | Tests | Échecs | Erreurs | Ignorés |
|---|---|---|---|---|
| Surefire (unitaires, oracles, ArchUnit) | 1 660 | 0 | 0 | 0 |
| Failsafe (intégration, dont `@Tag("volume")` : `LocalStreamingIT`, `S3StreamingIT`, 100 Mio) | 545 | 0 | 0 | 0 |
| Total | 2 205 | 0 | 0 | 0 |

Les tests `@Tag("compat")` sont exclus par construction (profil `compat`, exécutés par Manuel).

Couverture JaCoCo fusionnée : lignes 84,8 % (seuil de bundle 80 %), branches 76,2 %. Les seuils par paquet du cœur (domain, application : 90 % lignes, 80 % branches) sont tenus (`jacoco:check` vert). `adapter.in.cli` ressort à 5,6 % parce que `VerifyCommandRunner` s'exécute dans une JVM fille (`VerifyCommandIT`, `ChildJvm`) que JaCoCo n'instrumente pas ; ce n'est pas un défaut.

## 3. Points bloquants

### B1. Sonar `java:S2259` (BUG, majeur), 2 occurrences
`services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/JdbcInvariantQuery.java:49` (méthode `outOfPattern`) et `:72` (méthode `count`) : `query(Long.class).single()` est nullable pour Sonar, puis déboxé en `long`.
Correction attendue : lever explicitement le cas nul, par exemple `Objects.requireNonNull(...single(), "COUNT(*)")` ou `.optional().orElse(0L)`. Ne pas ajouter d'exclusion `multicriteria` : la tranche T0 n'en accepte que pour des copies identiques à board, et ce fichier est nouveau en T1.

### B2. Sonar `java:S2077` (VULNÉRABILITÉ, majeure)
`JdbcInvariantQuery.java:50` : requête SQL formatée dynamiquement (nom de colonne concaténé dans `outOfPattern` et `shared`). Le nom vient d'une liste fermée du fichier, donc pas d'injection possible, mais Sonar ne peut pas le prouver.
Correction attendue : écrire les trois variantes de chaque requête en constantes littérales (une par colonne `storage_key`, `thumb_key`, `preview_key`), sans concaténation. À défaut, BackAli ajoute une exclusion `a5` (règle ET fichier) avec justification dans `services/pom.xml`, comme `a1` à `a4`.

### B3. Sonar `java:S3752` (VULNÉRABILITÉ, mineure)
`services/attachment-service/src/main/java/com/taskora/attachment/adapter/in/web/ErrorEndpointController.java:27` : `@RequestMapping("/error")` sans méthode HTTP.
Correction attendue : lister les méthodes (`GET`, `HEAD`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`, `TRACE`) pour que la page d'erreur reste servie pour toute méthode, ou exclusion `a6` justifiée (le point d'entrée d'erreur de Spring doit répondre quelle que soit la méthode d'origine). Vérifier que `UploadPathSecurityIT` et les tests d'erreur restent verts.

### B4. `rewrite:dryRun` propose des changements sur du code neuf
Patch : `services/attachment-service/target/rewrite/rewrite.patch` (non versionné). Les points signalés par BackCodeur sont confirmés et tranchés ainsi :

1. `services/attachment-service/src/main/java/com/taskora/attachment/config/VerifyContext.java:20` : la recette `AddConfigurationAnnotationIfBeansPresent` veut `@Configuration`. Le refus de BackCodeur a une raison réelle : `AttachmentServiceApplication` est un `@SpringBootApplication` dans `config`, donc `VerifyContext` serait balayé par le contexte complet et créerait un second `DataSource`. Écart non acceptable tel quel (la table de contrôle exige zéro changement proposé). Correction attendue : ajouter `@Configuration(proxyBeanMethods = false)` et exclure `VerifyContext` (et `StorageCheckContext` si la recette le réclame ensuite) du balayage : `@SpringBootApplication(excludeName = …, excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {VerifyContext.class, StorageCheckContext.class}))`. Les ITs de démarrage et `VerifyCommandIT` prouvent l'absence de régression.
2. `services/attachment-service/src/main/resources/application.yml:30-37` : la recette retire le bloc `server.error.*`, dupliqué à l'identique dans `spring.web.error.*` (lignes 22-27). Le retrait n'ôte aucun réglage effectif. Correction attendue : supprimer le bloc `server.error`, puis relancer `LogHygieneWebIT` et les tests d'erreur.
3. Hors du périmètre de BackCodeur (fichiers sous `src/test`, à faire par BackTesteur sur autorisation explicite de Paul, un commit de plus à ajouter à la liste des commits de tests autorisés) :
   - `services/attachment-service/src/test/java/com/taskora/attachment/adapter/in/cli/VerifyCommandIT.java:125` : `Files.readString(file, StandardCharsets.UTF_8)` devient `Files.readString(file)` (import `StandardCharsets` retiré) ;
   - `services/attachment-service/src/test/java/com/taskora/attachment/support/RawHttp.java:215` et `:217` : `"Transfer-Encoding".equalsIgnoreCase(h.name())` et `"Content-Length".equalsIgnoreCase(h.name())`.
   Sans cette autorisation, l'alternative est de limiter la recette au code de production, ce qui relève de BackAli (`pom.xml`).
4. Relancer `rewrite:dryRun` après les corrections : BackCodeur ne l'avait pas rejoué après ses derniers changements.

## 4. Points majeurs

### M1. Règle d'authentification déplacée dans un adaptateur
`services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/JdbcUserDirectory.java:34-60` : `lookup(uid, username)` décide quelle revendication prime, produit `UNKNOWN_ACCOUNT`, `INVALID` ou `NO_USERNAME` et lève des exceptions de domaine. C'est une règle métier (format Lexik, B-ADR-2) hors de `domain` et `application`. `AuthenticatedUserResolver` n'est plus qu'un relais (`:37-38`). Dans board-service, la même fonction est répartie correctement : l'adaptateur expose `findById`, `findByEmail` et `findByIdMatching` (une requête, `MatchedUser`), et c'est le service qui choisit.
BackCodeur a justifié ce déplacement par la couverture ; or la couverture de `application.service` est de 96,6 % lignes, seuil de 90 % tenu.
Correction attendue : reprendre le port de board (`findById`, `findByEmail`, `findByIdMatching` avec `matches` calculé par SQL, collation de la colonne conservée), remettre les décisions dans `AuthenticatedUserResolver` et laisser l'adaptateur sans exception métier. La couverture du résolveur relève de tests unitaires à ajouter par BackTesteur (autorisation de Paul requise, ajout seulement) ; le port actuel peut rester le temps de cette autorisation, mais la règle ne doit pas rester dans l'adaptateur à l'acceptation.

### M2. Sonar `java:S8786` (mauvaise pratique, majeure) : expression à complexité super-linéaire
`services/attachment-service/src/main/java/com/taskora/attachment/domain/model/PhpUrlPath.java:40` : le motif `AUTHORITY` (`(?>(?:[^/?#]*@)?)(?:\[[^/?#]*\]|[^/?#]+:PORT|[^:/?#]+)(?=[/?#])`) a un retour arrière super-linéaire. Atténuation vérifiée : `PhpUrlPath.of` n'est appelé que par `KeyPattern.fromUrl` (URL stockées, tranches suivantes) et pas sur le chemin de requête de T1, et `PhpUrlPathBoundedTimeTest` borne le temps (8 Kio de `a:` en moins de 100 ms, 64 Kio en moins d'1 s ; vert).
Correction attendue : réécrire l'analyse de l'autorité sans retour arrière coûteux (quantificateurs possessifs sur les classes exclusives, par exemple `[^/?#]*+@` et `[^/?#]++:`), en gardant `PhpUrlPathBoundedTimeTest` et les oracles de `KeyPattern` verts.

## 5. Points à juger signalés par BackCodeur

| Point | Jugement |
|---|---|
| `rewrite:dryRun` non relancé | Relancé par la revue : 4 changements (B4). |
| `@Configuration` sur `VerifyContext` écartée | Raison fondée mais correction nécessaire (B4.1). |
| Retrait de `server.error` écarté | Aucune raison de le garder : doublon de `spring.web.error` (B4.2). |
| `RejectedTargetAdapter` (404 avant le conteneur) | Accepté. Il n'intercepte que ce que Tomcat refuserait par un 400 sans corps (octet nul, `\`, `..` qui remonte au-dessus de la racine, octets non ASCII bruts) et répond par la page 404 statique de la zone, sans conserver ni journaliser la requête. Aucune donnée n'est exposée et le filtre JWT n'est pas contourné pour une route servie. Mineur m1 : il dépend de `org.apache.coyote.Adapter`, interne à Tomcat ; une montée de version peut le casser, d'où l'intérêt de garder `UploadPathSecurityIT` obligatoire. |
| Pare-feu assoupli (`%2F`, `%2E`, `//`, `%` encodé) | Aucune traversée possible. Quatre barrières cumulées : (1) `RejectedTargetAdapter` refuse `..` remontant, `\`, NUL ; (2) le reste du `StrictHttpFirewall` est conservé (`;`, `\`, `%5C`, `%00`, contrôles) et `ZoneRequestRejectedHandler` répond 404 ; (3) `KeyPattern.fromRawPath` décode comme `rawurldecode` puis exige le motif strict (année, mois, 32 hex, nom `[A-Za-z0-9][A-Za-z0-9._-]{0,119}`) : une clé contenant `..` ou `/` en trop est refusée avant toute requête SQL et tout appel de stockage (`UploadPathSecurityIT` prouve 0 SQL, 0 appel) ; (4) `LocalObjectStorage:154-156` : `toRealPath` des deux côtés, `startsWith(realRoot)` et `isRegularFile(NOFOLLOW_LINKS)`. C'est la même défense qu'en Symfony (E5). |
| Règle uid/username dans `JdbcUserDirectory` | Écart d'architecture : majeur M1. |
| Second client S3 sans nouvelle tentative (`S3ObjectStorage:134-139`) | Accepté, choix cohérent avec la lecture diffusée : un échec doit se voir tout de suite (500 JSON, `StorageFailureIT` vert), jamais après plusieurs essais alors que des octets peuvent déjà avoir été envoyés. Le client d'écriture et `HeadObject` gardent les nouvelles tentatives par défaut. Mineur m2 : consigner dans le contrat que la lecture n'a pas de nouvelle tentative (écart de comportement possible avec Flysystem sous une erreur transitoire de S3). |
| SonarLint non lancé | Plugin d'IDE sans CLI ; remplacé par l'analyse SonarQube jetable de la section 2 (mêmes règles Java). |

## 6. Points mineurs

- m1 : voir `RejectedTargetAdapter` ci-dessus (dépendance à une API interne de Tomcat).
- m2 : voir second client S3 ci-dessus (consigner l'absence de nouvelle tentative au contrat).
- m3 : `services/attachment-service/src/main/java/com/taskora/attachment/adapter/in/web/LocalFileResponder.java:60, :84 et :133` : `FileChannel.open(file, READ)` et `Files.size`/`getLastModifiedTime` suivent les liens symboliques. Le chemin passé est déjà résolu par `LocalObjectStorage` (`toRealPath`, `NOFOLLOW_LINKS`), donc seule une substitution entre la résolution et l'ouverture, par quelqu'un qui écrit déjà sur le volume `uploads`, serait possible. Ajouter `LinkOption.NOFOLLOW_LINKS` à l'ouverture et aux lectures d'attributs ferme la fenêtre.
- m4 : `ContentMethodGateFilter.java:36-48` recopie `Host` et la chaîne de requête dans le corps JSON du 405, comme Symfony (parité exigée par le contrat, échappement JSON par `PhpJsonEncoder`, type `application/json`). Aucun risque de script ; à garder tel quel, noté pour mémoire.
- m5 : couverture de branches faible dans `adapter.out.persistence` (31 %) et `adapter.out.security` (48 %), sans seuil sur ces paquets ; à surveiller en T2.
- m6 : la porte qualité Sonar du serveur jetable n'a aucune condition (projet neuf) ; le contrôle repose sur le décompte des problèmes ci-dessus.

## 7. Réserves

- R1 : OWASP Dependency-Check n'a pas été exécuté. Le plugin n'est pas dans le cache Maven local et la base NVD demande une clé d'API et un long téléchargement. Pour mémoire, T1 ajoute deux dépendances : `spring-security-oauth2-jose` (gérée par le BOM Spring Boot, déjà utilisée par board-service) et `datasource-proxy` (portée test, version gérée par `services/pom.xml`). Passe à demander à Manuel (CI) avec la clé NVD : bloquant d'infrastructure à signaler à BackAli, comme pour les revues précédentes.
- R2 : les passes de compatibilité (`@Tag("compat")`, backend.md AT8) et les mesures M1 à M12 relèvent de Manuel et de l'utilisateur ; elles n'ont pas été lancées.
- R3 : `MimeRefinement` n'est référencée que par son propre fichier (non branchée) et `TikaContentTypeDetector` n'a aucune modification depuis `860b4b0` : conforme à Q-T0-1 b.

## 8. Contrôles manuels (hexagonal, sécurité, conformité)

Conformes :

- Hexagonal : aucune dépendance de `domain` ou `application` vers Spring, JPA, AWS ou un adaptateur (recherche par `grep` sur les imports : 0 occurrence) ; `ArchitectureTest` et `ArchitectureT1Test` verts. Aucune entité JPA : accès JDBC seulement. Seule exception : M1 (règle dans un adaptateur).
- Clé de stockage : `KeyPattern` s'applique avant toute requête SQL ou appel de stockage dans `UploadDeliveryController:49-58` et `ReadAttachmentContentService:39`. Une seule requête SQL pour le nom (`DeliverUploadService:37`, `DownloadNameQueryIT` vert).
- `download` : jamais lu par `request.getParameter` (0 occurrence) ; `DeliverUploadService` reçoit la chaîne de requête brute et `DownloadFlag.parse` la traite.
- Flux : aucun `toBytes`, `readAllBytes` sur les contenus, `ByteArrayOutputStream` sur un flux de fichier, `StreamingResponseBody` ni `InputStreamResource`. `readAllBytes` n'apparaît que dans `HtmlTemplates:17` (gabarit du classpath, au démarrage) et `ByteArrayOutputStream` que dans `PhpUrlPath:59` (chemin court borné). `ContentResponder` copie par blocs de 64 Kio et appelle `stream.abort()` sur coupure du client ou erreur de lecture.
- Journaux : aucun `log.x(msg, exception)` ; uniquement des noms de classe, `operation`, `keyCount`, `errorCode` et un identifiant numérique de pièce (`ContentResponder:39`). Aucune clé, nom, URL signée ni jeton. `LogHygieneWebIT` vert. `server.tomcat.accesslog` désactivé.
- Local : `toRealPath` et `NOFOLLOW_LINKS` présents (`LocalObjectStorage:154-179`) ; voir m3 pour la lecture finale.
- En-têtes : `headers().disable()` dans `SecurityConfig`, aucun en-tête hors contrat (`LocalDeliveryIT`, `S3DeliveryIT`) ; `error.html.tmpl` rendu avec `{status}` et `{label}` est identique octet pour octet à `docs/contracts/fixtures/attachment-service/t1/error-404.html`, et `redirect.html.tmpl` est identique à la référence (`cmp`). `T1FixturesIdentityTest` vert.
- Contrôle d'accès : `/uploads/**` public ; `/api/**` authentifié (filtre JWT au format Lexik, RS256 seul, `alg` vérifié avant la signature, clé publique seule) ; tout le reste refusé (`denyAll` puis 404). `/content` : méthodes autres que GET et HEAD refusées en 405 avant l'authentification, 401 avant l'identifiant, accès à la pièce avant toute lecture du stockage.
- `verify` : session en lecture seule (`SET SESSION TRANSACTION READ ONLY`), Flyway `validate()` sans migration, sortie et état faits de nombres (`VerifyCommandIT` vert, empreinte des tables inchangée).
- Constantes du port de stockage inchangées ; `ObjectStoragePort.read` ajouté par une méthode par défaut (justifié dans son Javadoc).
- SSRF : aucun appel HTTP sortant ajouté en T1 (pas de Trello ni de push dans cette tranche) ; le point d'accès S3 vient de la configuration validée par `ConfigurationGuard`.
- Secrets : aucun `.env` lu ni commité ; aucun secret dans ce rapport.

## 9. Contrôle d'intégrité des tests

Résultat : conforme.

| Contrôle | Commande | Résultat |
|---|---|---|
| 9825dae avant 5dda68d | `git merge-base --is-ancestor 9825dae 5dda68d` | vrai |
| 9825dae limité au mineur 6 | `git show --stat 9825dae` | un seul fichier, `AttachmentDbPrivilegesIT.java` (13 ajouts, 8 retraits) : `technicalSchema` enveloppé dans `assertThatCode(...).doesNotThrowAnyException()`, mêmes quatre instructions, aucune autre garde |
| 4f34fa2 sans test | `git diff --stat 5dda68d 4f34fa2 -- '*src/test*'` | vide (0 fichier) |
| Aucun autre changement de test | `git diff 5dda68d HEAD -- services/attachment-service/src/test`, puis `git diff --name-only 2e721b8 HEAD -- services/attachment-service` | seul 2e721b8 (33 fichiers) ; 0 fichier d'attachment dans le merge `6bb7353` (`git diff 6bb7353^1 6bb7353 --name-only -- services/attachment-service`) |
| Tests de T0 | `git diff --diff-filter=MD --name-only 860b4b0 5dda68d -- services/attachment-service/src/test` | seul `AttachmentDbPrivilegesIT.java` (commit autorisé) ; 2e721b8 ne touche aucun fichier de T0 |
| Hors périmètre | `git diff --name-only 860b4b0 HEAD -- backend` et `-- 'docs/specs/phase-3-*'` ; `git log --no-merges --format=%h 860b4b0..HEAD -- services/board-service` | `backend` : 0 ; `phase-3-*` : 0 ; `board-service` : seul `4f44150` (reliquats T4), qui est dans `origin/main` (`git merge-base --is-ancestor 4f44150 origin/main` vrai) et entre par le merge `6bb7353` |
| Affaiblissements | recherche de `@Disabled`, `assume*`, `EnabledIf`, `DisabledIf`, `NOSONAR`, `CHECKSTYLE:OFF` dans `src` ; `git diff 860b4b0 HEAD -- services/pom.xml services/attachment-service/pom.xml` | aucun ; seuils JaCoCo et sélection Surefire/Failsafe (`excludedGroups=compat`) inchangés ; le `pom.xml` d'attachment ajoute `spring-security-oauth2-jose` et `datasource-proxy` (test), `services/pom.xml` inchangé |
| Code de production conditionné aux tests | lecture des sources de T1 | aucun |

Détail de 2e721b8 (`git diff -w 2e721b8^ 2e721b8`, relu fichier par fichier) :

- 4 corrections annoncées, et elles seules :
  1. `T1AccessMatrixIT` : constante `TRASH` = JSON de Symfony avec `é` échappé en `é` (corps de 56 octets du contrat) ; comparaison toujours octet pour octet ;
  2. `ContentContract.badScheme` : « Authorization: bearer x » sorti du jeu « JWT Token not found » et placé dans le nouveau test `lowercaseSchemeIsExtracted` (401 « Invalid JWT Token » ; Lexik compare le préfixe par `strcasecmp`) ; les quatre autres schémas sont inchangés ;
  3. `UploadPathSecurityIT.extraRejected` : le cas `…/x.pdf?download=1&../../x` est retiré du jeu « rejeté sans SQL » et déplacé dans le nouveau test `queryStringDoesNotAlterKey` (200, 1 requête SQL de nom, 1 appel de stockage `deliveryFor`) ; la clé ne contient pas la chaîne de requête ; aucun cas supprimé sans équivalent ;
  4. `ContentContract.memberAndArchived` : identifiant fixe 9650 remplacé par 9990 (collision avec le compteur de `seed()`), même attendu.
- Le reste n'est que de la mise en forme Google Java Format : retours à la ligne, indentation, découpage de lambdas, de tableaux et de Javadoc, un ordre d'import (`ArchitectureT1Test`) et une ligne vide ajoutée (`T1MirrorSeed`). 13 fichiers sont identiques au caractère blanc et à la concaténation de littéraux près ; les 20 autres ont été relus ligne à ligne en `diff -w` et ne portent aucune assertion retirée ni affaiblie.
- Bilan : 0 `@Test` retiré, 2 ajoutés (`lowercaseSchemeIsExtracted`, `queryStringDoesNotAlterKey`).

Les tests de T1 verts après 2e721b8 : 2 205 sur 2 205 (section 2).

## 10. Corrections attendues, par destinataire

- BackCodeur : B1, B2, B3, B4.1, B4.2, M1 (adaptateur et résolveur), M2, m3, puis `rewrite:dryRun` et `verify` complets.
- BackTesteur, sur autorisation de Paul : B4.3 (trois lignes de test), tests unitaires du résolveur de M1.
- BackAli : trancher entre correction du code et exclusions Sonar `a5`/`a6` pour B2 et B3 ; consigner m2 au contrat ; R1 (OWASP).
