# Revue BackReviewer — notification-service, tranche T0 (boucle 1 sur 3)

- Branche : `feat/notification-t0`, `4e19ab8`, base `origin/main` `a13659d`.
- Commits : `f27e960` (tests, référence d'intégrité), `e44c30b` et `4e19ab8` (tests, autorisés), `9d2a679` et `431289a` (code, fusionnés en `c118a8c` et `d566a38`), `ba45138`, `b7e0257`, `cb0663c` (infra et CI).
- Références : ordre de travail T0 §3, §6, §8 à §10 ; `backend-hexagonal.md` §12 (N-ADR-1 à 8) ; `notification-migration.md` ; `docs/ci/requests/backend.md` (NT6) ; contrats `notification-service*.yaml`.

## 1. Verdict

**REFUSÉ**, avec **1 point bloquant** et **1 point majeur**.

- Bloquant B1 : une vulnérabilité Sonar ouverte (`java:S4502`). C'est un faux positif, mais aucune exclusion n'est permise sans ADR.
- Majeur M1 : le délai total de 8 s de N-ADR-3 n'est pas tenu (mesuré : 12,3 s et 16,0 s).

Le reste est conforme : build, tests, outils de qualité, intégrité des tests, liste blanche, chiffrement, droits SQL.

## 2. Résultats des outils

Conteneurs `eclipse-temurin:25-jdk` sur une copie du worktree (sans `.git`, `target` ni `.env`), sous le verrou Docker partagé. Conteneurs et réseau jetables supprimés à la fin.

| Contrôle | Commande | Statut | Résultat |
|---|---|---|---|
| Formatage (GJF) | `./mvnw -pl notification-service -am clean -Pquality verify -DskipTests -DskipITs` | vert | 79 fichiers propres, 0 à modifier |
| Style (Checkstyle Google) | idem | vert | 0 violation |
| Nullité (Checker Framework) | idem (javac forké, `-Dmaven.compiler.showDeprecation=true`) | vert | 0 erreur, aucune dépréciation signalée |
| OpenRewrite | `-pl notification-service rewrite:dryRun` | vert | `Applying recipes would make no changes` |
| Tests et couverture | `-pl notification-service -am clean verify` | vert | 1 168 unitaires et 97 IT, 0 échec, 0 ignoré ; seuils JaCoCo atteints |
| ArchUnit | `ArchitectureTest` (dans `verify`) | vert | 28 cas |
| Analyse statique | SonarQube 26.10 Community jetable, `sonar:sonar -Psonar` | **rouge** | 0 bug, **1 vulnérabilité** (B1), 0 hotspot, 1 code smell (m4). Porte de qualité OK. Couverture : lignes 94,1 %, branches 92,5 %. Duplication 0 %. 2 466 lignes |
| Dépendances | OWASP Dependency-Check (`security-scan`) | **non rejoué en local** | Pas de clé NVD hors CI. Palliatif : OSV sur 61 des 62 jars du jar livré (seul `spring-boot-jarmode-tools` non identifié) : 0 vulnérabilité connue. Le job `notification-security` doit être vert avant fusion |

Contrôles complémentaires :

| Contrôle | Résultat |
|---|---|
| Différentiel de la liste blanche contre le vrai `PushSender::isAllowedEndpoint` (image `taskora-api:latest`, sans réseau), 300 000 endpoints générés | **0 accepté par Java et refusé par PHP** ; 0 écart entre `PhpParseUrl` et `parse_url` sur les huit composants ; 1 803 acceptés des deux côtés ; 2 704 refusés par Java seul (divergences plus strictes) |
| Régénération de l'oracle par `generate.sh` | O1 à O5 **identiques octet pour octet** aux fichiers versionnés ; O6 diffère, comme attendu (clés et sels aléatoires) |
| Garde de dérive de l'oracle (13 sources) | vert |
| `.github/scripts/notification-compose-check.sh` | 146 contrôles, 0 échec |
| `NginxClaimListenerStaticTest` de board sur le nouveau `nginx.conf` | 16/16 |

## 3. Point bloquant

### B1 — Sonar `java:S4502` (CSRF désactivé)
- **Fichier** : `services/notification-service/src/main/java/com/taskora/notification/config/SecurityConfig.java:30`.
- **Analyse** : faux positif. API sans état, aucun cookie ni session, tout est `denyAll` en T0, jeton porteur en T1. Même cas que `e1`, `b11` et `a1`.
- **Correction attendue** :
  1. **BackAli** : ADR (extension d'A16 ou point de §12).
  2. **BackCodeur** : entrée `n1` dans `services/pom.xml` (`sonar.issue.ignore.multicriteria`), règle `java:S4502`, limitée à `**/com/taskora/notification/config/SecurityConfig.java`.
- Pas de `// NOSONAR`, pas de « Safe » dans l'interface, pas de contournement du type `ignoringRequestMatchers("/**")`.
- **Levée** : nouvelle analyse avec 0 vulnérabilité ouverte.

## 4. Point majeur

### M1 — Le délai total de 8 s ne borne ni la résolution DNS ni la connexion à plusieurs adresses
- **Fichier** : `services/notification-service/src/main/java/com/taskora/notification/adapter/out/push/HttpPushGateway.java:172-199` (annulation programmée, puis `executeOpen`).
- **Exigence** : N-ADR-3 point 3 (« délai **total 8 s** par requête », comme Guzzle `timeout 8`) et SC-NOTIF-014.
- **Mesure** (adaptateur réel, résolveur injecté par un programme de sonde hors dépôt, aucun service push appelé) :

  | Cas | Durée de `send` | Résultat |
  |---|---|---|
  | résolution DNS de 12 s | **12 256 ms** | `Failure(TIMEOUT)` |
  | 4 adresses muettes (`10.255.255.x`) | **16 038 ms** | `Failure(TIMEOUT)` (4 s par adresse) |

  Le codeur avait signalé le cas DNS. Le cas des adresses multiples s'y ajoute et dépend du seul DNS du service push.
- **Effet** : aucun en T0 (aucune route). En T2, `POST /api/push/test` est synchrone. En T3, les 8 envois simultanés peuvent rester occupés bien au-delà de 8 s, et l'attente du sémaphore (l. 160) n'est pas bornée.
- **Correction attendue** :
  - **BackCodeur** : borner à 8 s l'ensemble résolution, connexion et réponse (par exemple exécution dans un fil virtuel attendu 8 s au plus, puis annulation et `Failure(TIMEOUT)`, le permis étant rendu par le fil d'exécution).
  - **BackTesteur** : ajouter deux cas à `PushGatewayIT` (résolveur lent, deux adresses muettes). Ce sont des ajouts.
  - À défaut, **BackAli** écrit le report dans N-ADR-3 avec la tranche de correction, avant T2.

## 5. Points mineurs

| # | Constat | Fichier:ligne | Correction attendue | Destinataire |
|---|---|---|---|---|
| m1 | Sans clés VAPID, `send` rend `Failure(NOT_ALLOWED)` et journalise `kind=NOT_ALLOWED` : un exploitant croira l'endpoint hors liste blanche | `HttpPushGateway.java:141-143` | Décider : cause distincte (`NOT_CONFIGURED`) ou sens étendu écrit dans N-ADR-3, avant T2 | BackAli, puis BackCodeur |
| m2 | Une charge de plus de 4 078 octets est classée `INVALID_SUBSCRIPTION` (vérifié à 4 079 octets), alors que l'abonnement est valide | `HttpPushGateway.java:148-152` ; `domain/push/PaddingRule.java:24` | Distinguer la taille (contrôle avant le chiffrement, cause ou journal propre) | BackAli, puis BackCodeur |
| m3 | Seule `IOException` est rattrapée autour de `executeOpen`. Une annulation au délai pendant l'exécution pourrait lever une `IllegalStateException` hors du port (lecture du code, **non reproduit**) | `HttpPushGateway.java:183-199` | Convertir aussi ce cas en `Failure` (`TIMEOUT` si le délai a expiré, sinon `IO`), sans message d'exception dans le journal. À traiter avec M1 | BackCodeur |
| m4 | Sonar `java:S8786` : expression régulière à retour arrière super-linéaire (code de test) | `src/test/java/com/taskora/notification/architecture/ArchitectureTest.java:350` | Simplifier sans affaiblir la règle | BackTesteur |
| m5 | L'ADR écrit `XXX`, le code emploie `xxx`. Le code a raison : `DateTimeInterface::ATOM` écrit `+00:00`, `XXX` écrirait `Z` | `backend-hexagonal.md:1108` (N-ADR-8 point 2) | Corriger l'ADR | BackAli |
| m6 | Le filtre IPv6 n'admet que `2000::/3`, plus strict que la liste de N-ADR-5 | `backend-hexagonal.md:1064` ; `PublicAddressDnsResolver.java:91-106` | Écrire la règle retenue dans l'ADR | BackAli |
| m7 | NT6 n'inscrit pas le SHA `e44c30b` et ne mentionne pas l'autorisation de `4e19ab8` (connue par le message de commit et par la consigne de revue) | `docs/ci/requests/backend.md:671` | Inscrire les deux SHA et l'accord de Paul | BackAli |

### Points signalés par les codeurs

| Point | Décision de revue |
|---|---|
| Branches mortes d'`EndpointAllowlist` (port et utilisateur après `STRICT_URI`, hôte nul) | **Accepté.** La conjonction (a) de N-ADR-5 reste lisible et protège si `STRICT_URI` est un jour assouplie. Aucune alerte d'outil |
| CSRF désactivé | B1 |
| `Failure(NOT_ALLOWED)` sans VAPID | m1 |
| Filtre IPv6 plus strict | **Accepté** ; m6 |
| Délai de 8 s et DNS | M1 |
| `xxx` contre `XXX` | **Code accepté** ; m5 |

## 6. Contrôle d'intégrité des tests

**Conforme.**
- `git log f27e960..HEAD -- services/notification-service/src/test` : deux commits seulement, `e44c30b` et `4e19ab8`. Les commits de code, leurs fusions et les commits d'infra ne touchent aucun fichier de test.
- `e44c30b` : correspond à la liste écrite en NT6 (`deviceUpsert`, Retry-After, corps exact du 404 de 8088, squelettes `PushResult` et `PushRetryPolicy`). Les assertions remplacées sont plus fortes. Le seul cas ajouté hors liste nominative (`redirectRetryAfterIgnored`) durcit la suite.
- `4e19ab8` : 6 fichiers Java, réécritures de forme équivalentes (`getFirst()`, `waitFor(Duration)`, références de méthodes, `equals` inversé). Jeu **E** porté de 128 à 201 entrées : 73 ajoutées, 0 retirée, 0 modifiée dans les entrées, O1 et O5 ; en-têtes inchangés ; sorties reproduites par PHP (§2).
- Aucun `@Disabled` ni hypothèse conditionnelle ; seul tag exclu : `compat`. Seuils JaCoCo, Surefire, Failsafe et profils inchangés par le code. Aucune exclusion de couverture. Aucun code de production conditionné aux tests (les beans `DnsResolver` et `SSLContext` remplaçables sont ceux de N-ADR-5 point 5).

## 7. Contrôles manuels

- **Hexagonal (SC-NOTIF-018)** : conforme. `domain` ne dépend que du JDK ; envoi et horloge derrière des ports ; ni JPA ni Spring Data REST ; `application.tx` vide, donc aucun appel réseau en transaction. Aucun `ON DUPLICATE KEY UPDATE` dans le code principal.
- **Cryptographie** : `SecureRandom` pour le sel et la clé éphémère ; aucune clé dans le code ; points P-256 contrôlés sur la courbe ; RFC 8291 et 8292 conformes (vecteur RFC et interopérabilité PHP verts). La comparaison en temps constant du secret interne est **sans objet** en T0 (aucun endpoint interne) : à contrôler en T3.
- **Anti-SSRF** : liste blanche jamais plus large que Symfony (§2) ; recontrôle avant toute résolution ; adresses filtrées à la connexion ; aucune redirection, aucun mandataire, aucun nouvel essai du client ; aucune propriété du service ne change la liste, le résolveur ou TLS.
- **Accès** : tout répond 404 sauf la santé (port de gestion) et `/error` ; aucun fichier servi.
- **Journaux (SC-NOTIF-017)** : code ou cause, hôte et id seulement ; `toString()` masqués ; `org.apache.hc` à `WARN`.
- **Configuration (SC-NOTIF-016)** : validation avant la `DataSource` ; messages sans valeur ; cas de N-ADR-7 couverts.
- **Flyway** : `schemas` et `default-schema` = `notification`, `create-schemas=false` ; empreinte de `taskora` inchangée (IT vert).
- **Infra** : droits de l'init identiques à `notification-migration.md` §3 ; compose conforme (profil non activé, uid 10004, lecture seule, réseau `backend` seul, VAPID vides) ; nginx : les deux nouveaux emplacements visent `api:80` par défaut, mêmes en-têtes et délais que `location /api/`, aucun emplacement 8088.
- **CI** : `ci.yml` n'a que des ajouts ; workflows de board, identity et attachment inchangés.
- **Contrats et scénarios** : aucune route servie en T0 ; `ContractCoverageTest` vert.

## 8. Secrets

Aucune valeur réelle de secret trouvée dans le diff. Les fichiers `.env` n'ont pas été lus.

`t0-webpush.json` contient des clés **synthétiques** : `generate.sh` lance PHP sans réseau, sans variable d'environnement ni volume de pile ; `t0-oracle.php:406` génère la paire par `VAPID::createVapidKeys()` ; la régénération de cette revue produit des valeurs différentes.

Le dépôt n'a pas de détecteur de secrets. Si **Manuel** en ajoute un, il pourra ignorer ce seul fichier (champs `synthetic*`, `p256dh`, `auth`), par chemin exact, jamais tout le dossier de l'oracle ni les tests.

## 9. Non vérifié par cette revue

À consigner par **Manuel** avant la recette (critères de sortie, §9) :
- `NotificationRoutingCompatTest` sur pile jetable (SC-NOTIF-008, **critique**) ; aucune trace de passage dans le dépôt ;
- `frontend/docker/tests/taskora-upstream-migration.sh`, cas (j) et (k) ;
- construction de l'image, Trivy, inspection du conteneur (SC-NOTIF-019), mesure de `mem_limit` (N-ADR-7), démarrage en moins de 30 s ;
- job `notification-security` (Dependency-Check).
