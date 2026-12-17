# Revue BackReviewer — notification-service, tranche T1 (boucle 1 sur 3)

- Branche : `feat/notification-t1` (PR #60), tête revue `2d95003`, base `origin/main` `edeff1b`, 16/12/2026.
- Commits : `c62725a` (tests, référence d'intégrité), `8998bf3` (code), `151d25e` (2 fichiers de tests ajoutés, accord de BackAli), `3271953`, `8a317e4`, `2d95003` (301 de barre finale), commits docs.
- Références : ordre de travail T1 §5, contrat `notification-service.yaml` (`x-tranches.T1`), N-ADR-2 point 2, N-ADR-9, N-ADR-11.

## 1. Verdict

**REFUSÉ** : **3 bloquants**, **2 majeurs**, 7 mineurs.

- Les 3 bloquants rendent la CI de la PR rouge. Tous les trois sont des défauts de **tests** : chacun exige une modification de test existant, donc **l'autorisation écrite de l'utilisateur** (brief commun). Aucune correction de code légitime ne les lève.
- M1 est un défaut de **code** (Codeur) : une 500 avant authentification, reproduite.
- M2 est un défaut de **test** du miroir (SC-NOTIF-021, critique), hors CI de PR aujourd'hui mais porte de recette.

Aucun contournement de l'authentification ou de l'autorisation trouvé. SQL, IDOR, `SecurityConfig` et `verify` sont conformes.

## 2. Résultats des outils

JDK 25 local, sous le verrou Docker partagé, depuis `services/`, sur `2d95003`.

| Contrôle | Commande | Statut | Résultat |
|---|---|---|---|
| Tests et couverture | `./mvnw -B -ntp -pl notification-service -am clean verify -Dmaven.test.failure.ignore=true` | **rouge** | 1 270 unitaires : 0 échec ; 240 IT : **1 échec** (B1) ; 0 ignoré. B2 ne sort pas dans l'ordre d'exécution local, reproduit à part (§3). Seuils JaCoCo atteints |
| Formatage (GJF) | `./mvnw -B -ntp -pl notification-service -am clean verify -Pquality -DskipTests -DskipITs` | vert | 144 fichiers propres, 0 à modifier |
| Style (Checkstyle Google) | idem | vert | 0 violation |
| Nullité (Checker Framework) | idem | vert | 0 erreur |
| OpenRewrite | `./mvnw -B -ntp -pl notification-service rewrite:dryRun` | **rouge** | patch non vide : 1 fichier de test, `EqualsAvoidsNull` (B3). Aucun changement proposé sur `src/main` |
| Analyse statique | SonarQube 26.10 Community jetable (méthode de la revue T0), `clean verify sonar:sonar -Psonar -Dmaven.test.failure.ignore=true`, conteneur supprimé | vert | **0 bug, 0 vulnérabilité, 0 hotspot**, 1 code smell (test, m5). Porte OK. Couverture : lignes 86,5 %, branches 85,5 %. Duplication 0 %. 3 914 lignes |
| Dépendances | OWASP Dependency-Check | vert en CI | job `notification-security` vert sur `2d95003`. Non rejoué en local |

CI sur `2d95003` (run `49733360279`, `gh pr checks 60` et `gh run view --log-failed`) :

| Job | État | Cause |
|---|---|---|
| `notification-build (verify)` | rouge | B1 seul (B2 n'est pas sorti dans cet ordre) |
| `notification-sonar` | rouge | B1 et B2 |
| `notification-quality` | rouge | B3 |
| `notification-compat`, `notification-compose-check`, `notification-image`, `notification-security` | verts | `notification-compat` ne contient **pas encore** les passes T1 (demande NT1-T1) |

## 3. Points bloquants

### B1 — Attendu faux dans `NotificationAuthIT#methodNotAllowedBeforeAuthentication[4]`
- **Fichier** : `services/notification-service/src/test/java/com/taskora/notification/security/NotificationAuthIT.java:226`.
- **Constat** : le test attend `Allow: GET` pour `POST /api/notifications/unread-count`. Chez Symfony, `/{id}` n'a aucune contrainte et déclare `DELETE` (`backend/src/Controller/NotificationController.php`) : `unread-count` correspond aussi à ce gabarit, les méthodes permises sont `GET, DELETE`. Le code (`NotificationRouteFilter.java:106`) rend `GET, DELETE`, conforme au contrat (« corps de Symfony »). Le test voisin `getReadAllIsMethodNotAllowed` applique déjà ce même raisonnement à `read-all`.
- **Qualification** : **défaut de test**. Faire rendre `GET` au code verdirait ce cas en cassant la parité et le cas miroir `405 POST unread-count` (`T1MirrorSeed.java:376`) : ne pas le faire.
- **Correction attendue** (modification de test, autorisation de l'utilisateur) : ligne 226, `"GET"` devient `"GET, DELETE"`.

### B2 — `NotificationDbPrivilegesIT#allowedWrites` dépend de l'ordre des classes
- **Fichiers** : cause `services/notification-service/src/test/java/com/taskora/notification/adapter/in/web/NotificationMarkingIT.java:180` ; symptôme `.../integration/NotificationDbPrivilegesIT.java:208` (test de T0, **à ne pas toucher**).
- **Constat** : `NotificationMarkingIT` insère l'id `Integer.MAX_VALUE` dans `taskora.notification`, base partagée. La suppression ne ramène pas `AUTO_INCREMENT`. Le premier `INSERT` sans id qui suit échoue : `Out of range value for column 'id' at row 1`.
- **Preuves** :
  - reproduit à la demande sur une copie de `2d95003` : `-Dit.test=NotificationMarkingIT,NotificationDbPrivilegesIT -Dfailsafe.runOrder=alphabetical` → 58 tests, 1 erreur, même message ;
  - même `2d95003` en CI : rouge dans `notification-sonar`, vert dans `notification-build` ; vert dans le `verify` local complet (classe T0 passée avant). Seul l'ordre change.
- **Qualification** : **défaut de test** (isolement). Aucune correction de code possible : le service n'a ni à modifier l'auto-incrément, ni les droits de le faire.
- **Correction attendue** (modification de test T1, autorisation de l'utilisateur) : dans le test de l'identifiant maximal, après le `DELETE` de la ligne 184 et de préférence en `finally`, ajouter
  ```java
  NotificationDatabase.rootExecute(List.of("ALTER TABLE taskora.notification AUTO_INCREMENT = 1"));
  ```
  Vérifié sur une copie jetable (sans le `finally`) : même commande, 58 tests, 0 échec, 0 erreur.

### B3 — OpenRewrite propose un changement sur du code neuf
- **Fichier** : `services/notification-service/src/test/java/com/taskora/notification/support/SqlInstrumentation.java:77,80`.
- **Constat** : `EqualsAvoidsNull` sur trois comparaisons (`name.equals("…")`). Identique en local et en CI ; le job échoue dès que le patch n'est pas vide.
- **Qualification** : **défaut de test** (forme). Seule une modification de ce fichier le lève ; exclure le fichier ou la recette affaiblirait la porte.
- **Correction attendue** (modification de test, autorisation de l'utilisateur) : appliquer le patch tel quel, `"prepareStatement".equals(name)`, `"prepareCall".equals(name)`, `"createStatement".equals(name)`.

## 4. Points majeurs

### M1 — `DELETE` avec un corps de formulaire mal encodé : 500 avant l'authentification
- **Fichier** : `services/notification-service/src/main/resources/application.yml:4` (bloc `spring:`).
- **Constat** : le `FormContentFilter` de Spring Boot, actif par défaut, lit et décode le corps des `PUT`, `PATCH`, `DELETE` en `application/x-www-form-urlencoded` **avant la chaîne de sécurité**. Un `%` invalide lève une exception, rattrapée en 500 par `NotificationRouteFilter.java:189`.
- **Preuve** (IT de sonde hors dépôt, service réel, MariaDB Testcontainers), `DELETE /api/notifications/90001`, `Content-Type: application/x-www-form-urlencoded`, corps `a=%zz` :

  | Jeton | Attendu | Obtenu sur `2d95003` | Avec le correctif |
  |---|---|---|---|
  | aucun | 401 Lexik | **500** `Erreur interne du serveur.` | 401 `JWT Token not found` |
  | valide, notification à soi | 204 (corps ignoré) | **500**, rien n'est supprimé | 204 |

- **Effet** : ordre des contrôles du contrat rompu ; une 5xx et une ligne `ERROR` déclenchables sans compte, alors qu'une 5xx est une règle d'arrêt de la bascule (cadrage) ; corps lu en mémoire avant toute authentification.
- **Correction attendue** :
  - **BackCodeur** : `spring.mvc.formcontent.filter.enabled: false` dans `application.yml` (aucune route de T1 ne lit de paramètre de formulaire). Vérifié sur la copie jetable.
  - **BackTesteur** (ajout, accord de BackAli, N-ADR-11 point 5) : les deux lignes du tableau en IT.

### M2 — Le miroir ne peut pas passer : `NumberFormatException` dans `T1MirrorSeed.idOf`
- **Fichier** : `services/notification-service/src/test/java/com/taskora/notification/compat/T1MirrorSeed.java:853`.
- **Constat** : `ID_IN_PATH` (l. 71) capture `\d+` puis `idOf` appelle `Integer.valueOf`. Le cas de divergence `N-DV-10 DELETE 99999999999` (l. 357-361) passe par `assertDivergence` (l. 875) et déborde avant toute assertion, quelle que soit la réponse du service. Constat par lecture du code, concordant avec l'échec local signalé ; la pile de miroir n'a pas été remontée par cette revue.
- **Qualification** : **défaut de test**. Aucune correction de code possible.
- **Correction attendue** (modification de test, autorisation de l'utilisateur) : rendre `0` quand la capture dépasse `Integer.MAX_VALUE` (`Long.parseLong` puis borne ; au-delà de 19 chiffres aussi). Puis fournir la trace verte de SC-NOTIF-020, 021 et 029 sur pile jetable (ordre de travail §7 point 1) : aucune trace de ce passage n'est dans le dépôt.

## 5. Points mineurs

| # | Constat | Fichier:ligne | Correction attendue | Destinataire |
|---|---|---|---|---|
| m1 | Le routage 404/405 lit l'URI brute, Symfony et Spring routent le chemin décodé. Mesuré : `GET …/unread%2Dcount` → 405 `Allow: DELETE` (Symfony : route servie) ; `POST …/90001/re%61d` → 404 ; `PUT /api/%6Eotifications` avec jeton → 405 de Spring (en-tête `Allow`, corps `timestamp/status/path`), sans jeton → 401 ; `/api/%6Eotifications` échappe aussi au rattrapage 500. **Aucun accès sans jeton** | `NotificationRouteFilter.java:62-73,99-117` | Décider le préfixe et le gabarit sur le chemin décodé par segment, garder l'URI brute pour le message du 405 ; ajouter ces cas au miroir | BackCodeur, BackTesteur |
| m2 | Clé publique lue au premier jeton : une clé absente ou invalide laisse le conteneur « healthy » et donne 500 sur toute requête authentifiée | `UseCaseConfig.java:52` ; `NimbusTokenVerifier.java:60-67` | Ajouter au runbook de bascule un appel authentifié avant de commuter l'amont, ou un indicateur de santé | BackAli, Manuel |
| m3 | Le 301 construit `Location` avec `request.getScheme()` (`http` derrière nginx, `X-Forwarded-Proto` non lu) | `NotificationRouteFilter.java:151` | Comparer `Location` à Symfony **à travers nginx** pendant la répétition | Manuel |
| m4 | V-N4 charge toute la table `push_subscription` en mémoire (pas de `fetchSize`) ; les compteurs ne sont pas lus dans un même instantané | `JdbcInvariantQuery.java:57-74` | Poser une taille de lecture ; à revoir avec V-N6 en T3 | BackCodeur |
| m5 | Sonar `java:S8786`, expression à retour arrière super-linéaire (code de test) | `T1MirrorSeed.java:763` | Simplifier, à grouper avec M2 | BackTesteur, avec autorisation |
| m6 | La validation Flyway de `verify` ouvre sa propre connexion, sans `SET SESSION TRANSACTION READ ONLY` (`validate` n'écrit pas) | `VerifyContext.java:40-49` | Lui passer le même `initSql`, pour que « lecture seule » vaille pour toute la commande | BackCodeur |
| m7 | Le corps de la PR dit encore « tests rouges commités, code à venir » | PR #60 | Mettre à jour | BackAli |

## 6. Contrôles ciblés

- **N-ADR-2 point 2 / N-ADR-11 point 3** : conforme. Liste, compteur, `SELECT` de marquage, `UPDATE`, `read-all`, `DELETE` : mêmes colonnes, jointures, prédicats et ordre, paramètres liés. Ligne supprimée entre `SELECT` et `UPDATE` → 404 (`NotificationService.java:66-69`).
- **Corbeille, `board_member`, cache** : aucune lecture de `deleted_at` ni de `board_member` sur les routes, aucun cache.
- **IDOR** : inexistante et d'un autre suivent le même chemin (1 `SELECT` au marquage, 1 `DELETE` à la suppression), même `ResourceNotFoundException`, même écriture du 404. `NotificationQueryCountIT` et `NotificationAccessMatrixIT` verts. Id non canonique : aucune requête sur `notification`.
- **Ordre des contrôles** : conforme sur les chemins non encodés (404 et 405 avant auth, 301 après auth, 401 avant l'id), sauf M1 ; chemins encodés : m1.
- **`SecurityConfig`, ligne à ligne** :
  - l. 44-46 : une seule zone, `/api/notifications` et `/api/notifications/**` ;
  - l. 49-50, 75 : filtre JWT non déclaré en bean, placé avant l'autorisation ;
  - l. 51-56 : CSRF, formulaire, basic, logout, cache de requêtes désactivés, `STATELESS`, inchangé depuis T0 ;
  - l. 57-63 : `permitAll` inchangé (`/error`, santé), zone `authenticated`, `anyRequest().denyAll()` en dernier ;
  - l. 64-74 : 401 Lexik dans la zone seulement, 404 ailleurs et sur tout refus d'accès ;
  - l. 77 : `TrailingSlashGateFilter` **après** `AuthorizationFilter`, n'écrit rien et ne fait que poser un attribut serveur.
  - Exclusions Sonar : `services/pom.xml` non modifié, `n1` reste la seule du module, aucun `NOSONAR`.
- **`NotificationRouteFilter`** : il refuse (404, 405), redirige après passage de la porte, ou transmet à la chaîne de sécurité ; aucune branche ne sert de contrôleur sans elle. Sonde sans jeton, `GET`/`POST`/`DELETE`, sur 24 cibles (`;`, `%3B`, `//`, `%2F`, `%252F`, `..`, `%2e%2e`, `.`, `%20`, `%00`, `\`, casse) et sur `%6E` : uniquement 400, 401, 404 ou 405 (hors `/error`, permis depuis T0, qui rend son 500 vide `status 999`), **0 requête SQL sur `notification`**.
- **Filtre JWT** : les trois classes sont identiques à celles de board sur `origin/main`, hors package, imports, javadoc, mention d'origine et restriction de la zone de `/api/**` à `/api/notifications/**`. `NimbusTokenVerifier` identique à attachment. Clé chargée paresseusement, dans `config`, messages sans chemin ni contenu (m2).
- **Journaux (R-N9)** : les deux seuls journaux ajoutés ne portent que le nom de classe de l'exception. `LogHygieneWebIT` vert.
- **`verify`** : session en lecture seule (m6), Flyway valide sans migrer, sortie en `nom=nombre` ou nom de classe, codes 0 / 2 / 1 conformes. `VerifyCommandIT` et `VerifyCommandRunnerTest` verts.
- **Hexagonal** : aucun import Spring, Jakarta, `java.sql` ni adapter dans `domain` ou `application` ; JDBC dans `adapter.out.persistence` (et assemblage dans `config`) ; ni JPA ni Spring Data REST. `ArchitectureTest` et `ArchitectureT1Test` verts.
- **SSRF** : aucune sortie réseau ajoutée en T1.

## 7. Intégrité des tests

**Conforme.**
- `git diff c62725a..2d95003 -- services/notification-service/src/test` : **uniquement** les 2 fichiers ajoutés par `151d25e` (`NotificationServiceVanishedRowTest`, `NotificationAuthCoverageIT`, 166 lignes, accord de BackAli selon le message de commit). Seul `151d25e` touche les tests après la référence ; ni le code ni les trois correctifs.
- `git diff --name-status origin/main...2d95003 -- 'services/**/src/test/**'` : des ajouts (`A`) seulement. **Aucun test de T0 modifié ni supprimé.**
- Aucun `@Disabled`, `@Ignore`, hypothèse conditionnelle ni exclusion ajoutés. `pom.xml` du module : une dépendance ajoutée (`spring-security-oauth2-jose`), seuils JaCoCo, Surefire, Failsafe et profils inchangés ; `services/pom.xml` et workflows inchangés.
- Aucun code de production conditionné aux tests.
- Les sondes et essais de correctifs de cette revue ont tourné sur une copie dans le scratchpad ; rien n'en est commité.

## 8. Décisions proposées à Paul

- Demander à l'utilisateur, en une fois, l'autorisation écrite des quatre modifications de tests T1 : B1 (1 valeur), B2 (1 instruction), B3 (3 comparaisons), M2 (`idOf`). m5 peut s'y joindre. Aucune ne touche un test de T0 ni ne retire une assertion ; B1 corrige une valeur attendue.
