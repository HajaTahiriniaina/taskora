# Ordre de travail — Phase 5, tranche T3 de notification-service (création interne et envoi push)

```
Fonctionnalité : notification-service, tranche T3 (POST /internal/notifications ; file push, relais, nouveaux essais ; --notification.push-drain ; V-N6)
Spec : cadrage phase-5-notification-cadrage.md (§2, §3, §5.3, §6, §7 T3, §8, §12 SC-NOTIF-026 à 031) ; notifications-push.md (SC-PUSH-005, 006, 009) ; présent document (SC-NOTIF-032 à 040)
Architecture : backend-hexagonal.md §12 (N-ADR-2, 3, 6 amendée, 7 ; N-ADR-13 = T3) ; notification-migration.md §5
Contrat : notification-service.internal.yaml 0.2.0 ; symfony.internal.yaml (second secret) ; notification-service.yaml (x-tranches.T3) ; board-service.internal.yaml (description)
CI : docs/ci/requests/notification-t3.md — Manuel
Service(s) : notification-service (lots A et B), backend Symfony (lot C), board-service (lot D), nginx/compose/CI (lot E, Manuel)
Branche : feat/notification-t3, depuis main f338984 (T1 et T2 fusionnées)
0. BackAli      — §2 (fait)
1. BackTesteur  — §4 et §5 : squelettes, puis tests rouges
2. BackCodeur   — §5 : lots A, B, C, D (parallèles) ; Manuel : lot E
3. BackReviewer — §7 : une revue par lot, boucle Codeur ↔ Reviewer (3 au plus)
4. BackAli      — §9 : recette ; puis Paul (intégrité, fusion)
```
Auteur : BackAli, 22/12/2026. Modèle : [ordre de travail T3 d'attachment](phase-4-attachment-workorder-t3.md). **Aucun code ni test écrit à l'étape 0.** Les noms de classes sont une proposition ; chaque scénario garde au moins un test dont le `@DisplayName` commence par son identifiant.

## 1. Bilan
### 1.1 Acquis (à réutiliser, pas à réécrire)
| Acquis | État |
|---|---|
| `NotificationRequestedRules` | validation complète du corps (NF10, EN9 inclus) |
| `PushPayload.of`, `PhpPushJson` | titre, URL, étiquette et octets identiques à Symfony (oracle PHP) |
| `HttpPushGateway` | RFC 8291/8292, liste blanche, 8 envois simultanés, échéance de 8 s (attente du permis comprise) |
| `PushRetryPolicy` | paliers +1, +5, +15 min ; `Retry-After` ; 24 h |
| `UnitOfWorkPort`, `PushSubscriptionPort`, `LegacyClockPort` | transaction `READ COMMITTED` avec rejeu 1213/1020 ; succès et suppression par id |
| `notification.push_delivery`, `notification.scheduler_lock` | créées par Flyway V1 et V2 ; **aucune migration en T3** |
| Droits MariaDB du compte `notification` | suffisants ; **aucun `GRANT` en T3** |
| `NOTIFICATION_T3_UPSTREAM`, `$upstream_notification_t3` | déjà gérés par `taskora-upstream` (liste fermée) ; il manque l'emplacement nginx |
| `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` | déjà exigé par notification-service ; absent d'`api` et de `board` |

### 1.2 Ce que fait Symfony, et qui contraint T3
- Ordre : secret (401) → corps objet JSON (400, corps **vide** compris) → présence des champs → validité. Le reçu et les notifications sont validés ensemble ; un reçu déjà présent donne 200 `{created:0}`.
- Les bannières de Symfony sont en mémoire et partent après la réponse : perdues si le processus meurt (N-DV-7, corrigé par la file).
- L'outbox de board rejoue 404, 408, 429, 5xx et les erreurs réseau. **Tout autre 4xx est définitif** : un 401 dû à un secret mal posé, ou un 413, **perd la notification** (`FAILED`). C'est le risque principal de la bascule ; il fixe l'ordre du §8.

### 1.3 Règles et propriété
- Aucun `.env` lu ni affiché ; pile `taskora` intouchable ; piles jetables `-p taskora-notif-t3-<usage>`, détruites par `down -v` ; verrou `/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock` pour Testcontainers, images et piles.
- **Aucun appel réel** à un service push : `PushServiceSimulator` seulement. Clés générées par les tests.
- Tests → BackTesteur seul. Aucun test existant modifié hors de la liste du §6, **et seulement après l'accord consigné par Paul**. Autre test faux par construction → arrêt et signalement (fichier, méthode, motif).
- Contrats, ADR, présent fichier → BackAli. `decisions.md`, `traceability.md` → Paul. nginx, compose, CI → Manuel.
- Nouveaux ports et nouvelles classes plutôt que l'extension d'interfaces existantes : les doublures des tests T0 à T2 restent compilables. L'arité de `NotificationProperties`, `BoardProperties` et `BoardProperties.Internal` ne change pas.

## 2. Étape 0 — choix techniques arrêtés (détail : N-ADR-13)
### 2.1 Idempotence croisée avec Symfony
Le reçu `taskora.internal_event_receipt` est commun, inséré **en premier** par notification-service, `eventId` en minuscules, dans la transaction des notifications et de la file.

| Croisement (même `eventId`) | Résultat |
|---|---|
| Java validé, puis Symfony | Symfony lit le reçu → `{created:0}` |
| Symfony validé, puis Java | 1062 → `{created:0}` |
| Java en cours, Symfony arrive | Symfony attend la clé, puis 1062 ou 1020 → relit le reçu → `{created:0}` |
| Symfony en cours, Java arrive | Java attend, puis 1062 → `{created:0}` |
| Le premier annule | son reçu disparaît ; le second crée |
| Réponse perdue (502, 504, délai de 3 s) | l'outbox rejoue vers l'amont courant → `{created:0}` |

Seule la transaction qui pose le reçu met des bannières en file : une série de notifications, une série de bannières au plus. Limite acceptée (parité) : si Symfony valide puis meurt avant d'envoyer, ses bannières sont perdues, jamais les notifications. Les reçus ne sont pas purgés (aucun droit `DELETE`).

### 2.2 File et envoi
- Réveil après validation (2 fils, file de 1, `DiscardPolicy`) ; relais toutes les 5 s ; lot de 50, `FOR UPDATE SKIP LOCKED`, bail de 30 s. **Jeton de bail = valeur d'`available_at`** : toute finalisation est conditionnée par `status='PENDING' AND available_at = <jeton>`.
- Aucun envoi ne commence plus de 17 s après la réservation (17 + 8 = 25 s < 30 s). Les appareils non traités deviennent des lignes filles dues tout de suite, `attempts` inchangé.
- Finalisation en une transaction : mère `DONE`, une fille par appareil à réessayer, une fille `FAILED` par échec définitif (`last_error` = code et hôte).
- **Nouvel essai ciblé : abonnement relu par `id` ET `user_id`.** Un navigateur passé entre-temps à un autre compte ne reçoit jamais la bannière de l'ancien compte (0 ligne → `DONE`).
- 6 envois de file simultanés au plus, sur les 8 permis : `POST /api/push/test` garde toujours 2 places.

### 2.3 Vidage de la file au retour arrière
Le retour de T3 est `taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80`, **et rien d'autre**. notification-service reste en marche (il sert T1 et T2) et son relais vide la file seul : quelques secondes pour les lignes dues, 21 min au plus pour les nouveaux essais (hors `Retry-After`). Symfony envoie les bannières des nouveaux messages : les reçus empêchent tout doublon.

`push-drain` ne sert que si le service doit **s'arrêter** ou si les bannières en attente sont **fautives** :

| Commande | Effet | Code |
|---|---|---|
| `--notification.push-drain=send` | envoie les lignes dues ; attend au plus 2 min (`--notification.push-drain.timeout`) ; sans danger à côté du relais | 0 file vide ; 2 il reste des lignes ; 1 erreur |
| `--notification.push-drain=abandon` | attend 30 s, puis toutes les `PENDING` → `FAILED` (`abandoned`) ; aucun appel réseau ; **relais arrêté avant** (`NOTIFICATION_PUSH_RELAY_ENABLED=false` ou service arrêté) | idem |

Une ligne dont `available_at` est futur est soit réservée, soit en attente d'un nouvel essai : la commande ne les distingue pas. `send` ne la force donc pas ; `abandon` attend la fin des baux (30 s) avant d'agir. Sortie : des nombres seulement. Lancement par `docker compose … run --rm --no-deps -T notification …`, avec la surcouche egress, jamais par `exec` (512 Mio partagés avec le service).

### 2.4 Adresse fixe et recréation de board
- nginx, écoute 8088 : `location = /internal/notifications`, même forme que le claim (POST seul, URI fixe, délais 1 s/5 s/5 s, sans rejeu). Corps de 16 Kio hérité : le plus grand message valide fait environ 9 Kio.
- board : `NOTIFICATION_INTERNAL_URL` et `INTERNAL_SECRET_BOARD_TO_NOTIFICATION`. **Les deux vides → comportement actuel** (Symfony direct) ; une seule posée, secret < 32 caractères ou égal à un autre → refus de démarrer. La destination d'outbox `symfony-notifications` garde son nom : les messages déjà en base restent livrables.
- Symfony accepte l'ancien **ou** le nouveau secret, sur `/internal/notifications` seulement.
- board est recréé **une fois**, l'amont T3 encore à `api:80`. Ensuite, bascule et retour ne touchent que l'amont.

## 3. Scénarios de T3
### 3.1 Scénarios existants
| Scénario | Priorité | Points propres à T3 | Validation |
|---|---|---|---|
| SC-NOTIF-002 | critique | acteur exclu, doublons retirés, destinataire inconnu ignoré, ordre de `Notifier` | unitaire, intégration |
| SC-NOTIF-003 | important | action → notification visible < 2 s par l'outbox et `web:8088` | pile jetable |
| SC-NOTIF-026 | critique | mêmes réponses, mêmes lignes, mêmes charges push que Symfony ; EN9 seule divergence ; entier > `INT` pour `boardId`/`cardId` → `{created:0}` ; 500 destinataires | miroir, API |
| SC-NOTIF-027 | critique | les six lignes du tableau §2.1, dont 20 livraisons simultanées d'un même `eventId` ; `eventId` en majuscules d'un côté, minuscules de l'autre | intégration (« Symfony » simulé en SQL), puis miroir réel |
| SC-NOTIF-028 | important | la réponse n'attend pas le service push ; arrêt du contexte entre validation et envoi, puis reprise ; 404/410 ; 503 ; `Retry-After` ; 24 h | intégration, simulateur |
| SC-NOTIF-029 | critique | volet T3 : lignes créées par Java lues, marquées et supprimées par Symfony ; outbox `PENDING = 0`, `FAILED = 0` | miroir, répétition |
| SC-NOTIF-030 | important | `V-N6.en_attente_en_retard` (`PENDING`, `available_at` dépassé de 2 min) et `V-N6.echecs` (`FAILED` hors `abandoned`) ; un ancien fichier d'état sans V-N6 vaut 0 | intégration, JVM enfant |
| SC-NOTIF-031 | important | Symfony et Java créent et envoient en parallèle ; suppression croisée d'un abonnement expiré sans erreur | miroir, intégration |
| SC-NOTIF-017, 018, 020 | critique | journaux sans message, secret, endpoint ni clé ; règles ArchUnit de T3 ; routage de l'écoute 8088 | IT, ArchUnit, pile jetable |
| SC-PUSH-005, 006 | important | abonnement expiré supprimé ; titre, URL, étiquette exacts, bannière déchiffrée | intégration |
| SC-PUSH-009 | important | clic sur la bannière : front inchangé, URL identique ; aucun nouveau test front | e2e existant |

### 3.2 Nouveaux scénarios
#### SC-NOTIF-032 — Sécurité et ordre des contrôles de l'endpoint interne (critique)
Étant donné notification-service démarré
Quand on appelle `/internal/**` sans secret, avec un secret vide, faux, d'un autre appelant, avec un JWT valide seul, par un chemin encodé ou inconnu, puis avec le bon secret et un corps vide, `[]`, `null`, UTF-8 invalide, surrogat isolé
Alors sans le bon secret : 401 `Accès interne refusé.` **avant** toute lecture du corps et toute requête SQL ; avec lui : corps non objet → 400 `JSON invalide.`, autre chemin → 404 ; `/api/**` refuse le secret interne ; 0 écriture
Validation : sécurité (`InternalNotificationSecurityIT`) [back] — Acceptation : statuts et octets exacts, 0 écriture

#### SC-NOTIF-033 — Bail et relais concurrents (critique)
Étant donné 120 lignes dues et deux relais, puis un relais arrêté après réservation, puis un relais dont le bail a expiré pendant un envoi lent
Quand les relais tournent
Alors chaque ligne est envoyée par un seul relais ; la ligne abandonnée repart après 30 s ; la finalisation au jeton périmé ne modifie rien ; aucun envoi ne commence après 17 s ; aucune connexion JDBC n'est tenue pendant un envoi
Validation : intégration (`PushRelayLeaseIT`), unitaire à horloge fixe [back] — Acceptation : 1 envoi par appareil hors panne, état final exact

#### SC-NOTIF-034 — Nouvel essai après changement de compte (critique, sécurité)
Étant donné une bannière de Bob en attente d'un nouvel essai, et son navigateur réabonné par Alice (même ligne d'abonnement)
Quand le nouvel essai arrive à échéance
Alors **aucune** requête ne part ; la ligne passe `DONE` ; Alice ne reçoit rien de Bob
Validation : sécurité, intégration (`PushRetryOwnershipIT`) [back] — Acceptation : 0 requête au simulateur

#### SC-NOTIF-035 — Vidage et abandon de la file (critique)
Étant donné des lignes dues, réservées, en attente d'un nouvel essai et expirées
Quand on lance `push-drain=send` (relais actif ou non), puis `push-drain=abandon` (relais arrêté)
Alors `send` envoie les lignes dues une seule fois, sort en 2 s'il en reste, en 0 sinon ; `abandon` n'envoie rien et ne laisse aucune `PENDING` ; mode inconnu ou base injoignable → 1 ; aucun serveur web ni relais démarré par la commande ; sortie sans aucune valeur personnelle
Validation : intégration (JVM enfant, `PushDrainCommandIT`) [back] — Acceptation : codes, compteurs et sortie exacts

#### SC-NOTIF-036 — Emplacement nginx de l'adresse fixe (critique)
Étant donné l'écoute 8088
Quand on appelle `POST /internal/notifications` (avec requête `?x=1`, corps de 9 Kio, puis de 17 Kio), une autre méthode, un chemin voisin, le claim, et le même chemin sur l'écoute 80
Alors seul le `POST` exact est relayé, vers `api` ou `notification` selon `NOTIFICATION_T3_UPSTREAM`, sans la chaîne de requête ; 17 Kio → 413 ; le reste → 404 JSON ; claim inchangé ; écoute 80 → 404 ; commutation sans recréation ni 5xx
Validation : statique et script nginx, routage sur pile jetable [infra] — Acceptation : marqueur et statut exacts

#### SC-NOTIF-037 — Configuration de board (critique)
Étant donné board avec : aucune des deux variables ; une seule ; les deux ; un secret court ou égal à un autre
Quand il démarre et livre un message
Alors respectivement : Symfony direct avec l'ancien secret (inchangé) ; refus de démarrer sans valeur dans le message ; appel de `NOTIFICATION_INTERNAL_URL` avec le nouveau secret **seulement** ; refus. Un message écrit avant la recréation est livré après ; stockage et miniatures gardent l'ancien secret
Validation : unitaire, intégration (WireMock) [back] — Acceptation : adresse et en-tête exacts, 0 message perdu

#### SC-NOTIF-038 — Double secret côté Symfony (critique)
Étant donné `api` avec l'ancien et le nouveau secret, puis le nouveau vide, puis les deux égaux
Quand on appelle `/internal/notifications` et les autres endpoints internes
Alors les deux secrets sont acceptés sur `/internal/notifications` **seulement** ; nouveau vide → ancien seul accepté ; valeurs égales entre elles ou à un autre secret → 401 et `ERROR` sans valeur ; miniature, stockage et claim refusent le nouveau secret
Validation : sécurité (PHPUnit) [back] — Acceptation : matrice complète

#### SC-NOTIF-039 — Déploiement, bascule et retour sans perte (critique)
Étant donné la pile de répétition, une action de board par seconde
Quand on suit le §8 : `api`, `web`, sondes, recréation de `board`, bascule, retour arrière, nouvelle bascule
Alors chaque action donne exactement une notification par destinataire ; outbox `PENDING = 0` après 5 min et `FAILED` sans hausse ; 0 × 5xx pendant les commutations ; les bannières en attente au retour arrière partent toutes
Validation : répétition (Manuel, BackAli) — Acceptation : comptes égaux, V-N5 et V-N6 sans hausse

#### SC-NOTIF-040 — Purge et place réservée (important)
Étant donné des lignes `DONE`, `FAILED` et `PENDING` de 6 et 8 jours, et 20 envois de file lents en cours
Quand la purge passe (deux instances), et qu'un utilisateur demande une notification de test
Alors seules les `DONE` et `FAILED` de plus de 7 jours partent, sous un seul verrou ; 6 envois de file au plus sont en cours ; la notification de test part sans attendre la file
Validation : intégration [back] — Acceptation : lignes exactes, maximum mesuré = 6

## 4. Tests (BackTesteur)
| Lot | Classes proposées |
|---|---|
| A | `CreateNotificationsIT`, `CreateNotificationsRulesTest`, `CrossReceiptIT`, `InternalNotificationSecurityIT`, `InternalNotificationQueryCountIT`, `ArchitectureT3Test` |
| B | `PushDeliveryIT`, `PushRelayLeaseIT`, `PushRetryOwnershipIT`, `PushRestartIT`, `PushDrainCommandIT`, `PushPurgeIT`, `PushRelayLogHygieneIT`, `VerifyQueueInvariantIT` |
| C | `backend/tests/Controller/InternalNotificationsSecondSecretTest.php` |
| D | `NotificationEndpointConfigTest`, `NotificationFixedAddressIT` |
| E | `compat/T3MirrorCompatibilityTest`, `T3MirrorScopeTest`, `CrossReceiptCompatTest`, `NotificationRoutingT3CompatTest` (`@Tag("compat")`) ; `frontend/docker/tests/nginx-routing-notification-internal.sh` (Manuel) |

- **Commit 1, squelettes** : signatures de tous les ports et cas d'utilisation des lots A et B (corps `UnsupportedOperationException("BackCodeur")`). Il libère les lots parallèles. **Commit 2, tests rouges** : `test(notification): tranche T3`, référence d'intégrité.
- **Relais dans les tests existants** : un relais actif ajouterait des requêtes aux compteurs globaux de `SqlInstrumentation` et rendrait instables `NotificationQueryCountIT` et `PushQueryCountIT`. Solution sans toucher à un test : propriété `notification.push.relay.enabled=false` dans `systemPropertyVariables` de Surefire et Failsafe ; les contextes du lot B la remettent à `true` par `@DynamicPropertySource`. Le défaut de production (`true`) est vérifié dans une JVM enfant.
- Miroir : aucun abonnement réel ; charges push comparées dans la file côté Java et par l'oracle PHP côté Symfony. Un écart imprévu est signalé, jamais absorbé.

## 5. Lots de code
Fichiers de production disjoints. A et B dépendent du commit de squelettes ; C, D et E ne dépendent de rien.

| Lot | Contenu | Fichiers (seul propriétaire) |
|---|---|---|
| **A — création interne** | `CreateNotificationsUseCase` ; `EventReceiptPort`, `NotificationCreationPort`, `DirectoryPort`, `PushDeliveryEnqueuePort` et leurs `Jdbc*` ; travail transactionnel ; contrôleur ; filtre de secret ; chaîne `/internal/**` | `adapter.in.web.InternalNotificationController`, `adapter.in.web.security.InternalSecretFilter`, `SecurityConfig`, `InternalNotificationConfig`, nouveaux fichiers cités |
| **B — envoi** | `DeliverPendingPushUseCase` ; `PushDeliveryQueuePort`, `PushTargetQueryPort`, `SchedulerLockPort` ; relais, réveil, purge ; `push-drain` ; V-N6 (et `fetchSize` de V-N4, mineur m4 de T1) | `adapter.in.scheduling.*`, `adapter.in.cli.PushDrain*`, `NotificationServiceApplication`, `JdbcInvariantQuery`, `PushDeliveryConfig`, `application.yml`, `pom.xml` |
| **C — Symfony** | second secret, sur un seul endpoint | `InternalCaller.php`, `InternalNotificationController.php`, déclaration du paramètre |
| **D — board** | propriétés séparées `board.notification.*`, garde, choix de l'adresse et du secret | `PersistenceConfig` et nouvelles classes de `config`, `application.yml` de board |
| **E — infrastructure (Manuel)** | emplacement 8088, variables de compose (vides par défaut), `.env.example`, scripts, CI | `frontend/nginx.conf`, `docker-compose.yml`, `.env.example`, `.github/**` |

- Seule jonction A–B : `PushWakeUpPort`, interface du commit de squelettes. A l'appelle après validation (repli sans effet si aucun bean) ; B l'implémente. A peut donc être fini sans B.
- Vert par lot : `./mvnw -B -ntp -pl notification-service -am verify` (A, B) ; `-pl board-service -am verify` (D) ; PHPUnit (C) ; scripts nginx (E). Commits : `feat(notification): T3, création interne`, `feat(notification): T3, envoi push`, `feat(symfony): …`, `feat(board): …`, `ci(notification): …`.
- Ordre de fusion : C, D et E sont **sans effet** tant que les variables sont vides ; elles peuvent partir avant A et B.

## 6. Tests existants rendus faux par construction (accord de Paul requis)
| Test | Aujourd'hui | Après T3 | Lot |
|---|---|---|---|
| notification `security/NotificationAuthIT#pushAndInternalAreNotServed` | `POST /internal/notifications` avec JWT → 404 | 401 `Accès interne refusé.` (`/api/notificationsX` reste 404) | A |
| notification `security/PushAuthIT#internalStillNotServed` | idem, avec et sans JWT → 404 | 401 dans les deux cas | A |
| notification `compat/NotificationRoutingCompatTest#internalNotExposed` | 8088 → 404 exact de nginx | 401 de l'amont courant, marqueur selon l'amont ; écoute 80 inchangée | E |
| notification `compat/NotificationRoutingT1CompatTest#internalIsNotExposedOnPublicListener` | 8088 → 404 | 401 ; écoute 80 inchangée | E |
| board `config/NginxClaimListenerStaticTest#onlyClaimIsRelayed` | liste exacte : le claim | liste exacte : claim et notifications | E |
| board `compat/ClaimFixedAddressCompatTest#internalListenerRefusesEverythingElse` | `POST /internal/notifications` avec le secret du claim → 404 de nginx | cas déplacé vers une attente de 401 | E |

Aucune assertion n'est retirée : chaque 404 devient un 401 exact ou une liste fermée plus longue. `VerifyCommandIT` et `ContractCoverageTest` restent valables à la lecture (non exécutés).

## 7. Revue (BackReviewer)
`docs/reviews/<date>-notification-t3-lot-<a|b|c|d>.md` : intégrité depuis le commit 2 (seuls écarts admis : §6) ; outils habituels ; `SecurityConfig` et `InternalSecretFilter` ligne à ligne ; reçu inséré en premier ; aucun réseau en transaction ; finalisation conditionnée au jeton ; relecture par `id` et `user_id` ; aucun secret, endpoint ni message dans les journaux ; modes CLI sans serveur ni relais.

## 8. Déploiement et bascule (procédure pour Manuel ; rien n'est lancé dans ce circuit)
Prérequis : T2 basculée et conforme à T+4 h ; surcouche egress attachée ; aucune autre tranche en surveillance (D-NOTIF-9) ; secret posé par l'utilisateur dans l'environnement de `api`, `board` et `notification`.

1. Déployer l'image T3 de `notification` avec la surcouche egress (elle n'est pas encore appelée).
2. Recréer `api` avec le second secret.
3. Déployer `web` avec l'emplacement 8088, amont T3 à `api:80`.
4. **Sondes sans écriture**, depuis `api`, vers `api:80`, `notification:8080` puis `web:8088` : `POST {}` avec le nouveau secret → **400** `Le champ "eventId" est obligatoire.` ; **401 ou 404 → arrêt**.
5. Recréer `board` une fois avec les deux variables, amont T3 toujours à `api:80`. L'outbox garde les messages pendant la coupure.
6. Une action réelle de recette : notification visible ; outbox `PENDING = 0`, `FAILED` sans hausse.
7. `verify=baseline`, puis `taskora-upstream set NOTIFICATION_T3_UPSTREAM=notification:8080`. Action réelle, bannière reçue, `verify=check` à T0+1 min, T+1 h et T+4 h.

**Retour arrière** : §2.3. `board` n'est pas recréé. **Interdits** tant que `board` utilise le nouveau secret : remettre une image d'`api` ou de `web` antérieure aux étapes 2 et 3 (perte par 401, ou blocage par 404) ; recréer `notification` sans la surcouche egress. Le retour se fait dans l'ordre LIFO : T3 avant T2.

## 9. Critères de sortie
1. SC-NOTIF-002, 017, 018, 026 à 028, 030 à 035, 037, 038, 040 et SC-PUSH-005, 006 verts en CI ; SC-NOTIF-020, 029 et 036 et le miroir T3 verts sur pile jetable.
2. 0 test ignoré ; tests existants modifiés = ceux du §6, avec accord consigné ; intégrité prouvée.
3. Revues des lots A à D sans point bloquant ; CI de la PR verte.
4. Avec les variables vides, `board` et `api` se comportent comme avant (tests existants verts).
5. Conditions de **bascule**, pas de fusion : passes CI de T3, répétition SC-NOTIF-039 et SC-NOTIF-003, prérequis du §8, go selon les règles en vigueur.

## 10. Questions pour Paul
| Réf. | Question | Recommandation |
|---|---|---|
| D-NOTIF-T3-1 | Autoriser les modifications de tests du §6 ? | **Oui**, par BackTesteur, en commit séparé |
| D-NOTIF-T3-2 | Recréer `board` pour T3 seule, ou attendre `STORAGE_INTERNAL_URL` d'attachment T4 (D-ATT-5) ? | **Regrouper si T4 est prête au moment du go ; sinon ne pas attendre** (une seconde coupure courte plus tard) |
| D-NOTIF-T3-3 | Accepter les 502 pendant la recréation de `board` (≈ 12 s mesurées pour identity, non mesuré pour board), hors du seuil « 0 × 5xx » et sans annonce ? | **Oui** ; mesurer la durée en répétition |
| D-NOTIF-T3-4 | Regrouper le déploiement d'`api` (second secret) avec le prochain déjà prévu, et interdire ensuite le retour à une image plus ancienne ? | **Oui** |
| D-NOTIF-T3-5 | Au retour arrière, laisser partir les bannières en attente (24 h au plus) ou les abandonner ? | **Laisser partir** ; abandon seulement si elles sont fautives |
| D-NOTIF-T3-6 | Une bannière réessayée peut arriver jusqu'à 21 min après, même si la notification a déjà été lue. Accepter ? | **Oui** (même `tag`, aucun contrôle de lecture) |
| D-NOTIF-T3-7 | `V-N6.echecs` augmente dès qu'un service push refuse un message. Est-ce un motif de retour arrière ? | **Non en soi** : lire `last_error` ; retour si 401 ou 403 (VAPID), ou si les échecs se répètent sur plusieurs hôtes |
