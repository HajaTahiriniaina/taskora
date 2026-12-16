# Revue de la tranche T2 d'attachment-service, boucle 1

Date : 2026-12-16. Branche `feat/attachment-t2`, HEAD relu `7b6e2ec` (PR 61), base `edeff1b`. Relecteur : BackReviewer.
Périmètre : `3efdff6` (docs), `dd2fc7b` (tests), `704d435` (code), `7b6e2ec` (corrections de tests). Ordre de travail : [§5](../specs/phase-4-attachment-workorder-t2.md).

## 1. Verdict : REFUSÉ

5 bloquants, 2 majeurs, 10 mineurs. L'intégrité des tests est conforme (§5). Les bloquants sont deux dénis de service reproduits (B1 sans jeton, B2 par un fichier de 105 Kio) et trois portes rouges en CI (B3 à B5).

## 2. Contrôles outillés

Chemins relatifs à `services/attachment-service/`. « Local » : JDK 25 ; outils statiques sur une copie de HEAD hors dépôt.

| Contrôle | Commande ou job | Statut | Problèmes |
|---|---|---|---|
| Formatage | `./mvnw -o -B -pl attachment-service -Pquality spotless:check checkstyle:check` | OK | 0 (290 fichiers) |
| Style | même commande | **échec** | 2 violations (B4) |
| Nullité et typage | `./mvnw -o -B -pl attachment-service -Pquality clean verify -DskipTests -DskipITs` ; CI `attachment-quality` sur `7b6e2ec` | **échec** | 8 erreurs dans 4 fichiers (B3) |
| OpenRewrite | `rewrite:dryRun` en `-Pquality` | OK sur copie | aucun changement proposé. Ne tourne pas sur HEAD tel quel (la compilation du profil échoue) : mesuré avec `@SuppressWarnings("nullness")` posé hors dépôt sur les 4 classes de B3. À rejouer après B3 |
| ArchUnit | suites `architecture` dans `verify` | OK | 0 |
| Tests | CI `attachment-build (verify)` sur `7b6e2ec` (Linux) | **OK** | 1 956 tests unitaires et 762 IT, 0 échec, 0 ignoré |
| Tests, local, conteneur `eclipse-temurin:25-jdk`, sous le verrou | `./mvnw -B -ntp -pl attachment-service -am verify`, 2 essais | non concluant | 1 956 unitaires verts ; IT : 1 puis 3 erreurs, toutes `Socket timeout when connecting to host.docker.internal`, sur des classes différentes (infrastructure) |
| Tests, local, macOS JDK 25, sous le verrou | même commande, 3e essai | vert hors plateforme | 1 956 unitaires verts ; 762 IT dont 2 échecs, deux tests de `main` propres à macOS (`LocalDeliveryIT#differentCaseFileAbsent` : APFS insensible à la casse ; `LocalObjectStorageIT#localFileDelivery` : `/var` → `/private/var`). Verts en CI Linux |
| Couverture | JaCoCo (`verify`) | OK | « All coverage checks have been met » (CI et local) ; 94,7 % des lignes, 86,6 % des branches en local |
| Analyse statique | CI `attachment-sonar` et SonarQube Cloud (SonarLint : plugin d'IDE, non lancé) | **échec** | porte : « D Security Rating on New Code » ; 2 alertes bloquantes dans `src/main`, 1 avertissement dans `src/test` (B5) |
| Dépendances | CI `attachment-security` ; `attachment-image (build, Trivy)` | OK | 0 bloquant |
| Compat | CI `attachment-compat`, `attachment-compose-check` | OK | passes existantes seulement. Les passes T2 (`docs/ci/requests/attachment-t2.md`) n'existent pas : **SC-ATTACH-049, 050 et 051 restent `écrit`, non `vert`**, et tout ce que le contrat marque « à confirmer par le miroir CI » n'est pas confirmé |

## 3. Bloquants

### B1. Corps lu en entier en mémoire avant l'authentification (`PATCH`, `DELETE`)
`src/main/resources/application.yml:16` (rien ne désactive le filtre) ; `src/main/java/com/taskora/attachment/config/WebConfig.java:90` (la garde de méthode laisse passer `PATCH` et `DELETE`).

L'`OrderedFormContentFilter` de Boot est actif (bean `formContentFilter` constaté). Il précède la chaîne de sécurité et, pour `PATCH`/`DELETE` en `Content-Type: application/x-www-form-urlencoded`, lit tout le corps en `String` puis le découpe. Cela contredit A-ATT-20 point 2 (corps en dernier).

Reproductions sur `7b6e2ec`, hors dépôt :
- IT jetable, application réelle : `PATCH /api/attachments/9999` **sans jeton**, corps `a=%zz` → **500** au lieu du 401 Lexik (le corps a été décodé avant la sécurité).
- Même IT, jeton d'Alice, ce type de contenu, corps `{"name":"nouveau"}` → **400 « obligatoire »**, ligne inchangée : le filtre a consommé le corps. Symfony lit `getContent()` quel que soit le type et renomme. Divergence non listée.
- `FormContentFilter` seul, `-Xmx768m` (le tas du conteneur de 1 Gio), corps de 100 Mio de `a&` (sous les 105 Mo de nginx) → **`OutOfMemoryError: Java heap space`**. Avec `-XX:+ExitOnOutOfMemoryError`, une requête anonyme arrête le service.

Correction attendue (BackCodeur) : `spring.mvc.formcontent.filter.enabled: false`. Tests à ajouter (BackTesteur) : les deux premiers cas (401 sans jeton, 200 avec jeton) sur `PATCH`, et le 401 sur `DELETE`.

### B2. Miniatures WebP : deux fichiers de 105 Kio épuisent le tas
`src/main/java/com/taskora/attachment/adapter/out/image/WebpThumbnailGenerator.java:39` et `:85`.

Le sous-échantillonnage ne borne pas le décodage WebP : `webp-imageio` décode l'image entière puis réduit. Mesuré avec le générateur de HEAD, JDK 25, G1, WebP uni 7745 × 7745 (59,99 Mpx, sous la limite, **107 128 octets**), deux appels simultanés (ce que permet le sémaphore de 2) :

| `-Xmx` | Résultat |
|---|---|
| 768 Mio | 2 miniatures, pic de tas **654 Mio**, sans aucune charge applicative (ni Spring, ni Tika, ni SDK S3) |
| 640 Mio | `OutOfMemoryError`, JVM arrêtée (`ExitOnOutOfMemoryError`, code 3) |
| 560 Mio | idem |

En production, le tas est de 768 Mio et porte aussi l'application. Tout membre d'un tableau (donc tout inscrit) peut arrêter le service avec deux envois. Pour information, deux JPEG progressifs de même taille donnent 107 Mio de tas mais 513 Mio de RSS (mémoire native de libjpeg) : à inclure dans la mesure de SC-ATTACH-052.

Correction attendue : borner le décodage lui-même. Au choix : réduction par libwebp au décodage (options de mise à l'échelle), ou budget de pixels partagé entre les deux décodeurs (sémaphore pondéré par `w × h`, un seul grand décodage à la fois) avec un plafond propre au WebP calculé sur le tas ; au-dessus, pas de miniature. Test à ajouter : deux WebP de 60 Mpx simultanés dans une JVM à tas borné. La recette mémoire de BackAli doit inclure ce cas (WebP, pas seulement JPEG ou PNG).

### B3. Checker Framework : 8 erreurs de nullité, CI `attachment-quality` rouge
Relevé de la CI sur `7b6e2ec`, reproduit en local après `clean` :

| Fichier:ligne (`src/main/java/com/taskora/attachment/`) | Erreur |
|---|---|
| `adapter/in/web/MultipartFileReceiver.java:55` | `null` pour `notifier` de `MultipartStream` |
| `adapter/out/image/WebpThumbnailGenerator.java:117` | `null` pour l'`ImageObserver` de `drawImage` |
| `adapter/out/image/WebpThumbnailGenerator.java:140` | idem |
| `adapter/out/image/WebpThumbnailGenerator.java:161` (col. 20) | `null` pour les métadonnées de `ImageWriter.write` |
| `adapter/out/image/WebpThumbnailGenerator.java:161` (col. 46) | `null` pour les vignettes d'`IIOImage` |
| `adapter/out/image/WebpThumbnailGenerator.java:161` (col. 52) | `null` pour les métadonnées d'`IIOImage` |
| `adapter/out/persistence/AttachmentRowMapping.java:40` | `requireNonNull` sur une valeur `@Nullable LocalDateTime` |
| `adapter/out/persistence/JdbcAttachmentWrite.java:46` | `requireNonNull` sur une valeur `@Nullable Number` |

Correction attendue : lever chaque erreur par le code (test explicite du nul, surcharge sans `null`, liste vide) ou, pour les API du JDK et de Tomcat qui acceptent `null`, par un stub ou une suppression limitée à l'instruction et justifiée. Pas de suppression au niveau de la classe, pas de profil assoupli. Preuve locale : `clean` obligatoire.

### B4. Checkstyle : 2 violations
- `src/main/java/com/taskora/attachment/adapter/in/web/MultipartFileReceiver.java:250` : `VariableDeclarationUsageDistance` sur `key`. Correction : déclarer la variable au plus près de son usage (ou `final`).
- `src/main/java/com/taskora/attachment/domain/exception/ForbiddenOperationException.java:11` : `AvoidEscapedUnicodeCharacters`. Correction : écrire `’` en littéral UTF-8.

### B5. Porte Sonar rouge : note de sécurité D sur le nouveau code
Alertes `failure` du contrôle SonarQube Cloud de `7b6e2ec` :
- `src/main/java/com/taskora/attachment/adapter/out/image/WebpThumbnailGenerator.java:153`
- `src/main/java/com/taskora/attachment/adapter/in/web/MultipartFileReceiver.java:98`

Les deux lignes sont des `Files.createTempFile` dans le dossier temporaire partagé (vraisemblablement `java:S5443` ; le libellé n'est pas rendu par l'API GitHub). Avertissement non bloquant : `src/test/java/com/taskora/attachment/support/T2Tmp.java:19`.
Correction attendue : créer ces fichiers dans un sous-dossier propre au service, créé en `0700` sous `java.io.tmpdir` (cela sert aussi m4). Si BackAli juge l'alerte fausse, exclusion par règle **et** par fichier avec justification, comme `a1` à `a4`, décision écrite à l'appui.

## 4. Majeurs et mineurs

### Majeurs

**M1. Renommage avec un substitut isolé : 500 après validation de la transaction.**
`src/main/java/com/taskora/attachment/adapter/in/web/RenameDeleteAttachmentController.java:93` (Jackson accepte `\ud800`), `:61` (l'encodage de la réponse refuse, après le `UPDATE`).
Reproduit sur l'application réelle : `PATCH` `{"name":"a\ud800b"}` → `500 Erreur interne du serveur.`, et la base contient `a?b.pdf`. Le client voit un échec alors que l'écriture a eu lieu ; `json_decode` de PHP refuse ce corps (400 `JSON invalide.`).
Correction attendue : refuser en 400 `JSON invalide.` toute chaîne décodée contenant un substitut isolé, avant la règle de renommage. Test : statut, corps et ligne inchangée.

**M2. Nombre de parties multipart non borné.**
`src/main/java/com/taskora/attachment/adapter/in/web/MultipartFileReceiver.java:59-75`.
Chaque partie `file` crée puis supprime un fichier temporaire. Mesuré sur le parseur de HEAD (macOS, JDK 25) : 20 000 parties (1,2 Mio) en 3,6 s ; 200 000 parties (12,4 Mio) en **30 s**, soit plusieurs minutes pour un corps de 105 Mio. Quatre requêtes de ce type occupent les quatre places de DV-17 et ferment les téléversements à tous. PHP s'arrête à `max_file_uploads` (20) et `max_multipart_body_parts`.
Correction attendue : bornes de PHP sur le nombre de fichiers et de parties, le comportement au-delà étant celui de PHP (à figer par le miroir), et arrêt de la lecture dès la borne atteinte. Test : corps de 100 000 parties, réponse en temps borné et nombre borné de fichiers temporaires créés.

### Mineurs

- **m1. Plafond de 8 Mio du corps de `PATCH`** : `RenameDeleteAttachmentController.java:24` et `:90`. Un JSON valide de plus de 8 Mio répond 400 `JSON invalide.` ; Symfony n'a que `post_max_size`. La borne est saine mais absente du contrat et des DV. BackAli : la lister.
- **m2. `server.tomcat.connection-timeout: 300s` est global** : `application.yml:39`. Il vaut aussi pour la ligne de requête, les en-têtes et le keep-alive, routes de T1 comprises ; avec `max-swallow-size: 130MB` (`:41`), un corps refusé, même en 401, est absorbé jusqu'à 130 Mo au rythme du client. nginx met les corps en tampon, ce qui limite l'exposition. Correction : délai de 60 s, `connectionUploadTimeout` de 300 s avec `disableUploadTimeout=false` ; corriger aussi le commentaire de `:38` (« même délai que le serveur de référence »). `continueResponseTiming=onRead` : conforme.
- **m3. La place de téléversement est prise avant l'identifiant et l'accès** : `UploadConcurrencyFilter.java:56`. Places saturées, un non-membre ou un identifiant invalide attend jusqu'à 120 s et reçoit 503 au lieu de 404, contrairement à l'ordre de `x-tranches.T2.rules`. Correction : prendre la place juste avant la lecture du corps, ou préciser DV-17.
- **m4. Fichiers temporaires orphelins après un arrêt brutal.** Tous les chemins applicatifs les suppriment (`finally`, `close`), mais après un OOM ou un `SIGKILL`, les `taskora-upload-*.part` restent sur le volume persistant `attachment_tmp`, et le garde de démarrage exige de l'espace libre sur ce volume. Correction : vider le sous-dossier du service (B5) au démarrage.
- **m5. Attente d'un décodeur sans délai** : `WebpThumbnailGenerator.java:44`. `acquire()` bloque, en tenant une place de téléversement, tant que deux décodages lents occupent le sémaphore. Correction : `tryAcquire` borné, sinon pas de miniature.
- **m6. Erreur du disque temporaire à la fermeture traitée en 400** : `MultipartFileReceiver.java:105` et `:76`. Seules les erreurs de `write` deviennent `TemporaryFileException` ; une `IOException` de `close()` tombe dans « fichier manquant » au lieu de 500. Correction : l'envelopper aussi.
- **m7. Nom client en UTF-8 invalide** (par lecture, non joué) : `MultipartFileReceiver.java:56` décode les en-têtes en UTF-8, les octets invalides deviennent U+FFFD et le fichier est accepté. PHP garde les octets. Ajouter le cas au corpus de SC-ATTACH-049, puis corriger ou lister.
- **m8. Suppression : filtre de clés plus strict que le contrat** : `DeleteAttachmentService.java:113`. Le contrat exclut `NULL`, `''`, `'0'` ; le code exclut toute clé hors `KeyPattern`, sans journal. Le choix est prudent : le lister (BackAli) et journaliser le nombre de clés écartées.
- **m9. Chargement natif de `webp-imageio`** : scope `runtime`, extraction dans `java.io.tmpdir`, absence rattrapée (`LinkageError` → pas de miniature) : conforme. Le JDK 25 avertit toutefois que `System::load` sera bloqué dans une version future. Correction : `--enable-native-access=ALL-UNNAMED` dans les options de la JVM.
- **m10. Couverture des cas de cette revue** : aucun test ne porte sur le type `x-www-form-urlencoded`, le substitut isolé, le grand nombre de parties ni le WebP de 60 Mpx. Ajouts seuls (BackTesteur), avec B1, B2, M1 et M2.

### Points ciblés conformes

- Stockage, détection et miniature hors transaction (lecture des services et règle de bytecode) ; suppression des objets après validation.
- `POST` de pièce jointe : le corps est fourni en `Supplier`, lu après l'accès. `PATCH` en JSON : lu après l'accès et la garde.
- Parseur multipart : écriture en flux sur disque, 100 Mio par fichier et 105 Mio par requête aussi en `chunked`, en-têtes de partie bornés à 64 Kio, `php_ap_basename` sur `/` et `\`, NUL retiré par `StorageKeyFactory`, corps interrompu → 400 et fichier supprimé. Seule réserve : M2.
- Fichiers temporaires supprimés sur succès, refus, panne et coupure ; sémaphore rendu en `finally`.
- Journaux ajoutés : classe d'exception ou nombre seulement ; ni nom, ni clé, ni URL signée.
- SQL paramétré ; colonnes du §4.4 seulement (lecture de `JdbcCardManageQuery`, `JdbcAttachmentListQuery`, `JdbcAttachmentWrite`, `JdbcActivityWriter`) ; outbox sans nom ni clé.
- Refus des 60 Mpx sur l'en-tête puis sur les dimensions du décodeur. Le sous-échantillonnage est posé ; son insuffisance en WebP est B2.
- `chmod 0644` du pilote local après la copie : conforme à SC-ATTACH-051.
- `AttachmentJson` en options 15 : ses seuls appelants sont les trois contrôleurs de T2 ; aucun effet sur T1.
- 405 avant l'authentification, sans `Allow` ; DV-12, DV-15, DV-16, DV-18 conformes au contrat.

## 5. Intégrité des tests : conforme

| Contrôle | Résultat |
|---|---|
| `git diff 7b6e2ec..HEAD -- services/attachment-service/src/test` | vide |
| `git diff origin/main --diff-filter=MD --name-only -- services/attachment-service/src/test` | vide : aucun test de `main` modifié ni supprimé |
| `edeff1b..dd2fc7b` sur `src/test` | ajouts seulement |
| `704d435` | aucun fichier de `src/test` |
| `@Disabled`, `assume*`, `@EnabledIf*`, `@DisabledIf*`, `NOSONAR`, `CHECKSTYLE:OFF`, `@SuppressWarnings` dans les lignes ajoutées | aucun |
| POM parent, profils, seuils, exclusions | inchangés ; seul ajout au POM du service : la dépendance `webp-imageio` en `runtime` |

`7b6e2ec`, point par point :

| Point | Changement | Jugement |
|---|---|---|
| 1. Encodage des attendus (405, refus de renommage) | attendu Doctrine (`\"`) remplacé par les octets `json_encode(…, 15)` (`"`, `\/`) | alignement sur le contrat, égalité d'octets conservée ; le message de l'oracle reste vérifié en plus |
| 2. Renommages enchaînés | une ligne neuve par cas | équivalent : mêmes entrées, mêmes noms attendus. L'ancien montage héritait de l'extension du cas précédent |
| 3. Oracle du PNG tronqué | `.bin` remplacé par `.png` / `image/png` / `image: false` lus dans `t0-store-local.json` ; `image: true` sur la pièce jointe | correction fondée (`Attachment::isImage` lit l'extension de la clé) et **plus forte** : deux routes, nom, type, ligne, octets stockés, JSON complet, absence de miniature |
| 4. État partagé | activités comparées avant/après ; objets comparés par différence d'ensembles | **plus fort** : toute activité est refusée et non plus le seul type `attachment_removed` ; l'objet ajouté doit être exactement celui de l'URL |
| 5. ArchUnit réécrite | règle vide sur les `lambda$*` remplacée par une analyse du bytecode ; `WriteTransactions` exigé | **plus forte** : huit contre-exemples permanents et un témoin, appelants de `inTransaction` et implémentations de l'unité de travail fermés, voies Spring/Jakarta interdites |
| 6. OpenRewrite | variable inline, `"''".equals(…)` | neutre, assertions identiques |

Aucune assertion retirée sans équivalent ou plus fort.

## 6. Pour la boucle 2

1. BackTesteur : tests rouges de B1, B2, M1, M2 (ajouts seulement).
2. BackCodeur : B1 à B5, M1, M2 ; mineurs au choix, m4 allant avec B5.
3. BackAli : m1, m3 et m8 (contrat ou DV) ; cas WebP dans la recette mémoire.
4. Manuel : passes T2 d'`attachment-compat`, sans lesquelles SC-ATTACH-049 à 051 ne peuvent pas passer `vert`.

---

# Boucle 2

Date : 2026-12-16. Branche `feat/attachment-t2`, HEAD relu `01e0881` (PR 61). Relecteur : BackReviewer.
Périmètre : `a358b94`, `7f9a2f4`, `34161fe`, `f1412ea`, `e8d93d0` (tests), `01e0881`.

## 1. Verdict : REFUSÉ

1 bloquant (B6, nouveau : déni de service reproduit par deux PNG de 467 Ko), 0 majeur, 4 mineurs. B1 à B5, M1 et M2 sont levés. Intégrité des tests conforme (§5). B6 était déjà présent en `7b6e2ec` ; la boucle 1 ne l'avait pas vu.

## 2. Contrôles outillés

| Contrôle | Commande ou job | Statut | Problèmes |
|---|---|---|---|
| Formatage et style | local, JDK 25, copie de HEAD hors dépôt : `./mvnw -o -B -pl attachment-service -Pquality spotless:check checkstyle:check` ; CI `attachment-quality` | OK | 0 |
| Nullité et typage | local : `-Pquality clean verify -DskipTests -DskipITs` ; CI `attachment-quality` | OK | 0. Seule suppression ajoutée : `nullness:argument` sur une méthode d'une instruction, justifiée (`WebpThumbnailGenerator.java:246`) |
| OpenRewrite | local : `-Pquality rewrite:dryRun` sur HEAD tel quel ; CI `attachment-quality` | OK | aucun changement proposé |
| Analyse statique | CI `attachment-sonar` + SonarCloud Code Analysis, run 49757796600 | OK | porte verte (SonarLint : plugin d'IDE, non lancé) |
| Tests et couverture | CI `attachment-build (verify)`, run 49757796600, `01e0881` | OK | 1 961 unitaires et 806 IT, 0 échec, 0 erreur, 0 ignoré ; « All coverage checks have been met » |
| Dépendances | CI `attachment-security`, `attachment-image (build, Trivy)` | OK | 0 bloquant |
| Compat | CI `attachment-compat`, `attachment-compose-check` | OK | passes existantes ; la réserve de la boucle 1 sur SC-ATTACH-049 à 051 (passes T2) demeure |

## 3. Bloquants

### B6. Miniatures PNG : le tas dépend de la largeur d'une ligne, qui n'est pas bornée
`services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/image/WebpThumbnailGenerator.java:101-108`.

Le contrôle porte sur `largeur × hauteur` ; le sous-échantillonnage réduit la destination, mais `PNGImageReader` alloue ses tampons de ligne **à la largeur source entière** (ligne courante, ligne précédente, raster de ligne). IHDR accepte une largeur de 2^31 - 1. Un PNG RGBA 16 bits uni, très large et de quelques lignes, passe `ImageHeaderProbe`, `ThumbnailRule` (plan 640 × 1) et le contrôle des 60 Mpx.

Mesuré avec les classes de `01e0881` compilées hors dépôt, JDK 25, G1, `-XX:+ExitOnOutOfMemoryError`, `WebpThumbnailGenerator.generate` seul, sans Spring, Tika ni SDK S3 :

| Fichier | Appels simultanés | `-Xmx` | Résultat |
|---|---|---|---|
| 7745 × 7745, 467 Ko (témoin : 60 Mpx carrés) | 2 | 768 Mio | 2 miniatures, pic de tas 65 Mio |
| 30 000 000 × 2, 467 Ko | 1 | 768 Mio | miniature, pic de tas **692 Mio** |
| 30 000 000 × 2 | **1** | 640 Mio | **`OutOfMemoryError`, JVM arrêtée (code 3)** |
| 20 000 000 × 3, 467 Ko | 1 | 768 Mio | miniature, pic de tas 464 Mio |
| 20 000 000 × 3 | **2** | **768 Mio** | **`OutOfMemoryError`, JVM arrêtée (code 3)**, 3 essais sur 3 |

768 Mio est le tas du conteneur (75 % de 1 Gio), et il porte aussi l'application. Même effet et même portée que B2 : tout membre d'un tableau arrête le service avec un ou deux envois de moins de 500 Ko.

Correction attendue (BackCodeur) : borner la largeur (au plus simple `max(largeur, hauteur) <= 65 535`, la limite de JPEG et de GIF), ou le coût d'une ligne (`largeur × octets par pixel`), sur les dimensions du décodeur et **avant** `reader.read` ; au-delà, pas de miniature, ajout réussi. Étendre DV-21 (BackAli). Test à ajouter (BackTesteur, ajout seul) : PNG RGBA 16 bits de 20 000 000 × 3, 201 et `thumbUrl` nul, avec un témoin large sous la borne qui garde sa miniature ; ajouter le cas à la recette mémoire de SC-ATTACH-052.

## 4. Suivi de la boucle 1

| Point | État | Preuve |
|---|---|---|
| B1 corps urlencodé avant la sécurité | corrigé (`application.yml:16-21`) | mutation (filtre réactivé) : `urlencodedPatchWithoutToken`, `urlencodedDeleteWithoutToken`, `noBodyReadBeforeAuthentication` (2), `urlencodedPatchWithTokenIsReadAsJson`, `urlencodedPatchWithTokenAndFormBody` (2) rouges |
| B2 WebP de 60 Mpx | corrigé pour WebP, JPEG progressifs et à balayages séparés (DV-21) ; la même classe de défaut reste ouverte en PNG (B6) | mutation (seuils retirés) : 4 tests « over » de `ThumbnailDecodeBudgetIT` rouges, témoins verts. Mesure : deux WebP de 4096 × 3072 et 31 Mio en parallèle, `-Xmx768m`, pic de tas 169 Mio |
| B3 Checker Framework | corrigé | local et CI verts |
| B4 Checkstyle | corrigé | local et CI verts |
| B5 porte Sonar | corrigé (dossier propre `0700`, fichiers `0600`) | SonarCloud vert |
| M1 substitut isolé | corrigé | mutation (contrôle neutralisé) : `loneSurrogateIsInvalidJson` rouge sur les valeurs, le tableau et la clé en double (les deux cas en nom de clé restent verts : déjà refusés sans le contrôle) |
| M2 parties non bornées | corrigé (5 000 parties, 20 fichiers) | mutation (deux bornes levées) : `hundredThousandParts` et `fileAfterTwentyOtherFiles` rouges |
| m1 | documenté, DV-19 | `AttachmentT2ReviewIT`, borne et borne + 1 |
| m2 | corrigé (60 s, `connectionUploadTimeout` 300 s) | lecture |
| m3 | corrigé (`UploadSlots`), DV-17 précisée, course documentée en A-ATT-22 | mutation (place prise avant l'accès) : `nonMemberDoesNotWait` et `unknownCardDoesNotWait` rouges à 20 s ; `invalidIdentifierDoesNotWait` garde l'ordre identifiant puis place |
| m4 | corrigé (purge au démarrage) | `TemporaryFilePurgeTest` ; réserves en n2 |
| m5 | corrigé (`tryAcquire` de 30 s) | lecture |
| m6 | corrigé (`close` enveloppé) | lecture |
| m7 | reporté au miroir SC-ATTACH-049, décision de BackAli | A-ATT-22 |
| m8 | corrigé et documenté, DV-20 | `malformedKeysAreLeftInPlace` |
| m9 | corrigé (`--enable-native-access=ALL-UNNAMED`) | `Dockerfile:47` |
| m10 | fait | `e8d93d0`, 5 fichiers ajoutés |

Les mutations ont été jouées en une passe sur une copie de `01e0881` hors dépôt, sous le verrou Docker (44 IT ; mutants indépendants, un par point).

### Majeurs

Aucun.

### Mineurs (nouveaux)

- **n1. Au-delà de 5 000 parties, 400 même si un `file` valide précède** : `MultipartFileReceiver.java:55-57`. PHP cesse d'analyser et garde ce qui a été lu. Écart absent des DV : à figer par le miroir ou à lister (BackAli).
- **n2. Portée de la purge** : `TemporaryFiles.java:35` et `config/PropertiesConfig.java:24`. Après un OOM, le redémarrage est immédiat et les orphelins ont moins d'une heure : ils restent jusqu'à un démarrage ultérieur. La garde d'espace libre s'exécute en outre avant la purge : un volume rempli d'orphelins bloque le démarrage qui les aurait supprimés. Purge périodique, ou purge avant la garde.
- **n3. Nom du dossier temporaire et permissions dupliqués** : `WebpThumbnailGenerator.java:253-263` et `TemporaryFiles.java:20,26-37`. Un renommage d'un côté sortirait les miniatures de la purge sans faire échouer la compilation.
- **n4. Ordre de travail en retard sur DV-21** : `docs/specs/phase-4-attachment-workorder-t2.md:154` ne cite pas les JPEG à balayages séparés (le contrat et A-ATT-22 les citent). À reprendre avec l'extension de B6.

### Nouveau code relu, conforme

- `UploadSlots` : rien n'est pris avant `take`, libération unique à la fermeture, interruption traitée en 503, fichier temporaire supprimé avant de rendre la place. Aucune transaction ni connexion tenue pendant l'attente.
- Lecture des marqueurs JPEG : boucles bornées par la fin du flux, segment borné à 65 533 octets, longueur < 2 ou segment tronqué refusés, `SOF` dupliqué ou incohérent refusé, tout doute vaut « non séquentiel ». Au-dessus du seuil seulement.
- WebP : taille du fichier contrôlée avant `setInput`, pixels avant `read`.
- PNG : longueurs de bloc mensongères (`PLTE`, `tRNS`, `iCCP` annoncés à 2 Gio) refusées par le lecteur sans allocation notable. Seule réserve : B6.
- `TemporaryFiles` : purge limitée aux deux préfixes, sans suivre de lien, journal en nombre seul.

## 5. Intégrité des tests : conforme

| Contrôle | Résultat |
|---|---|
| `git diff e8d93d0..HEAD -- services/attachment-service/src/test` | vide |
| `git diff 7b6e2ec..e8d93d0 --diff-filter=MD --name-only -- services/attachment-service/src/test` | vide : 5 fichiers ajoutés, aucun modifié |
| `git diff origin/main --diff-filter=MD --name-only -- services/attachment-service/src/test` | vide |
| `a358b94`, `7f9a2f4`, `34161fe`, `f1412ea`, `01e0881` | aucun fichier de `src/test` |
| `@Disabled`, `assume*`, `@EnabledIf*`, `@DisabledIf*`, exclusions, seuils, `NOSONAR` | aucun ; POM inchangé depuis `7b6e2ec` |
| Code de production conditionné aux tests | aucun |

## 6. Pour la boucle 3

1. BackTesteur : test rouge de B6 (ajout seul).
2. BackCodeur : borne de B6.
3. BackAli : extension de DV-21 ; n1 à n4 au choix, non bloquants.

---

# Boucle 3

Date : 2026-12-16. Branche `feat/attachment-t2`, HEAD relu `19a85e9` (PR 61). Relecteur : BackReviewer.
Périmètre : `3c1d598` (docs), `a717697` (test ajouté), `19a85e9` (correctif).

## 1. Verdict : ACCEPTÉ

0 bloquant, 0 majeur. B6 est levé, n3 et n4 sont traités, n2 est traité par l'une des deux corrections proposées. Intégrité des tests conforme (§5). Mineurs restants au §4.

## 2. Contrôles outillés

Le démon Docker local ne répondait pas : aucun contrôle sous Docker n'a été lancé localement. Les IT, Sonar, les dépendances et l'image viennent de la CI sur le même SHA.

| Contrôle | Commande ou job | Statut | Problèmes |
|---|---|---|---|
| Formatage | local, JDK 25.0.2, archive de `19a85e9` hors dépôt : `./mvnw -o -B -ntp -pl attachment-service -am -Pquality spotless:check` ; CI `attachment-quality` | OK | 0 |
| Style | local : `-Pquality checkstyle:check` ; CI `attachment-quality` | OK | 0 |
| Nullité et typage | local : `-Pquality clean verify -DskipTests -DskipITs` ; CI `attachment-quality` | OK | 0 |
| OpenRewrite | local : `-Pquality rewrite:dryRun` ; CI `attachment-quality` | OK | aucun changement proposé |
| Analyse statique | CI `attachment-sonar`, run 49769127620 | OK | porte verte (SonarLint : plugin d'IDE, non lancé) |
| Tests et couverture | CI `attachment-build (verify)`, run 49769127620 | OK | 1 961 unitaires et 811 IT, 0 échec, 0 erreur, 0 ignoré (dont `ThumbnailSideLimitIT`, 5/5) ; « All coverage checks have been met » |
| Dépendances | CI `attachment-security`, `attachment-image (build, Trivy)` | OK | 0 bloquant |
| Compat | CI `attachment-compat`, `attachment-compose-check` | OK | passes existantes ; la réserve de la boucle 1 sur SC-ATTACH-049 à 051 (passes T2) demeure |

## 3. Bloquants et majeurs

Aucun.

### B6 : levé

`services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/image/WebpThumbnailGenerator.java:101-105`. `max(largeur, hauteur) > 65 535` est refusé juste après `getWidth`/`getHeight` (dimensions du décodeur), sans condition de format, avant le contrôle des pixels, `getDefaultReadParam` et `reader.read` (l. 115). C'est le seul chemin de décodage ImageIO du service. Avant la borne, seuls les en-têtes sont lus (WebP : fichier entier, déjà borné à 32 Mio l. 97). Le plan de miniature, issu de la sonde, est borné à 640 pixels et n'est utilisé qu'après `decode`.

Mesuré avec les classes de `19a85e9` compilées hors dépôt, JDK 25, G1, `-Xmx768m -XX:+ExitOnOutOfMemoryError`, `WebpThumbnailGenerator.generate` seul, une JVM par ligne :

| Fichier | Appels simultanés | Résultat | Alloué par appel | Pic de tas |
|---|---|---|---|---|
| PNG RGBA 16 bits 20 000 000 × 3 (OOM en boucle 2) | 2 | pas de miniature | < 1 Mio | 5 Mio |
| PNG RGBA 16 bits 30 000 000 × 2 (OOM en boucle 2) | 1 | pas de miniature | < 1 Mio | 4 Mio |
| PNG RGBA 16 bits 3 × 20 000 000 | 2 | pas de miniature | < 1 Mio | 5 Mio |
| PNG RGBA 16 bits 65 536 × 2 | 1 | pas de miniature | < 1 Mio | 4 Mio |
| PNG RGBA 16 bits 65 535 × 915 (borne, 60 Mpx) | 2 | 2 miniatures | ≤ 4 Mio | 15 Mio |
| PNG RGBA 16 bits 915 × 65 535 | 2 | 2 miniatures | ≤ 3 Mio | 9 Mio |
| JPEG gris séquentiel 65 500 × 915 (limite de libjpeg) | 2 | 2 miniatures | ≤ 3 Mio | 9 Mio |
| GIF 65 535 × 915 | 2 | 2 miniatures | ≤ 3 Mio | 9 Mio |

Le WebP ne peut pas approcher la borne en une image VP8/VP8L (16 383 pixels de côté) et garde son budget propre de 12 582 912 pixels. DV-21 est étendue dans le contrat, A-ATT-22 et l'ordre de travail (`3c1d598`).

## 4. Mineurs

Suivi de la boucle 2 :

- **n1** : ouvert, laissé à BackAli (400 au-delà de 5 000 parties, à figer par le miroir ou à lister en DV).
- **n2** : traité pour la purge avant la garde d'espace libre (`config/PropertiesConfig.java:26`). Reste, non bloquant : des orphelins de moins d'une heure (redémarrage juste après un OOM) ne sont pas purgés et peuvent encore faire échouer la garde ; il n'y a pas de purge périodique.
- **n3** : levé. `domain/model/TemporaryFileLayout.java` porte dossier, préfixes et permissions ; `TemporaryFiles`, `MultipartFileReceiver` et `WebpThumbnailGenerator` l'utilisent, valeurs identiques aux précédentes, aucun littéral dupliqué. Classe pure, sans dépendance vers Spring ou un adapter.
- **n4** : levé (`docs/specs/phase-4-attachment-workorder-t2.md:154`).

Nouveaux :

- **n5. Effet de bord dans un bean de configuration partagé** : `config/PropertiesConfig.java:26`. `PropertiesConfig` est importée par `VerifyContext.java:21` et `StorageCheckContext.java:10` : les commandes de vérification (annoncée en lecture seule pour les données) et de contrôle du stockage suppriment désormais elles aussi les fichiers temporaires de plus d'une heure. Sans risque pour les données (deux préfixes, dossier propre, sans suivi de lien). La purge est en outre appelée deux fois au démarrage du serveur (`config/WebConfig.java:145`), via une méthode statique d'un contrôleur. À déplacer dans la configuration web seule, avant la garde, à l'occasion.
- **n6. Attribution de commit** : `19a85e9` porte `Co-Authored-By: Claude Sonnet 5.5`, la règle commune demande `Claude Opus 5.5`. Signalé, sans effet sur le verdict.

## 5. Intégrité des tests : conforme

| Contrôle | Résultat |
|---|---|
| `git diff a717697..HEAD -- services/attachment-service/src/test` | vide |
| `git diff e8d93d0..a717697 --diff-filter=MD --name-only -- services/attachment-service/src/test` | vide : un fichier ajouté (`ThumbnailSideLimitIT`), aucun modifié |
| `git diff origin/main --diff-filter=MD --name-only -- services/attachment-service/src/test` (`origin/main` = `edeff1b`) | vide |
| `@Disabled`, skip, exclusions, seuils | aucun ; aucun POM touché depuis la boucle 2 ; 0 test ignoré en CI |
| Code de production conditionné aux tests | aucun |

## Recette (BackAli, 16/12/2026)
Code recetté : `19a85e9` (dernier commit de code). Commits des tests : `dd2fc7b` (tests de T2), `7b6e2ec` (6 défauts de tests signalés par BackCodeur, vérifiés point par point par BackTesteur et jugés sans affaiblissement par la revue de la boucle 1), `e8d93d0` et `a717697` (ajouts seuls). **Référence d'intégrité : `a717697`.**

| Contrôle | Résultat |
|---|---|
| `git diff a717697..HEAD -- services/attachment-service/src/test` | vide |
| `git diff origin/main --diff-filter=MD --name-only -- services/attachment-service/src/test` | vide : aucun test de main modifié ni supprimé |
| Revue | boucle 3 ACCEPTÉE, 0 bloquant, 0 majeur |
| CI de la PR #61 | verte sur la tête de branche (19 réussis, 9 ignorés hors zone) ; code vérifié par le run 49769127620 : 1 961 tests unitaires, 811 IT, 0 échec, 0 ignoré, couverture et porte Sonar tenues |
| Scénarios | chacun a au moins un test dont le titre commence par son identifiant : 001 à 005, 011 à 014, 016, 017, 028, 032, 044 à 052 |

**État des scénarios** : `vert` pour 001, 002, 003, 004, 005, 011, 012, 013, 014, 016, 017 (volet T2), 028 (volet T2), 032 (volet T2), 044 à 048. **049, 050 et 051 sont `écrits` mais pas `verts`** : les passes T2 d'`attachment-compat` restent à créer (Manuel, `docs/ci/requests/attachment-t2.md`). **052 est vert en IT, sans la mesure de pile** : la mesure mémoire sur pile jetable n'a pas pu être faite, car le démon Docker local ne répond plus depuis environ 12:25 (`docker version` muet). Les mesures hors conteneur (BackCodeur, BackReviewer) donnent un tas de 35 à 36 Mio et un RSS de 139 à 141 Mio pour deux JPEG baseline de 60 Mpx décodés en même temps, et un tas ≤ 15 Mio aux bornes. Le pic sous `mem_limit` 1 Gio, avec 4 envois de 100 Mio, reste à mesurer.

**Mineurs restants** : n1 → DV-22 (contrat) ; n2, dont il reste une partie (orphelins de moins d'une heure après un OOM) ; n5 (purge appelée aussi par les commandes `verify` et `storage-check`, et deux fois au démarrage) ; m7 (nom en UTF-8 invalide), à trancher après le miroir. Aucun ne bloque. Deux commits (`19a85e9`, `833a7af`) portent la ligne `Co-Authored-By: Claude Sonnet 5.5` au lieu de celle du brief ; l'historique n'a pas été réécrit.

**Verdict de recette** : T2 est **prête pour la validation de Paul** (intégrité, fusion). Les portes suivantes restent ouvertes : les passes compat T2, la mesure mémoire, les décisions DV-17 à DV-22, puis la bascule (T1 basculée et stable 48 h, répétition de T2, accord de l'utilisateur).

