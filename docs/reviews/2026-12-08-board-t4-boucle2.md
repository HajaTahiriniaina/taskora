# Revue BackReviewer — board-service T4, boucle 2 (après la PR #30)

Date : 08/12/2026. Branche `feat/board-t4`, tête `da95406`. Le périmètre `aefd378..HEAD` n'est pas poussé et je ne l'ai pas poussé.
Commits revus :
- `b90b4fd` : fusion de `origin/main` (PR #29) ;
- `1d88301` : `addComment` sans reprise 1452 ;
- `b23bc53` : B-ADR-16 alignée ;
- `596ca89` : `FORCE INDEX` sur `openCount` et `shift` ;
- `c9bf698` (test PHPUnit) puis `da95406` : rejeu de `POST /internal/notifications`.

`54fa400` (e2e, FrontTesteur, autorisé par Paul) est hors périmètre : FrontReviewer le revoit.

## 1. Verdict

**ACCEPTÉ.** Aucun point bloquant ni majeur. J'ai relevé 4 points mineurs ; aucun ne conditionne la fusion.

## 2. Outils

Tous les builds sont passés sous le verrou Docker partagé. `docker version` a répondu. Ils ont tourné dans `eclipse-temurin:25-jdk` (volume `taskora-m2`, `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`). PHPUnit est passé par le script `phpunit-code.sh`, qui prend lui-même le verrou. Après la revue, il ne reste ni conteneur ni réseau de cette revue, et le verrou est libéré.

| Contrôle | Commande | Statut | Problèmes |
|---|---|---|---|
| Tests et couverture | `./mvnw -B -ntp clean verify` (identity et board) | **BUILD SUCCESS** (15 min 04) | 0 |
| — identity-service | Surefire / Failsafe | 737 / 257 tests, 0 échec, 0 erreur, 0 ignoré ; JaCoCo « All coverage checks have been met » | 0 |
| — board-service | Surefire / Failsafe | **4948 / 3257 tests, 0 échec, 0 erreur, 0 ignoré** ; JaCoCo « All coverage checks have been met » | 0 |
| — classes ciblées | `JdbcUnitOfWorkForeignKeyRetryTest` (13), `JdbcLabelCommandsDeleteTest` (1), `CardCreationUnderWritesIT` (1, 17 s), `CrossMoveDeadlockIT` (2) | verts | 0 |
| Formatage | `clean -Pquality verify -DskipTests -DskipITs` (Spotless, Google Java Format) | SUCCESS | 0 (board : 490 fichiers propres ; identity : 158) |
| Style | idem (Checkstyle, Google) | SUCCESS | 0 violation (racine, identity, board) |
| Nullité | idem (Checker Framework, profil `quality`) | SUCCESS | 0 |
| Refactorings | `./mvnw -B -ntp rewrite:dryRun` | SUCCESS | « Applying recipes would make no changes. No patch file generated. » |
| PHPUnit (Symfony) | `phpunit-code.sh` (MariaDB 11.8 jetable, migrations Doctrine) | **OK (251 tests, 1149 assertions)**, 0 ignoré dans le JUnit | 0 |
| — `InternalNotificationsRetryTest` | JUnit | 6 tests, 35 assertions, `skipped="0"`. Le test 5 (`testRealSnapshotConflictOnBoardUpdate`) a bien tourné (8 assertions). | 0 |
| Analyse statique | Sonar | **non disponible en local** : il n'y a pas de SonarQube dans l'environnement Docker. Le job CI `board-sonar` le couvre. | — |
| Dépendances | OWASP Dependency-Check | non rejoué | aucun `pom.xml` ni `composer.json` modifié dans le périmètre |

## 3. Points bloquants

Aucun.

## 4. Analyse des points demandés

### 4.1 Fusion `b90b4fd` (rien de perdu, ni de main ni de T4)

Base de fusion : `8711dfc`. Parents : `aefd378` (T4) et `a6f8dd9` (main).

- **Fichiers modifiés d'un seul côté** : chacun est repris tel quel. Aucun fichier ne diffère de main s'il n'a pas été modifié par T4, et aucun ne diffère de T4 s'il n'a pas été modifié par main (comparaison des listes `git diff --name-only`).
- **Fichiers modifiés des deux côtés** (4) :
  - `JdbcUnitOfWork.java` contient les deux intentions :
    - `ATTACHMENT_KEY_INDEX` (`UNIQ_795FD9BB111795A5`) et sa branche 1062 de T4 ;
    - `CARD_LABEL_LABEL_FK` et `CUSTOM_VALUE_FIELD_FK`, avec la reprise 1452 filtrée par le message, venues de main.
  - `UnitOfWorkPort.java` : `FOREIGN_KEY` a la Javadoc de main, et `ATTACHMENT_STORAGE_KEY_DUPLICATE` est conservé.
  - `board-service.yaml` : la description de `q` (P-T3-1) vient de main, le contrat T4 entier vient de T4.
  - `backend-hexagonal.md` :
    - la ligne de reprise de B-ADR-15 point 4 et la « Mise à jour du 08/12/2026 » viennent de main ;
    - B-ADR-16 vient de T4 ;
    - l'en-tête est mis à jour (« B-ADR-13 à 16 »). Côté main, aucune ligne n'est retirée hormis cet en-tête.
- Les 3 tests venus de main sont **identiques à `origin/main`** (diff vide) : `JdbcUnitOfWorkForeignKeyRetryTest`, `JdbcLabelCommandsDeleteTest` et `T3RollbackReadCompatTest`.

### 4.2 `1d88301` et `b23bc53` : `addComment` sans reprise 1452

Le raisonnement est correct :
- `JdbcCommentCommands` prend `card` `FOR UPDATE` avant tout `INSERT`. Une carte supprimée avant ce verrou donne une ligne absente, donc une 404 sans 1452. Une fois la carte verrouillée, la cascade ne peut plus agir.
- `attachment.comment_id` (`FK_795FD9BBF8697D13`) vise le commentaire inséré dans la même transaction.
- Un auteur supprimé (`FK_9474526CF675F31B`) ne réapparaît pas au rejeu, et l'accès n'est pas revérifié dans la transaction.

Après la fusion, `ExtraRetry.FOREIGN_KEY` ne rejouait de toute façon plus aucune clé de T4, puisque le filtre ne garde que les deux clés de T3. Le retrait ne change donc **pas** le comportement observable ; il supprime une déclaration trompeuse. B-ADR-16 points 3.7 et 4 est alignée.

### 4.3 `596ca89` : `FORCE INDEX (IDX_161498D33DAE168B)`

- **Existence en exploitation** : l'index est créé par `backend/migrations/Version20261125070204.php:26` (`INDEX IDX_161498D33DAE168B (list_id)` dans `CREATE TABLE card`). Aucune migration ultérieure ne le supprime ni ne le renomme. On le retrouve à l'identique dans `services/board-service/src/test/resources/schema/taskora-schema.sql:119`, que la CI régénère et contrôle (`taskora-schema.sh --check`, `board-service.yml:45`).
- **Si l'index manquait** : MariaDB répond **1176** (`Key '…' doesn't exist in table 'card'`). `JdbcUnitOfWork` ne rejoue pas cette erreur, qui donnerait donc une **500**. Elle toucherait toutes les opérations qui appellent `openCount` ou `shift` : création, déplacement, archivage, désarchivage et restauration de carte.
- **Jugement du risque** : il est faible. Cet index est celui qui porte la clé étrangère `FK_161498D33DAE168B (list_id)`, et InnoDB refuse de le supprimer tant que la clé existe (1553). Doctrine dérive le nom de la table et des colonnes, ce qui le rend stable. Enfin, un renommage par une migration future casserait la CI, puisque le schéma des IT est régénéré à partir des migrations. Restent deux faiblesses : la dépendance n'est consignée dans aucune ADR, et aucune garde au démarrage n'existe (voir mineur m1).
- **« Pas de cycle entre listes » contre B-ADR-4** :
  - Le diagnostic est juste. Avec un parcours de la clé primaire entière, les verrous `LOCK IN SHARE MODE` ou `UPDATE` d'une liste portaient sur des cartes d'autres listes, sans le verrou de ces listes. Cela viole l'ordre `board_list` → `card` de B-ADR-4.
  - La recherche par égalité sur `list_id` ramène les verrous de ligne à la liste verrouillée. `position` n'appartient pas à l'index, donc `shift` ne modifie aucune de ses entrées.
  - Pour les **verrous de ligne**, l'affirmation tient.
  - Elle est en revanche trop forte pour les **verrous d'intervalle** (mineur m2) : il reste un cycle résiduel, rare et non régressif.
  - Les autres lectures et écritures de `card` dans les adapters passent par la clé primaire (`WHERE id = ?`) ou ne verrouillent rien (`JdbcListCommands.view`).

### 4.4 `c9bf698` puis `da95406` : rejeu de `/internal/notifications` et `close()`

- **Mécanique vérifiée dans DBAL 4.6.0** (vendor) :
  - Pour un niveau d'imbrication supérieur à 1, `Connection::rollBack()` appelle `rollbackSavepoint()` **avant** `--transactionNestingLevel`. Après une 1213 ou une 1020 réelle, le serveur a annulé toute la transaction et le savepoint n'existe plus : la 1305 laisse donc un niveau fantôme.
  - `Connection::close()` remet `_conn` à `null` et `transactionNestingLevel` à 0.
  - La reconnexion est paresseuse et reprend les paramètres de la configuration, dont `charset` du DSN et `server_version`.
- **Sûreté** : `close()` n'est appelé que si DBAL croit encore une transaction ouverte après une `DbalException`.
  - Après une 1213 ou une 1020, le serveur n'a plus rien à valider. Après une autre erreur avec un état incohérent, la fermeture provoque l'annulation côté serveur, ce qui est voulu puisque l'exception est relancée.
  - Le contrôleur est la transaction la plus externe de la requête : aucune transaction englobante n'existe en exploitation, et les tests n'utilisent pas `dama/doctrine-test-bundle`.
- **Variables de session** : le backend n'en pose aucune à l'exécution. Je n'ai trouvé dans `src/` ni `config/` aucun `SET SESSION`, `SET @`, `GET_LOCK`, `INIT_COMMAND` ni table temporaire. Fermer la connexion ne perd donc rien.
  - Seul le test 5 pose `SET SESSION innodb_snapshot_isolation = ON`. Après la reconnexion, la session reprend la valeur globale, `ON` par défaut depuis MariaDB 11.6, ce qui est sans effet ici.
  - À retenir pour l'avenir : toute variable de session posée à l'exécution serait perdue au rejeu.
- **Effets sur le reste de la requête** :
  - L'EntityManager est réinitialisé par `ManagerRegistry::resetManager()`. Le test 5 compte 2 notifications créées après rejeu, alors que `Notifier` fait `persist` sur l'EM qu'on lui a injecté et que le contrôleur fait `flush` sur le sien. Cela prouve que l'objet paresseux est réinitialisé sur place et que les deux services voient le même EM neuf.
  - Les pushs de l'essai annulé sont retirés (`discardSince`). Le test vérifie un push par destinataire.
  - Le `kernel.terminate` de `PushSender` se reconnecte à la demande.
- **Alternatives** (pour information, aucune n'est exigée) :
  - (a) Ne pas ouvrir de transaction externe. `notify()` lit hors transaction, puis un seul `flush()` porte sa propre transaction de niveau 1 : il n'y a plus de savepoint, donc plus de 1305. L'idempotence reste garantie par la clé primaire du reçu (1062, déjà traitée).
  - (b) `$connection->close()` systématique dans la branche transitoire, plus simple à raisonner.
  - L'option retenue est acceptable : condition explicite, commentaire juste, preuve par une concurrence réelle.
- **Journaux** : `WARNING` avec seulement l'essai et le code, sans donnée personnelle ni contenu. 500 après 3 essais. Le reçu étant absent, board-service rejouera par l'outbox.

## 5. Points mineurs

- **m1 — Dépendance au nom d'index non consignée.** `services/board-service/src/main/java/com/taskora/board/adapter/out/persistence/JdbcCardCommands.java:35` force `IDX_161498D33DAE168B`, mais B-ADR-4 (`docs/architecture/backend-hexagonal.md:388-396`) n'en dit rien. Si l'index manquait, la réponse serait 1176, donc 500, sur toutes les opérations de placement de carte (§4.3).
  **Attendu** :
  - une ligne dans B-ADR-4 point 2 : index imposé, raison, et « tout renommage de cet index par une migration Doctrine impose de modifier `BY_LIST` » ;
  - de préférence, un test qui lit `information_schema.STATISTICS` sur le schéma des IT et échoue si l'index n'existe pas sous ce nom pour `list_id`.
- **m2 — Cycle résiduel par verrous d'intervalle.** Le message de `596ca89` et la Javadoc de `JdbcCardCommands.java:23-34` affirment que les verrous sont limités aux entrées de la liste. Or, sur une liste **vide**, le `COUNT … LOCK IN SHARE MODE` pose un verrou d'intervalle S sur l'intervalle qui précède la première entrée suivante dans l'ordre de `list_id`. Ce même intervalle reçoit aussi les cartes ajoutées en fin de la liste non vide précédente, et celles de toute autre liste vide d'identifiant intermédiaire.
  - Scénario : deux créations de carte sur deux **tableaux différents**, dont les listes ont des `list_id` voisins et sont vides ou en fin de plage. Les verrous `board` ne les sérialisent pas. Chacune pose un verrou S sur l'intervalle, puis attend l'intention d'insertion de l'autre, ce qui donne une 1213.
  - Le problème n'est pas régressif : le parcours de la clé primaire produisait le même cycle, en pire. La reprise l'absorbe (3 essais).
  - Ce cycle découle de la sémantique d'InnoDB ; je ne l'ai **pas** reproduit.
  - **Attendu** : nuancer la Javadoc (« verrous de ligne limités à la liste ; verrou d'intervalle partagé possible avec les listes voisines dans l'ordre de `list_id`, absorbé par la reprise »). Si la CI montre encore des épuisements, envisager un `COUNT` non verrouillant sous le verrou de liste, ou un IT ciblé sur des listes vides voisines appartenant à deux tableaux.
- **m3 — Test 5 en « skipped ».** `backend/tests/Controller/InternalNotificationsRetryTest.php:247-249` est le seul test qui exerce réellement le chemin `close()`. Les tests 1 à 4 injectent l'erreur par `SIGNAL` dans un déclencheur : seule l'instruction est annulée, le savepoint survit, donc pas de 1305 ni de `close()`.
  - MariaDB 11.8 est utilisée partout : `docker-compose.yml:21,134` épinglé par digest, `backend.yml` via le service `database` de compose, `phpunit-code.sh`, Testcontainers. La branche « skipped » est donc inatteignable aujourd'hui.
  - Mais si l'image régressait, cette branche ferait taire en silence la seule preuve du correctif. `phpunit.dist.xml` n'a pas `failOnSkipped`.
  - **Attendu** : remplacer `markTestSkipped` par un échec explicite (`self::fail('MariaDB ≥ 11.6 exigée : …')`), ou ajouter `failOnSkipped="true"`.
- **m4 — Jeu de reprises de `addComment` non fixé par un test.** `services/board-service/src/main/java/com/taskora/board/application/service/AddCommentService.java:70` : aucun test ne vérifie le jeu de reprises, ni avant ni après `1d88301`. C'est sans effet aujourd'hui, puisque le filtre de `JdbcUnitOfWork` garantit le comportement.
  - **Attendu** (facultatif) : un test unitaire qui vérifie que `addComment` ne déclare que `ATTACHMENT_STORAGE_KEY_DUPLICATE`.
  - Pour information : un auteur supprimé pendant la requête donne une 500 (1452 sur `FK_9474526CF675F31B`), comme avant la boucle. Ce cas limite relève de la bascule identity, pas de T4.

## 6. Intégrité des tests

- `git diff aefd378..HEAD -- 'services/**/src/test/**'` ne touche que les 3 fichiers apportés par la fusion. Ils sont **identiques à `origin/main`** (diff vide). Aucun test de T4 n'est modifié.
- `backend/tests/**` : un seul fichier, `InternalNotificationsRetryTest.php`, **nouveau** (`c9bf698`), commité **avant** le correctif `da95406`.
- `frontend/e2e/**` : `54fa400`, autorisé par Paul et revu par FrontReviewer.
- Aucun `pom.xml`, workflow CI, `phpunit.dist.xml`, seuil JaCoCo ni configuration Surefire ou Failsafe n'est modifié dans le périmètre.
- Aucun `@Disabled`, aucune exclusion, aucun code de production conditionné aux tests. Le seul `markTestSkipped` ajouté est celui du test 5 (m3), et il n'a pas été déclenché (`skipped="0"`).

## 7. Compteurs

| Catégorie | Nombre |
|---|---|
| Bloquants | 0 |
| Majeurs | 0 |
| Mineurs | 4 (m1 à m4) |
| Outils en échec | 0 |
| Outils non disponibles | 1 (Sonar, couvert par la CI `board-sonar`) |
