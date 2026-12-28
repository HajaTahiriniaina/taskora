# Revue : filtre avant authentification et inscription (A9, A18)

Branche `fix/filtre-et-inscription`, `origin/main..ca3d806`. Services : board-service, identity-service, contrat identity.
Date : 27/12/2026. Relecteur : BackReviewer.

## 1. Verdict : ACCEPTÉ

Aucun point bloquant. Deux points majeurs à arbitrer (un introduit par ce diff, un préexistant) et un constat hors périmètre sur notification-service. Le verdict suppose la CI de la PR verte (suite complète, couverture, Sonar, compat), non contrôlée ici.

## 2. Contrôles outillés (local)

| Contrôle | Commande (depuis `services/`) | Résultat |
|---|---|---|
| Formatage, style, nullité | `./mvnw -pl identity-service,board-service -am -Pquality verify -DskipTests -DskipITs -Djacoco.skip=true` | vert, 0 violation |
| Refactorings | `./mvnw -pl identity-service,board-service rewrite:dryRun` | vert, aucun changement proposé |
| Tests ciblés | `./mvnw -pl identity-service,board-service -am verify -Djacoco.skip=true` avec `-Dtest` et `-Dit.test` | vert : identity 35 unitaires et 185 IT ; board 39 unitaires et 243 IT |
| Couverture | non mesurée (lancement ciblé) | CI |
| Sonar, Dependency-Check | non exécutés (profils présents dans le `pom.xml`, inchangé) | CI |
| Compat | non exécuté (`T2MirrorCompatibilityTest` seulement compilé) | CI |

`IDENTITY_BCRYPT_ENGINE=java` pour identity.

## 3. Points bloquants

Aucun.

## 4. Points majeurs

### M1. Couper le multipart change des réponses de board-service (introduit par ce diff)
`services/board-service/src/main/resources/application.yml:9-16`, `adapter/out/json/JacksonRequestBodyParser.java:27`.

Avant, le résolveur multipart consommait le flux : le contrôleur recevait un corps vide, comme Symfony sur un `POST` multipart (`php://input` vide, puis `ApiController::body()` renvoie `[]`). Désormais les octets multipart sont lus comme du JSON. Mesuré avec un jeton valide, `origin/main` puis la branche :

| Requête multipart | Avant | Après |
|---|---|---|
| `POST /api/boards`, `/boards/101/lists`, `/boards/101/members`, `/boards/101/labels` | 400 « champ obligatoire » | 400 « JSON invalide. » |
| `POST /api/boards/101/lists/reorder` | 200 | 400 |
| `PATCH /api/boards/101` | 200 | 400 |

Le frontend envoie du JSON sur ces routes : seul un client qui se trompe de type est concerné, et aucune écriture nouvelle n'en résulte.

Attendu : au choix de Paul, soit traiter un `POST` `multipart/*` comme un corps vide sans le lire (parité PHP), avec un test, soit consigner l'écart dans le registre des écarts.

Les corps urlencodés en `PATCH` changent aussi (200 vers 400 sur `PATCH /api/boards/101`). Le nouveau comportement suit la lecture du corps brut retenue pour attachment-service ; le comportement de Symfony 8.1 sous PHP 8.4 sur ce cas n'a pas été vérifié ici.

identity-service : aucune différence, un corps vide y donnait déjà « JSON invalide. ».

### M2. Inscriptions simultanées sur un e-mail présent seulement dans `taskora.user` : 500 au lieu de 409 (préexistant)
`services/identity-service/src/main/java/com/taskora/identity/adapter/out/persistence/JpaUnitOfWork.java:21,36-37`, `JpaUserRepositoryAdapter.java:61`.

Les interblocages sur l'index unique de `identity.user_account` épuisent les 3 essais, et `CannotAcquireLockException` sort en 500. Mesuré sur 15 salves par largeur : 0 erreur à 2, 3 et 4 requêtes simultanées ; 7 sur 90 à 6 ; 36 sur 120 à 8. Même résultat sur `origin/main` (9 et 37). Rien n'est écrit ni écrasé. Le contrat demande 409.

Cas rare (compte créé par Symfony pendant un retour arrière, puis rafale sur le même e-mail). Attendu, dans un lot séparé : rejeu avec attente aléatoire, ou échec d'interblocage épuisé converti après relecture de l'e-mail ; test de concurrence.

### M3. Hors périmètre : notification-service attend encore un corps multipart avant l'authentification
`services/notification-service/src/main/resources/application.yml:4-12` (pas de `spring.servlet.multipart.enabled: false`).

Sans jeton, aucun octet du corps envoyé, 5 Mio annoncés : `POST /error`, `/nimporte`, `//api/notifications`, `/api/notifications;x=1` et `/internal/notifications;x=1` restent en attente du corps (413 immédiat à 2 Gio), alors que le témoin JSON répond. Les routes protégées normales répondent sans lire. L'exposition externe est limitée par nginx (tampon des requêtes et taille plafonnée) ; le réseau interne n'a pas cette protection.

Attendu : la même ligne de configuration et un test `BodyNotReadBeforeAuthIT`, dans un lot notification.

## 5. Points mineurs

- Retour arrière : si Symfony a créé K comptes, les K inscriptions suivantes répondent 503 l'une après l'autre (`JdbcLegacyUserProjection.java:47-56`). Aucun 500 ni écrasement observé. Prévoir le recalage de l'`AUTO_INCREMENT` de `identity.user_account` à la reprise après retour arrière.
- Aucun test ne couvre l'inscription face à une ligne Symfony non encore validée (vérifié à la main : attente, puis 503).
- `MariaDbContainerSupport.java:49` (test identity, préexistant) : image `mariadb:11.8` sans empreinte, contrairement à board et à compose.

## 6. Exigences

1. **Aucun corps avant l'authentification (board, identity)** : satisfait. Formulaires et multipart coupés ; aucune lecture de paramètre avant la sécurité. Les seules lectures restantes avant authentification sont celles de `/api/auth/register` et `/login`, bornées à 64 Kio. attachment-service et import-service sondés : rien. notification-service : M3. gateway : non sondée.
2. **Inscription** : satisfait. `INSERT` seul ; collision : transaction annulée (identity, projection, outbox : 64 comptes, 192 messages, 0 orphelin après 15 salves mêlées) ; 503 si l'id est pris, même avec le même e-mail ; 409 pour l'e-mail seul ; aucun e-mail ni hash dans les journaux des sondes. Modification du profil inchangée (`upsert`).
   - Serveur des tests et sondes : MariaDB 11.8.9, `REPEATABLE-READ`, `innodb_snapshot_isolation=ON`, attente de verrou 50 s. Aucune isolation imposée par le service.
   - La lecture verrouillante ne provoque pas d'erreur 1020 : la transaction n'a fait aucune lecture cohérente avant elle.
   - Ligne Symfony non validée sur le même id : l'inscription attend, puis 503 ; nouvel essai 201. Sur `origin/main`, le même scénario répondait 201.
   - Même e-mail neuf, 24 requêtes : une 201, 23 409.
3. **`T2MirrorCompatibilityTest.archiveAndTrashWrites`** : par lecture, déterministe (les deux suppressions tombent dans des secondes distinctes) et plus exigeant (ordre et dates vérifiés, rien de retiré). Une dérive d'horloge entre hôte et conteneurs ferait échouer le test, sans le faire passer à tort. Non exécuté.

## 7. Intégrité des tests

- `git diff a6a56b5..HEAD -- 'services/**/src/test/**'` : vide.
- `8e6c83b`, `40bab6f` : fichiers ajoutés seulement. `c4b3a7d` : assertions ajoutées. `a6a56b5` : `upsert` remplacé par `insert` dans les doublures, avec en plus `never().upsert` et un cas 503.
- Aucun `@Disabled`, aucune exclusion, aucun seuil ni `pom.xml` modifié.
