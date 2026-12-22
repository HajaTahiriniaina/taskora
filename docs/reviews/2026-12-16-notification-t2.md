# Revue notification-service, tranche T2 (appareils Web Push)

Date : 2026-12-16. Branche `feat/notification-t2`, code `6372a42`, tests de référence `25e9825`. Relecteur : BackReviewer.

## 1. Verdict : ACCEPTÉ

Aucun bloquant, aucun majeur. Trois points mineurs. Réserves d'exécution : Sonar et OWASP Dependency-Check non lancés en local (CI), IT Testcontainers non relancées (faites par le Codeur).

## 2. Outils

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Formatage + style | `./mvnw -pl notification-service spotless:check checkstyle:check` | BUILD SUCCESS | 0 |
| Checker Framework | `./mvnw -Pquality -pl notification-service -DskipTests clean compile` | BUILD SUCCESS | 0 erreur |
| OpenRewrite | `./mvnw -pl notification-service rewrite:dryRun` | « would make no changes » | 0 |
| Sonar | non lancé (pas de SonarQube local) | à faire en CI | n/a |
| Dependency-Check | non lancé (plugin présent dans `services/pom.xml`, 13.0.0) | à faire en CI | n/a |
| Tests, JaCoCo | non relancés ; rapport du Codeur : seul rouge `NotificationAuthIT#pushAndInternalAreNotServed` (§8, admis) | repris tel quel | 1 admis |

Rouges hérités de #60 (B1, B2, B3, M2) : non revérifiés ici, hors périmètre. Le rouge `pushAndInternalAreNotServed` est rendu faux par construction (les 5 routes push répondent désormais 401/200 et non 404) : la modification est soumise à l'utilisateur (D-NOTIF-T2-3) ; le test n'a pas été touché.

## 3. Bloquants

Aucun.

## 4. Majeurs

Aucun.

## 5. Points vérifiés (conformes)

- **N-ADR-2 point 2** (`JdbcPushSubscriptions`) : les 8 requêtes sont celles de l'ADR, paramètres liés, ordre `created_at DESC, id DESC`, `endpointHash` recalculé (`PushService.view`). Aucun `ON DUPLICATE KEY` dans `src/main` (une seule occurrence, en commentaire de négation). Le nombre de lignes trouvées fait foi : aucun paramètre `useAffectedRows` dans la configuration (défaut du pilote).
- **Abonnement** (`SubscribeTransactions`, `JdbcUnitOfWork`) : une transaction `READ COMMITTED` ; `UPDATE`, sinon `INSERT`, 1062 (capturé dans l'adaptateur, `false`) puis `UPDATE` rejoué une fois, échec explicite sinon ; `SELECT id`. 1213 et 1020 rejouent la transaction entière : 1 essai + 3 rejeux. Aucune transaction ouverte autour de l'envoi.
- **IDOR** : `deleteDevice` = `DELETE … WHERE id = ? AND user_id = ?` ; inexistant et d'un autre : même requête, même 404 `Appareil introuvable.` (`PushErrorHandler`). Id non canonique : 404 sans SQL (`PathIdConverter`). Désabonnement et test filtrés par `user_id`.
- **Ordre des contrôles** (contrat `x-tranches.T2.order`) : routage 404/405 avant l'authentification (`NotificationRouteFilter.pushRefusedWith`, segment `/devices/<x>` hors `\d+` : `Appareil introuvable.`), 301 de barre finale après le jeton (`TrailingSlashGateFilter`, inchangé), jeton Lexik, id, corps (vide = `{}`, non objet = `JSON invalide.`), règles métier. Le contrôleur n'utilise que `port.in`.
- **SecurityConfig ligne à ligne** (N-ADR-9) : seule modification = ajout de `/api/push` et `/api/push/**` au matcher authentifié (même chaîne, même point d'entrée Lexik, `anyRequest().denyAll()` conservé, CSRF/session/formLogin/basic/logout/requestCache désactivés comme avant) ; aucune nouvelle exclusion Sonar (`n1` seule). `LexikCompatibleJwtFilter` : `OrRequestMatcher(/api/notifications/**, /api/push/**)` ; `/api/notifications` est inchangé. Le commentaire d'en-tête est mis à jour.
- **Notification de test et SSRF** : `SendTestPushService` renvoie 404 si non abonné avant tout envoi, puis appelle `PushGatewayPort.send` sans transaction. Sans VAPID, `HttpPushGateway.send` retourne `NOT_CONFIGURED` en première instruction (`signer == null`), avant tout recontrôle, résolution DNS ou connexion : aucun appel réseau, 400 `Le service de notification du navigateur a refusé le message.` (N-DV-9, N-ADR-12 point 6, ordre du contrat respecté : abonnement, puis VAPID, puis envoi). Avec VAPID : recontrôle `EndpointAllowlist` à chaque envoi avant résolution, `Delivered` = `UPDATE` par id, `Expired` = `DELETE` par id (EN11, SC-NOTIF-031). Aucun appel hors liste blanche.
- **Journaux** : `PushController` ne journalise rien ; `PushErrorHandler` écrit seulement le nom de classe de l'exception ; l'adaptateur journalise `kind`, `status`, `host`, `subscription` (id), jamais l'endpoint complet, les clés, le JWT ni la bannière.
- **Mode d'empreinte** (`VapidFingerprintCommandRunner`, `NotificationServiceApplication.fingerprint`) : traité avant le contexte Spring, sans base, sans client push ; sortie exacte sur deux lignes `vapid.configured=<bool>` et `vapid.publicKey.sha256=<hex>` (SHA-256 des octets UTF-8, vide si non configuré) ; erreur de configuration : message constant de `ConfigurationGuard` (aucune valeur) et code 1 ; erreur technique : nom de classe seul. Aucune dépendance JDBC. La clé privée n'est jamais lue hors validation de la paire.
- **Hexagonal** : `application.*` sans Spring ni `java.net`/`org.apache.hc` (annotations de nullité seulement) ; SQL confiné à `adapter.out.persistence`.
- **Contrat** : 5 opérations, statuts, messages et en-têtes conformes à `x-tranches.T2`.

## 6. Mineurs

1. `SendTestPushService.java:55` : sans VAPID, le service appelle quand même le port et s'appuie sur le `NOT_CONFIGURED` de l'adaptateur (un `WARN` par test, `kind=NOT_CONFIGURED subscription=<id>`). Conforme (aucun réseau), mais le « sans appel » de N-ADR-12 point 6 serait plus lisible avec un test explicite via `VapidConfigPort.configured()` dans le service. Non bloquant ; à trancher par BackAli.
2. `JdbcUnitOfWork.java:36` : le rejeu sur 1213/1020 est immédiat, sans temporisation ni gigue ; sous forte concurrence (8 abonnements simultanés) cela suffit selon `PushSubscribeConcurrencyIT`, mais une courte pause réduirait le risque d'épuisement des 3 rejeux. Capture aussi tout `RuntimeException`, inoffensif car filtré par code SQL.
3. `PushController.java:~196` : un corps supérieur à 1 Mio est traité comme `JSON invalide.` (400) sans test ni mention dans le contrat. Comportement prudent ; à documenter.

## 7. Intégrité des tests

- `git diff 25e9825..HEAD -- 'services/notification-service/src/test'` : **vide**.
- `git diff origin/feat/notification-t1..HEAD -- services/notification-service/src/test` : 24 fichiers, 3 961 lignes ajoutées, **aucune ligne supprimée ni modifiée** ; tous sont des fichiers neufs de T2 (`Push*IT`, `VapidFingerprintCommandIT`, `ArchitectureT2Test`, `*T2*Compat*`, `CrossWritersPushCompatTest`, `PushKeysReuseIT`, `PushTwoWritersIT`, `PushAuthIT`, `PushLogHygieneIT`, supports `Push*TestBase`, `PushT2TestConfig`, `FingerprintJvm`, `T2Mirror*`). Aucun test de `main` ni de T1 modifié.
- `T2MirrorSeed` (fichier neuf de T2) : historique `4598a54` puis `25e9825`, tous deux avant le code ; la modification de `subscribeBySymfony` par BackTesteur est un renforcement antérieur au code, autorisé.
- Aucun `@Disabled` dans `src/test` ; aucune exclusion Surefire ni baisse de seuil JaCoCo dans le diff (`pom.xml` non modifié depuis T1).
