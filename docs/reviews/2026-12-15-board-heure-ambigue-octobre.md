# board-service : heure ambiguë d'octobre, mesure contre PHP (15/12/2026)

Origine : NF17 de la validation de notification T0 ([2026-12-14-notification-t0-validation-paul.md](2026-12-14-notification-t0-validation-paul.md) §3), qui signale que B-ADR-11 point 1 et `LegacyClockTest#ambiguousOctoberHour` attendent `+02:00` pour `2026-10-25 02:30:00`. Recoupe Q-T0-2 et Q-T0-3 de [decisions.md](../specs/decisions.md) (09/12/2026, Q-T0-2 = a).

**Verdict : écart confirmé.** Défaut de board-service, pas de PHP.

## 1. Méthode

- **Côté PHP** : conteneur jetable, projet Compose `taskora-board-octobre` (pas la pile `taskora`), image locale `taskora-api:latest` (`cbe04895d6f2`, PHP 8.4.28), `--network none`, système de fichiers en lecture seule, `cap_drop ALL`, utilisateur 65534, **aucune variable d'environnement, aucun `.env`, aucune base**. Fuseau : `date.timezone = Europe/Paris` de `backend/docker/php.ini` (relu dans le conteneur : `date_default_timezone_get() = Europe/Paris`). Lecture de la colonne par le type Doctrine `datetime_immutable` (celui des entités), puis `modify('+30 days')` pour `purgeAt`. `DateTimeImmutable::createFromFormat` seul donne les mêmes valeurs.
- **Côté Java** : classe `LegacyClock` de `origin/main` (`2f3bb90`) compilée telle quelle (JDK 21), horloge fixe, `Europe/Paris`.
- Aucune base, aucun `.env`, aucun déploiement. Le script de sonde reste hors dépôt.

## 2. Valeurs mesurées (`deleted_at` lu, `deletedAt` exposé, `purgeAt` exposé)

| `deleted_at` | PHP `deletedAt` | `LegacyClock` actuel | PHP `purgeAt` | `LegacyClock#purgeAt` actuel |
|---|---|---|---|---|
| 2026-10-25 01:59:59 | `01:59:59+02:00` | idem | `2026-11-24T01:59:59+01:00` | idem |
| 2026-10-25 02:00:00 | **`02:00:00+01:00`** | `02:00:00+02:00` ✗ | `2026-11-24T02:00:00+01:00` | idem |
| 2026-10-25 02:30:00 | **`02:30:00+01:00`** | `02:30:00+02:00` ✗ | `2026-11-24T02:30:00+01:00` | idem |
| 2026-10-25 02:59:59 | **`02:59:59+01:00`** | `02:59:59+02:00` ✗ | `2026-11-24T02:59:59+01:00` | idem |
| 2026-10-25 03:00:00 | `03:00:00+01:00` | idem | `2026-11-24T03:00:00+01:00` | idem |
| 2026-10-25 03:30:00 | `03:30:00+01:00` | idem | `2026-11-24T03:30:00+01:00` | idem |
| 2026-03-29 01:59:59 | `01:59:59+01:00` | idem | `2026-04-28T01:59:59+02:00` | idem |
| 2026-03-29 02:00:00 | `03:00:00+02:00` | idem | **`2026-04-28T03:00:00+02:00`** | `2026-04-28T02:00:00+02:00` ✗ |
| 2026-03-29 02:30:00 | `03:30:00+02:00` | idem | **`2026-04-28T03:30:00+02:00`** | `2026-04-28T02:30:00+02:00` ✗ |
| 2026-03-29 02:59:59 | `03:59:59+02:00` | idem | **`2026-04-28T03:59:59+02:00`** | `2026-04-28T02:59:59+02:00` ✗ |
| 2026-03-29 03:00:00 | `03:00:00+02:00` | idem | `2026-04-28T03:00:00+02:00` | idem |
| 2026-09-25 02:30:00 | `02:30:00+02:00` | idem | `2026-10-25T02:30:00+02:00` | idem |

Deux écarts, tous deux de board :
1. **Heure ambiguë d'octobre** : toute lecture de `02:00:00` à `02:59:59` le 25/10 donne `+01:00` chez PHP (décalage le plus tardif, heure d'hiver) et `+02:00` chez `LegacyClock` (`ZonedDateTime.of` sans préférence = décalage le plus ancien). Écart d'une heure sur l'instant. B-ADR-11 point 1 (« `withEarlierOffsetAtOverlap()` (comportement de PHP) ») est faux.
2. **`purgeAt` à partir de l'heure inexistante de mars** (Q-T0-3) : PHP résout d'abord la date lue (`03:30+02:00`) puis ajoute 30 jours ; `LegacyClock#purgeAt` ajoute 30 jours à l'heure murale lue puis résout (`02:30`). Même cause : la date lue doit être résolue **avant** le `+30 jours`.

Pas d'écart : heures voisines, `purgeAt` dont l'échéance tombe dans l'heure ambiguë (le `+30 j` garde le décalage d'origine : `+02:00`), changement de printemps pour `deletedAt`.

Cohérence avec les mesures antérieures : même résultat que l'oracle versionné `t5-threshold.json` (D02 à D08, 09/12/2026) et que C-NF17 de notification.

## 3. Correctif (code de board seulement)

[`LegacyClock`](../../services/board-service/src/main/java/com/taskora/board/adapter/out/persistence/LegacyClock.java) :
- `fromWall` : `ZonedDateTime.of(wall, zone).withLaterOffsetAtOverlap()` ;
- `purgeAt` : date lue résolue comme ci-dessus, puis `plusDays(30)` en `ZonedDateTime` (le décalage d'origine est gardé s'il reste valide, ce que fait aussi PHP).

Aucune autre classe de `main` n'est modifiée (tous les appelants passent par `fromWall`, `instantOf` et `purgeAt`). Aucun changement de contrat OpenAPI : le format ATOM est inchangé. Effet en production : F13 = 0 ligne réelle dans l'heure ambiguë (backend-hexagonal.md, T5) ; l'effet est donc nul sur les données existantes, il ne concerne que les lignes futures écrites dans l'heure ambiguë d'octobre.

**Test miroir NOUVEAU** : [`LegacyClockPhpParityTest`](../../services/board-service/src/test/java/com/taskora/board/adapter/out/persistence/LegacyClockPhpParityTest.java) (12 lignes du tableau ci-dessus × `fromWall` et `purgeAt`, plus `instantOf`). Vert avec le correctif.

## 4. Tests existants qui contredisent PHP : accord écrit de l'utilisateur requis

Règle de l'équipe : aucun test existant n'est modifié sans l'accord écrit de l'utilisateur. **Aucun n'est modifié par cette PR.** Avec le correctif, ces tests passent au rouge (exécutés : les deux premiers ; lus : les deux ITs, qui exigent Testcontainers) :

| Test | Assertion qui dit le contraire de PHP | Modification proposée |
|---|---|---|
| `LegacyClockTest#ambiguousOctoberHour` | `02:30+02:00` | attendre `+01:00` |
| `TrashDisplayOracleTest#displayMatchesOracle` (D02, D03, D04, D07 en `deletedAt` ; D06, D08 en `purgeAt`) et `#gapIsExactlyTheDeclaredOnes` (2 tests) | les écarts connus Q-T0-2 et Q-T0-3 sont figés | supprimer `KNOWN_GAP_Q_T0_2` et `KNOWN_GAP_Q_T0_3` ; l'oracle (réellement produit par PHP) s'applique alors aux 13 cas sans exception. Mesuré : avec le correctif, l'écart devient `[]` pour les deux listes |
| `GetBoardIT#invitationsVisibleToMember` (l. 70, et titre) | `2026-10-25T02:30:00+02:00` | `+01:00` |
| `DateCompatibilityIT` (l. 73) | `2026-10-25T02:30:00+02:00` | `+01:00` |
| `fixtures/board-reference.sql` (l. 8, commentaire seulement) | « → +02:00, décalage le plus ancien » | commentaire corrigé |

**Conséquence sur la CI de cette PR** : la PR est ouverte en **brouillon** ; `board-build` est rouge exactement à cause de ces tests, tant que l'accord n'est pas donné. Le premier commit (documentation seule) ne touche pas au code ; le second (correctif et test miroir) est celui qui fait rougir ces tests. Dès l'accord écrit de l'utilisateur, ces modifications se font dans cette PR, en un commit séparé, et la CI doit repasser au vert avant fusion.

## 5. Hors périmètre, à traiter ensuite
- **attachment-service** porte une copie de `LegacyClock` avec le même défaut (backend-hexagonal.md, décision de copie) ; sa présentation ATOM (`AttachmentView`, SC-ATTACH-029) est déjà correcte (`withLaterOffsetAtOverlap`). Même correctif et même règle sur les tests à prévoir si la copie sert encore à lire des dates exposées.
- B-ADR-11 point 1 : amendement ajouté dans backend-hexagonal.md (proposé, validé avec la PR).
