# Ordre de travail — Phase 5, tranche T0 (socle de notification-service)

```
Fonctionnalité : notification-service, tranche T0 (socle : service, schéma, compte MariaDB, Web Push hors exploitation, fonctions pures de parité, routage par défaut sur Symfony)
Spec : docs/specs/notifications-push.md (SC-NOTIF-001 à 007, SC-PUSH-001 à 010, référence fonctionnelle) ; présent document (SC-NOTIF-008 à 019) ; cadrage docs/specs/phase-5-notification-cadrage.md (faits NF1–NF26, écarts EN1–EN8, §4 schéma, §5 contrat proposé, §6 R-N1–R-N10, §7 tranches)
Architecture : backend-hexagonal.md (§3, B-ADR-1, 2, 4, 5, 11, A-ATT-5) ; board-migration.md (§2, §3, §5.2) ; attachment-migration.md (§4.4, §7, A-ATT-12)
Contrats : docs/contracts/openapi/notification-service.yaml et notification-service.internal.yaml (à publier par BackAli, étape 0) ; symfony.internal.yaml et board-service.internal.yaml (NotificationRequested/v1, repris tel quel en T3)
CI : docs/ci/requests/backend.md (jobs notification-service, notification-security, notification-quality, notification-compat) — Manuel
Service(s) : notification-service (services/notification-service, nouveau) ; Symfony : aucun changement ; board-service : aucun changement ; frontend : aucun changement
Branche : feat/notification-t0 depuis main, aucun push sans accord de l'utilisateur
0. BackAli       — §2 : ADR N-ADR-1…, contrats, oracle PHP, demandes CI ; Manuel : avis d'infrastructure (§5) ; aucune construction
1. BackTesteur   — §3 : tests rouges (commit test(notification): tranche T0)
2. BackCodeur    — §4 : vert sans toucher aux tests (commit feat(notification): tranche T0)
3. BackReviewer  — §6 ; boucle Codeur ↔ Reviewer (3 boucles au plus, puis remontée à BackAli)
4. Manuel        — §5 : service compose, compte MariaDB, routage par défaut, jobs CI ; dès l'étape 1
5. BackAli       — recette (§9), puis Paul — validation
```
Auteur : Paul, 11/12/2026. **Statut : prêt à démarrer dès que D-NOTIF-1 à 6 sont décidées** ([decisions.md](decisions.md), section du 11/12/2026). Modèle : [ordre de travail T0 d'attachment](phase-4-attachment-workorder-t0.md). Le détail des classes de test (§3) est une **proposition** : BackAli peut renommer ou regrouper, à condition que chaque scénario garde au moins un test dont le titre commence par son identifiant. Ce fichier suffit à chaque agent : lisez-le en entier, puis les documents référencés pour le détail.

## 1. Prérequis et portes

T0 ne bascule **aucune** route : `NOTIFICATION_T1_UPSTREAM` … `NOTIFICATION_T3_UPSTREAM` valent `api:80`. Aucun effet sur l'exploitation tant que le service n'est pas démarré dans la pile `taskora` (profil compose `notification`, non activé par défaut).

| Porte | Condition | Qui | Accord de l'utilisateur |
|---|---|---|---|
| P0-T0 — départ | D-NOTIF-1 (données), 2 (source), 3 (idempotence), 4 (adresse, secrets), 5 (envoi push), 6 (bibliothèque) décidées et consignées | Paul | **oui** (décisions) |
| P1-T0 — fin du circuit de développement | étapes 1 à 4 vertes en local ; `./mvnw -B verify` complet vert (Spotless, Checkstyle, Nullness, OpenRewrite `dryRun` sans changement) ; revue sans bloquant ; intégrité des tests prouvée | Paul | non |
| P2-T0 — CI | CI verte sur la PR : `notification-service`, `notification-security`, `notification-quality`, `notification-compat` (passe T0 : oracle et routage) ; jobs de board, identity et attachment inchangés | Manuel, Paul | push et PR : **oui** |
| P3-T0 — déploiement dans la pile `taskora` | image construite, service `notification` démarré **non routé**, santé verte ; aucun appel à un service push réel | Manuel | **oui**, au moment de le lancer |

Aucune mesure sur la base de travail n'est nécessaire en T0 ; les mesures N1–N7 (cadrage §10.2) précèdent la répétition de T1, avec accord explicite au moment de les lancer. **Verrou Docker** : la génération de l'oracle et les passes `compat` locales attendent le verrou partagé ; tant que la répétition de T2 de board le tient, BackTesteur écrit d'abord les tests qui n'en dépendent pas (unitaires purs, vecteurs RFC).

### 1.1 Propriété des fichiers
| Chemin | Propriétaire | Remarque |
|---|---|---|
| `services/notification-service/src/test/**` | BackTesteur uniquement (hook `protect-tests.sh`) | ajouts seulement après le commit des tests |
| Signatures nouvelles dans `services/notification-service/src/main/java/**` (squelette, corps `throw new UnsupportedOperationException("BackCodeur")`) | BackTesteur crée ; BackCodeur implémente | aucune signature publique changée sans l'écrire dans le rapport |
| Reste de `services/notification-service/src/main/**`, `services/notification-service/pom.xml`, module ajouté à `services/pom.xml` | BackCodeur | seuils JaCoCo, Surefire, Failsafe, profils `compat` et `quality` repris d'attachment et intouchables |
| Oracle PHP (`services/notification-service/src/test/resources/php-oracle/**` et son script) | BackTesteur | généré par le **vrai** PHP de l'image `api` (§2 point 4), jamais écrit à la main |
| `docker-compose*.yml`, `docker/mariadb/initdb.d/**`, `frontend/nginx.conf`, `frontend/docker/**`, `.github/**` | Manuel | |
| `docs/contracts/**`, `docs/architecture/**`, `docs/ci/requests/backend.md` | BackAli | |
| `docs/specs/**` (dont `traceability.md`, `decisions.md`) | Paul | |
| `docs/reviews/**` | BackReviewer (revue), BackAli (recette), Paul (validation) | |
| `services/board-service/**`, `services/attachment-service/**`, `backend/**` | **personne en T0** | T2–T5 de board et T1 d'attachment avancent sur d'autres branches |

### 1.2 Interdits
- Ne jamais lire, afficher ni commiter `.env` ou `backend/.env`. Aucune clé VAPID réelle dans le dépôt, les tests, les journaux ou les rapports : les tests **génèrent** leurs propres paires de clés.
- Ne jamais interroger ni modifier la base `taskora`, ni les conteneurs des piles `taskora` et `taskora-e2e`, hors P3-T0 avec accord. Tests : Testcontainers (MariaDB, WireMock), ou pile jetable `-p taskora-notif-t0-<usage>`, données `@exemple.test`, supprimée à la fin.
- **Aucun appel à un service push réel** (FCM, Mozilla, Apple, Windows) en T0, ni en test, ni en CI.
- Oracle PHP : conteneur jetable depuis l'image `api` existante, `--network none`, sans variable d'environnement ni base, sous le verrou Docker (méthode d'attachment-migration.md §12.1).
- Aucun DDL sur `taskora` ; aucune migration Doctrine. Aucun appel réseau dans une transaction.
- La liste blanche des services push n'est **jamais** désactivable par configuration : les tests qui simulent un service push le font par un double du port d'envoi ou par un résolveur DNS de test injecté dans le contexte de test, jamais par une propriété lisible en exploitation.

## 2. Étape 0 — BackAli (avec l'avis de Manuel), avant les tests
1. **ADR** dans backend-hexagonal.md (nouvelle section « notification-service », `N-ADR-n`), selon les décisions :
   - N-ADR-1 structure hexagonale (`com.taskora.notification.{domain,application,adapter,config}`), JDBC, ni JPA ni Spring Data REST ;
   - N-ADR-2 données et droits (D-NOTIF-1, 3), requêtes exactes, ordre `created_at DESC, id DESC` ;
   - N-ADR-3 Web Push : port `PushGatewayPort` (`send(subscription, payloadJson, ttl, urgency) → résultat {succès | expiré | refusé(code) | panne}`), adaptateur HTTP (JDK `HttpClient`, sans redirection, connexion 4 s, total 8 s) ;
   - N-ADR-4 chiffrement `aes128gcm` (RFC 8291) et VAPID (RFC 8292, JWT ES256 : `aud` = origine de l'endpoint, `exp` ≤ 24 h, `sub`) selon D-NOTIF-6 ; relevé, dans le code de `minishlink/web-push` v11.0.0 (lecture du `vendor` de l'image `api`), de la forme de l'en-tête `Authorization`, de la durée `exp`, du remplissage automatique et des en-têtes `TTL`, `Urgency`, `Content-Encoding` ; choix motivé de les reproduire ou non (le contenu déchiffré doit être identique) ;
   - N-ADR-5 anti-SSRF : liste blanche de NF23 (oracle), recontrôle à l'envoi, refus des adresses résolues privées, locales ou de lien local (proposition du cadrage §9 risque 5), aucune redirection ;
   - N-ADR-6 envoi après validation (D-NOTIF-5) : file, relais, politique de nouvel essai ;
   - N-ADR-7 configuration et refus de démarrer (SC-NOTIF-016), variables (noms seulement) : `NOTIFICATION_DB_PASSWORD`, `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`, `VAPID_SUBJECT`, le secret interne de D-NOTIF-4, `NOTIFICATION_ROUTING_MARKER`, clé JWT **publique** ;
   - N-ADR-8 `LegacyClock` et encodage JSON : copie depuis attachment (A-ATT-5), pas de module partagé.
2. **Contrats** : `notification-service.yaml` (10 routes, `x-tranches` T1/T2, `x-compat`, `x-divergence` selon D-NOTIF-7) et `notification-service.internal.yaml` (référence à symfony.internal.yaml pour `/internal/notifications` : **même contrat**, seuls l'appelé et le secret changent). En T0, seules les opérations sont listées (garde de couverture du contrat).
3. **Droits MariaDB exacts** (cadrage §4.2, ajustés aux décisions) transmis à Manuel, avec la liste des refus à prouver.
4. **Oracle PHP** : liste fermée des fonctions, exécutées depuis `/app/src` et `/app/vendor` de l'image, garde des sources par sha256 (`Notifier.php`, `PushSender.php`, `PushController.php`, `NotificationController.php`, `InternalNotificationController.php`, `Presenter.php`, `ApiController.php`, `Entity/Notification.php`, `Entity/PushSubscription.php`, `composer.lock`) :
   - O1 `PushSender::isAllowedEndpoint` (jeu **E**, au moins 100 entrées) ;
   - O2 contrôles de `PushController::subscribe` sur `p256dh`, `auth`, longueur d'endpoint et `device` (rogné, coupé, `"0"`) (jeu **K**) ;
   - O3 charge utile de `Notifier::notify` (titre, corps, URL, étiquette, type), encodée comme `flush` (jeu **P**) ; charge utile de test encodée comme `sendNow` ;
   - O4 `Presenter::notification` sur des lignes synthétiques (jeu **R**), dont `created_at` dans l'heure inexistante de mars, l'heure ambiguë d'octobre, un acteur supprimé, un tableau sans titre ASCII ;
   - O5 `PushSubscription::hash` sur des endpoints du jeu **E** ;
   - O6 en-têtes et JWT produits par `minishlink/web-push` pour une paire VAPID **générée dans le conteneur** et une souscription synthétique : en-têtes `Authorization`, `TTL`, `Urgency`, `Content-Encoding`, revendications du JWT ; corps chiffré **déchiffré par le script** avec la clé privée synthétique du navigateur simulé (pour prouver le remplissage et le texte clair). Aucune clé réelle.
   Les entrées en base64 quand elles ne sont pas UTF-8. BackTesteur écrit le script ; il n'ajoute ni ne retire de fonction sans l'accord écrit de BackAli ; il peut ajouter des entrées.
5. **Demandes CI** (`docs/ci/requests/backend.md`) : 4 jobs sur le modèle d'attachment (`notification-service` : unitaires et IT avec Testcontainers MariaDB + WireMock ; `notification-security` ; `notification-quality` ; `notification-compat` : oracle (garde sha256 seulement, PHP jamais relancé en CI) et routage).
6. Vérifier les faits NF1–NF26 et les écarts EN1–EN8 ; toute correction est signalée à Paul (pas de modification silencieuse du cadrage). **EN1 est à confirmer en premier**, sur une pile jetable (Symfony seul), avant même les tests de T0 : s'il est confirmé, Paul le remonte à l'utilisateur (bogue en exploitation).

## 3. Scénarios de T0 et tests (BackTesteur)

Les scénarios fonctionnels (SC-NOTIF-001 à 007, SC-PUSH-001 à 010) ne sont pas couverts en T0 (aucune route servie) ; ils le seront par tranche (cadrage §12).

### SC-NOTIF-008 — Aucune route basculée au démarrage (critique)
Étant donné la pile jetable avec notification-service démarré et `NOTIFICATION_ROUTING_MARKER=on`
Quand on appelle les 10 routes publiques (NF13) et `POST /internal/notifications` par les écoutes 80 et 8088
Alors aucune réponse ne porte `X-Taskora-Backend: notification` : les routes publiques sont servies par Symfony ; `/internal/notifications` reçoit 404 JSON sur l'écoute 80 et le 404 JSON `{"error":"Ressource introuvable."}` servi par nginx (`location /`) sur l'écoute 8088 (emplacement reporté à T3, comme A-ATT-12) ; `taskora-upstream show` affiche `NOTIFICATION_T1_UPSTREAM` … `NOTIFICATION_T3_UPSTREAM` = `api:80` ; board, attachment et identity gardent leur amont
Limites : id non numérique (`/api/notifications/abc/read`), `%2F` dans le chemin ; valeur hors liste fermée (`notification:9999`) refusée sans rechargement
Validation : compatibilité (`NotificationRoutingCompatTest#t0AllOnSymfony`, `#othersUnchanged`) [back, exécuté par Manuel] — Acceptation : 100 % des requêtes sur l'amont attendu

### SC-NOTIF-009 — Compte MariaDB minimal, schéma `taskora` intact (critique)
Étant donné le compte `notification` créé par l'init de Manuel
Quand on inspecte `information_schema` et qu'on tente les opérations interdites
Alors les droits sont **exactement** ceux transmis par BackAli (égalité stricte des listes) ; refus prouvés (cadrage §4.2) ; une suppression de `board` ou de `card` par un autre compte supprime les notifications liées (cascade) ; l'empreinte de `taskora` (`COLUMNS` + `STATISTICS`) est identique avant et après le démarrage ; Flyway ne crée que le schéma `notification`
Validation : intégration (`NotificationDbPrivilegesIT`, `TaskoraSchemaUntouchedIT`) [back] — Acceptation : égalité stricte, refus prouvés

### SC-NOTIF-010 — Représentation d'une notification (important)
Étant donné les lignes synthétiques du jeu **R** (chaque type, sans tableau, sans carte, acteur supprimé, titre de tableau avec `é`, `/`, `"`, `<`, `&`, emoji ; dates : heure inexistante de mars, heure ambiguë d'octobre, 31/12 23:59:59, été)
Quand on construit la représentation JSON
Alors l'arbre JSON est identique à `Presenter::notification` (oracle O4) : `read` booléen, `actor` `{id, name, email, avatarColor}` ou `null`, `boardTitle` `null` sans tableau, `createdAt` en ATOM au décalage de Paris (heure ambiguë : même décalage que l'oracle, Q-T0-2)
Validation : unitaire paramétré (`NotificationViewOracleTest`) [back] — Acceptation : égalité d'arbre

### SC-NOTIF-011 — Charge utile Web Push identique (critique)
Étant donné le jeu **P** : chaque type, avec tableau et carte, tableau seul, sans tableau ; titres et messages avec `/`, `"`, `é`, emoji, 500 caractères ; et la notification de test
Quand on construit la charge utile
Alors l'arbre JSON est identique à l'oracle O3 (`title` = titre du tableau ou `Taskora`, `url` `/boards/{b}?card={c}` | `/boards/{b}` | `/boards`, `tag` `card-{c}` ou type, `type` ; notification de test sans `type`) ; la taille chiffrée reste sous 4 096 octets pour un message de 500 caractères de 3 octets
Validation : unitaire paramétré (`PushPayloadOracleTest`) [back] — Acceptation : égalité d'arbre, borne de taille

### SC-NOTIF-012 — Liste blanche identique à `isAllowedEndpoint` (critique)
Étant donné le jeu **E** (au moins 100 entrées) : le corpus de SC-PUSH-002 ; hôtes en majuscules ; `.push.apple.com` sans préfixe ; `a..push.apple.com` ; `x.notify.windows.com.evil.test` ; port explicite `:443` ; `https://:@fcm.googleapis.com/` ; utilisateur vide ; IPv6 entre crochets ; IDN et punycode ; `\n` et `\r\n` finaux ; tabulation ; octet nul ; `%2e` dans l'hôte ; schéma `HTTPS` ; `https:///fcm.googleapis.com` ; `https://fcm.googleapis.com` sans chemin ; 2 000 et 2 001 octets ; caractères multioctets autour de la borne de 2 000 octets
Quand on applique la règle Java
Alors le résultat est **identique** à l'oracle O1 pour chaque entrée, sauf les divergences décidées (EN6 : `\n` final refusé) listées par BackAli ; aucun endpoint refusé par Symfony n'est accepté par notification-service
Validation : unitaire paramétré sur l'oracle (`EndpointAllowlistOracleTest`), sécurité [back] — Acceptation : 0 écart non listé ; 0 acceptation de plus que Symfony

### SC-NOTIF-013 — Chiffrement `aes128gcm` et VAPID interopérables (critique)
Étant donné les vecteurs de l'annexe A de la RFC 8291 et une paire VAPID de test ; puis la paire et la souscription synthétiques de l'oracle O6
Quand on chiffre une charge utile et qu'on signe le JWT VAPID
Alors le chiffrement reproduit le vecteur de la RFC octet pour octet (sel et clé éphémère imposés par le test) ; un déchiffreur indépendant écrit dans le test retrouve le texte clair ; le JWT se vérifie avec la clé publique, `aud` = origine de l'endpoint, `exp` dans la plage retenue par N-ADR-4, `sub` = `VAPID_SUBJECT` ou `mailto:admin@example.com` à défaut ; en-têtes `TTL: 86400`, `Urgency: normal`, `Content-Encoding: aes128gcm` ; les clés au format de `backend/.env` (base64url sans remplissage, publique de 65 octets non compressée, privée de 32 octets) sont lues telles quelles, et la clé publique exposée est la chaîne configurée, inchangée
Limites : clé publique de 64 ou 66 octets, privée de 31 octets, base64 standard avec `+/=`, paire incohérente → refus (SC-NOTIF-016)
Validation : unitaire (`Rfc8291VectorTest`, `VapidJwtTest`), interopérabilité (`WebPushOracleInteropTest` contre O6) [back] — Acceptation : vecteur exact, déchiffrement réussi, JWT valide

### SC-NOTIF-014 — Rapport d'envoi : succès, expiré, refusé, panne (critique)
Étant donné un service push simulé (WireMock) atteint par un double du résolveur DNS du contexte de test, sous un hôte de la liste blanche
Quand on envoie vers des abonnements dont le service répond 201, 404, 410, 400, 413, 429, 500, 301 vers une autre adresse, met 9 s à répondre, ferme la connexion
Alors 201 → succès (`last_success_at` à mettre à jour) ; 404 et 410 → expiré (abonnement à supprimer, suppression idempotente) ; 4xx et 5xx autres → refusé, journalisé (code, hôte, id) ; 301 → **non suivi**, refusé ; délai > 8 s ou connexion > 4 s → panne, journalisée, jamais propagée ; un endpoint stocké hors liste blanche (ligne héritée) n'est **jamais** appelé
Validation : intégration (`PushGatewayIT`), sécurité [back] — Acceptation : résultat exact par cas, 0 appel hors liste, 0 redirection suivie

### SC-NOTIF-015 — Règles d'entrée des abonnements et du corps interne (important)
Étant donné le jeu **K** (`p256dh` de 19, 20, 200, 201 caractères, avec `+/`, avec `\n` final ; `auth` de 7, 8, 100, 101 ; `device` vide, `"0"`, espaces, 121 points de code, emoji en 120ᵉ position) et les corps invalides de `NotificationRequested` (symfony.internal.yaml : champs absents, `null`, `""`, types faux, UUID en majuscules, 0 et 501 destinataires, message de 501 points de code, flottant `1.0` pour un id)
Quand on applique les règles Java
Alors résultats identiques à l'oracle O2 et aux messages de NF10, sauf divergences décidées (EN5, EN6) ; l'`eventId` est mis en minuscules avant tout usage
Validation : unitaire paramétré (`SubscriptionRulesOracleTest`, `NotificationRequestedRulesTest`) [back] — Acceptation : 0 écart non listé

### SC-NOTIF-016 — Refus de démarrer sur une configuration invalide (critique)
Étant donné les configurations : `NOTIFICATION_DB_PASSWORD` vide ; secret interne vide ou égal à un autre secret connu du service ; `VAPID_PUBLIC_KEY` sans `VAPID_PRIVATE_KEY` (et inversement) ; clé de longueur ou d'encodage invalide ; clé publique qui ne correspond pas à la clé privée ; `VAPID_SUBJECT` ni `mailto:` ni `https:`
Quand le service démarre
Alors refus de démarrer, message explicite **sans valeur** ; exception de parité : les **deux** clés VAPID vides → démarrage, `configured: false`, aucun envoi, `WARN` unique (comportement de Symfony) ; `VAPID_SUBJECT` vide → `mailto:admin@example.com`
Validation : intégration de contexte (`ConfigurationGuardIT`), unitaire [back] — Acceptation : chaque cas refusé ou accepté comme indiqué, journal sans valeur

### SC-NOTIF-017 — Journaux et secrets (critique)
Étant donné les cas de SC-NOTIF-013, 014, 016, avec des valeurs sentinelles (clé VAPID privée, secret interne, mot de passe, endpoint complet, `p256dh`, `auth`, jeton JWT, texte de message)
Quand on collecte les journaux
Alors aucune valeur sentinelle n'apparaît ; les erreurs push contiennent seulement le code HTTP, l'hôte et l'id de l'abonnement ; l'actuator n'est exposé que sur le port de gestion
Validation : sécurité (`LogHygieneIT`, règle ArchUnit « pas de `toString()` de configuration ni de souscription dans les journaux ») [back] — Acceptation : 0 occurrence

### SC-NOTIF-018 — Architecture hexagonale (critique)
Étant donné le code de notification-service
Quand ArchUnit l'analyse
Alors `domain` sans Spring, JDBC, Jackson ni `java.net.http` ; base, envoi push et horloge derrière des ports `application.port.out` ; aucun appel du port d'envoi depuis une méthode exécutée dans `UnitOfWorkPort.inTransaction` ; aucun `getRequestURI()`/`getServletPath()`/`getPathInfo()` dans la sécurité (B-ADR-5 point 5) ; aucune propriété de configuration qui désactive la liste blanche ; `spring-data-rest` et JPA absents du classpath
Validation : unitaire (`ArchitectureTest`) [back] — Acceptation : toutes les règles vertes

### SC-NOTIF-019 — Conteneur et réseaux (important)
Étant donné le service `notification` de compose (profil `notification`)
Quand Manuel le démarre dans une pile jetable
Alors utilisateur non root, système de fichiers en lecture seule, `tmpfs` pour `/tmp`, `mem_limit` justifié par BackAli ; réseaux : `backend` (base) ; sortie vers Internet **préparée mais non utilisée** en T0 (choix du réseau soumis par Manuel, utile à partir de T2) ; aucun port publié ; contrôle de santé vert sans dépendre d'un service push ; clé JWT **publique** seulement ; jamais `env_file: backend/.env`
Validation : CI (`notification-compose-check`), revue de compose [Manuel] — Acceptation : `docker compose config` conforme, inspection du conteneur conforme

## 4. Code (BackCodeur)
Implémente les squelettes jusqu'au vert, **sans route métier** (les contrôleurs de T1–T3 n'existent pas encore). Le service démarre, se connecte sous le compte `notification`, applique Flyway sur le schéma `notification` (`push_delivery` si D-NOTIF-5 = a, `scheduler_lock`), expose la santé sur le port de gestion ; il contient les fonctions pures (représentation, charge utile, liste blanche, règles d'entrée), le chiffrement et la signature, l'adaptateur d'envoi et la garde de configuration. `X-Taskora-Backend: notification` ajouté seulement si `NOTIFICATION_ROUTING_MARKER=on`.

## 5. Infrastructure (Manuel)
1. Service `notification` dans `docker-compose.yml` (profil `notification`, conditions de SC-NOTIF-019) ; variables par **nom** seulement (N-ADR-7) ; valeurs factices dans `.env.example` ; **aucune** valeur VAPID réelle copiée par un agent.
2. Init MariaDB : schéma `notification` et compte (droits transmis par BackAli), idempotent, même mécanique que `board` et `attachment` (mot de passe vide = rien créé).
3. nginx : variables `$upstream_notification_t1` … `$upstream_notification_t3` (défaut `api:80`), clés `NOTIFICATION_T1_UPSTREAM` … `NOTIFICATION_T3_UPSTREAM` ∈ {`api:80`, `notification:8080`} ajoutées **en dernier** à la liste fermée de `taskora-upstream` (migration `KEYS_ADDED_LATER`) ; emplacements de T1 (`^/api/notifications(/.*)?$`) et T2 (`^/api/push(/.*)?$`) **déclarés mais pointant sur `api:80`** ; emplacement de T3 sur l'écoute 8088 **non déclaré** (T3, avec amendement autorisé du test de board). Test de routage SC-NOTIF-008.
4. Jobs CI demandés par BackAli (§2 point 5).
5. Avis écrit à BackAli à l'étape 0 : sortie Internet (réseau `default` ou sortie dédiée), résolution DNS de test pour WireMock, mémoire, verrou Docker partagé avec la répétition de T2 de board.

## 6. Revue (BackReviewer)
Outils habituels (SonarLint/SonarQube, Checker Framework, Spotless + Google Java Format, OpenRewrite, Checkstyle) ; architecture (SC-NOTIF-018) ; cryptographie (aléa par `SecureRandom`, aucune clé dans le code, comparaison en temps constant du secret interne) ; intégrité des tests (aucun test modifié après le commit des tests sans écrit de Paul) ; aucune valeur de secret dans le dépôt ; journaux (SC-NOTIF-017).

## 7. Frontend
Aucun changement en T0. FrontPierre est consulté pour T1 seulement : e2e `@notif` du panneau 🔔 (SC-NOTIF-001, 004, 005, 006, 022) et, pour T2, du profil (SC-PUSH-001, 004, 007, 008) avec permission simulée.

## 8. Cas critiques et limites (T0)
- **Liste blanche** : seule défense contre la SSRF ; toute acceptation de plus que Symfony est un bloquant (SC-NOTIF-012).
- **Clés VAPID** : format exact, paire cohérente, clé publique exposée inchangée (SC-NOTIF-013, 016).
- **Valeurs limites** : message de 500 points de code multioctets ; 500 destinataires ; endpoint de 2 000/2 001 octets ; `device` de 120/121 points de code ; `p256dh` 20/200, `auth` 8/100.
- **Fuseau** : dates de Paris, heure inexistante et heure ambiguë (SC-NOTIF-010).
- **Services externes** : 404/410, 413, 429, 5xx, délai, redirection, coupure (SC-NOTIF-014).
- **Idempotence, concurrence, IDOR, corbeille** : sans objet en T0 (aucune route) ; préparés par les droits de SC-NOTIF-009 ; couverts en T1–T3 (cadrage §12).

## 9. Critères de sortie de T0
1. SC-NOTIF-008 à 019 couverts chacun par au moins un test vert, dont **tous les critiques** (008, 009, 011, 012, 013, 014, 016, 017, 018) ; aucun test ignoré.
2. Oracle PHP généré par le vrai PHP, versionné, régénérable par un script ; liste des divergences voulues (EN5, EN6) relue par Paul.
3. Contrats publiés (opérations listées, garde de couverture verte) ; ADR N-ADR-1 à 8 écrites.
4. Routage : tout sur Symfony (SC-NOTIF-008) en CI ; board, attachment et identity inchangés.
5. Revue BackReviewer sans bloquant ; intégrité des tests prouvée (`git log`/`git diff` depuis le commit des tests).
6. `traceability.md` mis à jour par Paul (lignes SC-NOTIF-008 à 019).
7. EN1 confirmé ou infirmé par une mesure sur pile jetable, résultat consigné dans le cadrage.
8. P3-T0 : seulement avec l'accord de l'utilisateur ; prérequis de T1, pas condition de validation du code.

## 10. Exigences non fonctionnelles (T0)
- Démarrage ≤ 30 s ; santé verte sans dépendre d'un service push ni de la file.
- Chiffrement d'une charge utile de 4 Ko < 5 ms (p95, test unitaire indicatif).
- Sécurité : moindre privilège (SC-NOTIF-009) ; clé VAPID privée seulement dans `api` et notification-service.

## 11. Estimation de l'ordre de travail T0

Base de comparaison : T0 d'attachment-service (08/12 → 09/12/2026, environ 1,5 jour calendaire ; 1 347 tests unitaires, 78 IT, 3 boucles de revue). T0 de notification est plus petit (ni stockage, ni Gotenberg, ni détection de type) mais ajoute une brique sans équivalent dans les services existants : le chiffrement Web Push.

| Étape | Agent | Contenu principal | Effort estimé |
|---|---|---|---|
| 0 | BackAli (+ avis de Manuel) | 8 ADR, 2 contrats (11 opérations), droits exacts, liste de l'oracle (6 fonctions), 4 demandes CI, vérification de NF/EN dont la mesure d'EN1 | 0,5 jour |
| 1 | BackTesteur | script d'oracle et 5 jeux d'entrées (≈ 300 cas) ; ≈ 14 classes de test : 8 unitaires ou paramétrées (≈ 350–450 cas), 5 IT (Testcontainers MariaDB, WireMock, contexte), 1 compat (routage) ; squelettes de signatures | 1 jour |
| 2 | BackCodeur | module Maven, configuration et garde, Flyway (2 scripts), adaptateurs JDBC, chiffrement RFC 8291 et JWT ES256 sur JCA (≈ 300 lignes), client d'envoi, fonctions pures ; ≈ 2 000–2 800 lignes de code principal | 1 à 1,5 jour |
| 3 | BackReviewer | 2 à 3 boucles | 0,5 jour |
| 4 | Manuel | service compose, bloc d'init SQL, 3 clés nginx et 2 emplacements, 4 jobs CI, `compose-check` | 0,5 jour, en parallèle des étapes 1–2 |
| 5 | BackAli puis Paul | recette, validation, matrice | 0,25 jour |
| **Total** | | | **≈ 3,75 à 4,25 jours-agent ; ≈ 1,5 à 2 jours calendaires** |

Volumes attendus : ≈ 3 000–4 500 lignes de test ; ≈ 400–500 tests unitaires, ≈ 40–60 IT.
Incertitudes : (1) interopérabilité du chiffrement : +0,5 jour si le vecteur RFC ou l'oracle O6 révèle un écart de remplissage ou d'en-tête ; (2) verrou Docker tenu par la répétition de T2 de board : l'oracle et les passes `compat` attendent (jusqu'à +0,5 jour calendaire, sans effort supplémentaire) ; (3) D-NOTIF-6 = b (bibliothèque tierce) : −0,25 jour de code, +0,25 jour de revue de dépendance (vérification sur Maven Central, CVE, maintenance).

## 12. Décisions à soumettre
Voir [decisions.md](decisions.md), section du 11/12/2026 : D-NOTIF-1 à 10. Bloquantes pour **démarrer** T0 : D-NOTIF-1 à 6. Bloquantes pour T1 : D-NOTIF-7 à 10. Bloquantes pour T2 : Q-N1 à Q-N3 (cadrage §10.1).
