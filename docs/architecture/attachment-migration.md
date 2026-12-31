# Cadrage, cohabitation et bascule d'attachment-service (phase 4)

> **Historique** : document de migration. Depuis D-AMONTS-FIXES (30/12/2026), les clés d'adresse par tranche (`IDENTITY_UPSTREAM`, `BOARD_Tn_UPSTREAM`, `ATTACHMENT_Tn_UPSTREAM`, `NOTIFICATION_Tn_UPSTREAM`, `IMPORT_Tn_UPSTREAM`) n'existent plus : les commandes qui les citent ne sont plus à jouer.

Auteur : Paul, 08/12/2026. Branche : `docs/cadrage-attachment` (depuis `main` 8711dfc). **Statut : cadrage, à valider.** Aucune décision n'est prise : les points à trancher sont les décisions **D-ATT-1 à D-ATT-12** (§11).
Modèles : [board-migration.md](board-migration.md) (tables partagées en place, bascule par commutation nginx) et [identity-migration.md](identity-migration.md). Spécification fonctionnelle de référence : [attachments.md](../specs/attachments.md) (SC-ATTACH-001 à 017). Ordre de travail de la première tranche : [phase-4-attachment-workorder-t0.md](../specs/phase-4-attachment-workorder-t0.md).
Alignement avec board-service : B-ADR-5, B-ADR-6 et, pour T4 de board, B-ADR-16 ([backend-hexagonal.md](backend-hexagonal.md)) ; contrat [effects.internal.yaml](../contracts/openapi/effects.internal.yaml). Les fichiers de T4 de board (`phase-3-board-workorder-t4.md`, `services/board-service/**`) ne sont **pas** modifiés ici ; ils ont seulement été lus sur la branche `feat/board-t4` pour l'alignement.
**Ajouts de BackAli (08/12/2026, étape 0 de T0)** : vérification des faits (§1.6), droits exacts du compte `attachment` (§4.4), liste fermée de l'oracle PHP (§12) ; ADR A-ATT-1 à A-ATT-10 dans [backend-hexagonal.md](backend-hexagonal.md) §11 ; contrats `attachment-service.yaml` et `attachment-service.internal.yaml`. Les sections de Paul (dont le §11) ne sont pas modifiées.
**Ajouts de BackAli (09/12/2026, étape 0 de T1)** : miroir exploratoire de T1 (§1.7, faits AF-T1-1 à AF-T1-14), entrées d'oracle de T1 (§12.5) ; ADR A-ATT-13 à A-ATT-17 dans [backend-hexagonal.md](backend-hexagonal.md) §11 ; contrat T1 publié.
Ce document ne contient ni secret, ni valeur de `.env`, ni donnée personnelle. Les variables sont citées par leur **nom** seulement.

## 1. Faits (étape 0)

### 1.1 Méthode
Lecture seule du code Symfony (`backend/src`, `backend/config`, `backend/docker`, `backend/migrations`), de `docker-compose.yml`, `frontend/nginx.conf`, `frontend/src/app/core/api.service.ts` et des documents d'architecture. **Aucune** base n'a été interrogée, **aucune** commande Docker lancée, **aucun** stockage (S3 ou volume) consulté. Les faits qui demandent une mesure sont au §9. Les faits marqués « à confirmer par le miroir » sont des déductions de lecture que les tests de compatibilité de T0/T1 doivent figer avant toute bascule.

### 1.2 Données

| # | Fait | Source | Conséquence |
|---|---|---|---|
| AF1 | Table `taskora.attachment` : `id INT AUTO_INCREMENT`, `card_id INT NOT NULL` (FK `ON DELETE CASCADE`), `uploader_id INT NULL` (FK `user`, `SET NULL`), `comment_id INT NULL` (FK `comment`, `CASCADE`), `name VARCHAR(255)`, `storage_key VARCHAR(255)` **unique**, `mime_type VARCHAR(120)`, `size INT` (signé), `thumb_key VARCHAR(255) NULL`, `preview_key VARCHAR(255) NULL`, `created_at DATETIME` (heure de Paris). Index `idx_attachment_card_date (card_id, created_at)`, `idx_attachment_thumb`, `idx_attachment_preview`. Collation `utf8mb4_unicode_ci` | migrations `Version20261125132335`, `…134314`, `…135622` | mêmes règles que R3/R4 de board : identifiants `INT` exposés tels quels, dates en heure murale `Europe/Paris` |
| AF2 | Références **vers** `attachment` : `card.cover_attachment_id` (FK `ON DELETE SET NULL`) et `trello_import_file.attachment_id` (FK `SET NULL`) | migrations `…134314`, `…154747` | supprimer une ligne `attachment` retire la couverture **par la base**, sans droit sur `card` (même mécanisme que FA10 de board) |
| AF3 | **Écrivains** de `attachment` aujourd'hui : `AttachmentController` (INSERT, UPDATE `name`, DELETE) ; `DocumentPreview` (UPDATE `preview_key`) ; `Uploads::thumbnailFor` via `CardController` (couverture) et `InternalThumbnailController` (UPDATE `thumb_key`) ; `CommentAttachments` (INSERT, **repris par board-service en T4**, B-ADR-6) ; `TrelloFileTransfer` (INSERT avec `created_at` de Trello, miniature, couverture ; **reste dans Symfony jusqu'à import-service**) ; cascades (`card`, `comment`) | code | au moins **trois écrivains** de la table pendant la phase 4 : attachment-service, board-service (INSERT seul) et Symfony (Trello) |
| AF4 | **Lecteurs** : `Presenter` (fiche de carte, `attachments[]`, `coverImage`, `attachmentCount`, déjà servis par board-service depuis T2 par `SELECT`) ; `CardRepository` (compteurs) ; `UploadController::show` (nom de téléchargement) ; `Trash` (clés à supprimer) | code ; board-migration.md §3 | les colonnes de `attachment` sont un **contrat de fait** entre services : aucune n'est renommée ni réinterprétée pendant la cohabitation |
| AF5 | `ActivityLogger::log` n'écrit que `activity` (aucune autre colonne de `card`) ; ajout → `attachment {name}`, suppression → `attachment_removed {name}`, dans la même transaction que la pièce jointe | `ActivityLogger`, `AttachmentController` | attachment-service doit écrire dans `activity`, table de board-service (D-ATT-3) ; encodage JSON PHP (R5 de board) et heure de Paris |

### 1.3 Routes et droits

| # | Fait | Source | Conséquence |
|---|---|---|---|
| AF6 | 8 routes : `GET/POST /api/cards/{id}/attachments`, `PATCH/DELETE /api/attachments/{id}`, `GET /api/attachments/{id}/content`, `GET /api/attachments/{id}/preview`, `POST /api/uploads`, `GET|HEAD /uploads/{clé}` ; plus l'interne `POST /internal/attachments/{id}/thumbnail` (T2 de board). Aucune contrainte `\d+` sur les `{id}` des routes `/api` (paramètre typé `int`) | contrôleurs | comportement sur un id non numérique **à confirmer par le miroir** (famille E12, corrigée en 404 par board) |
| AF7 | Accès (`findForMember`, U8-a) : carte ou pièce jointe inexistante, ou non-membre → 404 `Ressource introuvable.` ; carte, liste ou tableau dans la corbeille → 404 `Cet élément est dans la corbeille.` (après le contrôle d'appartenance) ; **carte archivée : accès normal** | `ApiController`, `Trash::isTrashed`, `BoardAccess` | attachment-service a besoin de lire `card`, `board_list`, `board`, `board_member` (D-ATT-2) |
| AF8 | Renommer, supprimer : l'auteur ou un gestionnaire (`owner`, `admin`), sinon **400** `Seul l’auteur de la pièce jointe ou un administrateur du tableau peut la modifier.` (E3). `uploader_id` nul (compte supprimé, import Trello sans rapprochement) → gestionnaires seulement | `AttachmentController::guard`, `BoardMember::canManage` | E3 à trancher (D-ATT-6) ; board a corrigé E2 (même famille) en 403 |
| AF9 | `POST /api/uploads` : tout utilisateur connecté, sans tableau (E6). `/uploads/{clé}` : **public**, sans JWT (E5) ; clé hors motif → 404 **HTML** (route hors `/api`, l'`ApiExceptionListener` ne s'applique qu'à `/api` et `/internal`) | `UploadController`, `security.yaml`, `ApiExceptionListener` | `/uploads/**` doit rester sans authentification ; le format du 404 est à reproduire (miroir) |
| AF10 | Erreurs ≥ 500 : en production, le message est **remplacé** par `Erreur interne du serveur.` Le 502 de l'aperçu répond donc `{"error":"Erreur interne du serveur."}`, et non le message de [attachments.md](../specs/attachments.md) §2 (`La conversion du document a échoué…`) | `ApiExceptionListener` l. 25 | **écart entre la spec et le code** : à confirmer par le miroir, puis D-ATT-8 |
| AF11 | `PATCH /api/attachments/{id}` : corps vide = `{}` ; `name` converti par `(string)`, rogné, obligatoire (`Le champ "name" est obligatoire.`), tronqué à 255 points de code ; si l'ancien nom a une extension et le nouveau n'en a pas, `.<ext>` est ajouté **après** la troncature puis le tout retronqué à 255 (l'extension peut se perdre) | `ApiController::requireString`, `AttachmentController::rename`, `Attachment::setName` | familles E16/E17/E20 (corrigées par identity et board) à trancher (D-ATT-7) |

### 1.4 Stockage et diffusion

| # | Fait | Source | Conséquence |
|---|---|---|---|
| AF12 | Pilotes : `s3` (S3 ou compatible) ou `local` (`public/uploads` du conteneur `api`, volume `uploads`). Variables : `STORAGE_DRIVER`, `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` (vides → chaîne d'identifiants AWS par défaut), `AWS_S3_ENDPOINT` (→ adressage par chemin), `AWS_S3_PREFIX` (rogné des `/`, puis `/` final), `AWS_S3_PUBLIC_URL`. S3 sans bucket ou région → refus `STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION.` | `StorageFactory`, `services.yaml`, `backend/.env.dist` (noms seulement) | attachment-service reçoit **les mêmes** variables (moindre privilège : board ne les reçoit jamais, B-ADR-6 justification (d)) ; pilote utilisé en exploitation **inconnu** (§9, Q1) |
| AF13 | Écriture S3 : `PutObject` avec `ContentType` = type détecté, `CacheControl: public, max-age=31536000, immutable`, `ServerSideEncryption: AES256`. `info` = `HeadObject` (404 → absent, autre erreur → exception) ; `deleteMany` par lots de 1 000, erreur → exception | `S3FileStorage` | droits IAM nécessaires : `PutObject`, `GetObject`, `HeadObject` (via `GetObject`), `DeleteObject` ; à vérifier sur la clé utilisée (§9, Q3) |
| AF14 | Clés : `AAAA/MM/<32 hex>/<nom>.<ext>` ; `AAAA/MM` = `date('Y/m')` en **heure de Paris** ; 16 octets de `random_bytes` ; nom = `AsciiSlugger` tronqué à 100, débarrassé de `.-_` en tête, `fichier` à défaut ; extension minuscule, alphanumérique, ≤ 10. Miniatures `AAAA/MM/<hex>/thumb.webp`, aperçus `AAAA/MM/<hex>/apercu.pdf`, anciennes images `AAAA/MM/<hex>.<png|jpg|gif|webp>`. Motif `Uploads::KEY_PATTERN` | `Uploads` | clés générées par attachment-service **lisibles et diffusables par Symfony** (retour arrière) ; le motif est la frontière de sécurité de `/uploads` |
| AF15 | Type détecté par `finfo` (libmagic) ; image = type PNG/JPEG/GIF/WebP **et** `getimagesize` valide → extension forcée ; extension « affichable » (`png jpg gif webp pdf`) au contenu différent → `.bin` ; `mime_type` enregistré = type détecté (même pour un `.bin`). Fichiers de commentaire : type renvoyé par le stockage (`ContentType` S3, `mime_content_type` en local) | `Uploads::storeLocal`, `CommentAttachments` | la détection Java (D-ATT-9) doit produire **la même extension et le même drapeau `image`** sur un corpus ; le type affiché peut diverger pour les fichiers non affichables |
| AF16 | Limites : `upload_max_filesize = 100M` (104 857 600 octets), `post_max_size = 105M`, nginx `client_max_body_size 105m`, `client_body_timeout 300s`, `proxy_read_timeout 300s` sur `/api/`. Au-delà de 100 Mio, PHP refuse le fichier (`UPLOAD_ERR_INI_SIZE`) → `isValid()` faux → **400 `Fichier manquant ou trop volumineux (100 Mo max).`** Le message `« nom » dépasse 100 Mo.` n'est atteignable que par `storeLocal` (transfert Trello). Au-delà de 105 Mo : nginx répond 413 (page HTML) | `php.ini`, `nginx.conf`, `Uploads::store` | **écart probable avec SC-ATTACH-002** (qui attend `« nom » dépasse 100 Mo.`) : à confirmer par le miroir avant les tests de T2 |
| AF17 | Diffusion `/uploads/{clé}` : nom = `attachment.name` (original), `<nom sans extension>.pdf` (aperçu), `<nom sans extension>.webp` (miniature), sinon `basename(clé)` (requête `storage_key = :k OR preview_key = :k OR thumb_key = :k`). `Uploads::delivery` : `png jpg gif webp pdf` + 14 extensions audio/vidéo → `inline` avec type forcé ; sinon `attachment`, `application/octet-stream`. `?download=1` force le téléchargement | `UploadController`, `AttachmentRepository::downloadName`, `Uploads` | une requête SQL par diffusion (3 index) : p95 < 50 ms à tenir (attachments.md §5) |
| AF18 | S3 : 302 vers une URL présignée de **60 min**, `Cache-Control: private, max-age=600`, `Content-Disposition` (`HeaderUtils::makeDisposition`, nom ASCII de repli + `filename*`) et `Content-Type` portés par la réponse S3 ; **aucun contrôle d'existence** (objet absent → 302, puis 404 de S3). `AWS_S3_PUBLIC_URL` et contenu affichable non forcé en téléchargement → 301 public, `max-age=86400`. Local : `BinaryFileResponse` (requêtes `Range`), `private, max-age=2592000`, objet absent → 404. nginx ajoute `nosniff` et `Content-Security-Policy: default-src 'none'; img-src 'self'` sur `/uploads/` | `S3FileStorage::respond`, `LocalFileStorage::respond`, `nginx.conf` | en-têtes à reproduire exactement (miroir) ; les en-têtes de sécurité restent dans nginx |
| AF19 | `/api/attachments/{id}/content` : flux par blocs de 64 Kio, `application/octet-stream`, `Content-Length` = **`attachment.size` en base** (pas la taille de l'objet), `nosniff`, `private, max-age=3600`. Objet absent : 404 en local, **500** en S3 (exception de `GetObject`) | `AttachmentController::content`, stockages | parité à décider pour l'objet absent (D-ATT-7) |
| AF20 | Miniature : GD, WebP qualité 80, côté le plus long 640 px ; faite si > 640 px **ou** ≥ 200 000 octets ; > 60 mégapixels → non décodée ; orientation EXIF corrigée pour JPEG seulement ; tout échec → `null`. Faite **pendant** la requête d'ajout (PHP `memory_limit = 512M`) | `Uploads::thumbnail` | Java : pas d'encodeur WebP dans ImageIO, décodage de 60 Mpx ≈ 240 Mo de tas (D-ATT-9, ADR de BackAli) |
| AF21 | Aperçu : extensions bureautiques (27, `DocumentPreview::OFFICE`) d'après le **nom** ; Gotenberg `POST /forms/libreoffice/convert`, délai 240 s, connexion 5 s, synchrone dans la requête ; PDF stocké puis `preview_key` écrit ; **aucun verrou** : deux appels simultanés → deux conversions, le dernier `flush` gagne, l'autre PDF reste orphelin. `previewKey` déjà connue → renvoyée même si le type n'est plus pris en charge (renommage) | `DocumentPreview` | verrou ou mise à jour conditionnelle à prévoir (ADR de BackAli, sans effet visible) |
| AF22 | Gotenberg : service `converter`, image épinglée par empreinte, `--api-timeout=240s --libreoffice-restart-after=20`, seul sur le réseau `converter` (`internal: true`, sans Internet). `GOTENBERG_URL` vaut `http://converter:3000` par défaut | `docker-compose.yml`, `services.yaml` | attachment-service rejoint le réseau `converter` (T3) |
| AF23 | Réseaux : `api` est sur `default`, `backend` et `converter` ; `board` seulement sur `backend` (`internal: true`, **sans sortie Internet**) | `docker-compose.yml` | avec S3 réel, attachment-service doit pouvoir sortir (réseau `default` ou sortie dédiée) : point d'infrastructure pour Manuel |
| AF24 | Commandes : `app:storage:check` (écrit, relit, supprime `0000/00/<hex>.png`, signature masquée) ; `app:storage:migrate` (local → S3, mêmes clés) | `Command/Storage*` | équivalent de `storage:check` en ligne de commande dans attachment-service (T0) |

### 1.5 Messages, suppressions et purge

| # | Fait | Source | Conséquence |
|---|---|---|---|
| AF25 | **Aucun** bus de messages dans Symfony (ni Messenger, ni RabbitMQ). Tous les effets sont synchrones ; la suppression d'objets se fait **après** la validation (`Uploads::deleteKeys`), erreurs **ignorées sans journal** | code | attachment-service : même ordre (base, puis stockage) ; journal `WARN` avec un nombre seulement (D-ATT-12) |
| AF26 | Suppression d'une pièce jointe : activité `attachment_removed`, couverture retirée, puis suppression de la miniature et de l'aperçu, et de l'original **sauf** si la ligne vient d'un commentaire | `AttachmentController::delete` | SC-ATTACH-013 inchangé |
| AF27 | Suppression d'un commentaire : lignes `attachment` supprimées **en cascade**, objets **jamais** supprimés (original, miniature, aperçu) : E11 | `CardController::deleteComment`, FK | orphelins par conception (D-ATT-12) ; inchangé par board T4. **Depuis le 31/12/2026** : board-service publie `StorageKeysReleased` pour les fichiers qui ne servent plus ailleurs (SC-COMMENT-024) ; les orphelins d'avant restent |
| AF28 | Images du texte riche (`POST /api/uploads`) : **aucune** ligne en base ; jamais supprimées (ni à la modification de la description, ni à la purge) | `UploadController`, `Trash` | orphelins par conception ; leur volume n'est mesurable que par comparaison stockage ↔ base (§9, M2). **Depuis le 31/12/2026** : board-service libère à la purge les fichiers cités par les textes emportés (SC-TRASH-021) ; retirés d'un texte, ils restent |
| AF29 | Purge (boucle de `entrypoint.sh`, 5 min puis toutes les 6 h ; 30 jours) : clés `storage_key`, `thumb_key`, `preview_key` des cartes lues **avant** la suppression, couvertures remises à `NULL`, suppression (cascades), puis `deleteKeys`. Depuis T5 de board (B-ADR-9) : board-service purge et publie `StorageKeysReleased {eventId, keys[]}` vers `POST /internal/storage/release` (Symfony), idempotent par `eventId`, reçu écrit **après** la suppression réussie ; erreur → 500, rejouée | `Trash`, `entrypoint.sh`, effects.internal.yaml | attachment-service reprend `/internal/storage/release` **au même contrat** (T4 de la phase 4) |
| AF30 | Appels internes de board-service vers Symfony, secret `INTERNAL_SECRET_BOARD_TO_SYMFONY` (U12) : `POST /internal/attachments/{id}/thumbnail` (T2, synchrone, 5 s, échec → l'original sert de couverture), `POST /internal/storage/inspect` (T4, synchrone, 3 s, échec → 503, U10), `POST /internal/storage/release` (T5, outbox). Adresse : `SYMFONY_INTERNAL_URL=http://api:80` (pas d'adresse fixe commutable aujourd'hui) | board-migration.md §5, B-ADR-5/6/16, `docker-compose.yml` | ces trois endpoints sont **le port de stockage de board-service** ; leur reprise impose une adresse commutable (D-ATT-5) |

### 1.6 Vérification des faits par BackAli (étape 0 de T0, 08/12/2026)
Relecture du code de `main` (`backend/src`, `backend/migrations`, `backend/config/services.yaml`, `backend/docker`), sans base, sans Docker. Les lignes AF1 à AF30 ci-dessus ne sont **pas** modifiées : les corrections et compléments sont listés ici et signalés à Paul. AF1 à AF5, AF8 à AF12, AF15, AF16, AF20, AF22, AF23 et AF25 à AF28 sont confirmés tels quels.

| Réf. | Nature | Constat (source) | Effet |
|---|---|---|---|
| C-AF7 | précision | La corbeille suit `carte → liste → tableau de la liste` (`Trash::isTrashed`) ; l'appartenance suit `card.board_id` (`ApiController::boardOf`). Un 404 `Ce tableau est dans la corbeille.` n'est atteignable que si `card.board_id` ≠ `board_list.board_id` | requête d'A-ATT-6 (deux jointures sur `board`) ; droit `SELECT (board_id)` sur `board_list` |
| C-AF13 | correction | `exists` passe par `doesObjectExistV2` du SDK PHP, qui ne lève d'exception que pour une 5xx : une 4xx autre que 404 compte comme « absent » (comportement exact d'une 403 à confirmer) ; `info` lève bien sur toute erreur autre que 404. `deleteMany` dédoublonne les clés (`array_unique`) avant les lots de 1 000 | DV-3 (A-ATT-10) |
| C-AF14 | complément | Pièges des valeurs « fausses » de PHP : un nom (après nettoyage) ou une base de slug égal à `"0"` devient `fichier` ; une extension `"0"` ne produit aucun suffixe (`$ext ? '.'.$ext : ''`). `AsciiSlugger` **conserve la casse**. La coupe à 100 s'applique au slug | oracle O3 (§12), A-ATT-4 |
| C-AF17 | complément | `downloadName` : la requête compare avec la collation `utf8mb4_unicode_ci` (insensible à la casse), mais le `match` PHP est strict. Une clé demandée qui ne diffère que par la casse retrouve la ligne et tombe dans la branche « miniature » (`<nom>.webp`). `setMaxResults(1)` sans `ORDER BY` : si une `thumb_key` est partagée (V-ATT2), la ligne retenue est arbitraire | oracle O11 ; miroir de T1 |
| C-AF18 | complément | (a) `UploadController::show` pose lui-même `X-Content-Type-Options: nosniff`, en plus de nginx ; (b) en local, `BinaryFileResponse` ajoute `Last-Modified` et `Accept-Ranges: bytes` ; (c) `HeaderUtils::makeDisposition` **refuse** `/` et `\` dans le nom. `storeLocal` les retire, mais **pas le renommage** (`PATCH`) : une pièce jointe renommée `a/b.pdf` fait répondre **500** (HTML, hors `/api`) à `/uploads/<storage_key>`, avec les deux pilotes | nouveau fait proposé **AF31** ; oracle O7 ; à trancher avec D-ATT-7 en T2 |
| C-AF19 | correction | Objet absent en **local** : `readStream` lève `NotFoundHttpException()` **sans message** ; l'`ApiExceptionListener` répond donc 404 `{"error":"Erreur"}`, et non `Ressource introuvable.` En S3 : 500 `Erreur interne du serveur.` | miroir de T1 ; D-ATT-7 |
| C-AF21 | complément | Même chose pour l'aperçu : original absent en local → 404 `{"error":"Erreur"}` ; en S3 → 500 | miroir de T3 |
| C-AF24 | complément | `app:storage:check` ne supprime pas l'objet de contrôle si une étape échoue après l'écriture, et affiche `X-Amz-Credential` (qui contient l'identifiant de la clé d'accès) ; seule la signature est masquée | DV-4 |
| C-AF29 | correction | Sur `main`, la purge de Symfony tourne sans condition (`entrypoint.sh`, sans `TRASH_PURGE_ENABLED`) ; B-ADR-9 (T5 de board) n'est **pas développée**. La phrase « Depuis T5 de board… » décrit l'état prévu, pas l'état actuel | calendrier de T4 de la phase 4 |
| C-AF30 | correction | Sur `main`, Symfony ne sert que `/internal/attachments/{id}/thumbnail`. `/internal/storage/inspect` n'existe que sur `feat/board-t4` (PR #30, `InternalStorageController`) ; `/internal/storage/release` n'est implémenté **nulle part** | la reprise « au même contrat » (T4) suit le contrat `effects.internal.yaml`, pas un code existant |
| C-§4.2 | correction | Colonnes inutiles retirées : `card.archived_at` (une carte archivée garde un accès normal) et `user.created_at` (ni la présentation ni la résolution du jeton ne la lisent). `UPDATE` limité aux colonnes `name`, `thumb_key`, `preview_key` ; `INSERT` sur `activity` limité à cinq colonnes | §4.4 |
| C-§7.1 | correction | Variables nginx : `$upstream_attachment_t1` … **`t4`** (et non `t3`) ; `t4` ne sert que sur l'écoute 8088 (avis de Manuel, §9 point 2) | Manuel |
| C-route | complément | La route `/uploads/{key}` compile son exigence avec le modificateur `D` : un `%0A` final donne 404 HTML, alors que `keyFromUrl` (sans `D`) accepte un `\n` final | A-ATT-4 point 1 |
| C-spec | remarque | attachments.md §2 indique des 403 sur ces routes : Symfony n'en renvoie aucun (garde en 400, non-membre en 404) | Paul, avant les tests de T1 |

### 1.7 Miroir exploratoire de T1 (BackAli, 09/12/2026, étape 0 de T1)
**Méthode** : pile jetable `taskora-att-t1-mirror` (réseau interne, aucun port publié), sous le verrou Docker, **sans construction** : image `taskora-api:latest` existante, dont les sources gardées (§12.1, plus `ApiExceptionListener`, `security.yaml`, `framework.yaml`) ont le même sha256 que `backend/` du dépôt ; Symfony 8.1.12, PHP 8.4.28, FrankenPHP 1.14.0 (Caddy 2.11.9) ; MariaDB du digest de compose ; `adobe/s3mock` 5.2.3 (digest d'A-ATT-9). Trois instances d'`api` sur la même base : pilote `local` (volume jetable), `s3` (`AWS_S3_ENDPOINT=http://s3:9090`, `AWS_S3_PREFIX=/pfx/`), `s3` avec `AWS_S3_PUBLIC_URL=https://cdn.exemple.test/`. Données synthétiques (`alice@exemple.test`, `eve@exemple.test`) ; pièces jointes **téléversées par l'API Symfony** (corpus du §12 plus une image 1200 × 800 et un binaire de 300 000 octets), puis lignes ajustées en SQL (objet supprimé, taille faussée, miniature partagée, aperçu, ancienne clé, cartes, listes et tableaux en corbeille). Requêtes par `curl --path-as-is` depuis un conteneur du réseau : 271 requêtes du corpus de l'ordre de travail T1 §2 point 1, plus 47 sondes (chemin `/index.php/uploads/…`, listages, compression, lien symbolique, émulateur arrêté). Pile, volumes, réseau et image de l'émulateur **supprimés** à la fin. Les faits ci-dessous sont **constatés** ; ceux marqués « lu » viennent du code de l'image (`vendor/`) sans avoir été joués et sont à confirmer par le miroir CI. Le contrat `attachment-service.yaml` (T1 publiée) et les pages de référence `docs/contracts/fixtures/attachment-service/t1/` en découlent.

| # | Fait | Conséquence |
|---|---|---|
| AF-T1-1 | **Pilote local : FrankenPHP sert lui-même `/uploads/<clé>`.** Le Caddyfile de l'image (`root public/`, `php_server`) sert tout fichier existant sous `public/uploads` **avant** Symfony. Réponse 200 : `Accept-Ranges: bytes`, `Content-Length`, `Content-Type` **par extension** (`text/csv; charset=utf-8`, `image/svg+xml`, `text/html; charset=utf-8`, `message/rfc822`…), `ETag` de Caddy, `Last-Modified`, `Vary: Accept-Encoding` ; **ni** `Content-Disposition`, **ni** `Cache-Control`, **ni** `nosniff` applicatif ; `?download` ignoré ; `If-Modified-Since`/`If-None-Match` → 304 ; plages multiples → 206 `multipart/byteranges` ; plage hors fichier → 416 `invalid range: failed to overlap` ; autre méthode → 405 `Allow: GET, HEAD` ; nom renommé `a/b.pdf` → 200. `UploadController` ne répond que si le fichier est **absent** (404 HTML) ou la clé hors motif | la « parité » du pilote local n'est pas celle que décrivent AF17, AF18, C-AF18 ni SC-ATTACH-034 ; SVG et HTML sont aujourd'hui **affichés** en local (seules la CSP et `nosniff` de nginx protègent), contrairement à SC-ATTACH-003. **Décision D-ATT-13** (Paul, utilisateur) ; défaut retenu par BackAli : b, comportement d'`UploadController` (DV-10, A-ATT-13) |
| AF-T1-2 | `GET /index.php/uploads/<clé>` atteint `UploadController` en local : `BinaryFileResponse` avec `Accept-Ranges: bytes`, `Cache-Control: max-age=2592000, private`, `Content-Disposition` (repli ASCII, `filename*`), `Content-Length`, `Content-Type` forcé par `DeliveryRules`, `Last-Modified`, `nosniff` ; **aucun `ETag`, aucun 304**. `Range` (GET seulement, `If-Range` égal à `Last-Modified` ou absent) : une seule plage `^bytes=(\d*)-(\d*)$` → 206 ; plages multiples, `abc`, `5-1`, début au-delà de la fin sans fin explicite → 200 complet ; début au-delà de la fin avec fin explicite → 416 `Content-Range: bytes */<taille>` (lu) ; `HEAD` ignore `Range` | référence du miroir local si D-ATT-13 = b (contrat, `LocalFile`, `LocalFilePartial`) |
| AF-T1-3 | S3 : 302, `Cache-Control: max-age=600, private`, `Content-Type: text/html; charset=utf-8`, `nosniff`, corps de `RedirectResponse` (URL échappée) ; `Location` = `<endpoint>/<bucket>/<préfixe><clé>?response-content-disposition=…&response-content-type=…&X-Amz-Content-Sha256=UNSIGNED-PAYLOAD&X-Amz-Algorithm=…&X-Amz-Credential=…&X-Amz-Date=…&X-Amz-SignedHeaders=host&X-Amz-Expires=3600&X-Amz-Signature=…` ; `/pfx/` normalisé en `pfx/` ; **aucun contrôle d'existence** (objet absent, émulateur arrêté : 302) ; la réponse de S3 porte la disposition et le type demandés et `Cache-Control: public, max-age=31536000, immutable` | `PresignedRedirect` ; comparaison sans signature ni date |
| AF-T1-4 | `AWS_S3_PUBLIC_URL` : 301 seulement si contenu affichable **et** non forcé (`?download=1` → 302) ; `Location` = URL publique sans `/` final + préfixe + clé ; `Cache-Control: max-age=86400, public` ; **aucun `Content-Disposition` calculé** : le nom `a/b.pdf` donne 301 (et 500 en 302) | `PublicRedirect` ; AF31 limité au 302 et au local |
| AF-T1-5 | `?download=` : `1`, `true`, `TRUE`, `on`, `yes` → téléchargement ; `0`, `false`, vide, sans valeur → affichage ; `abc` → **400 HTML** (`getBoolean`, `BadRequestException`), avant le stockage | paramètre `Download` ; oracle O15 |
| AF-T1-6 | `/uploads/<clé valide>` en `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` → **404 HTML** (route de repli sans méthode), pas 405 (hors Caddy, AF-T1-1) | 404 HTML pour toute méthode refusée |
| AF-T1-7 | 404 HTML (993 octets, `Cache-Control: no-cache, private`, `text/html; charset=UTF-8`, sans `nosniff`) pour : traversées brutes et encodées, `2026/11/abc/x`, `.htaccess`, `%0A` final, hexadécimal en majuscules, nom de 121 caractères, `/uploads/`, `/uploads/2026/`, `/uploads/2026/12/`, `/uploads/<AAAA>/<MM>/<hex>/` (aucun listage), `/uploads//<clé>` ; `%2F` → décodé et servi ; 400 (997 octets) et 500 (1017 octets) : même gabarit | `HtmlNotFound`, `HtmlBadRequest`, `HtmlError` ; SC-ATTACH-007, 015 |
| AF-T1-8 | Noms : original → `name` ; miniature → `grande image.webp` (repli `grande-image.webp`) ; aperçu → `Rapport.pdf` ; ancienne clé → `ancienne.png` ; clé sans ligne → `basename` ; casse différente → branche miniature (`Échéancier été.webp`) avec le type de l'extension de la clé demandée (`application/pdf`) ; en local, fichier de casse différente absent → 404 | C-AF17 confirmé ; SC-ATTACH-035 |
| AF-T1-9 | `/content`, deux pilotes identiques : 200 `Cache-Control: max-age=3600, private`, `Content-Length` = `size` en base, `Content-Type: application/octet-stream`, `nosniff` ; octets identiques à l'original ; `Range` et `If-Modified-Since` ignorés ; `HEAD` servi (mêmes en-têtes) ; carte archivée → 200 | `getAttachmentContent` |
| AF-T1-10 | `/content`, erreurs : 401 Lexik `JWT Token not found` (absent, `Bearer ` vide, `Basic`), `Invalid JWT Token`, `Expired JWT Token`, avec `WWW-Authenticate: Bearer`, **avant** l'identifiant (`abc` sans jeton → 401) ; non-membre et inexistant → 404 `Ressource introuvable.` identiques ; carte, liste, tableau de la liste en corbeille → 404 `Cet élément est dans la corbeille.` (non-membre : `Ressource introuvable.`) ; autre méthode → **405 avant l'authentification**, `{"error":"No route found for \"POST http://<hôte>/api/attachments/<id>/content\": Method Not Allowed (Allow: GET)"}`, sans `Allow` ; identifiants : `0`, `-1`, `99999999999`, `9999` → 404 `Ressource introuvable.` ; `abc`, `1abc` → 404 `The value for the \"id\" route parameter is invalid.` ; `01`, `1.5`, `%201` → **traités comme 1** | DV-12 (D-ATT-7 = a, E12) |
| AF-T1-11 | `/content`, objet absent : local 404 `{"error":"Erreur"}`, S3 500 `Erreur interne du serveur.` ; émulateur arrêté : 500, santé d'`api` toujours 200 ; les journaux d'`api` contiennent alors l'URL S3 et la clé | DV-11 ; R-ATT10 : attachment-service ne journalise ni l'un ni l'autre |
| AF-T1-12 | `/content`, taille en base ≠ taille de l'objet : en-têtes 200 avec `Content-Length` = taille en base, puis objet plus grand → **0 octet** (le premier bloc de 64 Kio dépasse la longueur annoncée), objet plus petit → ses octets ; connexion fermée, corps incomplet dans les deux cas | parité décrite au contrat ; SC-ATTACH-040 (constat) |
| AF-T1-13 | Transport de FrankenPHP : `Server: FrankenPHP Caddy`, `X-Powered-By: PHP/8.4.28`, `Vary: Accept-Encoding`, compression `br`/`gzip`/`zstd` des pages HTML et des redirections si le client l'accepte, `Transfer-Encoding: chunked` au-delà d'environ 2 Kio | en-têtes hors comparaison du miroir (contrat, `x-tranches.T1.mirror`) |
| AF-T1-14 | Pilote local : un lien symbolique placé dans le volume est **suivi** (Caddy et `BinaryFileResponse` servent `/etc/passwd`) ; dossiers `AAAA/MM` créés par `api` en `root` `0755`, fichiers `0644` (lisibles par l'uid 10003) | DV-9 ; M11 reste à mesurer sur le vrai volume |

## 2. Périmètre du service

### 2.1 Dans attachment-service
- Routes publiques : les 8 routes d'AF6 (hors interne).
- Endpoints internes repris au **même contrat** ([effects.internal.yaml](../contracts/openapi/effects.internal.yaml)) : `/internal/attachments/{id}/thumbnail`, `/internal/storage/inspect`, `/internal/storage/release`. Ils implémentent côté fournisseur le `StorageInspectionPort` de board-service (B-ADR-6, justification (d)).
- Stockage (S3 et local), détection du type, miniatures, aperçus Gotenberg, noms de téléchargement, commande de contrôle du stockage.
- Données : lignes de `taskora.attachment` (en place pendant la cohabitation, D-ATT-1) ; schéma technique `attachment` (§4).

### 2.2 Hors périmètre
| Élément | Reste chez | Jusqu'à |
|---|---|---|
| Création des pièces jointes d'un commentaire (`CommentAttachments`) | board-service (B-ADR-6, T4 de board) | fin de la cohabitation ; attachment-service ne fournit que l'inspection |
| Transfert des fichiers Trello (`TrelloFileTransfer`, `/api/boards/{id}/trello-files/**`) | Symfony | import-service (phase 6) ; Symfony reste écrivain du stockage et de `attachment` (D-ATT-10) |
| Couverture (`PATCH /api/cards/{id}` `coverAttachmentId`) | board-service (T2) | — ; attachment-service ne fournit que la miniature |
| Purge de la corbeille | board-service (T5 de board) | — ; attachment-service ne supprime que les objets (`release`) |
| Nettoyage des orphelins (E11, AF28) | personne | D-ATT-12 |
| Quota, limitation de débit (E6), authentification de `/uploads` (E5) | — | gateway (phase 7) ou plus tard (D-ATT-11) |

## 3. Frontière avec board-service

| Sujet | Pendant la phase 4 | Règle |
|---|---|---|
| Table `attachment` | partagée : board-service la **lit** (fiche, compteurs, couverture, clés de purge) et y fait des **INSERT** (fichiers de commentaire, T4 de board, droit accordé par `BOARD_GRANT_COMMENT_FILES=on`) | R-ATT1 : aucune colonne renommée ni réinterprétée ; les lignes créées par board (`comment_id` posé, `thumb_key` nul) sont des pièces jointes ordinaires pour attachment-service (renommage, suppression, aperçu, miniature à la demande) |
| Course sur `storage_key` | board : clé retirée et transaction rejouée (B-ADR-6 point 3) ; attachment-service : sa clé est toujours neuve (128 bits aléatoires), aucune course possible à l'ajout | index unique conservé |
| Historique | `activity` appartient à board ; attachment-service y écrit `attachment` / `attachment_removed` | D-ATT-3 |
| Couverture | `card.cover_attachment_id` écrit par board ; à la suppression d'une pièce jointe, la FK `SET NULL` la retire (AF2) | attachment-service n'a **aucun** droit sur `card` en écriture |
| Contrôle d'accès | appartenance et corbeille lues dans `board_member`, `card`, `board_list`, `board` | D-ATT-2 ; mêmes messages qu'U8-a |
| Miniature de couverture | board → `/internal/attachments/{id}/thumbnail` | servi par Symfony jusqu'à T4 de la phase 4, puis par attachment-service ; même contrat |
| Inspection (B-ADR-6) | board → `/internal/storage/inspect` | idem ; contrat de T4 de board (lecture seule, ≤ 50 clés, clé hors motif → `null` sans appel, erreur du stockage → 500 global) |
| Libération (`StorageKeysReleased`, T5 de board) | board → `/internal/storage/release` par l'outbox (destination `symfony-storage`) | idem ; idempotence par `eventId` dans **chaque** destinataire (un message livré à Symfony puis rejoué vers attachment-service supprime des objets déjà absents : succès, sans effet) |
| Suppression d'une carte, d'une liste, d'un tableau, d'un commentaire | board (cascades InnoDB sur `attachment`) | attachment-service ne voit pas ces suppressions ; il ne met **rien** en cache (R-ATT6) |
| Événements de domaine | `AttachmentAdded`, `AttachmentRemoved` écrits en `HELD` dans l'outbox d'attachment-service (pas de RabbitMQ en phase 4, comme U7-a) | consommés plus tard par notification-service si besoin |

Ordre de dépendance : la reprise des endpoints internes (T4 de la phase 4) suppose que T4 et T5 de board soient **développées** (contrats figés) ; elle ne suppose pas qu'elles soient basculées, puisque les endpoints sont appelés par board-service quel que soit l'amont des routes publiques.

## 4. Schéma cible

### 4.1 Pendant la cohabitation (proposition, sous réserve de D-ATT-1)
- `taskora.attachment` **reste en place** ; Symfony reste seul propriétaire du DDL de `taskora` (R1 de board). Aucune migration Doctrine attendue en phase 4.
- Schéma `attachment` (Flyway, `spring.flyway.schemas=attachment`, `create-schemas=false`, schéma créé par l'init root de Manuel) :
  - `V1__create_outbox_message.sql` : même modèle que `board.outbox_message` (board-migration.md §2), destinations `broker` (`HELD`) seulement en phase 4 ;
  - `V2__create_internal_event_receipt.sql` : `event_id CHAR(36) PRIMARY KEY, type VARCHAR(64), received_at DATETIME(6) COMMENT 'UTC'` pour l'idempotence de `/internal/storage/release` (reçu écrit **après** la suppression réussie, comme Symfony) ;
  - `V3__create_scheduler_lock.sql` : réservé (nettoyage des orphelins si D-ATT-12 le décide), créé dès T0 pour figer le schéma, comme board.
- Aucune clé étrangère entre `attachment` et `taskora`.

### 4.2 Compte MariaDB `attachment` (proposition, dépend de D-ATT-2 et D-ATT-3)
```sql
CREATE DATABASE IF NOT EXISTS attachment CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'attachment'@'%' IDENTIFIED BY '<ATTACHMENT_DB_PASSWORD>';
ALTER USER 'attachment'@'%' IDENTIFIED BY '<ATTACHMENT_DB_PASSWORD>';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'attachment'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON attachment.* TO 'attachment'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON taskora.attachment TO 'attachment'@'%';
-- D-ATT-3 option a : historique dans la transaction de la pièce jointe
GRANT INSERT ON taskora.activity TO 'attachment'@'%';
-- D-ATT-2 option a : contrôle d'accès en lecture directe, colonnes utiles seulement
GRANT SELECT (id, board_id, list_id, deleted_at) ON taskora.card       TO 'attachment'@'%';
GRANT SELECT (id, board_id, deleted_at)          ON taskora.board_list TO 'attachment'@'%';
GRANT SELECT (id, deleted_at)                    ON taskora.board      TO 'attachment'@'%';
GRANT SELECT (board_id, user_id, role)           ON taskora.board_member TO 'attachment'@'%';
-- Présentation de l'auteur ; jamais la colonne password (FA10)
GRANT SELECT (id, email, name, avatar_color, created_at) ON taskora.`user` TO 'attachment'@'%';
FLUSH PRIVILEGES;
```
- Aucun DDL sur `taskora`, aucun droit sur `card` en écriture, `comment`, `notification`, `trello_import_file`. La couverture est retirée par la FK (AF2, à prouver par un IT comme FA10).
- Colonnes vérifiées sur les migrations Doctrine (`card.board_id`, `card.list_id`, `card.deleted_at`, `card.archived_at`, `board_list.deleted_at`, `board.deleted_at`, `board_member.role`) ; BackAli confirme la liste exacte à l'étape 0 de T0 et la prouve par un IT de droits (comme `BoardDbPrivilegesIT`).
- Mot de passe : `ATTACHMENT_DB_PASSWORD` (jamais affiché) ; valeur factice dans `.env.example`.

### 4.3 Fin de cohabitation (hors phase 4, rappel)
Table déplacée dans le schéma `attachment` (`RENAME TABLE`), clés étrangères inter-domaines retirées (`card_id` devient une référence logique ; suppression des lignes sur `CardPurged`/`CommentDeleted` consommés depuis le broker), lectures croisées remplacées. Même étape que board-migration.md §10.

### 4.4 Droits exacts retenus pour le compte `attachment` (BackAli, 08/12/2026, transmis à Manuel)
Ils remplacent la proposition du §4.2, en cohérence avec D-ATT-1 = a, D-ATT-2 = a et D-ATT-3 = a (corrections C-§4.2 du §1.6). Le bloc va dans `docker/mariadb/initdb.d/10-taskora-init.sh`, avec la mécanique du bloc `board` : mot de passe facultatif (vide = schéma et compte ni créés ni modifiés), échappé par `sql_escape`, transmis par l'environnement seulement.
```sql
CREATE DATABASE IF NOT EXISTS attachment CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'attachment'@'%' IDENTIFIED BY '<ATTACHMENT_DB_PASSWORD>';
ALTER USER 'attachment'@'%' IDENTIFIED BY '<ATTACHMENT_DB_PASSWORD>';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'attachment'@'%';
-- Schéma technique (Flyway : outbox_message, internal_event_receipt, scheduler_lock)
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON attachment.* TO 'attachment'@'%';
-- Les blocs suivants ne sont émis que si les 7 tables ET les colonnes listées existent (sinon « OK partiel »)
-- Pièces jointes (D-ATT-1 = a) : ajout, suppression, lecture ; mise à jour de trois colonnes seulement
GRANT SELECT, INSERT, DELETE ON taskora.attachment TO 'attachment'@'%';
GRANT UPDATE (name, thumb_key, preview_key) ON taskora.attachment TO 'attachment'@'%';
-- Historique (D-ATT-3 = a) : insertion seule, colonnes écrites par ActivityLogger
GRANT INSERT (card_id, actor_id, type, data, created_at) ON taskora.activity TO 'attachment'@'%';
-- Contrôle d'accès (D-ATT-2 = a) : lecture des seules colonnes utiles (A-ATT-6)
GRANT SELECT (id, board_id, list_id, deleted_at) ON taskora.card         TO 'attachment'@'%';
GRANT SELECT (id, board_id, deleted_at)          ON taskora.board_list   TO 'attachment'@'%';
GRANT SELECT (id, deleted_at)                    ON taskora.board        TO 'attachment'@'%';
GRANT SELECT (board_id, user_id, role)           ON taskora.board_member TO 'attachment'@'%';
-- Auteur et résolution du jeton (B-ADR-2) ; jamais password ni roles
GRANT SELECT (id, email, name, avatar_color)     ON taskora.`user`       TO 'attachment'@'%';
FLUSH PRIVILEGES;
```
- **Colonnes à contrôler avant d'émettre les droits sur `taskora`** (`information_schema.COLUMNS`, demande de Manuel) : `attachment.(name, thumb_key, preview_key)`, `activity.(card_id, actor_id, type, data, created_at)`, `card.(id, board_id, list_id, deleted_at)`, `board_list.(id, board_id, deleted_at)`, `board.(id, deleted_at)`, `board_member.(board_id, user_id, role)`, `user.(id, email, name, avatar_color)`. Toutes existent dans les migrations de `main` (vérifié le 08/12/2026).
- **Ensemble exact attendu** (`AttachmentDbPrivilegesIT`, égalité stricte des listes ; source `information_schema`) :
  - `USER_PRIVILEGES` : `USAGE` seul ;
  - `SCHEMA_PRIVILEGES` sur `attachment` : `SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES` (8 lignes), aucune sur `taskora` ;
  - `TABLE_PRIVILEGES` : `taskora.attachment` → `SELECT, INSERT, DELETE` (3 lignes), rien d'autre ;
  - `COLUMN_PRIVILEGES` : `attachment` → `UPDATE` sur `name, thumb_key, preview_key` ; `activity` → `INSERT` sur `card_id, actor_id, type, data, created_at` ; `card` → `SELECT` sur `id, board_id, list_id, deleted_at` ; `board_list` → `SELECT` sur `id, board_id, deleted_at` ; `board` → `SELECT` sur `id, deleted_at` ; `board_member` → `SELECT` sur `board_id, user_id, role` ; `user` → `SELECT` sur `id, email, name, avatar_color` (24 lignes).
- **Refus à prouver** : `ALTER TABLE taskora.attachment …`, `CREATE TABLE taskora.x …`, `DROP TABLE …` (1142) ; `SELECT password FROM taskora.user` (1143) ; `SELECT archived_at FROM taskora.card` (1143) ; `UPDATE taskora.card …` (1142) ; `UPDATE taskora.attachment SET storage_key = …` et `SET size = …` (1143) ; `UPDATE taskora.activity …` et `SELECT … FROM taskora.activity` (1142) ; `SELECT … FROM taskora.comment` (1142).
- **Effets à prouver** : `DELETE FROM taskora.attachment WHERE id = <couverture>` remet `card.cover_attachment_id` à `NULL` et `trello_import_file.attachment_id` à `NULL` **sans droit** sur ces tables (AF2, comme FA10) ; `INSERT INTO taskora.activity (card_id, actor_id, type, data, created_at)` réussit (`external_actor` prend `NULL`) ; `UPDATE taskora.attachment SET name = ? WHERE id = ?` réussit.
- **Aucun** droit sur `comment`, `notification`, `push_subscription`, `trello_import_file`, `invitation`, `label`, `checklist_item`, `custom_field*`, ni en écriture sur `card`. Aucun DDL sur `taskora`.
- **T4 (rappel, rien à faire en T0)** : `/internal/attachments/{id}/thumbnail` écrit `thumb_key` (déjà couvert) ; `release` n'écrit que dans `attachment.internal_event_receipt`.

## 5. Règles de cohabitation (R-ATT1 à R-ATT10)

| # | Règle | Vérification proposée |
|---|---|---|
| R-ATT1 | Colonnes de `attachment` inchangées ; même sens (taille en octets, `mime_type` ≤ 120, `name` ≤ 255 points de code, dates de Paris) | IT d'empreinte `information_schema` de `taskora` avant/après démarrage |
| R-ATT2 | Même stockage : même bucket, même préfixe, mêmes options d'écriture (AF13) ou même volume, mêmes droits de fichiers | SC-ATTACH-025 (objets croisés Symfony ↔ attachment-service) |
| R-ATT3 | Même format de clé, même motif, même entropie (AF14) ; une URL `/uploads/<clé>` enregistrée ne change jamais | SC-ATTACH-020, 021 (oracle PHP) |
| R-ATT4 | Mêmes réponses : corps, statuts, messages, en-têtes (AF7–AF11, AF16–AF19), hors divergences décidées | tests miroir (`compat`) par tranche |
| R-ATT5 | Dates `DATETIME` en heure murale `Europe/Paris` (horloge injectée, comme `LegacyClock` de board) ; `AAAA/MM` des clés en heure de Paris | SC-ATTACH-021, 029 |
| R-ATT6 | Aucun état mis en cache entre deux requêtes (appartenance, corbeille, ligne de pièce jointe) | revue ; test « carte mise à la corbeille par board → 404 à la requête suivante » |
| R-ATT7 | Ordre base puis stockage pour les suppressions ; stockage puis base pour les ajouts ; aucun appel réseau dans une transaction (B-ADR-4 point 5) | ArchUnit, IT de panne |
| R-ATT8 | JSON de `activity.data` encodé comme PHP (R5 de board, `PhpJsonEncoder`) | SC-ACTIVITY-008 rejoué sur les entrées d'attachment-service |
| R-ATT9 | Secrets internes : un par appelant (U12) ; jamais de clé AWS hors d'attachment-service et de Symfony | IT de configuration ; revue de compose |
| R-ATT10 | Journaux : ni jeton, ni secret, ni signature d'URL, ni clé AWS ; ni nom de fichier ni clé en `INFO` | SC-ATTACH-028 |

## 6. Tranches proposées (à valider, D-ATT-4)

Le découpage suit le risque : d'abord la lecture (sans écriture, retour arrière trivial), puis les écritures, puis Gotenberg, enfin le port interne de board.

| Tranche | Routes basculées (amont `ATTACHMENT_Tn_UPSTREAM`) | Écrit | Prérequis |
|---|---|---|---|
| **T0 — socle** | aucune | schéma `attachment` | D-ATT-1, 2, 3, 5, 9 décidées ; contrats publiés ; [ordre de travail T0](../specs/phase-4-attachment-workorder-t0.md) |
| **T1 — diffusion et lecture** | `GET|HEAD /uploads/{clé}` ; `GET /api/attachments/{id}/content` | rien | T0 vert ; miroir `/uploads` (302/301/200, en-têtes, noms) vert ; p95 mesuré sur pile jetable |
| **T2 — pièces jointes et téléversements** | `GET|POST /api/cards/{id}/attachments` ; `PATCH|DELETE /api/attachments/{id}` ; `POST /api/uploads` | `attachment`, `activity`, stockage | T1 basculée et stable 48 h ; D-ATT-6, 7 décidées ; miniatures (D-ATT-9) |
| **T3 — aperçus** | `GET /api/attachments/{id}/preview` | `attachment.preview_key`, stockage | T2 basculée ; réseau `converter` ; D-ATT-8 |
| **T4 — port de stockage de board** | internes `/internal/attachments/{id}/thumbnail`, `/internal/storage/inspect`, `/internal/storage/release` (adresse fixe, §7.2) | `attachment.thumb_key`, stockage, reçus | T3 basculée ; T5 de board basculée ; adresse fixe en place (D-ATT-5) ; `V-ATT1` = 0 (DV-6) ; [ordre de travail T4](../specs/phase-4-attachment-workorder-t4.md) |

Après T4 : Symfony ne touche plus au stockage que pour le transfert Trello (jusqu'à import-service). Règle LIFO de retour arrière, comme board : T4 revient avant T3, T3 avant T2, T2 avant T1.

**Pourquoi T1 ne contient pas `GET /api/cards/{id}/attachments`** : la route partage son chemin avec le `POST` de T2 ; la séparer par méthode demanderait un `map` nginx sur `$request_method` en plus de l'expression, pour un gain nul (la liste est aussi lue par la fiche de board-service). Si l'utilisateur préfère, une option T1 bis la met en T1 avec ce `map` (D-ATT-4).

## 7. Routage nginx (Manuel, proposition)

### 7.1 Écoute publique (80)
Même mécanisme que board (board-migration.md §5.2, lot N2) : variables `$upstream_attachment_t1` … `$upstream_attachment_t3`, définies par le fichier d'amonts persistant, clés `ATTACHMENT_T1_UPSTREAM` … `ATTACHMENT_T4_UPSTREAM` ∈ {`api:80`, `attachment:8080`} ajoutées à la liste fermée de `taskora-upstream`. Valeur par défaut : `api:80`.

| Tranche | Emplacement | Remarque |
|---|---|---|
| T1 | `location ^~ /uploads/` : `proxy_pass http://$upstream_attachment_t1;` (URI d'origine transmise) ; en-têtes `nosniff` et CSP **conservés dans nginx** ; `proxy_read_timeout` explicite | le préfixe `^~` doit rester déclaré avant toute expression |
| T1 | `location ~ ^/api/attachments/[^/]+/content$` : **seules `GET` et `HEAD`** suivent `$upstream_attachment_t1` (`map $request_method $attachment_t1_content_upstream`, `default api:80`) ; toute autre méthode reste servie par Symfony | identifiants capturés par `[^/]+` (comme board, E12) ; A-ATT-18 (décision P1 de BackAli confirmée par Paul le 14/12/2026, revue boucle 3 m4) |
| T2 | `location ~ ^/api/(?:cards/[^/]+/attachments\|attachments/[^/]+\|uploads)$` ; `client_max_body_size 105m`, `client_body_timeout 300s`, `proxy_read_timeout 300s`, `proxy_send_timeout 300s` | aucune expression de board ne capture ces chemins (vérifié sur les expressions T1–T5 de board-migration.md §5.2) ; test de routage obligatoire dans les deux sens |
| T3 | `location ~ ^/api/attachments/[^/]+/preview$` ; `proxy_read_timeout 300s` (conversion de 240 s) | |

Marqueur de test : `X-Taskora-Backend: attachment` si `ATTACHMENT_ROUTING_MARKER=on` (CI et recette seulement). Restent sur Symfony : `/api/boards/{id}/trello-files/**`, `/api/import/**`, `/api/notifications/**`, `/api/push/**`, `/api/health`.

### 7.2 Écoute interne (8088) : adresse fixe du port de stockage (T4, D-ATT-5)
Sur le modèle d'U14 : board-service appelle **toujours** `http://web:8088` pour les trois endpoints de stockage ; nginx les achemine vers `$upstream_attachment_t4` (`api:80` ou `attachment:8080`) et les commute par `taskora-upstream set ATTACHMENT_T4_UPSTREAM=…`, sans redémarrer board-service. Emplacements exacts (`location = /internal/storage/inspect`, `location = /internal/storage/release`, `location ~ ^/internal/attachments/[0-9]+/thumbnail$`), méthode `POST` seule, URI fixe transmise sans chaîne de requête (m1), journal sans en-tête ni corps (le secret n'est jamais journalisé). `/internal/notifications` a son propre emplacement et sa propre clé (T3 de notification, N-ADR-13).
Prérequis : une variable de board-service distincte de `SYMFONY_INTERNAL_URL` pour le stockage (nom proposé `STORAGE_INTERNAL_URL`), positionnée une fois à `http://web:8088` ; cela impose **une** recréation de board-service, annoncée, hors bascule (coût et fenêtre à décider, D-ATT-5).
**Calendrier (09/12/2026, A-ATT-12 point 1)** : ces trois emplacements **ne sont pas déclarés en T0** (commit `b133a21`, report maintenu après la fusion de T4 de board) : le test de board `NginxClaimListenerStaticTest#onlyClaimIsRelayed` (U14-T2) exige que le claim soit la seule location relayée de 8088, et board appelle toujours Symfony directement (`SYMFONY_INTERNAL_URL=http://api:80`, B-ADR-16). En T0, ces chemins reçoivent le 404 de nginx. Ils sont ajoutés **en T4 d'attachment**, avec l'amendement autorisé par écrit de ce test de board, puis `STORAGE_INTERNAL_URL`.
**T4 (22/12/2026, A-ATT-26)** : limites par emplacement 32 Kio / 5 s (`inspect`), 4 Kio / 5 s (`thumbnail`), 2 Mio / 25 s (`release`). La recréation de board est commune avec celle de notification T3 si les deux sont prêtes. Ordre complet, sondes et retour : [ordre de travail T4](../specs/phase-4-attachment-workorder-t4.md) §8.

## 8. Bascule et retour arrière

### 8.1 Bascule (chaque tranche, sans gel des écritures, comme U9-a)
1. T-24 h : annonce.
2. T-10 min : attachment-service déployé, sain, non routé ; `--attachment.storage-check` vert (écriture, lecture, suppression d'un objet de contrôle) ; `--attachment.verify=baseline` (§8.3).
3. T0 : `docker compose exec -T web taskora-upstream set ATTACHMENT_Tn_UPSTREAM=attachment:8080`, puis `show` ; `.env` aligné sur `show`. Coupure tolérée : seuil en vigueur de board (§5.2 de board-migration.md).
4. T0+1 : parcours de la tranche avec un compte de recette (envoi, affichage, téléchargement, renommage, suppression, aperçu selon la tranche) ; `--attachment.verify=check`.
5. Surveillance 48 h (§8.4).

### 8.2 Retour arrière
Commutation inverse par la même commande. **Rien à recopier** : table et stockage partagés. Spécificités :

| Tranche | Retour arrière |
|---|---|
| T1 | aucun effet de données |
| T2 | pièces jointes et objets créés par attachment-service lus par Symfony à l'identique (R-ATT2, R-ATT3) ; miniatures éventuellement d'un autre encodeur (D-ATT-9) : affichées de la même façon ; objets orphelins d'une panne : tolérés (comme aujourd'hui) |
| T3 | `preview_key` écrits par attachment-service relus par Symfony ; aucun verrou à libérer |
| T4 | messages `StorageKeysReleased` en attente dans l'outbox de board livrés à Symfony (idempotent, objet absent = succès) ; inspection et miniature reviennent à Symfony à la requête suivante ; board n'est pas recréé, donc `api` doit garder le second secret (un 401 sur `release` est définitif) |

### 8.3 Commande `verify` (lecture seule, nombres seulement)
`--attachment.verify=baseline|check` : V-ATT1 `storage_key` hors motif ; V-ATT2 `thumb_key` ou `preview_key` partagées par deux lignes ; V-ATT3 couverture pointant vers une pièce jointe d'une autre carte ou non image ; V-ATT4 `size` négative ; V-ATT5 outbox `PENDING` > 1 min, `FAILED`. Écarts hérités tolérés tant qu'ils n'augmentent pas. Les requêtes reprennent celles du §9.2.

### 8.4 Surveillance
5xx de la tranche (≥ 1 → analyse) ; 404 sur `/uploads/` (× 2 par rapport à la semaine précédente → vérifier le motif et le stockage) ; latence de `/uploads/` (suivi, cible p95 < 50 ms) ; erreurs du stockage et de Gotenberg (nombre) ; `verify` à T+1 h, +24 h, +48 h. Journaux sans clé, nom de fichier, signature, secret.

## 9. Faits restant à mesurer

### 9.1 Questions à l'utilisateur (valeurs non secrètes, sans lire `.env`)
- **Q1** Pilote de stockage en exploitation : `s3` ou `local` ? Si `s3` : AWS ou service compatible (`AWS_S3_ENDPOINT` renseigné ou non) ?
- **Q2** `AWS_S3_PUBLIC_URL` est-elle renseignée (oui/non) ? (301 public ou 302 présigné.)
- **Q3** La clé utilisée a-t-elle les droits `PutObject`, `GetObject`, `DeleteObject` sur le préfixe, et rien de plus ? Une clé distincte pour attachment-service est-elle souhaitée (D-ATT-9 bis, dans D-ATT-5) ?

### 9.2 Requêtes agrégées (base de travail, lecture seule)
**Qui, quand** : comme U11, Manuel seulement, **uniquement avec l'accord explicite de l'utilisateur donné au moment de la lancer** (un accord antérieur ou général ne suffit pas), session `READ ONLY`, sortie : nombres uniquement, recopiés ensuite dans un tableau « Résultats » de ce document. **Rien n'a été exécuté.** Proposition : avant la répétition de T1 de la phase 4 (D-ATT-10).
```sql
SET SESSION TRANSACTION READ ONLY;
-- M1 volumes et tailles
SELECT COUNT(*) n, COALESCE(SUM(size),0) total_octets, COALESCE(MAX(size),0) max_octets,
       SUM(size = 0) vides, SUM(size > 104857600) au_dela_100mio,
       SUM(thumb_key IS NOT NULL) avec_miniature, SUM(preview_key IS NOT NULL) avec_apercu,
       SUM(comment_id IS NOT NULL) de_commentaire, SUM(uploader_id IS NULL) sans_auteur
FROM taskora.attachment;
-- M3 formats de clé (motif Uploads::KEY_PATTERN)
SELECT SUM(storage_key REGEXP '^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}\\.(png|jpg|gif|webp)$') anciennes,
       SUM(storage_key REGEXP '^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}/[A-Za-z0-9][A-Za-z0-9._-]{0,119}$') nouvelles,
       SUM(storage_key NOT REGEXP '^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}(\\.(png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})$') hors_motif
FROM taskora.attachment;
-- M4 répartition par famille (extension de la clé), nombres seulement
SELECT CASE
  WHEN storage_key REGEXP '\\.(png|jpg|gif|webp)$' THEN 'image'
  WHEN storage_key REGEXP '\\.pdf$' THEN 'pdf'
  WHEN storage_key REGEXP '\\.(docx?|docm|dotx?|odt|ott|rtf|wpd|pages|pptx?|pptm|ppsx?|potx?|odp|otp|key|xlsx?|xlsm|xlsb|ods|ots|numbers)$' THEN 'bureautique'
  WHEN storage_key REGEXP '\\.(mp4|m4v|mov|webm|ogv|mp3|m4a|aac|wav|oga|ogg|opus|flac|weba)$' THEN 'media'
  WHEN storage_key REGEXP '\\.bin$' THEN 'bin'
  ELSE 'autre' END famille, COUNT(*) n, COALESCE(MAX(size),0) max_octets
FROM taskora.attachment GROUP BY famille;
-- M5 longueurs et caractères
SELECT MAX(CHAR_LENGTH(name)) nom_max, SUM(CHAR_LENGTH(name) = 255) nom_255,
       SUM(name <> CONVERT(name USING ascii)) nom_non_ascii, MAX(CHAR_LENGTH(mime_type)) mime_max,
       COUNT(DISTINCT mime_type) types_distincts
FROM taskora.attachment;
-- M6 invariants (0 attendu)
SELECT (SELECT COUNT(*) FROM (SELECT thumb_key FROM taskora.attachment WHERE thumb_key IS NOT NULL GROUP BY thumb_key HAVING COUNT(*) > 1) t) miniatures_partagees,
       (SELECT COUNT(*) FROM (SELECT preview_key FROM taskora.attachment WHERE preview_key IS NOT NULL GROUP BY preview_key HAVING COUNT(*) > 1) p) apercus_partages,
       (SELECT COUNT(*) FROM taskora.card c JOIN taskora.attachment a ON a.id = c.cover_attachment_id WHERE a.card_id <> c.id) couverture_autre_carte,
       (SELECT COUNT(*) FROM taskora.card c JOIN taskora.attachment a ON a.id = c.cover_attachment_id WHERE a.storage_key NOT REGEXP '\\.(png|jpg|gif|webp)$') couverture_non_image;
-- M7 pièces jointes de ressources archivées ou dans la corbeille
SELECT SUM(c.archived_at IS NOT NULL) carte_archivee, SUM(c.deleted_at IS NOT NULL) carte_corbeille,
       SUM(l.deleted_at IS NOT NULL) liste_corbeille, SUM(b.deleted_at IS NOT NULL) tableau_corbeille
FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id
JOIN taskora.board_list l ON l.id = c.list_id JOIN taskora.board b ON b.id = c.board_id;
-- M8 contenus riches qui référencent /uploads/ (images non suivies en base, AF28)
SELECT (SELECT COUNT(*) FROM taskora.card WHERE description LIKE '%/uploads/%') descriptions,
       (SELECT COUNT(*) FROM taskora.comment WHERE content LIKE '%/uploads/%') commentaires,
       (SELECT COUNT(*) FROM taskora.board WHERE description LIKE '%/uploads/%') tableaux;
-- M9 transferts Trello encore à faire (Symfony reste écrivain, D-ATT-10)
SELECT status, COUNT(*) FROM taskora.trello_import_file GROUP BY status;
-- M10 dates : répartition par mois de création (pour le préfixe AAAA/MM)
SELECT DATE_FORMAT(created_at, '%Y-%m') mois, COUNT(*) FROM taskora.attachment GROUP BY mois ORDER BY mois;
```
Noms de colonnes vérifiés sur les migrations. Les requêtes doivent être exécutées **à blanc** sur une base jetable (migrations Doctrine réelles, méthode de board-migration.md §1.1 point 3) avant toute exécution réelle.

### 9.3 Mesures hors base (avec le même accord explicite)
- **M2** Stockage : nombre d'objets et taille totale sous le préfixe, et nombre d'objets sans ligne `attachment` (orphelins, AF27–AF28). Avec S3 : listage seul (`ListObjectsV2`), sortie réduite à deux ou trois nombres. Avec `local` : `find … | wc -l` et `du -s` dans le volume `uploads`. Aucune clé ni nom affichés.
- **M11** Pilote `local` seulement : propriétaire, groupe et mode des dossiers `AAAA/MM` du volume `uploads` (un conteneur non root doit pouvoir écrire dans un dossier créé par `api`).
- **M12** Latence actuelle de `/uploads/` (p50, p95) d'après le journal d'accès de `web`, pour fixer la cible de T1.

## 10. Risques principaux
1. **Diffusion `/uploads`** : toutes les images de l'application en dépendent ; T1 est donc la tranche la plus visible malgré l'absence d'écriture. Parade : miroir exhaustif des en-têtes, répétition, retour arrière en quelques secondes.
2. **Ressources** : 100 Mo en flux, image de 60 Mpx, conversion de 240 s. Le conteneur doit avoir un dossier temporaire sur disque (et non un `tmpfs` en mémoire comme board) et une mémoire dimensionnée (Manuel, T0).
3. **Parité des bibliothèques** : libmagic, GD, `AsciiSlugger`, `HeaderUtils` n'ont pas d'équivalent Java identique (D-ATT-9) ; oracle PHP obligatoire.
4. **Trois écrivains** sur `attachment` (AF3) : index unique et absence de cache (R-ATT6) suffisent, aucune mise à jour concurrente de la même colonne n'étant faite par deux services (sauf `thumb_key` : Symfony par Trello à la création, puis le fournisseur de miniature, idempotent).
5. **Secrets AWS** : un service de plus les détient (D-ATT-5).

## 11. Décisions à soumettre à l'utilisateur
Recommandation de Paul indiquée pour chacune ; **aucune n'est tranchée**.

| Réf. | Question | Options | Recommandation |
|---|---|---|---|
| D-ATT-1 | Données pendant la cohabitation | a. `taskora.attachment` partagée en place + schéma technique `attachment` (comme U6-A) ; b. copie dans `attachment.attachment` avec synchronisation | **a** (aucune reprise, retour arrière sans copie, board lit déjà la table) |
| D-ATT-2 | Contrôle d'accès | a. lecture SQL directe et par colonnes de `board_member`, `card`, `board_list`, `board` ; b. appel synchrone à un endpoint interne de board-service (ce que prévoit l'ADR §2 de backend-hexagonal.md) | **a** pendant la cohabitation (pas de dépendance d'exécution, latence nulle) ; b à la fin de la cohabitation. **Révise** la phrase de l'ADR §2 |
| D-ATT-3 | Historique `attachment` / `attachment_removed` | a. `INSERT` direct dans `taskora.activity`, même transaction (symétrique de B-ADR-6) ; b. appel synchrone à board ; c. événement asynchrone vers board (historique en retard, atomicité perdue) | **a** |
| D-ATT-4 | Découpage et calendrier | a. T0–T4 du §6, bascules **après** T5 de board basculée et ses 48 h (une seule migration en surveillance à la fois) ; b. idem, mais bascule de T1 dès T0 vert, en parallèle de board ; c. T1 bis (liste `GET` en T1, `map` par méthode) | **a** ; le développement de T0 peut commencer dès les décisions prises (aucun effet sur l'exploitation) |
| D-ATT-5 | Port de stockage de board (T4) et secrets | a. adresse fixe `web:8088` (U14), **une** recréation annoncée de board-service pour `STORAGE_INTERNAL_URL`, secret `INTERNAL_SECRET_BOARD_TO_SYMFONY` accepté par les deux destinataires (précédent U14) ; b. idem avec un nouveau secret `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` accepté aussi par Symfony pendant la transition ; c. pas de reprise : Symfony garde ces trois endpoints jusqu'à la fin de la cohabitation (Symfony garde alors les secrets AWS) | **b** (U12 respecté à terme ; un secret par couple appelant–appelé une fois Symfony retiré). Sous-question : clé AWS distincte pour attachment-service (recommandé : oui, droits limités au préfixe) |
| D-ATT-6 | E3 (renommer/supprimer la pièce jointe d'un autre → 400) | a. conserver 400 ; b. corriger en **403** (comme E2 pour les commentaires dans board) | **b**, message inchangé |
| D-ATT-7 | Corrections d'entrée et d'erreur, comme identity et board : `name` non chaîne → 400 `Le champ "name" doit être une chaîne de caractères.` (E17/E22) ; corps non objet ou vide → 400 `JSON invalide.` (E16/E20, U13) ; id non numérique → 404 `Ressource introuvable.` (E12) ; extension conservée même après troncature à 255 (AF11) ; `/content` sur objet S3 absent → 404 au lieu de 500 (AF19) | a. tout corriger ; b. parité stricte ; c. au cas par cas | **a** (divergences voulues, listées dans les tests miroir) |
| D-ATT-8 | Message du 502 de l'aperçu (AF10) | a. parité : `Erreur interne du serveur.` ; b. exposer `La conversion du document a échoué. Téléchargez-le pour l’ouvrir.` (texte de la spec) | **b** si le front l'affiche tel quel, sinon a ; FrontPierre à consulter. Dans tous les cas, attachments.md §2 est corrigé après le miroir |
| D-ATT-9 | Divergences techniques tolérées | a. tolérer : type MIME affiché des fichiers non affichables (libmagic ≠ détecteur Java), translittération du nom dans la clé, octets des miniatures (dimensions, orientation et format WebP exigés) ; b. parité stricte (outil natif libmagic, GD, `cwebp` dans l'image) | **a**, avec corpus et liste d'écarts tenus par l'oracle PHP ; extension finale et drapeau `image` **toujours** identiques |
| D-ATT-10 | Mesures et Trello | a. exécuter §9.2 et §9.3 par Manuel, avec accord explicite au moment de lancer, avant la répétition de T1 ; Symfony reste écrivain (transfert Trello) jusqu'à import-service ; b. autre calendrier | **a** |
| D-ATT-11 | E5 (`/uploads` public) et E6 (`/api/uploads` sans tableau) | a. conservés en phase 4 (compatibilité stricte), revus avec la gateway ; b. traités maintenant | **a** |
| D-ATT-12 | Orphelins (E11, images du texte riche, échecs de `deleteKeys`, PDF d'aperçus concurrents) | a. conservés, mesurés (M2), échecs journalisés en `WARN` (nombre seulement) ; b. tâche de nettoyage planifiée dans attachment-service (comparaison stockage ↔ base, délai de grâce), dans une tranche dédiée après T4 | **a** en phase 4, **b** à décider après la mesure M2. 31/12/2026 : E11 ne crée plus d'orphelins (SC-COMMENT-024) ; **a** reste valable pour ceux d'avant, les images retirées d'une description (celles qui y sont encore sont libérées à la purge, SC-TRASH-021) et les échecs |

Avis de BackAli (architecture) et de Manuel (infrastructure) **non encore recueillis** : ils sont l'étape 0 de l'ordre de travail T0 et peuvent amender ce cadrage avant les décisions.

## 12. Oracle PHP de T0 : liste fermée des fonctions et des entrées (BackAli, 08/12/2026)
Ordre de travail T0, §2 point 4. **BackTesteur écrit le script ; il n'ajoute ni ne retire de fonction sans l'accord écrit de BackAli.** Il peut **ajouter** des entrées (jamais en retirer). Méthode : celle de board (board-migration.md §1.1 point 2, `services/board-service/src/test/resources/php-oracle/generate.sh`, lu sans être modifié), durcie selon l'avis de Manuel §6.

### 12.1 Exécution
- Emplacement : `services/attachment-service/src/test/resources/php-oracle/` : `generate.sh`, `t0-oracle.php`, `t0-cases.json` (entrées), sorties `t0-<fonction>.json` versionnées. Le corpus de fichiers est fabriqué **par le script dans le conteneur** et versionné dans `src/test/resources/corpus/` (fichiers synthétiques, chacun < 64 Kio, aucun fichier réel).
- Conteneur jetable de l'image `taskora-api:latest`, **seulement lue** : `docker run --rm --network none --read-only --tmpfs /tmp:size=64m --cap-drop ALL --security-opt no-new-privileges --entrypoint php -v <php-oracle>:/oracle:ro -v <sortie>:/out` ; **ni `-e` ni `--env-file`**, ni base, ni volume de la pile. `--user 65534:65534` si les sources sont lisibles (sinon retirer l'option et le justifier dans le rapport). Sous le verrou Docker partagé.
- **Garde des sources** avant génération : sha256 dans l'image (`--network none`) comparé à `backend/` du worktree, pour `src/Service/Uploads.php`, `src/Entity/Attachment.php`, `src/Service/DocumentPreview.php`, `src/Service/Presenter.php`, `src/Repository/AttachmentRepository.php`, `src/Controller/AttachmentController.php`, `src/Controller/ApiController.php`, `src/Controller/UploadController.php`, `src/Storage/S3FileStorage.php`, `src/Storage/LocalFileStorage.php`, `src/Storage/StorageFactory.php`, `composer.lock`. Un écart arrête le script (code 1). Dans ce cas, construire `taskora-att-t0-oracle-api:local` depuis `backend/` du worktree (`docker build`, sous le verrou, jamais `compose up`) et relancer avec `ORACLE_IMAGE`.
- **En-tête de chaque JSON** : générateur, ID de l'image, `PHP_VERSION`, version de libmagic (`php -r` : `phpversion('fileinfo')` et la ligne `libmagic` de `php -i`), `GD_VERSION`, `INTL_ICU_VERSION`, versions de `symfony/string` et `symfony/http-foundation` lues dans `composer.lock`, `date_default_timezone_get()`, et les sha256 des sources gardées. La CI ne relance jamais PHP ; le job `attachment-compat` recalcule seulement les sha256 (garde de dérive, AT4).
- **Vrai code seulement** : chaque fonction est **exécutée** depuis `/app/src` et `/app/vendor`. Les méthodes privées ou protégées sont appelées par réflexion ; les entités sont créées par `ReflectionClass::newInstanceWithoutConstructor` et remplies par réflexion. Si une instruction n'est pas isolable (O10, O11), elle est **extraite du fichier source de l'image** par `token_get_all` (de l'instruction de début à celle de fin, bornes citées dans le script) puis évaluée avec les variables liées ; la garde des sources garantit qu'il s'agit du code courant. **Aucune règle n'est recopiée à la main.** Si l'extraction échoue, BackTesteur s'arrête et le signale à BackAli.
- Exceptions : capturées et enregistrées `{"exception": "<classe>", "message": "<message>"}` ; avertissements PHP enregistrés (`set_error_handler`) sans être convertis.
- Entrées binaires et chaînes non UTF-8 : codées en base64 dans `t0-cases.json` (`{"b64": "…"}`) ; sorties idem.

### 12.2 Fonctions (liste fermée) et entrées
| Réf. | Fonction (code réel) | Entrées | Sortie enregistrée | Test Java (SC) |
|---|---|---|---|---|
| O1 | `Uploads::keyFromUrl(string)` | jeu **U** (ci-dessous) | clé ou `null` | `KeyPatternOracleTest` (020) |
| O2 | Correspondance de route de `/uploads/{key}` : `Symfony\Component\Routing\Matcher\UrlMatcher` sur une `RouteCollection` qui contient les deux routes d'`UploadController` (exigence `Uploads::KEY_PATTERN`, puis `/uploads/{any}` en priorité −10), `RequestContext` `GET` | chemins de **U** sous leur forme brute encodée (`%2F`, `%0A`, `%2e%2e`…), tels que `Request::getPathInfo` les transmet | nom de la route trouvée et `key`, ou introuvable | `KeyPatternOracleTest` (020, `matches`) |
| O3 | `Uploads::storeLocal($path, $name)` avec un `FileStorage` **bouchon** qui enregistre `put($key, $path, $mime)` sans rien écrire | couples (fichier du corpus **C**, nom du jeu **N**) de SC-ATTACH-021 et 023, plus chaque fichier de **C** sous son nom naturel | `name`, `mime`, `size`, `image`, partie lisible de la clé (après `<hex>/`, ou `.<ext>` pour une ancienne forme) ; contrôles : `AAAA/MM` = `date('Y/m')` du conteneur, hex `^[a-f0-9]{32}$` remplacé par `<hex>`, clé conforme au motif ; exceptions | `StorageKeyFactoryOracleTest` (021) |
| O4 | `(new finfo(FILEINFO_MIME_TYPE))->file()`, `@getimagesize()` et `mime_content_type()` | chaque fichier de **C** | type, `[largeur, hauteur, type IMAGETYPE]` ou `false`, type de `mime_content_type` | `ContentSniffingOracleTest` (023) |
| O5 | `Uploads::delivery(string $key)` | jeu **K** | `{inline, type}` | `DeliveryRulesOracleTest` (022) |
| O6 | `Uploads::asciiFallback(string $name)` | jeu **N** | chaîne | `ContentDispositionOracleTest` (022) |
| O7 | `HeaderUtils::makeDisposition($d, $name, Uploads::asciiFallback($name))` pour `inline` et `attachment` | jeu **N** | en-tête ou exception | `ContentDispositionOracleTest` (022) |
| O8 | `Attachment::getExtension()` et `Attachment::isImage()` | couples (nom de **N**, clé de **K**) : produit restreint de 40 couples au moins, choisis par BackTesteur et couvrant chaque cas limite | extension, booléen | `AttachmentViewOracleTest` (029) |
| O9 | `DocumentPreview::supports(Attachment)` | mêmes couples que O8, plus un couple par extension de `OFFICE` (27) en majuscules et en minuscules | booléen | `AttachmentViewOracleTest` (029) |
| O10 | Règle de renommage : `ApiController::requireString($body, 'name')` (réflexion), puis les instructions d'`AttachmentController::rename` entre `$ext = pathinfo(` et `$attachment->setName($name);` inclus (extraction O-ext), puis `Attachment::setName` | couples (ancien nom, corps) du jeu **R** | nom final, ou `{"exception": BadRequestHttpException, "message"}` | `RenameRuleOracleTest` (031) |
| O11 | `AttachmentRepository::downloadName` : expression `match ($key) { … }` extraite du source (O-ext) et évaluée avec `$a` (entité synthétique) et `$key` ; le cas « aucune ligne » est représenté par `basename($key)` comme dans `UploadController::show` | lignes du jeu **D** × clés (original, miniature, aperçu, clé de casse différente, clé inconnue) | nom | `DownloadNameOracleTest` (030) |
| O12 | `Presenter::attachment(Attachment)` (Presenter réel, dépendances bouchonnées si nécessaire), sorti par `json_encode` avec les options de `JsonResponse` | lignes du jeu **P** | JSON | `AttachmentViewOracleTest` (029) |
| O13 | Primitives : `pathinfo($s, PATHINFO_EXTENSION)`, `pathinfo($s, PATHINFO_FILENAME)`, `basename($s)`, `trim($s)`, `mb_substr($s, 0, 255)` | jeu **N** et clés de **K** | chaînes | tests unitaires de `PhpPathinfo` et `PhpString` |
| O14 | `(string) (new AsciiSlugger())->slug($s)` | partie « nom sans extension » du jeu **N**, plus `R&D @ maison`, `Ærøskøbing`, `Straße`, `Œuvre`, `Ǆ`, `ﬁchier`, `Москва`, `東京`, `שלום`, `🙂 smile`, `x\u{0301}` | chaîne | `StorageKeyFactoryOracleTest` (021, DV-2) |

### 12.3 Jeux d'entrées
- **U (URL, au moins 60)** : clés valides nouvelles (`2026/11/<hex>/Rapport-final.pdf`) et anciennes (`2026/11/<hex>.png`, `.jpg`, `.gif`, `.webp`, `.jpeg`, `.PNG`) ; préfixe `/uploads/` relatif, URL absolue `https://taskora.exemple.test/uploads/…`, `//hote/uploads/…`, schéma `javascript:` ; chaîne de requête (`?download=1`), fragment (`#x`), les deux ; traversées `../`, `%2e%2e/`, `..%2f`, `/uploads/../uploads/…` ; `/uploads/2026/11/abc/x` ; `/uploads/<32 hex>/.htaccess` ; hexadécimal en majuscules ; nom de 120 et de 121 caractères ; nom commençant par `.`, `-`, `_` ; octet nul (`%00` et brut) ; Unicode (`é`, `東`) dans le nom ; chiffres Unicode (`٢٠٢٦/١١/…`) ; `\n` final, `\r\n` final, `%0A` final ; espace final ; `/uploads/` vide ; `/uploads//2026/…` ; `/UPLOADS/…` ; année ou mois sur 3 et 5 chiffres ; tabulation et autres caractères de contrôle dans le chemin.
- **N (noms, au moins 50)** : `Rapport final.pdf`, `photo.png`, `image.jpeg.exe`, `logo.svg`, `.htaccess`, `...`, `` (vide), `0`, `0.pdf`, `archive.0`, `x.0`, nom de 300 caractères, de 100, 101, 255 et 256 points de code, extension de 10, 11 et 15 caractères, `P.D.F`, `rapport.P.D.F`, `nom avec / barre.txt`, `a\b.txt`, octet nul au milieu, nom tout en caractères non latins (`報告書.pdf`, `отчёт.docx`), `-_.debut.txt`, `Échéancier été.pdf`, `Échéancier été.xlsx`, `rapport "final".pdf`, `a;b.txt`, `100%.pdf`, `R&D.pdf`, `emoji 🙂.png`, `tab\tname.txt`, `  espaces  .pdf`, `nom.`, `.cache`, `archive.tar.gz`, `Rapport`, `rapport.DOCX`, `UTF-8 invalide` (octets `\xC3\x28`), `ﬁchier.pdf`, `Straße.pdf`, `Œuvre.odt`.
- **K (clés, au moins 40)** : une clé par extension `png jpg gif webp pdf`, les 14 extensions audio et vidéo de `MEDIA`, `svg html htm js bin xlsx docx exe`, une clé sans extension, des extensions en majuscules (`PNG`, `Pdf`), `thumb.webp`, `apercu.pdf`, une ancienne clé d'image, `0000/00/<hex>.png`.
- **C (corpus de fichiers, fabriqués par le script)** : PNG ; PNG 10 000 × 7 000 déclaré dans `IHDR` sans données (`png-geant`) ; JPEG sans EXIF ; JPEG avec un `APP1` Exif d'orientation 6 et un `APP1` de 60 Kio avant `SOF0` ; GIF87a ; GIF89a ; WebP `VP8 `, `VP8L` et `VP8X` (GD et octets écrits à la main) ; PDF minimal ; PDF précédé d'un BOM ; HTML ; SVG ; SVG sans déclaration XML ; ZIP ; DOCX, XLSX et ODT minimaux (`ZipArchive`) ; MP4 (boîte `ftyp`) ; MP3 (ID3 + trame) ; texte UTF-8 ; CSV ; JSON ; EML ; fichier vide ; **`png-tronque-apres-ihdr`** (`getimagesize` attendu valide) ; **`png-tronque-dans-ihdr`** (`getimagesize` attendu en échec) ; JPEG renommé `.png` ; PDF renommé `.jpg` ; HTML renommé `.pdf` ; GIF renommé `.webp` ; fichier binaire aléatoire à graine fixe.
- **R (renommage, au moins 25)** : ancien nom `rapport.pdf` avec `Rapport final`, `final.docx`, `  espace  `, 300 caractères sans extension, `nom.`, `.cache`, `x.0`, `0`, chaîne vide, `   ` ; ancien nom `.htaccess`, `Rapport` (sans extension), `archive.tar.gz`, `x.0` ; corps `{}`, `{"name": null}`, `{"name": 12}`, `{"name": true}`, `{"name": false}`, `{"name": ["a"]}`, `{"name": 1.0}`, nom de 253, 254 et 255 points de code sans extension (l'extension ajoutée se perd-elle ?), nom avec `/`.
- **D (lignes pour `downloadName`)** : `name` = `archive.tar.gz`, `.htaccess`, `Rapport`, `Échéancier été.xlsx`, `0`, `x.0`, avec `storage_key`, `thumb_key` et `preview_key` renseignées ou nulles.
- **P (lignes pour `Presenter::attachment`)** : image avec et sans miniature ; PDF ; `.bin` ; ligne de commentaire (`comment_id` posé) ; auteur supprimé (`uploader` nul) ; `rapport.DOCX` ; nom sans extension ; ancienne clé d'image ; `size` = 0 et 2 147 483 647 ; `created_at` = `2026-03-29 02:30:00` (heure inexistante), `2026-10-25 02:30:00` (heure ambiguë), `2026-12-31 23:59:59`, `2026-07-01 12:00:00` ; nom et adresse de l'auteur avec `é`, `/`, `"`, `<`, `&` (options `JSON_HEX_*` de `JsonResponse`).

### 12.4 Corpus ⇒ attentes de T0 (rappel)
- 0 écart sur O1, O2, O5, O6, O7, O10 à O13 ; sur O3, 0 écart sur `name`, `ext`, `image` et la forme de la clé, et sur le slug hors DV-2 ; sur O4, 0 écart d'extension finale et d'`image` (déduits par `DetectedContent`), écarts de type tolérés sur les fichiers non affichables seulement (DV-7), listés.
- Une entrée ajoutée qui révèle un écart non prévu est **signalée** à BackAli : jamais retirée.

### 12.5 Ajouts de T1 (BackAli, 09/12/2026) : fonctions et entrées autorisées
Accord écrit de BackAli pour **quatre** fonctions de plus (liste fermée, même méthode qu'au §12.1 : conteneur jetable de l'image `api`, `--network none`, `--read-only`, `--tmpfs /tmp`, sources gardées par sha256, vrai code seulement), sorties `t1-<fonction>.json` ; aucune entrée de T0 n'est retirée ni modifiée.

| Réf. | Fonction (code réel) | Entrées | Sortie enregistrée | Test Java (SC) |
|---|---|---|---|---|
| O15 | `Request::create('/uploads/x?'.$qs)->query->getBoolean('download')` | jeu **Q** (ci-dessous) | `true`, `false`, ou `{"exception", "message"}` | `DownloadFlagOracleTest` (034, 006) |
| O17 | `(new RedirectResponse($url, 302))->getContent()` | jeu **L** : 10 URL au moins, dont `&`, `'`, `"`, `<`, `>`, `%27`, accents, 2 000 caractères | corps | `RedirectBodyOracleTest` (006, 037) |
| O18 | `BinaryFileResponse::prepare()` puis en-têtes `Content-Range`, `Content-Length`, statut, et octets envoyés (`sendContent` capturé par `ob_start`), sur un fichier de `/tmp` de 300 000 octets (graine fixe) et un fichier vide | jeu **G** : méthode (`GET`, `HEAD`) × `Range` × `If-Range` | `{status, headers, sha256 du corps, longueur}` | `LocalRangeOracleTest` (034) |
| O19 | Résolution de `{id}` de `/api/attachments/{id}/content` : `UrlMatcher` sur la route réelle d'`AttachmentController`, puis `ArgumentResolver` par défaut de Symfony sur `content(int $id, …)` (réflexion) | jeu **I** | entier résolu ou `{"exception", "message"}` | `ContentIdOracleTest` (039, DV-12 : documente l'écart, ne l'impose pas) |

Jeux d'entrées (au moins) :
- **Q** : `download=` suivi de `1`, `true`, `TRUE`, `True`, `on`, `ON`, `yes`, `0`, `false`, `off`, `no`, vide, ` 1 `, `%201%20`, `abc`, `2`, `-1`, `y`, `oui`, `tru%65` ; `download` sans `=` ; `download[]=1` ; `download[a]=1` ; `download=1&download=0` ; `download=0&download=1` ; `Download=1` ; `download=1&download[]=0` ; chaîne vide.
- **L** : URL de l'émulateur et de CloudFront synthétiques (`*.exemple.test`), avec les caractères ci-dessus.
- **G** : `Range` absent, `bytes=0-99`, `bytes=-100`, `bytes=-400000`, `bytes=0-0`, `bytes=0-299999`, `bytes=299990-400000`, `bytes=400000-`, `bytes=400000-500000`, `bytes=5-1`, `bytes=0-9,20-29`, `bytes=abc`, `BYTES=0-9`, `items=0-9`, `bytes=-`, `bytes= 0-9` ; `If-Range` absent, égal à `Last-Modified`, date antérieure, `"etag"` ; fichier vide avec `bytes=0-0`.
- **I** : `1`, `01`, `1.5`, `%201`, `+1`, `1e3`, `0x1`, `abc`, `1abc`, `0`, `-1`, `2147483647`, `2147483648`, `99999999999`, `9223372036854775808`.

Attentes : 0 écart sur O15, O17, O18 (réponses de T1 de `UploadController` et du pilote local) ; O19 ne sert qu'à lister l'écart DV-12 (attachment-service applique E12). Une entrée qui révèle un écart non prévu est signalée à BackAli, jamais retirée.
