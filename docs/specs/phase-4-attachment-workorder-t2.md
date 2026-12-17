# Ordre de travail — Phase 4, tranche T2 d'attachment-service (pièces jointes et téléversements)

```
Fonctionnalité : attachment-service, tranche T2 (GET|POST /api/cards/{id}/attachments, PATCH|DELETE /api/attachments/{id}, POST /api/uploads ; miniatures ; historique dans taskora.activity)
Spec : docs/specs/attachments.md (SC-ATTACH-001 à 005, 011 à 014, 016, 017), présent document (SC-ATTACH-044 à 052), T0 (SC-ATTACH-018 à 033), T1 (SC-ATTACH-034 à 043)
Architecture : attachment-migration.md §1–§8 (AF1–AF31, R-ATT1–R-ATT10, §6 ligne T2, §7.1, §8.2 ligne T2) ; backend-hexagonal.md §11 (A-ATT-1 à A-ATT-18, nouvelles A-ATT-19 à A-ATT-22)
Contrat : docs/contracts/openapi/attachment-service.yaml (x-tranches.T2 publiée le 16/12/2026 : listCardAttachments, uploadCardAttachment, renameAttachment, deleteAttachment, uploadRichTextFile ; DV-15 à DV-18)
Décisions : D-ATT-3 = a, D-ATT-6 = b, D-ATT-7 = a (renommage : correction des noms contenant « / » ; sinon parité, troncature 255), D-ATT-9 = a, D-ATT-12 = a, Q-T0-1 = b
Service(s) : attachment-service ; Symfony, board, nginx, compose : aucun changement (routage T2 déjà sur main, ATTACHMENT_T2_UPSTREAM=api:80)
Branche : feat/attachment-t2 depuis main (edeff1b) ; push après chaque commit ; PR ouverte au commit des tests ; pas de fusion (Paul)
0. BackAli      — §2 : contrat T2 détaillé, ADR A-ATT-19 à 22, demande CI (docs/ci/requests/attachment-t2.md)
1. BackTesteur  — §3 : tests rouges (commit « test(attachment): tranche T2 »)
2. BackCodeur   — §4 : vert sans toucher aux tests (commit « feat(attachment): tranche T2 »)
3. BackReviewer — §5 : docs/reviews/2026-12-16-attachment-t2.md ; boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli      — §6 : recette, mesure mémoire sur pile jetable sous le verrou ; puis Paul (intégrité, fusion)
```
Auteur : BackAli, 16/12/2026. Modèle : [ordre de travail T1](phase-4-attachment-workorder-t1.md). Le découpage des classes de test (§3.1) est une proposition : chaque scénario garde au moins un test dont le `@DisplayName` commence par son identifiant.

## 1. Bilan et règles
- **Acquis de T0/T1** (réutiliser, ne pas dupliquer) : `StorageKeyFactory`, `DetectedContent`, `ImageHeaderProbe`, `MimeRefinement` (Q-T0-1 = b), `RenameRule` (parité), `AttachmentView`, `AttachmentNaming`, `PhpJsonEncoder` (Doctrine), `LegacyClock`, `JdbcAttachmentAccessQuery` (A-ATT-6), `AuthenticatedUserResolver` et filtre Lexik, `ObjectStoragePort` (`put`, `deleteMany`), `UnitOfWorkPort`, `AttachmentJson` (options 15), erreurs JSON (`ApiErrorAdvice`), garde de méthode (`ContentMethodGateFilter`, modèle du 405).
- **Interdits** (brief commun) : aucun test existant modifié, supprimé ou affaibli (ajouts seulement ; si un test de T0/T1 devient faux par construction, s'arrêter et le signaler à BackAli avec fichier, méthode, motif) ; ni `.env` ni secret ; aucune action sur la pile `taskora` ; verrou Docker `/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock` pour toute construction d'image, build Maven avec Testcontainers lourd ou pile jetable (`-p taskora-att-t2-<usage>`, `down -v` à la fin) ; ne touchez ni `frontend/**`, ni `docker-compose*.yml`, ni `.github/**`, ni `docs/specs/decisions.md`, ni `traceability.md`.
- **Propriété** : `services/attachment-service/src/test/**` et squelettes de signatures nouvelles → BackTesteur ; `src/main/**`, `pom.xml` (ajouts) → BackCodeur ; `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/attachment-t2.md`, présent fichier → BackAli ; `docs/reviews/2026-12-16-attachment-t2*.md` → BackReviewer, BackAli (recette).

## 2. Étape 0 — BackAli (fait le 16/12/2026)
1. Contrat T2 publié (comportements lus dans le code de Symfony de `main`, `AttachmentController`, `UploadController`, `Uploads`, `ApiController`, `Presenter`, `ActivityLogger` ; ce qui dépend du moteur PHP est marqué « à confirmer par le miroir CI » et figé par SC-ATTACH-049).
2. ADR A-ATT-19 (cas d'utilisation, ports, transactions), A-ATT-20 (multipart, limites, ordre des contrôles), A-ATT-21 (miniatures : décodage sous-échantillonné, orientation, encodeur WebP `com.github.usefulness:webp-imageio` 0.11.0), A-ATT-22 (divergences DV-15 à DV-18).
3. Demande CI : `docs/ci/requests/attachment-t2.md` (passes T2 d'`attachment-compat`).
4. Pas de miroir exploratoire préalable (choix assumé : le miroir CI de T1 tourne déjà sur la même pile ; SC-ATTACH-049 compare les deux amonts **sans** valeur figée côté test pour ce qui dépend de PHP). Un écart révélé par SC-ATTACH-049 est traité comme un défaut de code ou remonté à BackAli, jamais par affaiblissement du test.

## 3. Scénarios de T2 et tests (BackTesteur)

### 3.0 Surcharges des scénarios d'attachments.md (contrat T2 = référence)
- **SC-ATTACH-001** : 201, `name` = nom envoyé, `mime` = type détecté (Tika affiné, A-ATT-16), `ext`, `url` = `/uploads/AAAA/MM/<32 hex>/Rapport-final.pdf` (mois de Paris), `uploader` = appelant, `createdAt` ATOM Paris ; objet présent (émulateur S3 **et** local) avec `Content-Type` = type détecté, `Cache-Control: public, max-age=31536000, immutable`, `ServerSideEncryption: AES256` (S3) ; ligne `attachment` ; activité `attachment {"name":…}` ; `attachmentCount` (SELECT COUNT) + 1.
- **SC-ATTACH-002** (AF16, parité) : 100 Mio exactement → 201 ; 100 Mio + 1 → **400 `Fichier manquant ou trop volumineux (100 Mo max).`** (pas `« nom » dépasse 100 Mo.`, inatteignable par HTTP) ; 0 octet → 201 (`size` 0, `image` false) ; `file` absent, champ texte au lieu d'un fichier, `filename=""` → 400 même message ; corps interrompu → aucune ligne, aucun objet ; refus → **aucun** objet écrit, aucune ligne.
- **SC-ATTACH-003** : en T2, volet écriture : HTML nommé `photo.png` → clé `.bin`, `image` false ; `logo.svg` → `.svg`, `image` false ; vrai JPEG `image.jpeg.exe` → `.jpg`, `image` true ; vrai PDF → `.pdf` ; la diffusion de ces clés est déjà couverte en T1.
- **SC-ATTACH-004** : `POST /api/uploads` → 201 `{url,name,mime,size,image}` (octets JSON options 15) ; aucun contrôle de tableau (E6) ; sans jeton → 401 Lexik ; **aucune** ligne `attachment`, aucune activité, **aucune** miniature.
- **SC-ATTACH-005** : JPEG 4000×3000 orientation EXIF 6 → `thumbUrl` non nul, WebP **480×640** ; PNG 300×200 < 200 000 octets → `thumbUrl` null ; PNG 700×10 → miniature 640×9 ; image ≤ 640 px mais ≥ 200 000 octets → miniature (même taille) ; 80 Mpx (en-tête seul suffit) → null, 201, aucun décodage ; image corrompue après l'en-tête → null, 201 ; panne du stockage à l'écriture de la miniature → null, 201. Dimensions = `max(1, round(côté × min(1, 640 / max(w, h))))` après orientation (3, 6, 8 seulement, JPEG seulement). Octets libres (D-ATT-9 = a) ; le fichier doit être un WebP valide (en-tête `RIFF….WEBPVP8`).
- **SC-ATTACH-011** : parité de `RenameRule` (troncature 255, extension perdue comprise) **plus** DV-15 (voir SC-ATTACH-047).
- **SC-ATTACH-012** (D-ATT-6 = b, DV-16) : Carla, membre ni auteur ni gestionnaire → **403** `{"error":"Seul l\u2019auteur de la pi\u00e8ce jointe ou un administrateur du tableau peut la modifier."}` (message inchangé) pour `PATCH` et `DELETE` ; auteur, `owner`, `admin` → 200 / 204 ; `uploader_id` nul → gestionnaires seulement ; pièce jointe d'un tableau dont l'appelant n'est pas membre → **404** `Ressource introuvable.` (U8-a, pas 403) ; le 403 vient **avant** la lecture du corps (`PATCH` avec JSON invalide par Carla → 403).
- **SC-ATTACH-013** : 204 sans corps ; transaction : activité `attachment_removed {"name":…}` + `DELETE` ; couverture remise à `NULL` par la clé étrangère (aucun droit sur `card`) ; **après** validation, suppression de `thumb_key`, `preview_key` et `storage_key` (sauf `comment_id` non nul) en un `deleteMany`, valeurs `NULL`, `''`, `'0'` exclues ; panne du stockage → 204, journal `WARN` avec le nombre de clés seulement.
- **SC-ATTACH-014** : volet back seulement : deux envois simultanés acceptés ; corps de 120 Mo direct sur le port 8080 → 400 (au-delà de 105 Mo, nginx répond 413 : hors service).
- **SC-ATTACH-016** : stockage indisponible à l'écriture de l'original → 500 `{"error":"Erreur interne du serveur."}`, sans détail ; aucune ligne, aucune activité, aucune miniature tentée ; journal sans clé ni nom.
- **SC-ATTACH-017** (volet T2) : non-membre → **404** `Ressource introuvable.`, identique (statut, corps, en-têtes) à un identifiant inexistant, sur les 4 routes à identifiant ; aucune écriture, aucun appel au stockage.

### 3.1 Nouveaux scénarios

#### SC-ATTACH-044 — Ordre des contrôles et matrice d'accès de T2 (critique)
Étant donné Alice (owner), Bob (admin), Carla (member), Eve (non-membre), une carte archivée, une carte, une liste, un tableau dans la corbeille, des jetons identity et Symfony, expiré, absent, mal signé
Quand chacun appelle les 5 opérations, avec `id` = `abc`, `1abc`, `0`, `-1`, `01`, `99999999999`, et des méthodes non servies (`PUT`, `OPTIONS`, `GET` sur `/api/attachments/{id}` et `/api/uploads`, `HEAD` sur `/api/uploads` et `/api/attachments/{id}`)
Alors ordre : méthode (405 avant l'authentification, corps `No route found for "<M> http://<hôte><chemin>": Method Not Allowed (Allow: GET, POST|PATCH, DELETE|POST)`, sans `Allow`) → jeton (401 Lexik) → identifiant (DV-12 : 404 `Ressource introuvable.` hors `[1-9][0-9]{0,9}` ≤ 2147483647) → accès (404, corbeille après appartenance) → garde E3 (403) → corps ; `HEAD` sur la liste = `GET` sans corps ; carte archivée → accès normal ; **aucune** lecture du fichier envoyé, **aucun** appel au stockage ni écriture sur un refus (stockage enregistreur, compteur de lignes)
Validation : sécurité (`T2AccessMatrixIT`, matrice générée depuis le contrat) [back] — Acceptation : 0 accès indu

#### SC-ATTACH-045 — Corps multipart et nom envoyé (critique)
Étant donné des envois dont le `filename` vaut `dossier/sous/b.pdf`, `C:\\x\\c.pdf`, `nul\u0000.txt`, `   `, `.htaccess`, `Échéancier été.xlsx`, un nom de 300 caractères, un nom de 130 caractères sans extension, un fichier en `file[]`, deux parties `file`
Quand ils sont envoyés aux deux routes de téléversement
Alors le nom client est réduit comme PHP (`php_ap_basename` : après le dernier `/` ou `\`), puis `StorageKeyFactory` (NUL retiré, `trim`, `fichier` par défaut, `name` ≤ 255 points de code, clé ≤ motif) ; `mime_type` tronqué à 120 ; `file[]` → 400 ; deux parties `file` → la dernière (à confirmer par le miroir) ; `Content-Type` non multipart ou corps absent → 400 `Fichier manquant ou trop volumineux (100 Mo max).`
Validation : API (`UploadMultipartIT`), unitaire (`ClientFilenameTest`) [back] — Acceptation : nom, clé et statut exacts

#### SC-ATTACH-046 — Historique et outbox dans la transaction (critique)
Étant donné un ajout et une suppression réussis, puis une insertion d'activité qui échoue (droit retiré dans un test, ou carte supprimée entre le contrôle et l'écriture)
Quand l'opération s'exécute
Alors `taskora.activity` reçoit exactement `(card_id, actor_id, type, data, created_at)` avec `type` = `attachment` | `attachment_removed`, `data` = `PhpJsonEncoder` (Doctrine : `{"name":"\u00c9ch\u00e9ancier \u00e9t\u00e9.pdf"}`, `/` → `\/`), `created_at` = heure murale de Paris à la seconde, identique à `attachment.created_at` pour l'ajout ; `external_actor` nul ; un événement `AttachmentAdded` / `AttachmentRemoved` `HELD` dans `attachment.outbox_message` (payload sans nom de fichier ni clé, A-ATT-19) ; en cas d'échec : rollback complet (ni ligne, ni activité, ni événement), 500 ; aucune connexion JDBC tenue pendant un appel au stockage (R-ATT7)
Validation : intégration (`AttachmentWriteTransactionIT`, `ActivityEncodingTest` contre l'oracle PHP si l'entrée existe) [back] — Acceptation : contenu exact des tables

#### SC-ATTACH-047 — Renommage corrigé : barres obliques (important)
Étant donné `rapport.pdf`
Quand on le renomme `a/b`, `a\b.docx`, `/`, ` \ `, `x\u0000y`
Alors `/`, `\` et NUL sont retirés **avant** le `trim` (comme `storeLocal`) : `ab.pdf`, `ab.docx` ; un nom vide après retrait → 400 `Le champ "name" est obligatoire.` ; tout le reste suit `RenameRule` (parité : conversion `(string)`, `trim` PHP, troncature 255, extension ajoutée puis retronquée) ; corps vide = `{}` → 400 obligatoire ; corps non JSON ou scalaire → 400 `JSON invalide.` ; liste JSON `[1]` → 400 obligatoire (parité) ; la diffusion `/uploads` du nouveau nom ne répond plus 500 (AF31 résolu pour les nouveaux noms)
Validation : unitaire (`RenameRuleCorrectedTest`, la règle de parité de T0 reste testée telle quelle), API [back] — Acceptation : DV-15 seule divergence

#### SC-ATTACH-048 — Liste d'une carte (important)
Étant donné 3 pièces jointes dont deux de même `created_at`, une de commentaire, une d'auteur supprimé, une créée par board-service et une par Symfony (Trello)
Quand un membre appelle `GET /api/cards/{id}/attachments`
Alors tableau ordonné `created_at` décroissant puis `id` décroissant, chaque élément = `AttachmentView` (octets JSON options 15) ; carte sans pièce jointe → `[]` ; une seule requête de liste (plus la requête d'accès), aucun cache (R-ATT6)
Validation : API (`ListAttachmentsIT`) [back] — Acceptation : égalité d'octets avec l'attendu du contrat

#### SC-ATTACH-049 — Miroir de T2 (critique)
Étant donné la même base et le même stockage pour Symfony et attachment-service, émulateur S3 puis pilote local
Quand le corpus (fichiers des SC-ATTACH-001 à 005, 045, renommages de SC-ATTACH-011 et 047, suppressions de SC-ATTACH-013, refus de SC-ATTACH-044) est joué contre les deux amonts, sur des cartes jumelles
Alors statuts, corps d'erreur (octets) et en-têtes identiques ; pour un 201 : arbre JSON identique **hors** `id`, segment hexadécimal de `url`/`thumbUrl`, `createdAt` (± 2 s, même décalage) et `mime` des non affichables (DV-7) ; même extension, même drapeau `image`, même présence de miniature (`thumbUrl` nul ou non) et mêmes dimensions de miniature ; objets écrits avec les mêmes options ; lignes `attachment` et `activity` équivalentes ; divergences exclues **nommément** : DV-12, DV-15, DV-16, DV-17, DV-18, DV-7, DV-2 ; aucune autre
Validation : compatibilité (`T2MirrorCompatibilityTest`, `@Tag("compat")`) [back, exécuté par Manuel] — Acceptation : 0 écart non listé

#### SC-ATTACH-050 — Routage de T2 (critique)
Étant donné la pile complète avec les marqueurs de routage
Quand `ATTACHMENT_T2_UPSTREAM` vaut `api:80`, `attachment:8080`, puis `api:80` (`taskora-upstream set`, sans recréer `web`)
Alors les 5 opérations (toutes méthodes sur les 3 chemins) suivent l'amont de T2 ; restent inchangés : `/content` (T1), `/preview` (T3), `/uploads/**` (T1), `/api/boards/{id}/trello-files/**`, `/api/cards/{id}` et `/api/cards/{id}/comments` (board) ; un corps de 104 Mio passe nginx, 106 Mio → 413 de nginx
Validation : compatibilité (`AttachmentRoutingT2CompatTest`) [Manuel] — Acceptation : 100 % sur l'amont attendu

#### SC-ATTACH-051 — Retour arrière de T2 : données lisibles par Symfony (critique)
Étant donné des pièces jointes, miniatures et fichiers de texte riche créés par attachment-service (S3 et local)
Quand Symfony les liste, les diffuse (`/uploads`, `/content`), les renomme et les supprime, et inversement
Alors aucune différence de comportement : mêmes clés (motif), mêmes options d'objet, fichiers locaux lisibles par `api` (sans ACL et sous umask 022 : mode `0644`, dossiers `0755` ; sinon les modes de Symfony, c'est-à-dire 0666 / 0777 filtrés par l'umask ou l'ACL par défaut du dossier, décision D-ATTACH-T2-PERM ; sans dépendre de l'uid), miniatures WebP affichées ; les objets supprimés par l'un ne sont plus servis par l'autre
Validation : compatibilité (`T2RollbackInteropCompatTest`), intégration (`LocalWritePermissionsIT`) [back] — Acceptation : 0 écart

#### SC-ATTACH-052 — Mémoire, concurrence et espace temporaire (important)
Étant donné `ATTACHMENT_UPLOAD_CONCURRENCY=4`, 4 envois simultanés de 100 Mio, 2 miniatures de 60 Mpx simultanées, puis un 5ᵉ envoi
Quand ils s'exécutent
Alors tas borné (fichiers sur disque `/tmp`, jamais en mémoire ; miniatures sous-échantillonnées, sémaphore de 2) ; le 5ᵉ attend une place (au plus 120 s) puis, faute de place, 503 `{"error":"Erreur interne du serveur."}` (DV-17) ; fichiers temporaires supprimés après chaque requête (succès, refus, panne, coupure) ; pic consigné. Mesure de pile jetable (sous le verrou, BackAli en recette) : pic RSS du conteneur < 1 Gio (`mem_limit`), seuil = pic + 30 %
Validation : intégration (`UploadConcurrencyIT`, `TempFileCleanupIT`, `@Tag("volume")` pour 100 Mio) [back] ; mesure [BackAli] — Acceptation : aucune fuite, pic chiffré

### 3.2 Classes proposées
| Scénario(s) | Classe(s) | Type |
|---|---|---|
| 001, 002, 003, 016 | `UploadCardAttachmentIT` (S3 émulé et local), `UploadLimitsIT` (`@Tag("volume")` pour 100 Mio) | API, intégration |
| 004 | `UploadRichTextFileIT` | API |
| 005 | `ThumbnailRuleTest` (domaine : seuils, dimensions, orientation), `WebpThumbnailGeneratorIT` (adaptateur) | unitaire, intégration |
| 011, 047 | `RenameRuleCorrectedTest`, `RenameAttachmentIT` | unitaire, API |
| 012, 017, 044 | `T2AccessMatrixIT` | sécurité |
| 013 | `DeleteAttachmentIT` | intégration |
| 014, 052 | `UploadConcurrencyIT`, `TempFileCleanupIT` | intégration |
| 045 | `ClientFilenameTest`, `UploadMultipartIT` | unitaire, API |
| 046 | `AttachmentWriteTransactionIT` | intégration |
| 048 | `ListAttachmentsIT` | API |
| 049, 051 | `T2MirrorCompatibilityTest`, `T2RollbackInteropCompatTest` (`@Tag("compat")`) | compatibilité |
| 050 | `AttachmentRoutingT2CompatTest` (`@Tag("compat")`) | compatibilité |
| 028 (T2) | `LogHygieneIT` → **nouvelle** classe `LogHygieneT2IT` | sécurité : aucun nom, clé, URL signée en `INFO` sur les 5 opérations |
| 032 (T2) | `ArchitectureT2Test` (nouvelle) | ArchUnit : nouveaux ports dans `application.port`, adaptateurs sans dépendance croisée, aucun appel au stockage dans une transaction (aucune classe `adapter.out.storage` appelée depuis un `TransactionalWork`) |
| Non-régression | suites T0, T1 | inchangées, vertes |

Sortie attendue : `./mvnw -B -pl attachment-service -am verify` compile, échoue sur les seuls tests de T2. Commit `test(attachment): tranche T2` ; rapport : classes, nombre de tests par scénario, SHA.

## 4. Étape 2 — BackCodeur (commit `feat(attachment): tranche T2`)
1. Cas d'utilisation (`application.port.in`) : `ListCardAttachmentsUseCase`, `UploadCardAttachmentUseCase`, `RenameAttachmentUseCase`, `DeleteAttachmentUseCase`, `UploadRichTextFileUseCase` ; services dans `application.service`.
2. Ports sortants (`application.port.out`) : `AttachmentWritePort` (insert, updateName, delete → nombre de lignes), `AttachmentListQueryPort`, `ActivityWriterPort`, `OutboxPort`, `ThumbnailGeneratorPort` (fichier local → `Optional<Path>` WebP), `CardManageQueryPort` si la requête d'accès d'A-ATT-6 ne rend pas déjà le rôle et `uploader_id` ; réutiliser `ObjectStoragePort`, `ContentTypeDetectorPort`, `RandomHexPort`, `UnitOfWorkPort`, `UserDirectoryPort`.
3. Adaptateurs : JDBC (`adapter.out.persistence`, requêtes paramétrées, colonnes du §4.4 seulement) ; `adapter.out.image.WebpThumbnailGenerator` (A-ATT-21) ; contrôleurs `adapter.in.web` ; garde de méthode des 3 chemins (modèle `ContentMethodGateFilter`) ; limiteur de concurrence (A-ATT-20).
4. Ordre (R-ATT7, A-ATT-19) : ajout = accès → validation du fichier → détection → `put` original → miniature (`put`) → transaction (ligne, activité, outbox) ; suppression = accès → garde → transaction (activité, `DELETE`, outbox) → `deleteMany` après validation ; renommage = accès → garde → corps → transaction (`UPDATE name`).
5. Domaine : `ClientFilename` (`php_ap_basename`), `RenameRule.applyCorrected` ou `CorrectedRenameRule` (DV-15) sans toucher la règle de parité, `ThumbnailRule` (seuils, dimensions, orientation EXIF lue par un analyseur Java pur des segments APP1).
6. Dépendance : `com.github.usefulness:webp-imageio:0.11.0` (vérifiée sur Maven Central le 16/12/2026) ; aucune autre sans accord de BackAli ; seuils de qualité et profils intouchables.
- Vert attendu : `./mvnw -B -pl attachment-service -am verify` complet (sous le verrou), `spotless:check`, `rewrite:dryRun` sans changement. Push après chaque commit.

## 5. Étape 3 — BackReviewer (`docs/reviews/2026-12-16-attachment-t2.md`)
1. Intégrité : `git diff <sha-test-t2>..HEAD -- services/attachment-service/src/test` vide ; `git diff origin/main..<sha-test-t2> -- services/attachment-service/src/test` en **ajouts seulement** (aucune ligne retirée d'un fichier existant) ; aucun `@Disabled`, `assume*`, seuil abaissé, exclusion.
2. Outils habituels (Sonar, Checker Framework, Spotless, OpenRewrite, Checkstyle, ArchUnit).
3. Contrôles ciblés : aucun appel au stockage ni à l'image dans une transaction ; contrôle d'accès avant toute lecture du corps ; fichiers temporaires supprimés sur tous les chemins ; aucun nom, clé ni URL signée en `INFO` ; requêtes paramétrées, colonnes du §4.4 seulement ; décodage d'image borné (60 Mpx refusés sur l'en-tête, sous-échantillonnage, sémaphore) ; bibliothèque native chargée sans écrire hors de `/tmp`.
4. Classement bloquant / majeur / mineur.

## 6. Recette (BackAli) et sortie de T2
- Critiques `vert` : SC-ATTACH-001, 002, 003, 012, 013, 017 (T2), 044, 045, 046, 049, 050, 051 ; importants : 004, 005, 011, 014, 016, 047, 048, 052, 028 (T2).
- CI verte sur la PR (jobs existants) ; passes T2 d'`attachment-compat` dès que Manuel les ajoute (demande `docs/ci/requests/attachment-t2.md`) : en attendant, 049–051 sont `écrit` et non `vert`.
- Mesure mémoire (SC-ATTACH-052) sur pile jetable `-p taskora-att-t2-mem`, sous le verrou, détruite à la fin.
- Bascule : hors de cet ordre (T1 basculée et stable 48 h, D-ATT-4 = a ; répétition RB0–RB9 de T2 ; accord de l'utilisateur).

## 7. Décisions proposées à Paul
| Réf. | Proposition | Motif |
|---|---|---|
| DV-15 | D-ATT-7 = a appliquée au renommage : `/`, `\`, NUL retirés avant `trim` ; nom vide ensuite → 400 obligatoire | même nettoyage que `storeLocal` ; supprime le 500 d'AF31 pour les nouveaux noms |
| DV-16 | D-ATT-6 = b : 403, message inchangé | décision de l'utilisateur |
| DV-17 | 5ᵉ téléversement au-delà de `ATTACHMENT_UPLOAD_CONCURRENCY` : attente ≤ 120 s, puis 503 message générique | protège `/tmp` et le tas ; non observable chez Symfony (FrankenPHP n'a pas de limite propre) |
| DV-18 | renommage ou suppression d'une ligne disparue entre le contrôle et l'écriture (0 ligne) : rollback, 404 `Ressource introuvable.`, aucune activité ni suppression d'objet | Symfony écrirait l'activité d'une ligne absente ; course non observable par le miroir séquentiel |
| E12 (T2) | DV-12 étendue aux identifiants des 4 routes de T2 | cohérence avec T1 et board (D-ATT-7 = a) |
| Miniature | encodeur `webp-imageio` (natif libwebp, `.so` extrait dans `/tmp`, volume `attachment_tmp`, exécutable) ; tout échec → pas de miniature | ImageIO n'encode pas le WebP ; D-ATT-9 = a tolère les octets |
| DV-19 | corps de `PATCH` > 8 Mio → 400 `JSON invalide.` | borne saine, Symfony n'a que `post_max_size` (revue m1) |
| DV-20 | suppression des seules clés conformes à `KeyPattern`, les autres comptées en `WARN` | prudence : une clé hors motif ne doit jamais viser un objet hors du préfixe (revue m8) |
| DV-21 | WebP, JPEG progressifs et JPEG à balayages séparés > 12 582 912 pixels, WebP > 32 Mio, toute image dont un côté dépasse 65 535 pixels : pas de miniature | décodeurs sans sous-échantillonnage : 654 Mio de tas pour deux WebP de 60 Mpx (revue B2) |
