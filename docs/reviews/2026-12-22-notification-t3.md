# Revue : notification-service, tranche T3 (lots A à E)

Date : 22/12/2026. Périmètre : `git diff 60eb4ce c19a309`, relu sur un worktree détaché à `c19a309`. Référence d'intégrité : `db3c8d3`.

## 1. Verdict : REFUSÉ (à `c19a309`)

Aucun défaut bloquant n'a été trouvé dans le code de production par la lecture et les contrôles exécutés. Le refus tient à l'état du commit relu (B1, B2) ; un écart à une décision du 22/12 (M1) est à corriger.

## 2. Contrôles outillés

JDK 25.0.2, modules `notification-service` et `board-service`.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Spotless | `./mvnw -Pquality -pl notification-service,board-service -am verify -DskipTests -DskipITs` | vert | 0 |
| Checkstyle | même commande | vert | 0 violation |
| Nullness (Checker Framework) | même commande (code de production) | vert | 0 erreur |
| OpenRewrite | `./mvnw ... test-compile org.openrewrite.maven:rewrite-maven-plugin:dryRun` | 1 proposition | `PushRetryOwnershipIT` (référence de méthode), corrigé après `c19a309` par `ffd8e8f`, non revérifié |
| ArchUnit | `./mvnw ... clean test -DskipITs -Dtest='*Architecture*Test,CreateNotificationsRulesTest'` | ArchUnit vert | board 39, notification 44, 0 échec |
| `CreateNotificationsRulesTest` | même commande | **rouge** | 2 échecs sur 5 (B2) |
| Testcontainers, suite complète, JaCoCo | non lancés (confiés à un autre agent) | non exécuté | |
| PHPUnit, scripts nginx, contrôle compose, passes `compat` | | non exécuté | |
| Sonar, OWASP Dependency-Check | | non exécuté (hors de la demande) | |

Remarque : ArchUnit doit tourner sur des classes propres. Sur des classes laissées par le profil `quality` (annotations `@Pure` du Checker), deux règles hexagonales de board échouent. Ce n'est pas propre à T3.

## 3. Points bloquants

### B1. Classes de compatibilité T3 absentes du commit
`.github/workflows/notification-compat.yml:317` et `:334` exécutent `T3MirrorCompatibilityTest`, `T3MirrorScopeTest`, `CrossReceiptCompatTest` et `NotificationRoutingT3CompatTest`. Aucune n'existe à `c19a309`. La garde de `docker/compat-runner/notification-run.sh` répond « rapport absent » : passes A3, B3 et C3 rouges. SC-NOTIF-026, 027 et 029 n'ont alors aucun miroir réel contre Symfony.

Des fichiers non suivis portant ces noms sont apparus dans `wt-notif-t3` pendant la revue (travail d'un autre agent). Ils ne sont pas relus ici.

Attendu : les committer, puis une passe verte et la relecture de ces classes.

### B2. Deux tests rouges à `c19a309`
`CreateNotificationsRulesTest.java:93` (`nominal`) et `:121` (`vanishedParent`). Cause connue et consignée dans les décisions (stub du reçu non journalisé). `ffd8e8f` (postérieur) ajoute `journal.add("record")` sans toucher aux assertions.

Attendu : relancer la suite sur `ffd8e8f` ou plus récent.

## 4. Majeur

### M1. La purge compte les 7 jours depuis la création, pas depuis l'état final
`services/notification-service/src/main/java/com/taskora/notification/adapter/out/persistence/JdbcPushDeliveryQueue.java:148` (`created_at < ?`), appelé par `application/service/PushPurgeService.java:38`.

Décision du 22/12 : « les 7 jours se comptent depuis l'état final (dernière mise à jour) ».

Scénario d'échec : relais désactivé ou service arrêté plus de 7 jours, puis reprise. Les lignes anciennes passent `FAILED` (`expired`), ou sont abandonnées par `push-drain=abandon`, et la passe de purge suivante les supprime. `V-N6.echecs` et `last_error` disparaissent avant d'avoir été lus. En marche normale, l'écart est d'environ 24 h au plus.

`PushPurgeIT.java:39-42` pose `created_at` et `available_at` à la même date : le test ne distingue pas les deux règles.

Attendu : aucune migration n'étant prévue en T3, dater l'état final dans `available_at` (dans `complete`, `fail` et `abandonPending`, la condition du jeton restant dans le `WHERE`) et purger sur cette colonne ; ou faire amender la décision. Ajouter un cas créé à J-8 et terminé à J-1.

## 5. Mineurs

1. `NotificationServiceApplication.java:145-148` : en `push-drain`, les `WARN` et `INFO` de `HttpPushGateway` (hôte, id d'abonnement) sortent sur la sortie standard, alors que la décision demande des nombres seulement. Aucune donnée personnelle.
2. `docker-compose.yml:91` et `.env.example:123` : `api` reçoit désormais le secret même sans T3. Symfony (`InternalCaller.php:119`) n'exige ni longueur ni valeur différente de l'exemple : un `.env` resté à `change_me_board_to_notification` ouvre `/internal/notifications` d'`api` avec une valeur publique (réseau interne seulement). notification-service et board la refusent. Vérifier la valeur avant de recréer `api`.
3. `PushRelayService.java:108-110` : les lignes sont finalisées dans l'ordre du lot, après les envois des précédentes. Un arrêt brutal renvoie des bannières déjà livrées (au plus une fois par bail, même `tag`).
4. `PushRelayScheduler.java:26` : attente d'arrêt de 10 s par exécuteur, soit 20 s possibles contre 10 s de grâce Docker par défaut. Le bail couvre la reprise.
5. Sans clés VAPID, le relais comme `push-drain=send` passent les lignes en attente en `FAILED` sans retour possible. À noter dans le runbook : ne jamais retirer les clés tant que la file n'est pas vide.

## 6. Contrôles manuels

| Point | Constat (lecture) |
|---|---|
| Reçu et notifications dans la même transaction | conforme : reçu inséré en premier, `eventId` en minuscules, `READ COMMITTED` ; 1062 donne `{created:0}` |
| Parité avec Symfony | ordre des contrôles, tableau ou carte disparu, acteur exclu, doublons : conformes |
| Relais | `FOR UPDATE SKIP LOCKED`, bail de 30 s, finalisation conditionnée au jeton, aucun envoi après 17 s, aucun appel réseau en transaction |
| Propriété de l'appareil | relue par `id` et `user_id` juste avant l'envoi |
| `/internal/**` | chaîne `@Order(1)`, secret en temps constant, 401 avant lecture du corps, pas de JWT, chemin encodé en 404 |
| Journaux | aucun secret, endpoint, clé ni message ; classes d'erreur seulement |
| Sans les nouvelles variables | board : Symfony direct avec l'ancien secret. Symfony : `requireBoard` inchangé si le nouveau secret est vide (voir mineur 2 sinon) |
| Conversions UTC | file et verrou en UTC explicite, reçu et notifications à l'heure de Paris, `V-N6` avec `UTC_TIMESTAMP(6)` |
| SSRF | liste blanche recontrôlée à chaque envoi, résolveur filtrant, ni redirection ni mandataire |
| nginx 8088 | `POST` exact seulement, URI fixe, sans rejeu ; écoute 80 inchangée |

## 7. Intégrité des tests

`git diff db3c8d3 c19a309 -- 'services/**/src/test/**' 'backend/tests/**'` : vide.

`db3c8d3` modifie les six tests du §6 de l'ordre de travail, et eux seuls : chaque 404 devient un 401 exact ou une liste fermée plus longue. Un test de script est ajouté (`frontend/docker/tests/nginx-routing-notification-internal.sh`). Surefire et Failsafe posent `notification.push.relay.enabled=false`, comme prévu au §4. Aucun seuil abaissé, aucune exclusion ajoutée.
