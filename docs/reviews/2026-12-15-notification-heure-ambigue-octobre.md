# Revue notification-service : heure ambiguë d'octobre (D-NOTIF-OCT-1)

Date : 2026-12-15. Branche `fix/notification-legacyclock-heure-ambigue-octobre`, base `41e7d04` (main, PR #52 incluse).
Commits relus : `9198355` (test), `4427066` (correctif `LegacyClock`), `d8380bd` (docs, workflows).
Ordre de travail : `docs/specs/phase-5-notification-workorder-octobre.md` (point 3). Méthode de référence : PR #50 (board), PR #52 (attachment).

## 1. Verdict : ACCEPTÉ (aucun point bloquant)

## 2. Intégrité des tests : conforme
- `git diff 91983554cf7dcd9ffa5eb471a1303a8d4a1d23f2 HEAD -- services/notification-service/src/test` : vide.
- `git diff 41e7d04 HEAD --stat -- 'services/**/src/test/**'` : un seul fichier, `LegacyClockPhpParityTest.java` (+94, nouveau). Aucun test existant modifié.
- Aucun `@Disabled`, aucune exclusion Surefire, aucun seuil JaCoCo touché (le diff complet ne touche que 2 workflows, 3 docs, `LegacyClock.java` et le test nouveau).

## 3. Copie N-ADR-8 et A-ATT-5
Fonction `norm()` extraite des yml puis rejouée telle quelle :
- notification contre attachment (`LegacyClock`, norm de `notification-service.yml`) : diff **vide**, copie identique après normalisation.
- attachment contre board, norm de `attachment-service.yml` :
  - `PhpJsonEncoder` : **identique** (le défaut d'en-tête de la PR #52 est levé).
  - `LegacyClock` : uniquement les écarts structurels attendus : import `CommentClockPort`, `implements CommentClockPort` et `now()` (board) ; import `YearMonth` et `month()` (attachment). Plus aucune ligne d'en-tête dans le diff.
- Robustesse du script : `set -uo pipefail` présent, `awk 'f || /^package /{f=1} f'` est POSIX (testé avec l'awk BSD de macOS, version 20200816), un fichier sans en-tête mais avec `package` ressort intact. Les étapes restent `continue-on-error: true`.

## 4. Résultats outillés (JDK 25, commandes du workflow `notification-service.yml`)
| Contrôle | Commande | Statut | Détail |
|---|---|---|---|
| Vérification complète | `./mvnw -B -ntp -pl notification-service -am verify` (verrou Docker) | OK | BUILD SUCCESS |
| Tests Surefire | idem | OK | 1199 tests, 0 échec, 0 erreur, 0 ignoré (dont `LegacyClockPhpParityTest` 25/25, `LegacyClockTest` 9/9) |
| ITs Failsafe (Testcontainers) | idem | OK | 102 tests, 0 échec, 0 ignoré (`PushGatewayIT` 51, `NotificationDbPrivilegesIT` 38, `ConfigurationGuardIT` 7, `LogHygieneIT` 4, `TaskoraSchemaUntouchedIT` 2) |
| JaCoCo | idem | OK | « All coverage checks have been met » |
| ArchUnit | `ArchitectureTest` (Surefire) | OK | 28/28, dont la règle sur `LegacyClock` (adapter, `implements LegacyClockPort`) |
| Spotless | `-Pquality verify -DskipTests -DskipITs` après `clean` | OK | 81 fichiers propres, 0 à corriger |
| Checkstyle | idem | OK | 0 violation (taskora-services et notification-service) |
| OpenRewrite | `rewrite:dryRun` | OK | aucun changement, pas de `rewrite.patch` |
| Sonar, OWASP Dependency-Check | non rejoués | n.a. | hors périmètre demandé (job Sonar conditionné aux secrets) |

## 5. Sémantique
- `fromWall` et `purgeAt` passent par `resolve()` : `ZonedDateTime.of(...).withLaterOffsetAtOverlap()`, identique à attachment (PR #52). `purgeAt` résout la date lue puis ajoute 30 jours calendaires avec `plusDays` sur le `ZonedDateTime` (décalage conservé s'il reste valide), comme `modify('+30 days')`.
- Cohérent avec `NotificationView:47`, qui applique déjà `withLaterOffsetAtOverlap()` : les deux chemins donnent maintenant `+01:00`.
- Affirmation « aucune classe de production n'injecte `LegacyClock` ni `LegacyClockPort` » : **vérifiée**. En production (`src/main`), `LegacyClock` n'est référencée que par sa déclaration de bean `PersistenceConfig#legacyClock` (lignes 50-51) ; `LegacyClockPort` n'apparaît que dans son interface et dans `LegacyClock`. Les autres usages sont des tests (`LegacyClockTest`, `ArchitectureTest`). Effet en production nul, comme annoncé.
- Docs (`backend-hexagonal.md` amendement N-ADR-8, `decisions.md` D-NOTIF-OCT-1, ordre de travail) cohérentes entre elles et avec le code. L'en-tête de `LegacyClock.java` cite le commit `41e7d04`.

## 6. Points bloquants
Aucun.

## 7. Points mineurs
- La normalisation de notification supprime toute ligne `  @Override` du fichier (et pas seulement celle de la méthode du port) : un `@Override` ajouté ou retiré plus tard sur une autre méthode ne serait pas signalé. Acceptable aujourd'hui (une seule méthode du port), à resserrer si le port grandit.
- Un fichier sans ligne `package` (paquet par défaut) donnerait une sortie vide pour les deux côtés, donc « identique » à tort. Sans objet pour du code Java sous `com.taskora`.
- Le « 7 rouges avant correctif » de D-NOTIF-OCT-1 n'a pas été rejoué ici (le test est vert sur `HEAD`, ce qui est l'objet de la revue).
