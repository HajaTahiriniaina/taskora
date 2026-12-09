# Revue BackReviewer — board-service, reliquats T4 (m1, m4, test compat instable, S2699)

Date : 09/12/2026. Branche `fix/board-t4-mineurs`, périmètre `9ed2c0a..6c62efe`. Rien n'est poussé. La branche est devant de 2 commits et derrière de 3 par rapport à `origin/main` : un rebase ou une fusion sera à faire avant la PR.
Commits revus :
- `4f44150` : tests (BackTesteur) ;
- `6c62efe` : B-ADR-4 et B-ADR-16 (BackAli).

## 1. Verdict : ACCEPTÉ

Aucun point bloquant ni majeur. Il reste 4 points mineurs, dont un à remonter (mi1).

## 2. Outils

Tout a tourné dans UN SEUL appel Docker sous le verrou partagé (`eclipse-temurin:25-jdk`, volume `taskora-m2`). `docker version` a répondu.
Jacoco est désactivé (`-Djacoco.skip=true`), car la sélection de tests est partielle : le seuil ne s'applique pas dans ce cas.
La pile compose compat n'a pas été lancée.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Tests ciblés | `./mvnw -pl board-service -Pquality -Djacoco.skip=true -Dtest=T4CompatCommentOrderTest,JdbcUnitOfWorkAddCommentRetryTest,AddCommentServiceTest -Dit.test=CardListIndexIT verify` | BUILD SUCCESS | 0 |
| Spotless | `spotless:check` (profil `quality`, phase verify, même exécution) | OK | 0 |
| Checkstyle | idem | « 0 Checkstyle violations » | 0 |
| Nullness | compilation `quality` de `src/main` | OK (aucun code de production modifié) | 0 |
| Compilation des tests | même exécution : `T4MirrorCompatibilityTest` compile | OK | 0 |
| Refactorings | `rewrite:dryRun -Pquality` | « Applying recipes would make no changes » | 0 |
| Analyse statique | Sonar | non disponible en local : couvert par le job CI `board-sonar` | n/a |
| OWASP | non rejoué : aucun `pom.xml` modifié | n/a | n/a |

Compteurs de tests :
- `T4CompatCommentOrderTest` : 8 ;
- `JdbcUnitOfWorkAddCommentRetryTest` : 11 ;
- `AddCommentServiceTest` : 6, dont le nouveau test du jeu de reprises ;
- `CardListIndexIT` : 1 ;
- total : 26 exécutés, 0 échec, 0 ignoré.

`T4MirrorCompatibilityTest` n'a pas été exécuté (pile compat interdite) : seule sa compilation est prouvée.

## 3. Points bloquants

Aucun.

## 4. Points majeurs

Aucun.

## 5. Points mineurs

- **mi1 : à remonter, pas à corriger.**
  - Constat : Symfony trie `comments` par `createdAt DESC` seul (`backend/src/Entity/Card.php:87`). Board trie par `cm.created_at DESC, cm.id ASC` (`JdbcCardReadModel.java:253`). À seconde égale, l'ordre de Symfony est un détail du moteur SQL (tri non garanti stable) : il donne `id ASC` en pratique, mais rien ne le garantit.
  - Conséquence : la règle (a) de `canonicalComments` exige `id ASC` à instant égal sur le corps de Symfony. Si MariaDB donnait un autre ordre, le test échouerait bruyamment (jamais de faux vert).
  - Écart de production : aucun écart de parité observable démontré. Board est déterministe, Symfony l'est en pratique. L'écart est théorique, et c'est le même pari qu'avant la tranche.
- **mi2** : dans `T4MirrorCompatibilityTest`, l'assertion `extracting(Side::base).containsExactly(SYMFONY, BOARD)` est quasi tautologique. Elle satisfait S2699, mais la vraie preuve reste dans `T4Compat.twin` (statuts et corps comparés étape par étape). Acceptable : la preuve n'est pas réduite.
- **mi3** : `CardListIndexIT` code en dur le schéma `taskora` et le nom de l'index (le Javadoc le dit). Il ne couvre que la présence de l'index, pas son usage ; les IT existantes de `JdbcCardCommands` exécutent la requête `FORCE INDEX`.
- **mi4** : le Javadoc de `canonicalComments` renvoie à « Card.php l. 87 ». La ligne est exacte aujourd'hui, mais fragile si le fichier bouge.

## 6. Contrôles demandés

### 6.1 Test compat instable : correct, sans affaiblissement

Le test comparait avant l'ordre brut des deux côtés. `created_at` est à la seconde et les jumeaux sont joués successivement : à règle identique, l'ordre observé dépendait de la seconde. La correction sépare deux preuves.
- **(a) La règle d'ordre** est vérifiée sur le corps BRUT de chaque jumeau, avant toute normalisation : `createdAt` non croissant et, à instant égal, `id` strictement croissant. Elle prouve la règle quand les instants diffèrent, ce que l'ancien test ne faisait pas.
- **(b) La comparaison** porte sur `comments` réordonné par `id` (ordre de création, identique des deux côtés puisque le script est le même). Contenus, auteurs, pièces jointes et mentions restent comparés élément par élément (`differentContentStillDiffers` le prouve).

Pourquoi ce n'est pas un affaiblissement : à instant égal, (a) et (b) impliquent l'égalité d'ordre exigée jusque-là. Les dates sont de toute façon normalisées en `<date>` par `T2Compat.normalized`, donc elles n'étaient jamais comparées valeur à valeur.

Le changement est dans `Recorder.record`, donc il s'applique à `addCommentTwins`, `filesTwins`, `accessTwins` et `deleteTwins` :
- seuls les corps portant un tableau `comments` sont touchés (corps sans `comments` ou nul rendus tels quels, testé) ;
- le contrôle d'ordre ajoute des exigences et n'en retire aucune ;
- le nombre d'étapes, les statuts et les corps (hors `comments`) sont comparés comme avant.

Historique : `ActivityRepository.php:24` trie `createdAt DESC, id DESC`, `JdbcActivityReader` aussi. `attachments[]` : `AttachmentRepository.php:22` et `JdbcCardReadModel.java:293` trient `created_at DESC, id DESC`. Ces ordres sont totaux et identiques des deux côtés, donc stables sans traitement.

### 6.2 m1 : OK

- L'index `IDX_161498D33DAE168B (list_id)` existe dans `Version20261125070204.php:26`. La clé `FK_161498D33DAE168B` est à la ligne 41.
- `JdbcCardCommands.java:35` utilise bien `FORCE INDEX (IDX_161498D33DAE168B)`.
- `CardListIndexIT` passe sur le schéma des IT : 1 colonne, `list_id`, rang 1.
- B-ADR-4 point 2 consigne l'index, la raison, la conséquence (1176, donc 500) et la consigne de renommage.

### 6.3 m4 : OK

- `AddCommentServiceTest#retrySetIsExactlyStorageKeyDuplicate` fixe `EnumSet.of(ATTACHMENT_STORAGE_KEY_DUPLICATE)`, sans `FOREIGN_KEY`, et sans appel à la surcharge sans jeu.
- `JdbcUnitOfWorkAddCommentRetryTest` fixe :
  - la 1062 sur `UNIQ_795FD9BB111795A5` rejouable, directe ou enveloppée ;
  - les autres index (dont un nom proche) non rejouables ;
  - la 1452 non rejouable ;
  - le nom de l'index sous un autre code non rejouable.
- Noms de FK cités, vérifiés contre `backend/migrations`, tous corrects (table et colonne) :
  - `FK_9474526CF675F31B` (`comment.author_id`) ;
  - `FK_3693A12E33B92F39` (`card_label.label_id`) ;
  - `FK_EC7B05443707B0` (`custom_field_value.field_id`) ;
  - `FK_795FD9BB4ACC9A20` (`attachment.card_id`) ;
  - `FK_795FD9BBF8697D13` (`attachment.comment_id`) ;
  - `UNIQ_EC7B054ACC9A20443707B0` existe.

### 6.4 S2699 : enveloppe seule

`git diff -w` sur `T4MirrorCompatibilityTest` ne montre que l'ajout de `assertThat(` devant `T4Compat.twin(...)`, la fin `.extracting(Side::base).containsExactly(SYMFONY, BOARD)` et des retours à la ligne dus à l'indentation. Aucune étape, donnée ou libellé n'est modifié. Méthodes concernées : `addCommentTwins`, `filesTwins`, `accessTwins`, `deleteTwins`.

## 7. Intégrité des tests

- `git diff 4f44150..HEAD -- services` : vide (`6c62efe` ne touche que `docs/architecture/backend-hexagonal.md`).
- `git diff 9ed2c0a..HEAD --stat -- 'services/*/src/main'` : vide. Aucun code de production ni `pom.xml` touché.
- Aucun `@Disabled`, `@Tag`, `assumeTrue` ajouté. Aucune ligne `@Test` supprimée. Aucun seuil ni exclusion Surefire modifié.
- Tests existants modifiés : `T4Compat` (justifié au §6.1), `T4MirrorCompatibilityTest` (enveloppe seule, §6.4), `AddCommentServiceTest` (un test ajouté, aucun existant modifié).
- Nouveaux fichiers : `T4CompatCommentOrderTest`, `JdbcUnitOfWorkAddCommentRetryTest`, `CardListIndexIT`.

## 8. Architecture, sécurité

Aucun code de production touché : aucune dépendance nouvelle de `domain` ou `application`. Les tests ajoutés sont dans les paquets de leur couche. Aucun secret : `t4-secret-*` est une valeur factice déjà utilisée par le miroir.
