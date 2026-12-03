# Revue BackReviewer : lot A, m2, prédicat unique du mode commande (02/12/2026)

Périmètre : `fe15fd5..cf3b0a4` (branche `feat/board-m2-n1-tests-lot-a`), boucle n° 1.
Référentiel : [revue U14](2026-12-01-board-u14-claim-routing.md) m2, [revue T1 Paul](2026-12-01-board-t1-exit-paul.md) §3, `board-migration.md` §8 (contrat de sortie 0/1/2).

| Commit | Objet |
|---|---|
| `a767ec4` | tests de référence m2 (`CommandLineModeTest`, `CommandPrefixRefusedIT`) |
| `3d56a5a` | code : `CommandLineMode`, `BoardServiceApplication.launch`, `CommandFlywayStrategyConfig.CommandMode` |
| `cf3b0a4` | correction de test autorisée par BackAli (`exactCommandStillWorks`) |

## 1. Verdict

**ACCEPTÉ**, sans point bloquant. Résumé :
- Un seul prédicat, `CommandLineMode`, appelé par `main/launch` (`of(String...)`) et par la condition Flyway (`of(Environment)`). Plus aucune seconde règle : les constantes et le `containsProperty` de `CommandFlywayStrategyConfig` et le `startsWith` de `main` sont supprimés.
- « Préfixe seul », fautes de frappe et casse différente : REFUSED avant tout contexte Spring, code 1, `board.command.refused=<nom>` sur stderr sans valeur. Aucune migration (sonde V999 intacte, historique inchangé).
- Variables d'environnement et propriétés système ignorées : seule la source `commandLineArgs` est lue.
- Contrat 0/1/2 inchangé (`BoardCliRunner` non modifié).
- Intégrité des tests vérifiée, `cf3b0a4` ne fait que ce qui est annoncé.
- Tous les contrôles outillés sont verts. Trois points mineurs (§4).

## 2. Contrôles outillés
Maven dans `eclipse-temurin:25-jdk`, worktree entière montée, volume `.m2` jetable (supprimé), `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`, socket Docker transmis à Testcontainers. Aucun `.env` lu, aucun conteneur ou projet existant touché. Une première exécution de `verify` sans socket Docker a échoué (459 IT en erreur d'environnement) ; elle a été relancée avec le socket et ne compte pas.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Spotless, Checkstyle, Checker Framework | `-pl board-service -am clean -Pquality verify -DskipTests -DskipITs` | BUILD SUCCESS | 0 (Spotless : 193 fichiers propres ; Checkstyle : 0 violation) |
| OpenRewrite | `-pl board-service rewrite:dryRun` | « would make no changes » | 0 |
| Tests et couverture | `-pl board-service -am clean verify` | BUILD SUCCESS | 0. 501 unitaires, 462 IT (hors `compat`), 0 échec, 0 ignoré. JaCoCo : « All coverage checks have been met » |
| dont m2 | `CommandLineModeTest` 52, `CommandPrefixRefusedIT` 3, `CommandsDoNotMigrateIT` 3 | vert | 0 |
| ArchUnit | `HexagonalArchitectureTest` 4 + 13 | vert | 0 |
| Preuve rouge | `test-compile` sur `a767ec4` seul | COMPILATION ERROR | attendu : `CommandLineMode` introuvable (`CommandLineModeTest` l. 29, 71, 78) |
| Sonar | non lancé | sans objet | pas de SonarQube jetable disponible sans toucher aux projets existants ; à lire en CI |
| Dependency-Check | non lancé | sans objet | aucune dépendance ajoutée, `pom.xml` inchangé |

## 3. Points bloquants
Aucun.

## 4. Points mineurs
- **m1. Ordre du nom refusé non déterministe (jugé mineur).** `SimpleCommandLinePropertySource.getPropertyNames()` s'appuie sur une `HashMap` : avec plusieurs options apparentées refusées, `refusedOption` renvoie la première d'un ordre arbitraire (`CommandLineMode.java`, `refusedOption`). Le code 1 et le préfixe `board.command.refused=` sont stables, une option refusée est toujours préférée à une option valide, et un seul nom est annoncé. Correction possible : trier les noms refusés (ordre lexicographique) pour une sortie reproductible.
- **m2. Exception au démarrage en COMMAND non rattrapée** (`BoardServiceApplication.launch`, branche COMMAND : `app.run`). Une exception (base injoignable, validation Flyway) remonte de `main`, trace sur stderr et code JVM 1, soit le code 1 du contrat. Comportement identique à `fe15fd5`, non régressif. La trace pourrait cependant porter des détails de connexion : à traiter avec le durcissement des logs, pas ici.
- **m3. Nom refusé écrit tel que saisi, sans neutralisation** (`launch`, `System.err.println`). Un nom contenant un saut de ligne pourrait forger une ligne de log. Risque faible : l'appelant est l'exploitant qui lance la commande, et seul le nom, jamais la valeur, est écrit. À filtrer (`\p{Cntrl}`) si un jour stderr est collecté.

Cas limites relus et conformes : `--board.verify` sans valeur = COMMAND, puis code 1 par `BoardCliRunner` ; `--Board.Verify=…` ou `--board.verifyx` = REFUSED ; arguments sans `--` ignorés (non-options de Spring) ; `--board.outbox-drain --board.verify.baseline-file=/x` = COMMAND (décision BackAli) ; `--board.verify.baseline-file` seul = REFUSED. Javadoc complète, et le prédicat est une classe finale sans dépendance interdite : `CommandLineMode` dépend de Spring Core, ce qui est permis dans `config`, et ArchUnit est vert.

## 5. Intégrité des tests
- `git diff a767ec4..3d56a5a -- 'services/**/src/test/**'` : **vide** (0 ligne).
- `cf3b0a4` relu ligne à ligne : un seul fichier, `CommandPrefixRefusedIT`. Ajout de `launchWithoutProbe(...)` et d'un booléen `withProbe` sur `launch` ; la sonde V999 n'est plus ajoutée que si `withProbe`. `prefixOnlyIsRefused` et `typoIsRefused` appellent `launch(...)` et gardent la sonde. `exactCommandStillWorks` passe en `launchWithoutProbe`, le `@DisplayName` précise « sans sonde ». Aucune assertion retirée ni assouplie : code 0, fichier non vide, historique inchangé, sonde absente subsistent. La justification (Flyway valide et refuse une migration en attente, comportement voulu N3) est cohérente avec `CommandsDoNotMigrateIT.verifyWithoutProbe`.
- Aucun `@Disabled` dans `src/test`, aucune exclusion Surefire/Failsafe ni seuil JaCoCo modifié (`pom.xml` inchangé depuis `fe15fd5`), aucun code de production conditionné aux tests.
