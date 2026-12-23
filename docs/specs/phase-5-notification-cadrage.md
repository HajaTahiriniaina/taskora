# Cadrage, cohabitation et bascule de notification-service (phase 5)

Auteur : Paul, 11/12/2026. Branche : `docs/cadrage-notification` (depuis `origin/main` `b0c1c20`). **Statut : cadrage, à valider.** Aucune décision n'est prise : les points à trancher sont **D-NOTIF-1 à D-NOTIF-10** ([decisions.md](decisions.md), section du 11/12/2026).
Modèles : [attachment-migration.md](../architecture/attachment-migration.md) (cadrage de la phase 4) et [board-migration.md](../architecture/board-migration.md) (tables partagées en place, bascule par commutation nginx, outbox, endpoints internes). Spécification fonctionnelle de référence : [notifications-push.md](notifications-push.md) (SC-NOTIF-001 à 007, SC-PUSH-001 à 010). Ordre de travail de la première tranche : [phase-5-notification-workorder-t0.md](phase-5-notification-workorder-t0.md).
Ce document est rangé dans `docs/specs/` (livrables de Paul). Les ADR (`N-ADR-n`) et les contrats OpenAPI restent à écrire par BackAli dans `docs/architecture/backend-hexagonal.md` et `docs/contracts/openapi/` à l'étape 0 de T0 ; le §5 en donne la proposition.
Aucun secret, aucune valeur de `.env`, aucune donnée personnelle : les variables sont citées par leur **nom** seulement.

## 1. Inventaire du comportement Symfony actuel (étape 0)

### 1.1 Méthode
Lecture seule du code de `main` (`b0c1c20`) : `backend/src` (entités, dépôts, contrôleurs, services, abonné d'événements, commande), `backend/migrations`, `backend/config/services.yaml`, `backend/composer.lock` (versions), `docker-compose.yml`, `frontend/nginx.conf`, `frontend/src/app/core/{notification,push,api}.service.ts`, `services/board-service` (producteur de `NotificationRequested`), contrats `symfony.internal.yaml` et `board-service.internal.yaml`. **Aucune** base interrogée, **aucune** commande Docker, aucun service push appelé. Les faits marqués « à confirmer par le miroir » sont des déductions de lecture que les tests de compatibilité de T0/T1 doivent figer avant toute bascule.

### 1.2 Données

| # | Fait | Source | Conséquence |
|---|---|---|---|
| NF1 | Table `taskora.notification` : `id INT AUTO_INCREMENT`, `recipient_id INT NOT NULL` (FK `user`, `CASCADE`), `actor_id INT NULL` (FK `user`, `SET NULL`), `type VARCHAR(40)`, `message VARCHAR(500)`, `is_read TINYINT`, `created_at DATETIME` (heure murale de Paris), `board_id INT NULL` (FK `board`, `CASCADE`), `card_id INT NULL` (FK `card`, `CASCADE`). Index `(recipient_id, is_read)`, `(recipient_id)`, `(actor_id)`, `(board_id)`, `(card_id)`. Collation `utf8mb4_unicode_ci` | migration `Version20261125070204` ; entité `Notification` | mêmes règles que R3/R4 de board : identifiants `INT` exposés tels quels, dates en heure de Paris (`LegacyClock`) |
| NF2 | Table `taskora.push_subscription` : `id INT`, `user_id INT NOT NULL` (FK `user`, `CASCADE`), `kind VARCHAR(10)` (`web` seulement), `endpoint LONGTEXT`, `endpoint_hash VARCHAR(64)` **unique** (`uniq_push_endpoint`, SHA-256 hexadécimal minuscule de l'endpoint), `p256dh VARCHAR(200)`, `auth VARCHAR(100)`, `device VARCHAR(120) NULL`, `created_at DATETIME`, `last_success_at DATETIME NULL` | migration `Version20261125165023` ; entité `PushSubscription` | l'unicité porte sur le hachage, pas sur l'endpoint ; une ligne par navigateur |
| NF3 | Table `taskora.internal_event_receipt (event_id CHAR(36) PK, type VARCHAR(64), received_at DATETIME)` : reçus de `POST /internal/notifications` (type `NotificationRequested`), écrits **dans la transaction** des notifications | migration `Version20261128000100` ; `InternalNotificationController::notify` | l'idempotence d'un message d'outbox livré une fois à Symfony puis rejoué ailleurs dépend de **cette** table (D-NOTIF-3) |
| NF4 | Volumes connus (mesure 2 de board, 07/12/2026) : 13 lignes `notification`. Aucun volume connu pour `push_subscription` ni `internal_event_receipt` | board-migration.md §1.4 (F1) | mesures N1–N7 (§10) avant la répétition de T1 |
| NF5 | Écrivains de `notification` : `Notifier::notify` (appelé par `BoardController::addMember`, `removeMember`, `CardController::update` (échéance), `move`, `toggleAssignee`, `comment`, `InvitationClaimer::claim`) et `InternalNotificationController` ; `UPDATE is_read` et `DELETE` par `NotificationController` ; cascades (`user`, `board`, `card`). Lecteurs : `NotificationController`, `Presenter::notification` | code | pendant la cohabitation, **deux écrivains** : notification-service et Symfony (actions encore servies par Symfony, retours arrière des tranches de board) |
| NF6 | Écrivains de `push_subscription` : `PushController` (création, rattachement au compte courant, suppression), `PushSender::report` (`last_success_at`, suppression sur 404/410) ; cascade `user` | code | les deux expéditeurs (Symfony et notification-service) peuvent supprimer le même abonnement expiré : suppression idempotente exigée |

### 1.3 Déclencheurs et messages consommés

| # | Fait | Source | Conséquence |
|---|---|---|---|
| NF7 | **7 types** : `board_invite`, `member_joined`, `member_removed`, `card_assigned`, `card_moved`, `card_due`, `card_comment`. Le **message est composé par l'appelant** (texte français exact, ≤ 500 caractères) ; `Notifier` ne compose rien | `Notifier`, `InternalNotificationController::TYPES` | notification-service ne compose aucun texte tant que les messages viennent de board-service (D-NOTIF-2) |
| NF8 | Règles de `Notifier::notify` : destinataire nul ignoré ; **acteur exclu** ; doublons retirés (par id) ; une ligne `Notification` par destinataire ; un envoi Web Push mis en file par destinataire **si VAPID est configuré** | `Notifier` l. 20–38 | SC-NOTIF-002 ; reproduit par l'endpoint interne |
| NF9 | Depuis T1 de board (basculée le 07/12/2026), `board_invite`, `member_joined`, `member_removed` arrivent par l'outbox de board-service : message `NotificationRequested` (destination `symfony-notifications`, `{eventId, type, actorId, recipientIds[1..500], message, boardId?, cardId?}`) livré à `POST /internal/notifications` de Symfony (`SYMFONY_INTERNAL_URL=http://api:80`, **adresse non commutable**), secret `INTERNAL_SECRET_BOARD_TO_SYMFONY`, connexion 1 s, lecture 3 s ; 2xx livré ; 400, 401, 409 définitif ; 404, 408, 429, 5xx, délai rejouables (5 s doublés, plafond 5 min, sans limite). T2 (`card_assigned`, `card_moved`, `card_due` si la date **change**, E32) et T4 (`card_comment`, découpé par 500 destinataires) suivront le même chemin à leur bascule | `SymfonyNotificationClient`, `OutboxDeliveryService`, B-ADR-5, B-ADR-14 point 8, B-ADR-16 point 6 | reprendre `/internal/notifications` impose une **adresse fixe commutable** et un secret (D-NOTIF-4) ; le contrat `NotificationRequested/v1` est figé |
| NF10 | Endpoint interne : secret (401 `Accès interne refusé.`) ; corps objet JSON (400 `JSON invalide.`) ; champs `eventId`, `type`, `actorId`, `recipientIds`, `message` présents (400 `Le champ "<nom>" est obligatoire.`, `actorId` seul peut être `null`, `""` refusé) puis valides (400 `Le champ "<nom>" est invalide.` : UUID insensible à la casse, type parmi les 7, entiers JSON ≥ 1, 1 à 500 destinataires, message chaîne ≤ 500 points de code, `boardId`/`cardId` entiers ≥ 1 ou nuls). Une transaction : reçu `eventId` (minuscules) puis notifications ; **reçu déjà présent → 200 `{created:0}`** ; tableau ou carte fourni mais disparu → reçu écrit, 200 `{created:0}` ; destinataire inconnu ignoré ; conflit 1020/1213 rejoué 3 fois dans la requête ; livraison concurrente du même `eventId` → 200 `{created:0}` ; push mis en file retiré si la transaction échoue | `InternalNotificationController` | contrat repris **à l'identique** (SC-NOTIF-026) ; l'écart « tableau dans la corbeille » n'existe pas (la notification est créée) |
| NF11 | **Aucun** bus de messages (ni Messenger, ni RabbitMQ) ; **aucun** e-mail ; **aucun** temps réel serveur (ni Mercure, ni WebSocket, ni SSE). Le temps réel perçu = sondage du front toutes les 15 s (`GET /api/notifications/unread-count`, puis `GET /api/notifications` si le compteur monte, avec un toast) + bannières Web Push | recherche dans `backend/src`, `backend/config`, `frontend/src` ; `notification.service.ts` | `unread-count` est la route la plus sollicitée du service (un appel toutes les 15 s par onglet ouvert) : objectif de latence au §8 |
| NF12 | Les événements de domaine de board (`MemberAdded`, `CommentPosted`, `MemberMentioned`…) et d'attachment (`AttachmentAdded`, `AttachmentRemoved`) sont écrits en `HELD` et **consommés par personne** ; aucun ne produit de notification | B-ADR-5, attachment-migration.md §3 | une consommation directe des événements (cible de backend-hexagonal.md §2) suppose RabbitMQ : hors cohabitation (D-NOTIF-2) |

### 1.4 Routes publiques, visibilité, pagination, marquage

| # | Fait | Source | Conséquence |
|---|---|---|---|
| NF13 | 10 routes publiques (JWT) : `GET /api/notifications`, `GET /api/notifications/unread-count`, `POST /api/notifications/{id}/read`, `POST /api/notifications/read-all`, `DELETE /api/notifications/{id}` ; `GET /api/push`, `POST /api/push/subscriptions`, `DELETE /api/push/subscriptions`, `DELETE /api/push/devices/{id}` (`\d+`), `POST /api/push/test`. Aucune contrainte `\d+` sur les `{id}` de `/api/notifications` (paramètre typé `int`) | contrôleurs | id non numérique : statut **à confirmer par le miroir** (famille E12, EN4) |
| NF14 | **Visibilité** : un utilisateur ne voit, ne marque et ne supprime que **ses** notifications (`recipient`) ; aucune règle d'appartenance au tableau n'est relue (un membre retiré garde ses anciennes notifications et voit encore `boardTitle`) | `NotificationController`, `NotificationRepository` | aucune lecture de `board_member` nécessaire |
| NF15 | **Pagination** : aucune. `GET /api/notifications` = `{unread, items}` où `items` = les **40 plus récentes** (`created_at DESC`, **sans second critère** : ordre arbitraire entre deux notifications de la même seconde) et `unread` = toutes les non lues. Aucune purge des notifications (la table croît sans limite, hors cascades) | `NotificationRepository::latestFor`, `countUnread` | ordre déterministe `created_at DESC, id DESC` (R-N8) ; pagination et rétention hors périmètre |
| NF16 | **Marquage** : `POST /{id}/read` → 200 avec la notification ; `POST /read-all` → `UPDATE … SET is_read = 1 WHERE recipient_id = :moi` (toutes, lues ou non) → 200 `{unread:0}` ; `DELETE /{id}` → 204. Le front est **optimiste** et ignore l'échec | contrôleur ; `notification.service.ts` | un échec serveur est invisible pour l'utilisateur jusqu'au rechargement (voir EN1) |
| NF17 | Représentation : `{id, type, message, read, actor, boardId, boardTitle, cardId, createdAt}` ; `actor` = `{id, name, email, avatarColor}` ou `null` (compte supprimé) ; `boardTitle` lu sur `board` (même si le tableau est dans la corbeille) ; `createdAt` en ATOM avec le décalage de Paris | `Presenter::notification`, `Presenter::user` | l'e-mail de l'acteur est exposé au destinataire (comportement actuel conservé, §9 risque 7) |

### 1.5 Web Push

| # | Fait | Source | Conséquence |
|---|---|---|---|
| NF18 | Bibliothèque `minishlink/web-push` **v11.0.0** ; client Guzzle `timeout 8 s`, `connect_timeout 4 s`, **sans redirection** ; options `TTL 86400`, `urgency normal`, `batchSize 200` ; chiffrement `aes128gcm` ; VAPID `subject` = `VAPID_SUBJECT`, à défaut `mailto:admin@example.com` | `PushSender::client`, `services.yaml`, `composer.lock` | le remplissage (padding) automatique et la forme exacte de l'en-tête `Authorization` de la v11 sont à relever par BackAli (N-ADR-4) ; le contenu déchiffré, lui, doit être identique |
| NF19 | Configuré ⇔ `VAPID_PUBLIC_KEY` **et** `VAPID_PRIVATE_KEY` non vides ; `GET /api/push` renvoie `publicKey` (éventuellement `""`) et `configured`. Les clés sont dans `backend/.env` (fichier `env_file` du service `api`) ; `app:push:keys` les génère, « ne les changez plus ensuite » | `PushSender::isConfigured`, `PushKeysCommand`, `docker-compose.yml` | notification-service ne reçoit jamais `backend/.env` (règle de compose) : les trois valeurs doivent lui être fournies **par l'utilisateur** sous les mêmes noms (Q-N2) ; une clé différente casse tous les abonnements sans erreur visible (SC-PUSH-010) |
| NF20 | Envoi différé : `Notifier` met en file **en mémoire** ; `PushFlushSubscriber` envoie à `kernel.terminate` (après la réponse HTTP) et à `console.terminate`. Abonnements relus **au moment de l'envoi** (`forUsers`). Un crash entre la réponse et l'envoi perd les bannières, sans trace | `PushSender::queue/flush`, `PushFlushSubscriber` | D-NOTIF-5 (file persistante ou parité) |
| NF21 | Charge utile : `{title: titre du tableau | "Taskora", body: message, url: "/boards/{b}?card={c}" | "/boards/{b}" | "/boards", tag: "card-{c}" | type, type}` encodée `JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES`. Notification de test : `{title:"Taskora", body:"Les notifications sont activées sur cet appareil 🎉", url:"/profile", tag:"test"}` **sans** `type`, encodée sans `JSON_UNESCAPED_SLASHES` (`\/profile`) | `Notifier`, `PushController::test`, `PushSender::sendNow` | parité exigée **sur l'arbre JSON** déchiffré, pas sur les octets (SC-NOTIF-011) |
| NF22 | Rapport : succès → `last_success_at` ; `isSubscriptionExpired()` (404, 410) → abonnement supprimé ; autre refus → `WARN` avec `getReason()` ; exception → `ERROR` avec le message ; jamais propagée. **Aucun nouvel essai** | `PushSender::report` | `getReason()` et les messages Guzzle peuvent contenir l'URL de l'endpoint (une capacité d'envoi) : journal à durcir (EN8) |
| NF23 | Liste blanche (anti-SSRF) : `parse_url`, schéma `https`, sans port ni utilisateur, hôte en minuscules conforme à `^(fcm\.googleapis\.com|android\.googleapis\.com|updates\.push\.services\.mozilla\.com|push\.services\.mozilla\.com|[a-z0-9.-]*\.push\.apple\.com|[a-z0-9-]+\.notify\.windows\.com)$` (le `$` de PCRE accepte un `\n` final) ; longueur ≤ 2 000 octets (`strlen`). Contrôlée **à l'abonnement seulement**, pas à l'envoi | `PushSender::isAllowedEndpoint`, `PushController::subscribe` | la sémantique de `parse_url` est à reproduire par oracle (SC-NOTIF-012) ; notification-service la recontrôle aussi à l'envoi (R-N6) |
| NF24 | Abonnement : `endpoint`, `keys.p256dh`, `keys.auth` convertis par `(string)` ; `p256dh` `^[A-Za-z0-9_\-=]{20,200}$`, `auth` `^[A-Za-z0-9_\-=]{8,100}$` (même `$` permissif) ; `device` rogné, coupé à 120 points de code, `"0"` ou vide → `null`. Endpoint déjà connu (même hachage), quel que soit le compte → **rattaché au compte courant** et mis à jour (`created_at` et `last_success_at` conservés), réponse 201 avec l'**ancien** `id` | `PushController::subscribe`, `PushSubscription::update` | SC-PUSH-004 ; connaître l'endpoint d'un autre permet de le rattacher à soi (risque accepté par la spec, §9 risque 6) |
| NF25 | `DELETE /api/push/subscriptions` : 204 toujours, suppression seulement si l'abonnement m'appartient ; `DELETE /api/push/devices/{id}` : 404 `Appareil introuvable.` (inexistant ou d'un autre, **même message**) ; `POST /api/push/test` : 404 `Ce navigateur n’est pas abonné aux notifications.` (inexistant ou d'un autre), envoi **synchrone**, refus → 400 `Le service de notification du navigateur a refusé le message.` ; `GET /api/push` : appareils triés `created_at DESC` seul | `PushController` | parité ; tri complété par `id DESC` (R-N8) |
| NF26 | Le service `api` est sur les réseaux `default`, `backend`, `converter` : il sort vers Internet. Le réseau `backend` est `internal: true` | `docker-compose.yml` | notification-service doit sortir vers les services push à partir de T2 (réseau `default` ou sortie dédiée, Manuel) |

### 1.6 Écarts constatés (à confirmer par le miroir, puis D-NOTIF-7)

| # | Constat | Source | Effet |
|---|---|---|---|
| EN1 | **Bogue en exploitation.** `POST /api/notifications/{id}/read` et `DELETE /api/notifications/{id}` passent par `ApiController::find`, qui appelle `Trash::isTrashed($notification)`. `Notification` a une méthode `getCard()` : la branche `method_exists($o, 'getCard') => self::isTrashed($o->getCard())` reçoit `null` pour toute notification **sans carte** (`board_invite`, `member_joined`, `member_removed`) → `TypeError` → **500** `Erreur interne du serveur.` Le front, optimiste, n'affiche rien : la notification redevient non lue au rechargement. Ce sont précisément les trois types produits par board-service depuis la bascule de T1 | `ApiController::find` l. 55–62, `Trash::isTrashed` l. 34–42, `Notification` | déduction de lecture, **à confirmer en premier par le miroir de T0** ; correction proposée dans notification-service, et dans Symfony au prochain déploiement d'`api` (D-NOTIF-7) |
| EN2 | Fuite d'existence : notification inexistante → 404 `Ressource introuvable.` ; notification **d'un autre** → 404 `{"error":"Erreur"}` (`NotFoundHttpException` sans message). Les deux 404 se distinguent | `NotificationController::read/delete`, `ApiExceptionListener` | contredit SC-NOTIF-004 (« pas de fuite d'existence ») ; correction : `Ressource introuvable.` dans les deux cas |
| EN3 | Notification d'une carte dans la corbeille : 404 `Cet élément est dans la corbeille.` **avant** le contrôle du destinataire, pour le destinataire (qui ne peut ni la lire ni la supprimer) comme pour un autre utilisateur (fuite de l'état de la carte) | `ApiController::find` | correction : la corbeille n'est pas consultée ; sa notification → 200/204, celle d'un autre → 404 `Ressource introuvable.` |
| EN4 | `{id}` non numérique sur `/api/notifications/{id}/read` et `DELETE /api/notifications/{id}` : conversion vers `int` impossible, statut à mesurer (500 attendu) | NF13 | E12 : 404 `Ressource introuvable.` |
| EN5 | Types JSON : `keys` chaîne → accès à un indice de chaîne → 500 probable ; `endpoint` tableau → `"Array"` → 400 ; nombres convertis en texte | `PushController::subscribe` | toute valeur non chaîne → **le message 400 existant** du champ (`Service de notification du navigateur non reconnu.` ou `Clés de notification invalides.`), sans nouveau message pour le front |
| EN6 | `$` final des expressions de `p256dh`, `auth` et de l'hôte : un `\n` final est accepté et stocké ; une clé `p256dh` de 200 caractères suivie de `\n` dépasse la colonne → 500 probable | NF23, NF24 | ancrage strict `\z` (refus 400) |
| EN7 | Deux abonnements simultanés du même navigateur : deux `INSERT` → violation de l'index unique → 500 pour le second | `PushController::subscribe` | écriture en deux temps dans une transaction `READ COMMITTED` (`UPDATE` des colonnes permises, sinon `INSERT`, et sur 1062 nouvel `UPDATE` ; 1213/1020 rejoués 3 fois), car `ON DUPLICATE KEY UPDATE` est refusé (1143) avec un `UPDATE` limité à des colonnes (mesure du 14/12, N-ADR-2) : 201 pour les deux, une seule ligne |
| EN8 | Journaux : `getReason()` et le message d'exception Guzzle peuvent contenir l'URL complète de l'endpoint | `PushSender::report` | journal limité au code HTTP, à l'hôte et à l'id de l'abonnement (R-N9) |
### 1.7 Mesures et corrections du 14/12/2026 (étape 0 de T0)

**EN1 confirmé par mesure** (Manuel, pile jetable `-p taskora-notif-t0-en1`, Symfony + MariaDB, code de `origin/main` a13659d, données `@exemple.test`, pile supprimée) : `POST /api/notifications/{id}/read` et `DELETE /api/notifications/{id}` sur `board_invite`, `member_joined`, `member_removed` sans carte → **500** `{"error":"Erreur interne du serveur."}`, journal `TypeError: App\Service\Trash::isTrashed(): Argument #1 ($o) must be of type object, null given` ; les lignes restent `is_read = 0` et ne sont pas supprimées ; même 500 pour un autre compte (le plantage précède le contrôle du destinataire). Témoin avec carte : 200 / 204. `read-all` fonctionne (contournement du marquage seulement, aucune suppression possible). Confirmé aussi par lecture (BackAli, sha256 des sources identiques à l'image `taskora-api:latest` locale). La pile `taskora` n'a pas été mesurée. Signalé à l'utilisateur comme incident.

**EN2 et EN3 confirmés** par la même mesure (404 `Erreur` pour la notification d'un autre avec carte, 404 `Ressource introuvable.` pour l'inexistante ; 404 corbeille pour le destinataire).

**Corrections** (détail : [notification-migration.md](../architecture/notification-migration.md) §1.3) :
- **EN4** : id non numérique → **404** `The value for the "id" route parameter is invalid.` (message anglais du framework), pas 500.
- **EN5** : `keys` en chaîne → 400 `Clés de notification invalides.` ; un tableau devient `"Array"` (`device: []` stocké `Array`).
- **EN6 / NF23** : `parse_url` remplace les caractères de contrôle par `_` : `\n` juste après l'hôte refusé, `\n` final dans le chemin accepté ; Symfony accepte aussi le port `:0`, un utilisateur vide ou `"0"`, `https://:pw@fcm.googleapis.com/x`.
- **NF18** : web-push v11 envoie en séquence par PSR-18, sans redirection ; texte clair complété à 2 820 octets ; `exp` = + 12 h ; `Authorization: vapid t=…, k=…` et `Content-Type: application/octet-stream`.
- **NF22** : erreurs de transport en `WARN` avec l'URL complète ; une exception dans `prepare()` perd tout le lot ; rapport rattaché par l'URI normalisée.
- **NF17 / Q-T0-2** : heure ambiguë d'octobre → `+01:00` en PHP 8.4 (contredit B-ADR-11 point 1 et `LegacyClockTest#ambiguousOctoberHour` de board : défaut probable de board, hors T0, signalé).

**Écarts nouveaux** (HYPOTHÈSE: corrigés dans notification-service par extension de D-NOTIF-7 = a, divergences listées dans les tests ; à confirmer par l'utilisateur, sans effet sur T0 hors EN9) : EN9 `eventId` suivi de `\n` → 200, saut de ligne coupé à l'écriture (mesuré le 22/12/2026 ; le 500 annoncé d'abord était faux) ; EN10 un abonnement corrompu fait perdre tout le lot ; EN11 rapport non rattaché quand l'URI normalisée diffère ; N-DV-6 `device` non chaîne → `null` ; N-DV-9 test push sans VAPID → 400 au lieu de 500 ; N-DV-10 id hors forme → 404 avec le message de l'opération.

## 2. Périmètre du service

### 2.1 Dans notification-service
- Les 10 routes publiques de NF13.
- `POST /internal/notifications`, repris au **même contrat** (symfony.internal.yaml, `NotificationRequested/v1`) : il remplace Symfony comme destinataire de l'outbox de board-service (T3).
- Envoi Web Push (VAPID, aes128gcm) des notifications qu'il crée et de la notification de test ; nettoyage des abonnements expirés.
- Données : lignes de `taskora.notification` et `taskora.push_subscription` (en place pendant la cohabitation, D-NOTIF-1) ; reçus dans `taskora.internal_event_receipt` (D-NOTIF-3) ; schéma technique `notification` (§4).

### 2.2 Hors périmètre
| Élément | Reste chez | Jusqu'à |
|---|---|---|
| Composition des messages (textes français, destinataires) | board-service (`NotificationTexts`, B-ADR-14, B-ADR-16) | consommation directe des événements de domaine, après RabbitMQ (D-NOTIF-2) |
| Notifications créées par les actions encore servies par Symfony (routes de board non basculées ou revenues en arrière, inscription Symfony) | Symfony (`Notifier` et son `PushSender`, mêmes clés VAPID) | retrait du code Symfony (fin de la cohabitation) |
| Pagination, filtres serveur, rétention ou purge des notifications | personne | évolution fonctionnelle après la migration |
| E-mails, temps réel serveur (WebSocket, SSE) | personne (inexistants, NF11) | — |
| `kind = fcm` (application mobile) | personne | évolution fonctionnelle |
| Limitation de débit des routes | gateway (phase 7) | — |

## 3. Frontière avec board-service et Symfony

| Sujet | Pendant la phase 5 | Règle |
|---|---|---|
| Table `notification` | partagée : notification-service (création, lecture, marquage, suppression), Symfony (création par `Notifier`, lecture et marquage tant que T1 n'est pas basculée), board-service (suppressions **par cascade** seulement, sans droit, FA10) | R-N1 : aucune colonne renommée ni réinterprétée |
| Table `push_subscription` | partagée : notification-service et Symfony (`last_success_at`, suppression des expirés pour les push qu'il envoie encore) | suppression idempotente (0 ligne = succès) |
| Reçus `internal_event_receipt` | partagés entre les deux destinataires de `/internal/notifications` (D-NOTIF-3 = a) | un `eventId` traité par l'un n'est jamais retraité par l'autre |
| Adresse de `/internal/notifications` | board-service appelle `http://api:80` aujourd'hui ; en T3 : adresse fixe `http://web:8088`, commutée par `NOTIFICATION_T3_UPSTREAM` (D-NOTIF-4) | un message d'outbox en attente part vers l'amont courant ; l'idempotence partagée absorbe le rejeu |
| Titre du tableau, existence du tableau et de la carte, acteur | lecture SQL directe, colonne par colonne (comme D-ATT-2 = a) | aucun appel à board-service ; aucun cache (R-N5) |
| Clés VAPID | mêmes valeurs dans `api` et notification-service | une seule paire pour toute l'application (SC-PUSH-010) |

## 4. Schéma cible

### 4.1 Pendant la cohabitation (sous réserve de D-NOTIF-1, 3, 5)
- `taskora.notification`, `taskora.push_subscription`, `taskora.internal_event_receipt` **restent en place** ; Symfony reste seul propriétaire du DDL de `taskora` (R1 de board) ; aucune migration Doctrine.
- Schéma `notification` (Flyway, `spring.flyway.schemas=notification`, `create-schemas=false`, schéma créé par l'init root de Manuel) :
  - `V1__create_push_delivery.sql` (si D-NOTIF-5 = a) : `id BIGINT AUTO_INCREMENT PK`, `delivery_id CHAR(36) UNIQUE`, `user_id INT NOT NULL`, `payload JSON NOT NULL` (sans endpoint ni clé), `status VARCHAR(16)` (`PENDING | DONE | FAILED`), `attempts INT`, `available_at DATETIME(6) UTC`, `created_at DATETIME(6) UTC`, `last_error VARCHAR(255) NULL` (code et hôte seulement), index `(status, available_at)` ; lignes `DONE` purgées après 7 jours ;
  - `V2__create_scheduler_lock.sql` : même modèle que `board.scheduler_lock` (relais de la file, plusieurs instances).
- Aucune clé étrangère entre `notification` et `taskora`. Une même transaction JDBC couvre `taskora.notification`, `taskora.internal_event_receipt` et `notification.push_delivery` (même serveur MariaDB, même connexion).

### 4.2 Compte MariaDB `notification` (proposition ; BackAli fixe la liste exacte à l'étape 0 de T0)
```sql
CREATE DATABASE IF NOT EXISTS notification CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'notification'@'%' IDENTIFIED BY '<NOTIFICATION_DB_PASSWORD>';
ALTER USER 'notification'@'%' IDENTIFIED BY '<NOTIFICATION_DB_PASSWORD>';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'notification'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON notification.* TO 'notification'@'%';
-- Notifications (D-NOTIF-1 = a) : création, lecture, suppression ; mise à jour de is_read seulement
GRANT SELECT, INSERT, DELETE ON taskora.notification TO 'notification'@'%';
GRANT UPDATE (is_read) ON taskora.notification TO 'notification'@'%';
-- Appareils : création, lecture, suppression ; mise à jour limitée (rattachement, clés, libellé, succès)
GRANT SELECT, INSERT, DELETE ON taskora.push_subscription TO 'notification'@'%';
GRANT UPDATE (user_id, endpoint, endpoint_hash, p256dh, auth, device, last_success_at) ON taskora.push_subscription TO 'notification'@'%';
-- Idempotence partagée avec Symfony (D-NOTIF-3 = a)
GRANT SELECT, INSERT ON taskora.internal_event_receipt TO 'notification'@'%';
-- Lectures croisées, colonnes utiles seulement ; jamais password ni roles
GRANT SELECT (id, title)                      ON taskora.board  TO 'notification'@'%';
GRANT SELECT (id)                             ON taskora.card   TO 'notification'@'%';
GRANT SELECT (id, email, name, avatar_color)  ON taskora.`user` TO 'notification'@'%';
FLUSH PRIVILEGES;
```
- Refus à prouver (`NotificationDbPrivilegesIT`) : `UPDATE taskora.notification SET message = …` (1143) ; `UPDATE taskora.push_subscription SET kind = …` et `SET created_at = …` (1143) ; `DELETE FROM taskora.internal_event_receipt` (1142) ; `SELECT password FROM taskora.user` (1143) ; `SELECT deleted_at FROM taskora.card` (1143) ; toute requête sur `board_member`, `comment`, `attachment`, `activity` (1142) ; tout DDL sur `taskora`.
- Si D-NOTIF-7 ≠ a pour EN3 (parité sur la corbeille), il faut en plus `card.(list_id, deleted_at)`, `board_list.(id, board_id, deleted_at)`, `board.deleted_at`.
- Mot de passe : `NOTIFICATION_DB_PASSWORD` (jamais affiché) ; valeur factice dans `.env.example`.

### 4.3 Fin de cohabitation (hors phase 5, rappel)
Tables déplacées dans le schéma `notification` (`RENAME TABLE`), clés étrangères inter-domaines retirées (suppression des notifications sur `BoardPurged`/`CardPurged` consommés depuis le broker), lectures croisées remplacées, `internal_event_receipt` remplacé par un reçu propre. Même étape que board-migration.md §10.

## 5. Contrat d'API proposé

BackAli publie `docs/contracts/openapi/notification-service.yaml` et `notification-service.internal.yaml` à l'étape 0 de T0 (opérations listées, `x-tranches`, `x-compat`, `x-divergence`). Règles communes : erreurs `{"error":"…"}` ; 401 de jeton manquant ou invalide **identique à board-service** (B-ADR-2) ; 5xx → `Erreur interne du serveur.` ; dates ATOM au décalage de Paris ; identifiants `int`. Les colonnes « proposé » ne s'appliquent que si D-NOTIF-7 = a.

### 5.1 Représentations
- `Notification` : `{id: int, type: string, message: string, read: bool, actor: UserSummary|null, boardId: int|null, boardTitle: string|null, cardId: int|null, createdAt: date-time}` ; `UserSummary` = `{id, name, email, avatarColor}` (même schéma que board-service).
- `NotificationList` : `{unread: int ≥ 0, items: Notification[0..40]}` (ordre `createdAt` décroissant, puis `id` décroissant).
- `PushConfig` : `{configured: bool, publicKey: string, devices: Device[]}` ; `Device` : `{id: int, kind: "web", device: string|null, endpointHash: string(64), createdAt: date-time, lastSuccessAt: date-time|null}`.

### 5.2 Routes publiques
| Méthode et route | Tranche | Succès | Erreurs (Symfony) | Proposé (divergences) |
|---|---|---|---|---|
| `GET /api/notifications` | T1 | 200 `NotificationList` | 401 | ordre `created_at DESC, id DESC` (R-N8) |
| `GET /api/notifications/unread-count` | T1 | 200 `{unread}` | 401 | — |
| `POST /api/notifications/{id}/read` | T1 | 200 `Notification` (`read: true`, idempotent) | 404 `Ressource introuvable.` (inexistante) ; 404 `Erreur` (d'un autre, EN2) ; 404 corbeille (EN3) ; **500** sans carte (EN1) ; id non numérique (EN4) | 200 pour **toute** notification à soi ; 404 `Ressource introuvable.` pour inexistante, d'un autre ou id non numérique |
| `POST /api/notifications/read-all` | T1 | 200 `{unread: 0}` | 401 | — |
| `DELETE /api/notifications/{id}` | T1 | 204 | comme `/read` | comme `/read` |
| `GET /api/push` | T2 | 200 `PushConfig` | 401 | tri `created_at DESC, id DESC` |
| `POST /api/push/subscriptions` `{endpoint, keys:{p256dh, auth}, device?}` | T2 | 201 `{id}` (id existant si l'endpoint est connu, rattaché au compte courant) | 400 `Service de notification du navigateur non reconnu.` ; 400 `Clés de notification invalides.` ; 500 (EN5, EN6, EN7) | valeur non chaîne → message 400 du champ (EN5) ; `\n` final refusé (EN6) ; concurrence → 201 (EN7) |
| `DELETE /api/push/subscriptions` `{endpoint}` | T2 | 204 (sans effet si absent ou d'un autre) | 401 | — |
| `DELETE /api/push/devices/{id}` | T2 | 204 | 404 `Appareil introuvable.` | — |
| `POST /api/push/test` `{endpoint}` | T2 | 200 `{sent: true}` (envoi synchrone, 8 s) | 404 `Ce navigateur n’est pas abonné aux notifications.` ; 400 `Le service de notification du navigateur a refusé le message.` | — |

Corps : corps vide = `{}` (parité) ; corps qui n'est pas un objet JSON → 400 `JSON invalide.` (U13, si D-NOTIF-7 = a).

### 5.3 Route interne
| Méthode et route | Tranche | Contrat |
|---|---|---|
| `POST /internal/notifications` | T3 | **identique** à symfony.internal.yaml (NF10) : mêmes validations, messages, statuts, idempotence, `{created}` ; secret selon D-NOTIF-4 ; jamais routé sur l'écoute 80 (`location ^~ /internal/` → 404) |

## 6. Règles de cohabitation (R-N1 à R-N10)

| # | Règle | Vérification proposée |
|---|---|---|
| R-N1 | Colonnes de `notification`, `push_subscription`, `internal_event_receipt` inchangées ; même sens (`is_read` 0/1, `endpoint_hash` = SHA-256 hexadécimal minuscule, dates de Paris) | IT d'empreinte `information_schema` de `taskora` avant/après démarrage |
| R-N2 | Mêmes réponses : corps, statuts, messages (NF10, NF13–NF17, NF24, NF25), hors divergences décidées | tests miroir (`compat`) par tranche |
| R-N3 | Dates `DATETIME` en heure murale `Europe/Paris` (`LegacyClock`, copie comme A-ATT-5) | SC-NOTIF-010 |
| R-N4 | Mêmes clés VAPID, même charge utile déchiffrée (arbre JSON), même `TTL`, même urgence | SC-NOTIF-011, 013, 025 ; SC-PUSH-010 |
| R-N5 | Aucun état mis en cache entre deux requêtes (notifications, abonnements, titres) | revue ; test « tableau renommé par board → nouveau titre à la requête suivante » |
| R-N6 | Liste blanche appliquée **à l'abonnement et à chaque envoi** ; aucune redirection suivie ; aucune autre destination sortante que les services push et la base | SC-NOTIF-012, 014 ; ArchUnit |
| R-N7 | Aucun appel réseau dans une transaction (B-ADR-4 point 5) : les envois push partent après validation | ArchUnit, IT de panne |
| R-N8 | Ordre déterministe : `created_at DESC, id DESC` (notifications et appareils) | miroir (ensembles égaux pour les ex aequo), IT |
| R-N9 | Journaux : ni jeton, ni secret, ni clé VAPID privée, ni endpoint complet, ni `p256dh`/`auth`, ni texte de message en `INFO` ; erreurs push = code HTTP, hôte, id d'abonnement | SC-NOTIF-017 |
| R-N10 | Idempotence de `/internal/notifications` commune aux deux destinataires (`taskora.internal_event_receipt`, même transaction que les notifications) | SC-NOTIF-027 |

## 7. Tranches proposées (ordre, prérequis, risques, critères de bascule)

Le découpage suit le risque : d'abord la lecture et le marquage (aucun appel sortant, retour arrière trivial), puis les appareils (premier appel sortant, clés VAPID), enfin la création et l'envoi (adresse interne, idempotence croisée).

| Tranche | Routes basculées | Écrit | Prérequis | Risques principaux |
|---|---|---|---|---|
| **T0 — socle** | aucune | schéma `notification` | D-NOTIF-1 à 6 décidées ; contrats publiés ; [ordre de travail T0](phase-5-notification-workorder-t0.md) | interopérabilité du chiffrement (prouvée hors exploitation) ; verrou Docker partagé avec la répétition de T2 de board (oracle, compat) |
| **T1 — lecture et marquage** | `^/api/notifications(/.*)?$` (5 routes) | `notification.is_read`, suppression de lignes | T0 validée (P2-T0) ; D-NOTIF-7, 8, 9 décidées ; mesures N1–N7 faites (accord au moment de les lancer) ; miroir T1 vert sur pile jetable ; répétition RB0–RB9 de T1 réussie ; e2e du panneau 🔔 (SC-NOTIF-001, 004, 005, 006) verts sur les deux amonts | EN1 corrigé d'un seul côté pendant la cohabitation (retour arrière = le bogue revient, sans perte de données) ; latence de `unread-count` (sondage) |
| **T2 — appareils Web Push** | `^/api/push(/.*)?$` (5 routes) | `push_subscription`, envoi de la notification de test | T1 basculée, contrôles de T+1 h et T+4 h conformes ; clés VAPID fournies à notification-service par l'utilisateur (Q-N2) et empreinte de la clé publique identique à celle de `GET /api/push` servi par Symfony ; sortie réseau vers les services push (Manuel) ; miroir T2 et répétition verts | clé VAPID différente → tous les navigateurs abonnés perdent leurs bannières sans erreur (parade : SC-NOTIF-025, contrôle d'empreinte avant commutation) ; nouvelle sortie Internet (SSRF) |
| **T3 — création et envoi** | interne `POST /internal/notifications` par l'adresse fixe `web:8088` (`NOTIFICATION_T3_UPSTREAM`) | `notification`, `internal_event_receipt`, `notification.push_delivery`, `push_subscription` | T2 basculée et conforme ; D-NOTIF-4 appliquée : image `api` acceptant le nouveau secret, image `board` avec `NOTIFICATION_INTERNAL_URL` et son secret, **une** recréation de `board` (si possible la même que celle de `STORAGE_INTERNAL_URL` d'attachment, D-ATT-5) ; amendement écrit et autorisé du test de board `NginxClaimListenerStaticTest#onlyClaimIsRelayed` (comme A-ATT-12) ; miroir T3 (même corps → mêmes lignes) et idempotence croisée vertes | doublon ou perte au moment de la commutation (parade : reçus partagés, SC-NOTIF-027) ; deux expéditeurs Web Push pendant la cohabitation (mêmes clés, sans conflit) |

Après T3 : Symfony ne crée plus de notification que pour les actions qu'il sert encore (retours arrière des tranches de board). Règle LIFO de retour arrière : T3 revient avant T2, T2 avant T1.

**Ordre par rapport aux autres migrations (D-NOTIF-9).** Le développement de T0 peut commencer dès les décisions bloquantes prises (aucun effet sur l'exploitation). Les bascules de notification-service commencent **après** celle de T5 de board ; elles s'intercalent avec celles d'attachment-service, à condition qu'**une seule tranche, tous services confondus, soit dans sa fenêtre de surveillance** (de T0 à T+4 h) à un instant donné.

### 7.1 Critères de bascule (chaque tranche)
1. Scénarios critiques de la tranche `validé` dans [traceability.md](traceability.md) (CI verte sur la tête livrée, revue sans bloquant, intégrité des tests prouvée).
2. Répétition RB0–RB9 de la tranche réussie sur une pile jetable (§8.2), compte rendu dans `docs/reviews/`.
3. `--notification.verify=baseline` consigné à T-10 min ; service sain, non routé.
4. **Go explicite de l'utilisateur au moment de lancer la bascule.**
5. Commutation dans le seuil en vigueur : 0 × 5xx, ≤ 5 sondes sans réponse par route.

## 8. Bascule, retour arrière, répétition

### 8.1 Bascule (rythme retenu : contrôles `verify` à T+1 h et T+4 h, sans annonce)
Rythme indiqué comme retenu par l'utilisateur dans la commande de ce cadrage, sur le modèle de D-T2T4-SURV ; à consigner formellement avec les D-NOTIF.
1. **Aucune annonce** (l'application n'a pas d'utilisateurs, comme D-T2T4-SURV-2).
2. T-10 min : notification-service déployé, sain, non routé pour la tranche ; `java -jar notification-service.jar --notification.verify=baseline`.
3. T0 : `docker compose exec -T web taskora-upstream set NOTIFICATION_Tn_UPSTREAM=notification:8080`, puis `show` ; `.env` aligné sur `show`. Ni `web`, ni `api`, ni `board` recréés.
4. T0+1 min : contrôle à chaud (compte de recette : panneau 🔔, marquer, tout marquer, supprimer ; T2 : abonner un navigateur de recette, notification de test ; T3 : une action de board qui notifie, notification visible en moins de 2 s, bannière reçue) ; `--notification.verify=check`.
5. **T+1 h et T+4 h** : `--notification.verify=check`, nombre de 5xx de la tranche, journaux (R-N9), file push (T3). Règle d'arrêt : une 5xx, ou un invariant V-N en hausse → arrêt et remontée à l'utilisateur ; retour arrière si répété.
6. La tranche suivante peut partir dès que les contrôles de T+1 h et T+4 h sont conformes (comme D-T2T4-SURV-3), avec un nouveau go explicite.

### 8.2 Retour arrière (même commande, ancienne valeur ; rien à recopier)
| Tranche | Spécificités |
|---|---|
| T1 | aucun effet de données ; EN1 revient tant que Symfony n'est pas corrigé (D-NOTIF-7) |
| T2 | abonnements créés par notification-service relus par Symfony à l'identique ; aucune clé à changer |
| T3 | messages `NotificationRequested` en attente dans l'outbox de board livrés à Symfony par l'adresse fixe ; un message déjà traité par notification-service est reconnu par le reçu partagé (`{created:0}`) ; la file `push_delivery` est vidée avant l'arrêt du service (`--notification.push-drain`) ou abandonnée (bannières seulement, jamais les notifications) |

### 8.3 Répétition (RB0–RB9, chaque tranche)
Même méthode que board-migration.md §7 : pile neuve `-p taskora-notif-rehearsal`, secrets éphémères, données synthétiques `@exemple.test` créées par l'API, `down -v` à la fin, jamais `taskora` ni `taskora-e2e`, sous le verrou Docker partagé. Spécificités : service push **simulé** (WireMock derrière un hôte de la liste blanche résolu dans la pile, profil de test uniquement) ; RB3 = e2e `@notif` (panneau, profil, permission simulée) ; RB5 = écritures croisées (une notification marquée par Symfony relue par notification-service et inversement ; T3 : un même `eventId` livré aux deux) ; RB8 = journaux (R-N9).

### 8.4 Commande `verify` (lecture seule, nombres seulement)
`--notification.verify=baseline|check` ; code 0 vert, 2 invariant violé ou en hausse, 1 erreur technique.
| # | Invariant | Attendu |
|---|---|---|
| V-N1 | notifications de type hors des 7 types | 0 |
| V-N2 | notifications dont la carte n'appartient pas au tableau indiqué | 0 |
| V-N3 | abonnements dont `endpoint_hash` ≠ SHA-256 de l'endpoint | 0 |
| V-N4 | abonnements hors liste blanche ou à clés non conformes (EN6) | hérités tolérés, sans hausse |
| V-N5 | doublons : même destinataire, type, message, tableau et carte créés à moins de 5 s d'écart | sans hausse (détecte un double traitement) |
| V-N6 | file push : `PENDING` de plus de 2 min, `FAILED` (T3) | 0 / sans hausse |

### 8.5 Surveillance
5xx de la tranche (≥ 1 → analyse) ; 404 sur `/api/notifications/*` (× 2 par rapport à la veille → vérifier EN2/EN3) ; latence de `unread-count` (cible §11) ; refus des services push par code (410 attendus, 401/403 = clé VAPID suspecte → arrêt) ; outbox de board destination `symfony-notifications` (V8 de board) ; `verify` à T+1 h et T+4 h.

## 9. Risques principaux
1. **Clés VAPID** : une paire différente, ou une clé publique mal transcrite, rend silencieusement muets tous les navigateurs abonnés. Parade : refus de démarrer si la clé publique ne correspond pas à la clé privée ; empreinte de `publicKey` comparée à celle de Symfony avant T2 ; notification de test réelle à T0+1 min de T2 (SC-NOTIF-025).
2. **Chiffrement Web Push** : aucune bibliothèque Java n'est l'équivalent de `minishlink/web-push` ; une erreur d'encodage ne se voit qu'au navigateur. Parade : vecteurs de test des RFC 8291/8292, déchiffrement indépendant dans les tests, test réel en T2 (D-NOTIF-6).
3. **Commutation de T3** : un message livré à Symfony puis rejoué vers notification-service créerait un doublon sans reçu partagé (D-NOTIF-3).
4. **EN1 en exploitation aujourd'hui** : les notifications de T1 de board ne peuvent pas être marquées lues ni supprimées une à une (à confirmer en premier).
5. **Sortie Internet** d'un nouveau conteneur : surface SSRF. Parade : R-N6, absence de redirection, refus des adresses IP privées ou locales à la résolution (proposition, N-ADR-5).
6. **Rattachement d'un abonnement par son endpoint** (NF24) : quiconque connaît l'URL d'endpoint d'un autre navigateur peut la rattacher à son compte. Comportement actuel, accepté par SC-PUSH-004 ; noté pour la sécurité, aucune correction proposée en phase 5.
7. **E-mail de l'acteur** exposé dans `actor` (NF17) : le destinataire est (ou était) membre du même tableau, où l'e-mail est déjà visible ; conservé.
8. **Recréation de `board` et déploiement d'`api`** pour T3 : à regrouper avec ceux d'attachment (D-ATT-5) pour n'en faire qu'un de chaque.

## 10. Faits restant à mesurer

### 10.1 Questions à l'utilisateur (valeurs non secrètes, sans lire `.env`)
- **Q-N1** VAPID est-il configuré en exploitation (oui/non) ? (`GET /api/push` répond `configured: true` pour un compte connecté.)
- **Q-N2** Fourniture des trois valeurs `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`, `VAPID_SUBJECT` à notification-service, sous les mêmes noms, **par l'utilisateur** (aucun agent ne lit `backend/.env`) : avant P3-T2.
- **Q-N3** `VAPID_SUBJECT` est-il renseigné (oui/non) ? À défaut, le sujet `mailto:admin@example.com` est envoyé (certains services push, dont celui d'Apple, peuvent refuser un sujet invalide).

### 10.2 Requêtes agrégées (base de travail, lecture seule)
**Qui, quand** : comme U11 et D-ATT-10, Manuel seulement, **avec l'accord explicite de l'utilisateur donné au moment de les lancer**, session `READ ONLY`, sortie : nombres uniquement, recopiés dans un tableau « Résultats » de ce document. **Rien n'a été exécuté.** Les requêtes sont d'abord jouées à blanc sur une base jetable (migrations Doctrine réelles). Proposition : avant la répétition de T1 (D-NOTIF-10).
```sql
SET SESSION TRANSACTION READ ONLY;
-- N1 notifications par type
SELECT type, COUNT(*) n, SUM(is_read = 0) non_lues, SUM(board_id IS NULL) sans_tableau,
       SUM(card_id IS NULL) sans_carte, SUM(actor_id IS NULL) sans_acteur, MAX(CHAR_LENGTH(message)) message_max
FROM taskora.notification GROUP BY type;
-- N2 par destinataire
SELECT COUNT(*) destinataires, MAX(c) max_par_destinataire, MAX(u) max_non_lues
FROM (SELECT recipient_id, COUNT(*) c, SUM(is_read = 0) u FROM taskora.notification GROUP BY recipient_id) t;
-- N3 ex aequo de date pour un même destinataire (ordre arbitraire chez Symfony, R-N8)
SELECT COUNT(*) FROM (SELECT recipient_id, created_at FROM taskora.notification
  GROUP BY recipient_id, created_at HAVING COUNT(*) > 1) t;
-- N4 incohérences et corbeille (V-N1, V-N2, EN1, EN3)
SELECT SUM(n.type NOT IN ('board_invite','member_joined','member_removed','card_assigned','card_moved','card_due','card_comment')) type_inconnu,
       SUM(n.card_id IS NOT NULL AND n.board_id IS NULL) carte_sans_tableau,
       SUM(c.id IS NOT NULL AND c.board_id <> n.board_id) carte_autre_tableau,
       SUM(n.card_id IS NULL) sans_carte_bogue_en1,
       SUM(c.deleted_at IS NOT NULL) carte_corbeille, SUM(b.deleted_at IS NOT NULL) tableau_corbeille
FROM taskora.notification n LEFT JOIN taskora.card c ON c.id = n.card_id LEFT JOIN taskora.board b ON b.id = n.board_id;
-- N5 abonnements (V-N3, V-N4, EN6)
SELECT kind, COUNT(*) n, COUNT(DISTINCT user_id) comptes, SUM(last_success_at IS NULL) jamais_reussi,
       SUM(last_success_at < NOW() - INTERVAL 30 DAY) sans_succes_30j, MAX(CHAR_LENGTH(endpoint)) endpoint_max,
       SUM(endpoint_hash <> SHA2(endpoint, 256)) hachage_faux,
       SUM(p256dh NOT REGEXP '^[A-Za-z0-9_=-]{20,200}\\z') p256dh_hors_motif,
       SUM(auth NOT REGEXP '^[A-Za-z0-9_=-]{8,100}\\z') auth_hors_motif
FROM taskora.push_subscription GROUP BY kind;
-- N6 familles de services push (aucun endpoint affiché)
SELECT CASE
  WHEN endpoint LIKE 'https://fcm.googleapis.com/%' OR endpoint LIKE 'https://android.googleapis.com/%' THEN 'google'
  WHEN endpoint LIKE 'https://updates.push.services.mozilla.com/%' OR endpoint LIKE 'https://push.services.mozilla.com/%' THEN 'mozilla'
  WHEN endpoint REGEXP '^https://[a-z0-9.-]*\\.push\\.apple\\.com/' THEN 'apple'
  WHEN endpoint REGEXP '^https://[a-z0-9-]+\\.notify\\.windows\\.com/' THEN 'windows'
  ELSE 'autre' END famille, COUNT(*) n
FROM taskora.push_subscription GROUP BY famille;
-- N7 reçus internes et heure ambiguë d'octobre
SELECT type, COUNT(*) n FROM taskora.internal_event_receipt GROUP BY type;
SELECT COUNT(*) heure_ambigue FROM taskora.notification
WHERE created_at >= '2026-10-25 02:00:00' AND created_at < '2026-10-25 03:00:00';
```
Noms de colonnes vérifiés sur les migrations Doctrine de `main`.

## 11. Exigences non fonctionnelles
- **Délai** : action → notification visible < 2 s (SC-NOTIF-003) ; action → bannière < 5 s hors service push (notifications-push.md §6).
- **Latence** : `GET /api/notifications/unread-count` p95 ≤ p95 de Symfony + 20 ms sur la même pile (même règle que D-T1-1 = b) ; `GET /api/notifications` p95 < 100 ms pour 40 éléments (une requête, aucun N+1).
- **Sécurité** : moindre privilège (§4.2) ; R-N6 ; R-N9 ; clé VAPID privée seulement dans `api` et notification-service ; aucune donnée sensible dans la charge utile au-delà du message.
- **Accessibilité** : inchangée (aucune modification du front prévue).
- **Robustesse** : une panne d'un service push ne bloque jamais une réponse HTTP (hors `POST /api/push/test`, synchrone par contrat) ni la création d'une notification.

## 12. Scénarios de cohabitation (T1 à T3)

Les scénarios du socle (SC-NOTIF-008 à 019) sont dans l'[ordre de travail T0](phase-5-notification-workorder-t0.md). Les scénarios fonctionnels SC-NOTIF-001 à 007 et SC-PUSH-001 à 010 restent la référence et sont couverts par tranche (T1 : NOTIF-001, 004 à 007 ; T2 : PUSH-001 à 004, 007, 008, 010 ; T3 : NOTIF-002, 003, PUSH-005, 006, 009).

### SC-NOTIF-020 — Routage par tranche (critique)
Étant donné la pile jetable avec `NOTIFICATION_ROUTING_MARKER=on`
Quand on commute successivement `NOTIFICATION_T1_UPSTREAM`, `T2`, `T3` vers `notification:8080`, puis on revient en ordre inverse
Alors seules les routes de la tranche portent `X-Taskora-Backend: notification` ; `POST /internal/notifications` sur l'écoute 80 → 404 JSON ; sur l'écoute 8088, servi par l'amont de T3 ; les routes de board, d'attachment et d'identity gardent leur amont ; `web`, `api`, `board` ni recréés ni redémarrés
Limites : `/api/notifications/abc/read`, `/api/notificationsX`, `/api/push/devices/abc`, `%2F` dans le chemin ; valeur hors liste fermée refusée par `taskora-upstream`
Validation : compatibilité (exécutée par Manuel), CI [back, Manuel] — Acceptation : 100 % des requêtes sur l'amont attendu

### SC-NOTIF-021 — Miroir des notifications (critique)
Étant donné des données synthétiques (45 notifications dont 5 non lues pour Bob, des ex aequo à la seconde, chaque type, notifications sans tableau, sans acteur, d'un tableau dans la corbeille, d'une carte dans la corbeille)
Quand on joue les 5 routes de T1 contre Symfony puis contre notification-service
Alors corps, statuts et messages sont identiques, à l'exception des divergences décidées (D-NOTIF-7) ; pour les ex aequo, les ensembles sont égaux et notification-service suit `created_at DESC, id DESC`
Validation : compatibilité (`compat`) [back] — Acceptation : 0 écart non listé

### SC-NOTIF-022 — Écarts EN1 à EN4 corrigés (important, selon D-NOTIF-7)
Étant donné Bob avec une notification `board_invite` (sans carte), une notification d'une carte dans la corbeille, et une notification de Carla
Quand Bob marque puis supprime chacune des siennes, puis tente `read` et `DELETE` sur celle de Carla, sur un id inexistant et sur `abc`
Alors 200 puis 204 pour les siennes ; 404 `{"error":"Ressource introuvable."}` **identique** pour celle de Carla, l'id inexistant et `abc` ; aucune 500
Validation : API, sécurité (IDOR) [back] ; e2e (une notification `board_invite` marquée lue reste lue après rechargement) [front] — Acceptation : statuts et corps exacts

### SC-NOTIF-023 — Sondage du compteur (important)
Étant donné 20 onglets simulés qui appellent `unread-count` toutes les 15 s pendant 10 min, et 500 notifications non lues pour un compte
Quand on mesure la latence sur la même pile pour Symfony puis notification-service
Alors p95 de notification-service ≤ p95 de Symfony + 20 ms ; une seule requête SQL par appel (index `(recipient_id, is_read)`) ; 0 erreur
Validation : mesure (Manuel), IT (nombre de requêtes) [back] — Acceptation : seuil tenu

### SC-NOTIF-024 — Miroir des appareils (critique)
Étant donné Alice et Bob, un navigateur abonné pour Alice, deux appareils pour Bob
Quand on joue `GET /api/push`, l'abonnement (nouveau, connu, connu d'un autre compte, deux fois en parallèle), les refus (corpus de SC-PUSH-002 et 003, valeurs non chaînes, `\n` final), la désinscription (sienne, d'un autre, absente), le retrait d'appareil (sien, d'un autre, inexistant)
Alors réponses identiques à Symfony hors divergences EN5–EN7 décidées ; après rattachement, une seule ligne, propriétaire Bob, même `id`, `created_at` conservé
Validation : compatibilité, API, sécurité (IDOR) [back] — Acceptation : 0 écart non listé

### SC-NOTIF-025 — Clés VAPID reprises, notification de test réelle (critique)
Étant donné notification-service configuré avec les valeurs VAPID fournies par l'utilisateur et un navigateur de recette déjà abonné **avant** la bascule (abonnement créé par Symfony)
Quand T2 est basculée et que l'on clique « Envoyer un test » sur ce navigateur
Alors `publicKey` de `GET /api/push` est identique avant et après la bascule ; la bannière arrive sans réabonnement ; `last_success_at` est mis à jour
Limites : clé publique ne correspondant pas à la clé privée → refus de démarrer (SC-NOTIF-016) ; 401/403 d'un service push → arrêt de la bascule
Validation : intégration, contrôle manuel à T0+1 min de T2 (Manuel, avec un appareil de l'utilisateur) [back, Manuel] — Acceptation : bannière reçue, empreintes égales

### SC-NOTIF-026 — Création interne au même contrat (critique)
Étant donné les corps `NotificationRequested` des 7 types (avec et sans tableau, carte, acteur ; acteur parmi les destinataires ; doublons ; destinataire inconnu ; 500 destinataires ; tableau ou carte disparu) et les corps invalides de symfony.internal.yaml
Quand on les envoie à Symfony puis à notification-service (bases identiques)
Alors mêmes réponses (`{created}`, 400, 401) et **mêmes lignes** `notification` (destinataire, acteur, type, message, tableau, carte, non lue) ; mêmes charges utiles push mises en file ; secret d'un autre appelant → 401
Validation : compatibilité, API, sécurité [back] — Acceptation : égalité des ensembles de lignes et des réponses

### SC-NOTIF-027 — Idempotence croisée Symfony ↔ notification-service (critique)
Étant donné un message `NotificationRequested` livré à Symfony (reçu écrit), puis rejoué vers notification-service après la commutation de T3 ; puis l'inverse au retour arrière ; puis deux livraisons simultanées du même `eventId`, une par destinataire
Quand les deux répondent
Alors une seule série de notifications et une seule série de bannières ; le second destinataire répond 200 `{created:0}` ; jamais de 500
Validation : intégration (deux destinataires sur la même base), répétition RB5 [back] — Acceptation : 0 doublon (V-N5 sans hausse)

### SC-NOTIF-028 — Envoi persistant et reprise (important, selon D-NOTIF-5)
Étant donné Bob abonné sur deux appareils, un service push simulé lent (> 8 s), puis en erreur 503, puis notification-service arrêté entre la validation et l'envoi
Quand une notification est créée pour Bob
Alors la réponse interne n'attend pas le service push ; après redémarrage, l'envoi en attente part ; 404/410 supprime l'abonnement ; 503 ou erreur réseau rejoués selon D-NOTIF-5, jamais au-delà de 24 h ; un doublon de bannière éventuel porte le même `tag` (remplacé par le navigateur)
Validation : intégration (serveur push simulé, arrêt du contexte) [back] — Acceptation : état final exact, aucune notification perdue ni dupliquée

### SC-NOTIF-029 — Retour arrière sans effet (critique)
Étant donné chaque tranche basculée dans la pile de répétition, avec des écritures faites par notification-service
Quand on revient en arrière (LIFO)
Alors Symfony relit et modifie ces écritures à l'identique (notifications lues, supprimées ; abonnements ; notifications créées) ; outbox de board `PENDING = 0`, `FAILED = 0` ; `verify=check` vert ; 0 × 5xx pendant la commutation
Validation : répétition RB4–RB6 (Manuel, BackAli) — Acceptation : critères tenus

### SC-NOTIF-030 — Commande `verify` (important)
Étant donné une base synthétique contenant chacun des écarts V-N1 à V-N6
Quand on lance `--notification.verify=baseline` puis `check` après ajout d'un écart
Alors le rapport ne contient que des nombres ; code 0 sans hausse, 2 en cas de hausse, 1 si la base est injoignable ; aucune écriture
Validation : intégration (JVM enfant) [back] — Acceptation : codes et contenu exacts

### SC-NOTIF-031 — Deux écrivains et deux expéditeurs (important)
Étant donné T3 basculée et la tranche T2 de board revenue sur Symfony
Quand Alice assigne Bob (notification créée par Symfony) puis l'ajoute à un tableau (notification créée par notification-service par l'outbox de board)
Alors Bob voit les deux dans le même panneau, dans l'ordre ; les deux bannières arrivent (mêmes clés VAPID) ; un abonnement expiré supprimé par l'un n'est pas une erreur pour l'autre
Validation : compatibilité, intégration [back] — Acceptation : contenu et ordre exacts, 0 erreur

## 13. Décisions
Les décisions D-NOTIF-1 à D-NOTIF-10, avec options et recommandation de Paul, sont dans [decisions.md](decisions.md) (section « 2026-12-11 : notification-service »). **Bloquantes pour démarrer T0** : D-NOTIF-1 à 6. Pour T1 : D-NOTIF-7, 8 (rythme), 9, 10. Pour T2 : Q-N1 à Q-N3. Avis de BackAli (architecture) et de Manuel (infrastructure) **non encore recueillis** : ils sont l'étape 0 de l'ordre de travail T0 et peuvent amender ce cadrage avant les décisions.
