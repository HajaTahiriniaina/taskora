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
