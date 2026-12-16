# Cadrage, cohabitation et bascule d'import-service (phase 6)

Auteur : Paul, 16/12/2026. Statut : **cadrage proposé** ; décisions D-IMP-1 à D-IMP-9 proposées au §13, à consigner dans [decisions.md](decisions.md) (délégation de l'utilisateur du 15/12/2026). Aucune action sur l'exploitation.
Références : [trello-import.md](trello-import.md) (SC-IMPORT-001 à 016, référence fonctionnelle), [backend-hexagonal.md](../architecture/backend-hexagonal.md) §2 (import-service), §10 (B-ADR), §11 (A-ATT) ; [board-migration.md](../architecture/board-migration.md) ; [attachment-migration.md](../architecture/attachment-migration.md) §6 (« après T4, Symfony ne touche plus au stockage que pour le transfert Trello ») ; modèle de méthode : [phase-5-notification-cadrage.md](phase-5-notification-cadrage.md). Ordre de travail de T0 : [phase-6-import-workorder-t0.md](phase-6-import-workorder-t0.md).

## 1. Inventaire du comportement Symfony actuel (étape 0)

### 1.1 Méthode
Lecture du code de `backend/` à `236dfde` (origin/main du 16/12/2026) : `ImportController`, `TrelloFilesController`, `TrelloImporter`, `TrelloFileTransfer`, `TrelloImportFile`, `TrelloImportFileRepository`, `ImportTrelloCommand`, `Uploads`, `BoardController::show`, `Presenter::board`, migration `Version20261125154747`. Faits notés IF1…IF24. Aucun fait n'a été mesuré sur la base réelle (§10).

### 1.2 Données
- **IF1** Table `taskora.trello_import_file` : `id` INT AI, `board_id` (FK `board`, `ON DELETE CASCADE`), `card_id` (FK `card`, CASCADE), `trello_id` VARCHAR(24), `url` VARCHAR(1000), `name` VARCHAR(255), `bytes` INT, `date` DATETIME (heure murale de Paris, comme toutes les dates Doctrine), `uploader_id` (FK `user`, `SET NULL`), `cover` TINYINT, `status` VARCHAR(10) ∈ {`pending`, `done`, `failed`}, `error` VARCHAR(255) NULL, `attachment_id` (FK `attachment`, `SET NULL`). Index `uniq_trello_file (board_id, trello_id)`, `idx_trello_file_status (board_id, status)`.
- **IF2** L'import écrit dans `board`, `board_member`, `label`, `board_list`, `card`, `card_label`, `card_assignee`, `checklist_item`, `comment`, `activity`, `trello_import_file`, et met à jour `board.card_seq` ; le transfert écrit dans `attachment`, `card` (`cover_attachment_id`, `cover`, `description`), `comment` (`content`), `trello_import_file`, et dans le stockage (`Uploads::storeLocal`, `Uploads::thumbnail`).
- **IF3** board-service lit déjà `trello_import_file` (droit `SELECT`, `BOARD_READ_TABLES` de `10-taskora-init.sh`) pour `trelloFiles` de `GET /api/boards/{id}` (`remaining` = statut ≠ `done`). La purge de la corbeille (T5 de board) supprime les lignes par cascade.

### 1.3 Import d'un export JSON (`POST /api/import/trello`, `TrelloImporter::import`)
- **IF4** Multipart, champ `file` ; absent ou invalide (dont dépassement de `upload_max_filesize`) → 400 `Fichier manquant ou trop volumineux (20 Mo max).` ; > 20 × 1 048 576 octets → 400 `Fichier trop volumineux (20 Mo max).` ; `json_decode` non tableau (dont scalaire JSON) → 400 `JSON invalide.` ; `name`, `lists`, `cards` absents ou `lists`/`cards` non tableaux → 400 `Ce fichier n'est pas un export JSON de tableau Trello.` (un `[]` JSON passe `is_array` puis échoue ici).
- **IF5** Tout l'import est dans **une** transaction Doctrine (`wrapInTransaction`) ; deux `flush` à l'intérieur ; une exception annule tout (SC-IMPORT-004).
- **IF6** Toutes les listes sont importées, triées par `pos` (tri stable de PHP), position = rang ; listes `closed` archivées à l'instant de l'import (`archivedAt = now`, pas la date Trello). `skippedArchivedLists` vaut toujours 0.
- **IF7** Cartes : seulement celles d'une liste connue ; triées par `[idList, pos]` (comparaison de tableaux PHP : `idList` comparé comme chaîne) ; position par liste pour les cartes ouvertes, **−1** pour les cartes archivées ; numéro = `idShort` s'il est non nul, sinon `++nextFree` à partir du plus grand `idShort` de **toutes** les cartes de l'export (y compris celles de listes inconnues) ; `card_seq` = `nextFree` (E14 corrigé, SC-IMPORT-002) ; `nextCardNumber` = `nextFree + 1`.
- **IF8** Titres tronqués par `mb_substr` (tableau 160, liste 160, carte 255, étiquette 60, élément de checklist 255) ; défauts « Import Trello », « Liste », « Sans titre ». Les conversions `(string)` de PHP s'appliquent aux valeurs non chaînes (nombre → texte, `true` → `"1"`, tableau → `"Array"` + avertissement).
- **IF9** Date de création d'une carte = horodatage des 8 premiers hexadécimaux de l'id Trello (sinon maintenant) ; `archivedAt` d'une carte fermée = `dateLastActivity` ; `due` → `new DateTimeImmutable($c['due'])` ; `dueComplete` → `completed`.
- **IF10** Couleurs : table de 30 couleurs Trello → hexadécimal, défaut `#94a3b8` (étiquettes) ou aucune couverture ; fonds : table de `prefs.background`, défaut `midnight`.
- **IF11** Membres : rapprochés par nom normalisé (`mb_strtolower`, `trim`, translittération `iconv ASCII//TRANSLIT//IGNORE`, espaces réduits) parmi l'importateur et les utilisateurs qui partagent **au moins un tableau** avec lui (y compris tableaux à la corbeille : la requête ne filtre pas `deleted_at`). Les homonymes : le dernier rencontré l'emporte. Rapprochés ajoutés en `member` **sans notification** ni historique.
- **IF12** Pièces jointes Trello : lien simple (pas `isUpload` ou URL hors motif `FILE_URL`) → ligne « - [nom](url) » ajoutée en fin de description sous « Liens (Trello) : » ; fichier `isUpload` au motif `^https://(?:api\.)?trello\.com/1/cards/[a-f0-9]{24}/attachments/[a-f0-9]{24}/download/[^\s]+$` → ligne `trello_import_file` (`pending`) ; `isMalicious` → compté, jamais copié ni listé.
- **IF13** Commentaires : actions `commentCard` d'une carte importée ; auteur rapproché sinon importateur + `externalAuthor` ; date d'origine. Historique : `historyEntries` (types `createCard`, `updateCard`, membres, pièces jointes, étiquettes, checklist) via `ActivityLogger::log(..., date, external)`.
- **IF14** Liens internes `https?://trello.com/c/<8 car.>` réécrits en `/boards/{id}?card={cardId}` dans les descriptions et commentaires importés, **après** le premier `flush` (les ids sont connus).
- **IF15** Aucune notification, aucun événement, aucun message d'outbox n'est produit par l'import.

### 1.4 Vérification des identifiants (`POST /api/import/trello/check`)
- **IF16** Corps JSON (`ApiController::body`) ; `key` `^[a-f0-9]{32}$`, `token` `^[A-Za-z0-9]{32,256}$` après `trim((string) …)` → sinon 400 `Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.` ; appel `GET https://api.trello.com/1/members/me?fields=fullName,username` avec `Authorization: OAuth oauth_consumer_key="…", oauth_token="…"` ; 401 → **422** ; autre que 200 → **502** `Trello ne répond pas correctement (HTTP n). Réessayez plus tard.` ; 200 → `{fullName, username}` (chaînes vides si corps illisible).

### 1.5 Transfert des fichiers (`/api/boards/{id}/trello-files/**`)
- **IF17** Accès : `findForMember` (tableau absent ou à la corbeille, non-membre → 404 depuis U8 = a), puis `canManage` sinon **403** `Seuls les administrateurs du tableau peuvent transférer les pièces jointes Trello.` Contrainte `\d+` sur `{id}`.
- **IF18** `transfer` : boucle tant que le budget de **40 s** n'est pas dépassé **au début** d'un fichier ; prend le premier `pending` par `id` croissant (**sans verrou**) ; `bytes` > 100 Mio → échec « Plus de 100 Mo » ; téléchargement Guzzle (`timeout` 120 s, `connect_timeout` 10 s, 3 redirections HTTPS au plus, `strict`, `Authorization` retiré par Guzzle sur un autre hôte) vers un fichier temporaire ; `Content-Length` > 100 Mio → coupure dès les en-têtes ; 401 → 422 immédiat (fichiers déjà copiés dans la même passe conservés) ; 429 → `retryAfter` = `Retry-After` borné 1..60 (défaut 10), arrêt de la passe ; autre ≠ 200 → échec (404 : « Introuvable sur Trello (supprimé ?) », sinon « Refusé par Trello (HTTP n) ») ; exception réseau Guzzle → « Téléchargement impossible (réseau) » ; **toute autre exception** (stockage, miniature) → échec avec le **message brut de l'exception**.
- **IF19** Succès : `Uploads::storeLocal` (même règle que les pièces jointes : motif de clé, nom, MIME), `Attachment` créée (auteur = membre rapproché ou NULL, `createdAt` = date Trello), miniature si image, couverture posée si `cover` et image et la carte n'en a pas (la couleur est effacée), lien Trello `…/attachments/<trelloId>/(download|previews)/…` réécrit en `/uploads/<clé>` dans les descriptions et commentaires **du tableau**, ligne passée `done` (`attachment_id`), un seul `flush`. **Aucune** entrée d'historique, aucune notification.
- **IF20** `retry` : les 100 premiers échecs (par `id`) repassent `pending` (`error` effacé). `DELETE` : toutes les lignes ≠ `done` ajoutées en liens à la description de leur carte (« Pièces jointes restées sur Trello : »), puis supprimées ; réponse = état.
- **IF21** État : `stats` `{pending, done, failed, total, pendingBytes}` (`pendingBytes` = somme des `bytes` en attente), `failures` = 100 premiers échecs `{id, name, error, cardId}`.
- **IF22** Ligne de commande `app:import-trello <fichier> <email>` : même `TrelloImporter` ; e-mail inconnu ou fichier illisible → code 1 ; un JSON invalide est passé comme `[]` (→ exception 400 levée hors HTTP).

### 1.6 Frontend (inchangé par la phase 6)
- **IF23** `pages/dashboard` (fenêtre d'import), `shared/trello-access.component.ts`, `core/trello-transfer.service.ts` : boucle `transfer` tant que `pending` > 0, pause/reprise, `retryAfter`, 422 → nouvel identifiant demandé ; la barre de progression du tableau lit `trelloFiles` de `GET /api/boards/{id}` (servi par board-service depuis T1 de board).
- **IF24** Délais : `location /api/` de nginx : `proxy_read_timeout 300s`. Une passe de `transfer` peut durer **40 s + 120 s** (dernier fichier commencé à 39,9 s) : jusqu'à ~160 s, sous les 300 s, mais au-delà des « ≤ 45 s » de trello-import.md §5.

### 1.7 Écarts constatés (proposition : corriger dans import-service, divergences voulues listées dans les tests miroir ; voir D-IMP-6)
| # | Comportement Symfony | Risque | Proposition |
|---|---|---|---|
| EI1 | Deux `transfer` simultanés sur le même tableau prennent le même fichier (pas de verrou) → deux pièces jointes et deux objets stockés | doublon visible | prise atomique (`UPDATE … SET status='running', claimed_until=…` conditionnel, ou `SELECT … FOR UPDATE SKIP LOCKED` dans une transaction courte) ; un fichier n'est copié qu'une fois (trello-import.md §4) |
| EI2 | Valeur JSON de type inattendu (`name` tableau, `lists` contenant un scalaire, `idShort` chaîne non numérique, `due` invalide) → avertissement ou exception PHP → **500** et rien d'écrit | 500 sur entrée client | 400 `Ce fichier n'est pas un export JSON de tableau Trello.` (validation de forme avant toute écriture), `due` invalide compris (famille E8/E22) |
| EI3 | Deux cartes de l'export avec le même `idShort` → violation d'unicité → 500 | 500 | la seconde reçoit un numéro libre (`++nextFree`), `card_seq` suit (E14 étendu) |
| EI4 | Exception non Guzzle pendant la copie (stockage, miniature) → message brut de l'exception stocké dans `error` et renvoyé au front | fuite d'informations internes | message fixe « Copie impossible (stockage) » ; détail en journal (sans URL ni identifiants) |
| EI5 | Téléchargement sans `Content-Length` (chunked) : aucune borne pendant le flux | disque rempli | coupure au-delà de 100 Mio lus → échec « Plus de 100 Mo » |
| EI6 | Passe de `transfer` jusqu'à ~160 s (IF24) | délai du proxy | budget total de la passe 45 s, téléchargement en cours abandonné à l'échéance (le fichier reste `pending`, sans échec) |
| EI7 | `check` : erreur réseau vers Trello (DNS, délai) → exception Guzzle non interceptée → **500** | 500 | 502 avec le même message (`HTTP 0` remplacé par « Trello ne répond pas correctement. Réessayez plus tard. ») ; message exact à figer par l'oracle |
| EI8 | `transfer` copie dans une carte **à la corbeille** ou archivée (seul le tableau est contrôlé) | fichier rattaché à une carte supprimée ; libéré par la purge | conservé (parité) : la purge de board libère l'objet ; documenté |
| EI9 | Rapprochement des membres sur les tableaux de l'importateur **à la corbeille** compris (IF11) | élargit légèrement l'annuaire | conservé (parité ; même personnes qu'il a côtoyées) |
| EI10 | Listes fermées archivées à l'instant de l'import, cartes fermées à `dateLastActivity` | incohérence mineure | conservé (parité) |

## 2. Périmètre du service

### 2.1 Dans import-service
Routes `POST /api/import/trello`, `POST /api/import/trello/check`, `GET|DELETE /api/boards/{id}/trello-files`, `POST /api/boards/{id}/trello-files/transfer`, `POST /api/boards/{id}/trello-files/retry` ; analyse et validation de l'export ; rapprochement des membres (lecture) ; client Trello (anti-SSRF, identifiants en mémoire de requête seulement) ; file `trello_import_file` ; commande `--import.trello=<fichier> --import.owner=<email>` (SC-IMPORT-016) ; commande `--import.verify=baseline|check`.

### 2.2 Hors périmètre
Création des entités de tableau (board-service, §3), stockage et miniatures (attachment-service, §3), front (aucun changement), notifications (aucune aujourd'hui, IF15), RabbitMQ (D-IMP-3), suppression de Symfony (fin de cohabitation).

## 3. Frontière avec board-service et attachment-service

Principe : **un seul écrivain par table métier** pendant la cohabitation. Les tables de tableau ont pour écrivain board-service (et Symfony derrière les retours arrière), le stockage a pour écrivain attachment-service (et Symfony). import-service n'écrit que `trello_import_file`.

| Besoin | Symfony aujourd'hui | Cible proposée | Décision |
|---|---|---|---|
| Créer le tableau importé (IF2, IF5–IF14) | `TrelloImporter`, une transaction | import-service analyse et normalise l'export en une commande neutre `TrelloImportCommand/v1` (listes, cartes, numéros, étiquettes, checklists, commentaires, historique, membres rapprochés par id, fichiers en attente) ; **board-service** l'applique dans **une** transaction par l'endpoint interne `POST /internal/imports/trello` (secret `INTERNAL_SECRET_IMPORT_TO_BOARD`), y compris les lignes `trello_import_file` (droit `INSERT` ajouté à `board`) et la réécriture des liens internes ; réponse `{boardId, report-part}` | D-IMP-2 |
| Rapprochement des membres (IF11) | requête Doctrine | import-service lit `board_member` et `user` (colonnes `id`, `name`) en SQL direct, colonne par colonne (comme D-ATT-2 = a) ; board-service revérifie que chaque id rapproché partage un tableau avec l'importateur (défense en profondeur) | D-IMP-2 |
| Copier un fichier (IF19) | `Uploads::storeLocal` + `Attachment` + couverture + liens, un `flush` | import-service télécharge (flux borné) et envoie à **attachment-service** `POST /internal/imports/files` (multipart en flux, secret `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT`, clé d'idempotence `trello-file-<id>`) : stockage, MIME, miniature, ligne `attachment` (auteur, date d'origine), puis, dans la même transaction d'attachment, couverture si absente et réécriture des liens Trello → `/uploads/<clé>` du tableau ; réponse `{attachmentId, key, image}` ; import-service passe la ligne à `done` | D-IMP-4 |
| « Laisser sur Trello » (IF20) | description modifiée + lignes supprimées | board-service `POST /internal/imports/trello/{boardId}/abandon` `{files:[{cardId, name, url}]}` (une transaction : descriptions) puis import-service supprime les lignes ; idempotent par contenu (une ligne déjà ajoutée n'est pas répétée) | D-IMP-2 |
| Accès (IF17) | `findForMember` + `canManage` | lecture SQL directe (`board.deleted_at`, `board_member.role`), messages d'U8-a, 403 gestionnaire | D-IMP-2 |

**Alternative écartée : écriture S3 directe par import-service** (clé AWS de plus, duplication du motif de clé, de Tika/Q-T0-1, des miniatures et de leurs bornes DV-21, deux écrivains du stockage). **Alternative écartée : import-service écrit lui-même les tables de board** (duplication des verrous de numérotation et de position de B-ADR-4, de la projection et de l'historique ; deux écrivains en plus de Symfony). **Alternative écartée : import dans board-service** (contraire au découpage de backend-hexagonal.md §2 ; client HTTP sortant vers Internet dans un service qui n'en a pas, surface SSRF ajoutée à board).

## 4. Schéma cible

### 4.1 Pendant la cohabitation
`taskora.trello_import_file` **partagée en place** (comme U6-A, D-ATT-1, D-NOTIF-1) ; Symfony et import-service la lisent et l'écrivent selon la tranche routée. Schéma technique `import` (Flyway) : `flyway_schema_history`, `file_claim` (`file_id` PK, `claimed_until` DATETIME(3), `owner` CHAR(36)) pour la prise atomique d'EI1 **sans DDL sur `taskora`** (Symfony l'ignore : il ne prend pas de verrou, ce qui reste le cas pendant un retour arrière, documenté au §6 R-I5).

### 4.2 Compte MariaDB `import` (liste exacte fixée par BackAli à l'étape 0)
| Objet | Droits |
|---|---|
| `taskora.trello_import_file` | `SELECT`, `UPDATE (status, error, attachment_id)`, `DELETE` |
| `taskora.board` | `SELECT (id, deleted_at)` |
| `taskora.board_member` | `SELECT (board_id, user_id, role)` |
| `taskora.user` | `SELECT (id, name, email)` (e-mail : commande en ligne seulement) |
| `taskora.card` | `SELECT (id, board_list_id, deleted_at)` (rattachement des échecs à `cardId`) — HYPOTHÈSE : `card_id` de la ligne suffit, à retirer si inutile |
| schéma `import` | tous droits (Flyway) |
Ajout au compte `board` : `INSERT` sur `taskora.trello_import_file` (variante B de G-T4-SQL : `GRANT` additif, aucun `REVOKE`, rejeu de `db-init` avec la variable dédiée). Ajout au compte `attachment` : `UPDATE (description)` sur `card` et `UPDATE (content)` sur `comment`, `UPDATE (cover_attachment_id, cover)` sur `card` (s'il ne l'a pas déjà pour T2).

### 4.3 Fin de cohabitation (hors phase 6)
`trello_import_file` déplacée dans le schéma `import` avec les autres tables au retrait de Symfony.

## 5. Contrat d'API proposé (publié par BackAli à l'étape 0 : `docs/contracts/openapi/import-service.yaml` et `import-service.internal.yaml`)
- Routes publiques : **identiques** à trello-import.md §2 (statuts, corps, messages), sauf divergences D-IMP-6. Multipart : limite 20 Mio côté service (Tomcat `max-file-size` 20 Mio, `max-request-size` 21 Mio) ; au-delà, 400 avec le message de Symfony (pas le 413 par défaut).
- `GET /api/boards/{id}` reste servi par board-service (`trelloFiles` lu en SQL).
- Interne board-service : `POST /internal/imports/trello` (`TrelloImportCommand/v1`, JSON ≤ 64 Mio : un export de 20 Mio normalisé), `POST /internal/imports/trello/{boardId}/abandon`. Interne attachment-service : `POST /internal/imports/files`. Tous en adresse fixe `web:8088` (U14), secret par appelant (U12), comparaison en temps constant.

## 6. Règles de cohabitation (R-I1 à R-I8)
- **R-I1** Une ligne `trello_import_file` créée par Symfony est transférable par import-service et réciproquement (mêmes colonnes, mêmes statuts, même `date` en heure murale de Paris via `LegacyClock`).
- **R-I2** Une copie faite par import-service produit une pièce jointe que Symfony et board-service affichent à l'identique (attachment-service applique les règles de T2).
- **R-I3** Les identifiants Trello ne sont jamais écrits (base, journaux, messages, outbox, traces d'erreur) ; l'en-tête `Authorization` n'est jamais journalisé ni transmis à un hôte autre que `trello.com`/`api.trello.com` (SC-IMPORT-008, 012).
- **R-I4** Aucun appel réseau dans une transaction ; l'appel à attachment-service et à board-service se fait hors transaction d'import-service.
- **R-I5** Retour arrière de T2 : les prises de `import.file_claim` en cours expirent (`claimed_until` ≤ 2 min) ; Symfony ne les voit pas ; un fichier pris par import-service au moment de la commutation peut être copié par Symfony en parallèle (EI1 côté Symfony) : accepté, rare, borné à une passe.
- **R-I6** Idempotence de la copie : clé `trello-file-<id>` chez attachment-service ; un rejeu après une coupure entre la copie et le passage à `done` renvoie la même pièce jointe.
- **R-I7** L'import est atomique (SC-IMPORT-004) : la seule écriture est la transaction de board-service.
- **R-I8** Sortie Internet d'import-service limitée à `trello.com` et `api.trello.com` en HTTPS (liste blanche dans le code, non désactivable par configuration ; refus des adresses résolues privées, comme N-ADR-5) ; réseau `egress` dédié par surcouche compose, comme `notification-egress`.

## 7. Tranches proposées

| Tranche | Routes basculées (`IMPORT_Tn_UPSTREAM`) | Écrit | Prérequis | Risques |
|---|---|---|---|---|
| **T0 — socle** | aucune | schéma `import` | D-IMP-1 à 6 décidées ; contrats publiés ; [ordre de travail T0](phase-6-import-workorder-t0.md) | parité de l'analyseur (oracle PHP) |
| **T1 — import JSON et vérification** | `^/api/import/trello(/check)?$` | via board-service : tout le tableau importé + `trello_import_file` | T0 validée ; endpoint `POST /internal/imports/trello` livré dans board-service (lot board de T1) et déployé ; **T5 de board basculée** et conforme (toutes les tables du tableau servies par board) ; miroir T1 vert (même export → même tableau, champ à champ) ; répétition RB0–RB9 | divergence de l'analyseur ; taille de la commande interne |
| **T2 — transfert des fichiers** | `^/api/boards/[^/]+/trello-files(?:/(?:transfer|retry))?$` | `trello_import_file`, via attachment-service : `attachment`, stockage, couverture, liens | T1 basculée, contrôles T+1 h et T+4 h conformes ; **T2 d'attachment basculée** (et T4 d'attachment, pour que Symfony ne soit plus l'écrivain du stockage hors Trello) ; endpoint `POST /internal/imports/files` livré ; sortie Internet (R-I8) ; e2e de transfert (Trello simulé) | SSRF, jeton, doublons (EI1), délais (EI6) |

Après T2 : Symfony ne sert plus aucune route métier ; reste la fin de cohabitation (gateway, retrait de Symfony). Règle LIFO : T2 revient avant T1.
**Intercalage (comme D-NOTIF-9)** : une seule tranche, tous services confondus, dans sa fenêtre de surveillance (T0 → T+4 h).
**Routage nginx** : aucune expression de board, d'attachment ou de notification ne capture ces chemins (vérifié sur `frontend/nginx.conf` à `236dfde` : le commentaire l. 129 les liste comme restant sur Symfony) ; `client_max_body_size` 21m sur T1, `proxy_read_timeout 300s` sur les deux.

### 7.1 Critères de bascule (chaque tranche)
Comme phase-5-notification-cadrage.md §7.1 : scénarios critiques `validé` dans traceability.md ; RB0–RB9 réussie sur pile jetable ; `--import.verify=baseline` à T-10 min ; go de l'utilisateur au moment de lancer (ou règle en vigueur à cette date) ; 0 × 5xx et ≤ 5 sondes sans réponse par route.

## 8. Bascule, retour arrière, répétition
- **Bascule** : `docker compose exec -T web taskora-upstream set IMPORT_Tn_UPSTREAM=import:8080`, `show` ; contrôle à chaud T0+1 min (compte de recette : import de l'export de référence, vérification ; T2 : transfert de 5 fichiers depuis le Trello **simulé** de recette — jamais un vrai compte Trello sans accord) ; `verify=check` à T+1 h et T+4 h (rythme D-NOTIF-8).
- **Retour arrière** : même commande, `api:80`. T1 : aucun effet (les tableaux créés sont des tableaux ordinaires). T2 : lignes `pending`/`failed`/`done` relues par Symfony à l'identique ; prises expirées (R-I5).
- **Répétition RB0–RB9** : pile neuve `-p taskora-import-rehearsal`, Trello simulé (WireMock derrière un nom de la liste blanche résolu dans la pile, profil de test seulement), émulateur S3, données `@exemple.test`, `down -v` à la fin, sous le verrou Docker. RB5 = écritures croisées (une file créée par Symfony transférée par import-service, et l'inverse).

### 8.1 Commande `verify` (lecture seule, nombres seulement)
| # | Invariant | Attendu |
|---|---|---|
| V-I1 | lignes `trello_import_file` `done` sans `attachment_id` | hérités tolérés, sans hausse |
| V-I2 | lignes dont `card_id` n'appartient pas à `board_id` | 0 |
| V-I3 | statut hors {`pending`, `done`, `failed`} | 0 |
| V-I4 | URL hors motif `FILE_URL` | 0 |
| V-I5 | deux pièces jointes de même nom et même date sur la même carte, créées à moins de 5 s (doublon EI1) | sans hausse |
| V-I6 | tableaux dont `card_seq` < plus grand numéro de carte (E14) | 0 |
| V-I7 | prises `import.file_claim` expirées depuis plus de 10 min | 0 |

## 9. Risques principaux
1. **SSRF** par un export forgé (SC-IMPORT-012) : liste blanche stricte, motif d'URL, redirections HTTPS ≤ 3 vers la liste blanche seulement (plus strict que Guzzle, qui suit toute redirection HTTPS : divergence voulue, D-IMP-6), refus des adresses privées à la résolution.
2. **Jeton Trello** (SC-IMPORT-008, 011) : en mémoire de requête seulement, jamais dans un objet journalisable (`toString` masqué), test de recherche de la clé de test dans journaux, base, réponses et corps internes.
3. **Atomicité** (SC-IMPORT-004) : la transaction unique est chez board-service ; import-service ne crée rien avant la réponse de board ; un échec de board → aucune ligne.
4. **card_seq** (E14, SC-IMPORT-002, EI3) : calcul dans l'analyseur (pur, testé par oracle) **et** contrôle par board-service (le numéro attribué ne peut pas dépasser `card_seq`), V-I6.
5. **Taille** : export de 20 Mio, 5 000 cartes en < 60 s ; la commande interne est en mémoire des deux côtés (borne 64 Mio, `mem_limit` à mesurer).
6. **Doublons de copie** (EI1, R-I5) : prise atomique + idempotence d'attachment.
7. **Dépendance d'ordre** : T1 d'import exige T5 de board basculée ; T2 exige T2 et T4 d'attachment : import est la **dernière** migration de service avant la gateway.

## 10. Faits restant à mesurer (base de travail, lecture seule, avec l'accord en vigueur au moment de les lancer)
- **I1** nombre de lignes `trello_import_file` par statut ; **I2** lignes `pending`/`failed` de plus de 30 jours ; **I3** plus grand `bytes` ; **I4** tableaux avec `card_seq` < max(`number`) (E14 hérité) ; **I5** URL hors motif (attendu 0) ; **I6** `done` sans `attachment_id`.
Aucun appel à Trello réel n'est fait par l'équipe ; la parité du client se prouve contre un Trello simulé et l'oracle PHP de Guzzle (redirections, en-têtes).

## 11. Exigences non fonctionnelles
- Performance : import de 5 000 cartes < 60 s de bout en bout ; une passe de `transfer` ≤ 45 s (EI6) ; mémoire bornée en flux pour les fichiers (100 Mio jamais en mémoire).
- Sécurité : R-I3, R-I8 ; secrets internes par appelant ; conteneur non root, lecture seule, `cap_drop ALL` (comme notification).
- Journaux : id du tableau et du fichier, statut, durée ; jamais URL complète, nom de fichier, clé, jeton, en-tête.
- Accessibilité : inchangée (front non modifié).

## 12. Scénarios de cohabitation (T0 à T2)

### SC-IMPORT-017 — Aucune route basculée au démarrage (critique)
Étant donné la pile avec import-service démarré
Quand on appelle les 6 routes d'import sans changer `IMPORT_T1_UPSTREAM`/`IMPORT_T2_UPSTREAM`
Alors toutes sont servies par Symfony (marqueur `X-Taskora-Backend` en recette)
Validation : compat (routage) [back], CI [Manuel] — Acceptation : 6/6 sur Symfony

### SC-IMPORT-018 — Analyseur à la parité PHP (critique)
Étant donné les exports de la fixture de référence et un corpus de cas limites (titres longs, `idShort` absents ou en double, couleurs inconnues, dates hors format, membres homonymes, liens internes)
Quand import-service les normalise
Alors la commande produite donne, une fois appliquée, le même tableau que `TrelloImporter` champ à champ (oracle généré par le vrai PHP de l'image `api`), hors divergences D-IMP-6 nommées
Validation : unitaire + oracle [back] — Acceptation : 0 écart non nommé

### SC-IMPORT-019 — Miroir de l'import (critique)
Étant donné le même export importé une fois par Symfony et une fois par import-service (T1 commutée), sur deux jumeaux
Quand on compare les deux tableaux (listes, cartes, numéros, `card_seq`, étiquettes, checklists, commentaires, historique, membres, file de fichiers) et les réponses `{boardId, report}`
Alors ils sont identiques aux ids près
Validation : compat [back] — Acceptation : 0 écart non nommé

### SC-IMPORT-020 — Atomicité répartie (critique)
Étant donné board-service qui échoue au milieu de l'application (panne simulée, interblocage, délai)
Quand on importe
Alors aucune ligne n'existe dans aucune table et import-service répond 5xx sans rien réessayer en double ; un nouvel essai réussit
Validation : intégration [back] — Acceptation : base inchangée

### SC-IMPORT-021 — Copie unique sous concurrence (critique, EI1)
Étant donné 20 fichiers en attente et deux onglets qui appellent `transfer` en même temps
Quand les deux boucles se terminent
Alors 20 pièces jointes exactement, 20 objets, aucune ligne `done` sans pièce jointe
Validation : intégration (Trello simulé, émulateur S3) [back] — Acceptation : V-I5 = 0

### SC-IMPORT-022 — Reprise après coupure entre copie et `done` (important, R-I6)
Étant donné une copie réussie chez attachment-service et import-service arrêté avant de marquer la ligne
Quand la passe suivante reprend le fichier
Alors attachment-service renvoie la même pièce jointe (idempotence) ; aucune seconde pièce jointe
Validation : intégration [back] — Acceptation : 1 pièce jointe

### SC-IMPORT-023 — Écritures croisées (critique)
Étant donné une file créée par Symfony (T1 sur Symfony) puis transférée par import-service (T2 commutée), et l'inverse
Quand on compare les pièces jointes, couvertures et liens réécrits
Alors identiques à ceux d'un transfert entièrement Symfony
Validation : compat [back], répétition RB5 [Manuel] — Acceptation : 0 écart non nommé

### SC-IMPORT-024 — Retour arrière sans effet (critique)
Étant donné T2 commutée avec 10 fichiers en attente dont 3 pris
Quand on revient à `api:80` puis que le front continue la boucle
Alors Symfony copie les fichiers restants, les prises expirent, aucun fichier n'est perdu ; au plus une copie double sur un fichier pris pendant la commutation (R-I5, consignée)
Validation : répétition RB4 [Manuel] — Acceptation : file vide, doublons ≤ 1

### SC-IMPORT-025 — Commande `verify` (important)
Étant donné une base de jeu avec un cas de chaque invariant V-I1 à V-I7
Quand on lance `--import.verify=baseline` puis `check`
Alors les nombres sont exacts, code 2 dès qu'un invariant monte, aucune valeur métier n'est affichée
Validation : intégration [back] — Acceptation : sorties exactes

### SC-IMPORT-026 — Sortie Internet restreinte (critique, R-I8)
Étant donné un export dont les URL et les redirections visent une adresse privée, un autre hôte ou du HTTP
Quand on transfère
Alors aucune connexion n'est ouverte hors liste blanche (résolveur de test, comme SC-NOTIF-014) ; `Authorization` jamais envoyé ailleurs
Validation : sécurité [back] — Acceptation : 0 connexion hors liste

### SC-IMPORT-027 — Passe bornée (important, EI6)
Étant donné un Trello simulé qui sert un fichier lentement (100 Mio à 1 Mio/s)
Quand on appelle `transfer`
Alors la réponse arrive en ≤ 45 s, le fichier reste `pending` sans échec, la passe suivante le reprend
Validation : intégration [back] — Acceptation : durée et statut

## 13. Décisions de Paul proposées (délégation du 15/12/2026)

| Réf. | Décision proposée | Motif | Alternative écartée |
|---|---|---|---|
| D-IMP-1 | Données : `taskora.trello_import_file` partagée en place + schéma technique `import` | même modèle qu'U6-A, D-ATT-1, D-NOTIF-1 ; retour arrière sans copie | copie dans `import` avec synchronisation (deux sources de vérité pendant les retours arrière) |
| D-IMP-2 | Écritures du tableau importé par board-service (endpoint interne `POST /internal/imports/trello`, une transaction, commande neutre `TrelloImportCommand/v1`) ; import-service n'écrit que la file | un seul écrivain des tables de tableau ; atomicité SC-IMPORT-004 tenue par une transaction locale ; verrous B-ADR-4 réutilisés | import-service écrit les tables de board en JDBC (duplication des verrous et de l'historique, troisième écrivain) ; import logé dans board-service (sortie Internet dans board) |
| D-IMP-3 | Pas de RabbitMQ ; appels internes synchrones en adresse fixe `web:8088`, secrets par appelant (`INTERNAL_SECRET_IMPORT_TO_BOARD`, `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT`) | précédents U7-a, D-NOTIF-2 = a, U12, U14 ; aucun composant nouveau | événement `TrelloImportCompleted` sur RabbitMQ (rien ne le consomme aujourd'hui) |
| D-IMP-4 | Fichiers copiés par attachment-service (`POST /internal/imports/files`, flux, idempotence `trello-file-<id>`, couverture et réécriture des liens dans sa transaction) | un seul écrivain du stockage ; règles de T2 (MIME, miniatures, bornes) réutilisées ; aucune clé AWS pour import | écriture S3 directe par import-service |
| D-IMP-5 | Tranches T0 (socle), T1 (import et `check`), T2 (transfert) ; T1 après T5 de board basculée ; T2 après T2 et T4 d'attachment ; intercalage « une seule tranche en surveillance » ; rythme D-NOTIF-8 | dépendances réelles des écritures ; même cadence que les autres services | une seule tranche (risque SSRF et jeton mêlés à l'import) |
| D-IMP-6 | Écarts EI1 à EI7 corrigés dans import-service (divergences voulues nommées dans les tests miroir) ; EI8 à EI10 conservés ; redirections limitées à la liste blanche | erreurs serveur et doublons sur entrée client, comme D-NOTIF-7 = a ; EI8–EI10 sans risque | parité stricte (500 reproduits) |
| D-IMP-7 | Commande en ligne reprise (`--import.trello`, `--import.owner`) par le même cas d'utilisation ; SC-IMPORT-016 reste secondaire | parité des moyens d'exploitation ; coût faible | abandon de la commande (outil d'exploitation perdu au retrait de Symfony) |
| D-IMP-8 | SC-IMPORT-015 relu avec U8 = a : Bob (non-membre) → **404** `Tableau introuvable.`, Carla → 403 | E1/U8 en vigueur dans Symfony depuis T1 de board ; la spec date d'avant | garder 403 pour le non-membre (contredit E1) |
| D-IMP-9 | Mesures I1–I6 en lecture seule avant la répétition de T1, nombres seulement, sous la règle d'accord en vigueur | précédents U11, D-ATT-10, D-NOTIF-10 | aucune mesure (V-I1, V-I6 sans référence) |

### 13.1 Questions qui exigent l'utilisateur
- **Q-I1** Un compte Trello de recette (clé et jeton en lecture seule, tableau de test) est-il disponible pour le contrôle à chaud de T2 ? Sinon le contrôle à chaud se limite au Trello simulé et le premier vrai transfert est celui d'un utilisateur. Aucun agent ne crée ni ne lit ces identifiants.
- **Q-I2** Le transfert Trello est-il encore utilisé (I1) ? Si la file est vide et que l'utilisateur n'en veut plus, T2 peut se réduire au service des routes sans optimisation (ou la fonctionnalité être retirée : décision métier, non prise par Paul).
