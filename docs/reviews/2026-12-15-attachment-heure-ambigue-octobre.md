# Revue attachment-service : heure ambiguë d'octobre (D-ATTACH-OCT-1)

Date : 2026-12-15. Branche `fix/attachment-legacyclock-heure-ambigue-octobre`, base `dd12b2e`.
Commits relus : `de0001e` (test), `5fa066c` (correctif), `23442e8` (docs).
Ordre de travail : `docs/specs/phase-4-attachment-workorder-octobre.md` (étape 3). Méthode de référence : PR #50 (board).

## Verdict : REFUSÉ (1 bloquant de formatage, correction triviale)

## 1. Intégrité des tests : conforme
- `git diff dd12b2e..HEAD --stat -- '*/src/test/*'` : uniquement l'ajout de `LegacyClockPhpParityTest.java` (+94).
- `git diff de0001e..HEAD -- '*/src/test/*'` : vide. Aucun test existant modifié, aucun `@Disabled`, aucun seuil touché.

## 2. Correction et copie A-ATT-5
Comparaison normalisée du workflow rejouée (board vs attachment) :
- `PhpJsonEncoder` : seul écart, le bloc d'en-tête (la normalisation ne retire que la ligne « Copie de » et laisse le reste du bloc). Défaut préexistant.
- `LegacyClock` : écarts uniquement structurels : bloc d'en-tête (idem), `implements CommentClockPort` et `now()` absents (propres à board), import `CommentClockPort` absent, `month()` et import `YearMonth` ajoutés (propres à attachment). Logique de lecture de l'heure ambiguë (+01:00) et `purgeAt` identique à board : équivalente.

## 3. Résultats outillés (JDK 25)
| Contrôle | Statut | Détail |
|---|---|---|
| Spotless | OK | 208 fichiers propres, 0 à corriger |
| Checkstyle (`-Pquality`) | **ÉCHEC** | 1 violation (warning, seuil `warning`) |
| OpenRewrite `rewrite:dryRun` | OK | aucun changement, pas de `rewrite.patch` |
| ArchUnit | OK | `ArchitectureT1Test` 7/7 |
| Tests unitaires | OK | 1851 tests, 0 échec, 0 ignoré (dont `LegacyClockPhpParityTest` 25/25, `LegacyClockTest` 9/9) |
| IT (failsafe) | 3 échecs / 570 | voir ci-dessous |
| JaCoCo | OK | « All coverage checks have been met » |
| Script `attachment-verify-guard.sh` | non lancé | `verify` en échec, rapports incomplets |

## 4. Points bloquants
1. `services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/LegacyClock.java:10` : `EmptyLineSeparator`, « 'package' doit être séparé de la ligne précédente ». Le correctif a supprimé la ligne vide entre le bloc d'en-tête `/* … */` et `package` (la version de `dd12b2e` l'avait). Casse le job `attachment-quality` et le build `-Pquality`. Correction attendue : rétablir une ligne vide entre `*/` et `package` (comme dans `PhpJsonEncoder.java` de `dd12b2e`), puis relancer Spotless et Checkstyle.

## 5. Points non bloquants
- 3 IT en échec, sans lien avec `LegacyClock`, très probablement dus au poste macOS (à reconfirmer sur la CI Linux ou après correctif) :
  - `LocalObjectStorageIT.localFileDelivery:118` : chemin attendu `/var/folders/…` mais obtenu `/private/var/folders/…` (lien symbolique macOS).
  - `LocalDeliveryIT.differentCaseFileAbsent:264` : attendu 404, obtenu 200 (système de fichiers insensible à la casse).
  - `LocalStreamingIT.twentyConcurrent:152` : assertion booléenne, cause non établie (même famille « Local* » ; non rejoué sur la base `dd12b2e` faute de temps).
  Aucun de ces tests n'est modifié par la branche. Une confirmation sur `dd12b2e` en environnement Linux reste à faire.
- L'en-tête de `PhpJsonEncoder` fait diverger la comparaison A-ATT-5 sur des lignes de commentaire : la normalisation du workflow pourrait retirer tout le bloc `/* … */` d'origine (défaut préexistant, non bloquant, étape déjà `continue-on-error`).

## 6. Boucle 2

### Verdict final : ACCEPTÉ (aucun bloquant restant)

### Vérification de 656f0e0
- Une seule ligne ajoutée : ligne vide entre `*/` et `package` dans `LegacyClock.java`. Aucun autre fichier touché.
- `git diff de0001e..HEAD -- '*/src/test/*'` : vide (0 ligne). Intégrité des tests conforme.

### Checkstyle
- `./mvnw -B -ntp -pl attachment-service -am clean -Pquality verify -DskipTests -DskipITs` : BUILD SUCCESS, « You have 0 Checkstyle violations » (taskora-services et attachment-service). Spotless et Nullness passent dans le même profil.
- Le bloquant du point 4 est levé.

### IT en échec : base `dd12b2e` contre branche
Commande : `verify -Dtest=NONE -Dit.test='LocalObjectStorageIT,LocalDeliveryIT,LocalStreamingIT' -Djacoco.skip=true`, verrou Docker pris, 30 tests des deux côtés.

| IT | Base dd12b2e | Branche 656f0e0 |
|---|---|---|
| `LocalObjectStorageIT.localFileDelivery:118` | échec | échec (identique) |
| `LocalDeliveryIT.differentCaseFileAbsent:264` | échec | échec (identique) |
| `LocalStreamingIT` (3 tests) | OK | OK |

- Les deux échecs sont préexistants, indépendants de la branche (cause : lien symbolique `/var` et système de fichiers insensible à la casse sur macOS). À reconfirmer sur la CI Linux.
- `LocalStreamingIT.twentyConcurrent:152`, en échec à la boucle 1, passe des deux côtés : test instable sous charge (le run précédent partageait la machine), sans lien avec la branche.
- Worktree jetable supprimé.
