# Revue de la tranche T1 d'attachment-service, boucle 2

Date : 2026-12-14. Branche `feat/attachment-t1`, sha relu `e572b1e`. Relecteur : BackReviewer.
Boucle 1 : [2026-12-10-attachment-t1.md](2026-12-10-attachment-t1.md) (REFUSÉE).
Corrections relues : `c592f85` (tests), `27704a4` (code), `8b30973` (formatage de test).
`git diff --name-only e572b1e^1 e572b1e -- services/attachment-service services/pom.xml` est vide : le merge d'origin/main ne touche pas le périmètre.

## 1. Verdict : ACCEPTÉ avec conditions

Tous les points bloquants et majeurs de la boucle 1 sont corrigés. Les outils lancés sont à zéro. Aucune correction de code n'est demandée.

Condition unique :

- **C1** : le job `attachment-security` (`.github/workflows/attachment-security.yml`, OWASP Dependency-Check, échec si CVSS >= 7) doit être vert sur la PR (porte P2-T1). Ce contrôle n'a pas été lancé par la revue. Il faut le secret `NVD_API_KEY` ; s'il est absent, le job échoue explicitement.

## 2. Résultat des outils

Lancements sous le verrou Docker, dans des conteneurs jetables `taskora-att-t1r2-*`, sur une copie `git archive` de `e572b1e`. Une seule passe `clean verify`. `timeout 30 docker version` avant chaque script. Conteneurs, réseau, volumes jetables, copie des sources et verrou supprimés ou libérés à la fin. La pile `taskora` n'a pas été touchée.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Formatage | `./mvnw -pl attachment-service -Pquality clean verify` (spotless:check) | OK | 0 |
| Style | même exécution (checkstyle:check, règles Google) | OK | 0 violation |
| Nullité et typage | même exécution (Checker Framework) | OK | 0 erreur |
| ArchUnit | `ArchitectureTest` (24), `ArchitectureT1Test` (7) | OK | 0 |
| Tests et couverture | même exécution, `jacoco:check` | BUILD SUCCESS (environ 5 min) | 0 rouge, 0 ignoré |
| Refactorings | `./mvnw -pl attachment-service rewrite:dryRun` | OK | **0 changement proposé** |
| Analyse statique | SonarQube 26.10 jetable, `./mvnw -pl .,attachment-service sonar:sonar -Psonar -Dsonar.scm.disabled=true` | porte « OK » (aucune condition définie) | **0 bug, 0 vulnérabilité, 0 mauvaise pratique, 0 security hotspot** ; 0 problème ouvert ou résolu ; couverture 82,5 % ; duplication 0,6 % ; 5 123 lignes |
| SonarLint | plugin d'IDE sans CLI | non lancé | mêmes moteur et règles que SonarQube |
| Dépendances | OWASP Dependency-Check | non lancé en local | voir C1 |

Note d'outillage : avec `-pl attachment-service` seul, `sonar:sonar` échoue (« Maven session does not declare a top level project »). Il faut inclure le POM racine (`-pl .,attachment-service`). La compilation n'a pas été rejouée pour la seconde analyse.

Compteurs de tests :

| Phase | Tests | Échecs | Erreurs | Ignorés |
|---|---|---|---|---|
| Surefire | 1 674 | 0 | 0 | 0 |
| Failsafe (dont `LocalStreamingIT` 3, `S3StreamingIT` 3) | 545 | 0 | 0 | 0 |
| Total | 2 219 | 0 | 0 | 0 |

Écart avec la boucle 1 : +14, les tests d'`AuthenticatedUserResolverTest`. Les tests `@Tag("compat")` restent exclus (profil `compat`).

Couverture JaCoCo : lignes 85,0 % (seuil 80 %), branches 76,9 %. Seuils du cœur tenus (`application.service` 97,0 / 93,3 ; `domain.model` 95,4 / 83,1).

## 3. Suivi des points de la boucle 1

| Point | État | Constat |
|---|---|---|
| B1 (`java:S2259`) | corrigé | `JdbcInvariantQuery.java:64-71` : `Objects.requireNonNull` sur les deux lectures. |
| B2 (`java:S2077`) | corrigé | `JdbcInvariantQuery.java:17-31` : requêtes en constantes, sans paramètre de nom de colonne ; mêmes prédicats qu'avant. Aucune exclusion ajoutée. |
| B3 (`java:S3752`) | corrigé | `ErrorEndpointController` : méthodes HTTP listées, les huit de `RequestMethod`. Sonar à 0. |
| B4.1 (`@Configuration`) | corrigé | `VerifyContext` porte `@Configuration(proxyBeanMethods = false)` (aucun appel entre méthodes `@Bean`) et est exclu du balayage avec `StorageCheckContext` (`AttachmentServiceApplication.java:42-51`). Les filtres `TypeExcludeFilter` et `AutoConfigurationExcludeFilter` de Spring Boot sont repris. `VerifyCommandIT` et les ITs de démarrage sont verts. |
| B4.2 (`server.error`) | corrigé | Bloc supprimé ; `spring.web.error.*` conservé. |
| B4.3 (trois lignes de test) | corrigé | `c592f85`, avec l'autorisation de Paul. |
| B4.4 (`rewrite:dryRun`) | vérifié | 0 changement. |
| M1 (règle dans un adaptateur) | corrigé | `JdbcUserDirectory` ne fait que lire (`findById`, `findByEmail`, `findByIdMatching`, aucune exception métier, jamais `password`). La décision est dans `AuthenticatedUserResolver.java:39-58`. Le cas uid et username ne fait plus qu'une requête. `lookup` retiré. |
| M2 (`java:S8786`) | corrigé | `PhpUrlPath.afterHost` et `validHost` : parcours linéaire. Comparaison différentielle ancienne expression / nouveau code faite par la revue : 4 000 000 d'entrées tirées au hasard (1 475 126 chemins non vides), 0 écart ; entrées de 1 Mo traitées en moins de 20 ms. |
| m3 (liens symboliques) | corrigé | `LocalFileResponder.java` : `NOFOLLOW_LINKS` sur la taille, la date et l'ouverture. |
| m2 (pas de nouvelle tentative en lecture S3) | **non fait** | Ni le contrat ni `attachment-migration.md` ne le mentionnent : reste en mineur. |

## 4. Points bloquants et majeurs

Aucun.

## 5. Points mineurs (non bloquants)

- m1 : `RejectedTargetAdapter` dépend de `org.apache.coyote.Adapter`, interne à Tomcat. Garder `UploadPathSecurityIT` obligatoire aux montées de version.
- m2 : `services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/storage/S3ObjectStorage.java:139` (`doNotRetry`). Correction attendue (BackAli) : consigner dans `docs/contracts/openapi/attachment-service.yaml` que la lecture de `/content` n'a pas de nouvelle tentative.
- m4 : le 405 de `ContentMethodGateFilter` recopie `Host` et la chaîne de requête (parité du contrat), pour mémoire.
- m5 : couverture de branches faible dans `adapter.out.persistence` (50 %) et `adapter.out.security` (48 %), sans seuil ; à surveiller en T2.
- m6 : la porte qualité du SonarQube jetable n'a aucune condition ; le contrôle repose sur le décompte des problèmes.
- m7 (nouveau) : `services/attachment-service/src/main/java/com/taskora/attachment/adapter/in/web/ErrorEndpointController.java:33-105` : six méthodes au corps identique. Simplification facultative en deux (méthodes sûres, méthodes non sûres). Une méthode hors `RequestMethod` recevrait désormais 405 sur `/error` ; le pare-feu la rejette avant, donc sans effet observé.
- m8 (nouveau) : `AttachmentServiceApplication.java:42-51` recopie les filtres du `@ComponentScan` de `@SpringBootApplication` ; à revérifier aux montées de Spring Boot.

## 6. Contrôles manuels sur les fichiers de `27704a4`

- Hexagonal : aucun import de Spring, `jakarta`, `javax.sql`, AWS ou d'un adaptateur dans `domain` et `application`. ArchUnit vert.
- Sécurité : `27704a4` ne touche ni `SecurityConfig` ni le pare-feu. Requêtes SQL paramétrées. La page d'erreur écrit la même réponse qu'avant pour toute méthode listée. Aucun journal ajouté, aucun secret, aucun appel sortant.
- `VerifyContext` reste en session en lecture seule, sans migration ; le contexte web ne le balaie pas (pas de second `DataSource`).
- Contrat et scénarios : aucun changement de comportement attendu ni observé (suites d'intégration et oracles verts).

## 7. Intégrité des tests

Résultat : **conforme**.

| Contrôle | Résultat |
|---|---|
| Commits touchant les tests d'attachment-service depuis `5dda68d` | `2e721b8`, `c592f85`, `8b30973`, tous autorisés (`9825dae` précède `5dda68d`) |
| Intervalles entre ces commits (`5dda68d..2e721b8^`, `2e721b8..c592f85^`, `c592f85..8b30973^`, `8b30973..HEAD`) | 0 fichier de test modifié |
| `27704a4` | 0 fichier de test ; `c592f85` en est un ancêtre |
| `c592f85` | `VerifyCommandIT` et `RawHttp` : trois lignes équivalentes, aucune assertion retirée ; `AuthenticatedUserResolverTest` ajouté (14 tests). Squelette de port dans `src/main`, annoncé dans le message |
| Résolveur entre `c592f85` et `HEAD` | seul `8b30973` : deux `@DisplayName` découpés par concaténation, texte et assertions identiques |
| `@Disabled`, `assume*`, `EnabledIf`, `DisabledIf`, `NOSONAR`, `CHECKSTYLE:OFF`, `skipTests`, `testFailureIgnore` | aucun |
| Seuils JaCoCo, exclusions Surefire et Failsafe, `multicriteria` Sonar | `git diff 860b4b0 HEAD -- services/pom.xml` vide (`a1` à `a4` inchangées, `excludedGroups=compat`) |
| Code de production conditionné aux tests | aucun dans les fichiers de `27704a4` |

## 8. Réserves

- Seul le module `attachment-service` a été rejoué. Le `./mvnw -B verify` de tous les modules (porte P1-T1) reste à la charge de la CI ou de Paul.
- Les passes `compat`, les mesures M1 à M12 et la latence SC-ATTACH-043 relèvent de Manuel et de l'utilisateur.
