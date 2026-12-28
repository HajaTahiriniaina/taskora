# Revue : import T2, levée de M1 et M2 (PR #108)

Rédigée le 27/12/2026 par BackReviewer. Branche `fix/import-t2-verrous`, HEAD `f98d2b4`, base `f101a82`.

## Verdict : ACCEPTÉ

Aucun bloquant. Huit mineurs.

M1 et M2 sont levés à travers l'application. Aucun cycle de verrous ni 500 reproduit.

Mention de chaque point : **prouvé** (exécuté), **lu** (code ou documentation), **déduit** (raisonnement).

## 1. Outils

| Contrôle | Où | Statut |
|---|---|---|
| `spotless:check`, `checkstyle:check` (import, attachment) | local | verts |
| `-Pquality verify -DskipTests` (nullité) | local | verts |
| `rewrite:dryRun` | local | aucun changement proposé |
| CI, run 52140967510 sur `f98d2b4` | GitHub | terminée : 30 verts, 0 rouge, 13 ignorés, `ci-gate` vert |
| `import-build (verify)` | CI | vert, dernier bilan 466 tests sans échec, seuils de couverture atteints |
| `import-sonar` | CI, SonarCloud | porte passée, 0 signalement, 0 hotspot, couverture du code neuf 100 % |
| `attachment-sonar` | CI, SonarCloud | porte passée, 0 hotspot, **1 signalement nouveau** (m5) |
| Dependency-Check (`*-security`) | CI | **non exécuté** (ignoré) ; aucun `pom.xml` modifié |

Tests locaux sur une copie de HEAD (Testcontainers) : 124 tests d'import (abandon, lot 2, privilèges), 5 tours, tous verts.
`TrelloImportAfterSymfonyIT` : vert.

## 2. M1 et M2 (prouvé)

- Ancien code (`f101a82`) avec les tests du lot 1 : **9 rouges sur 27** (`TrelloAbandonLocksIT` 6 sur 6,
  `TrelloAbandonTailLocksIT` 3 sur 21), avec des erreurs 1205 et 1213. Les 18 verts gardent la nouvelle forme contre
  une régression.
- HEAD : tous verts.
- Libération de page remise en `IN (…)` : 7 rouges.
- Garde de `owner` retirée de la suppression ou de la libération, ou garde de statut retirée : au moins un test rouge à
  chaque fois.

## 3. Ordre des verrous

| Sonde hors dépôt | Résultat (prouvé, MariaDB 11.8.9, REPEATABLE-READ) |
|---|---|
| `DELETE … EXISTS` pendant que la prise est tenue ailleurs | il attend la **prise** sans tenir la ligne de la file : la sous-requête (`const`) passe d'abord |
| Prise expirée reprise par un transfert au milieu d'un abandon | 200 et 200, aucune erreur SQL ; les lignes restent en file, rien n'est perdu |
| Lecture partagée puis libération exclusive, avec en attente une prise, une libération ou `deleteExpired` | MariaDB accorde la montée de verrou, pas d'interblocage |
| Second abandon sur la même page pendant la suppression | 200 et 200 |
| Libération non validée et deux prises simultanées du même fichier, 200 essais | aucune erreur |
| 25 tours de 4 abandons et 3 passes simultanés | 175 réponses 200 |
| 40 tours d'un abandon et 6 `retry` simultanés | 280 réponses 200 |

**Un 500 est-il possible ?** Aucun chemin trouvé. Restent, en théorie (déduit) : une attente de verrou de plus de 50 s,
ou un interblocage entre `retry` (index secondaire puis clé primaire) et la suppression (ordre inverse), non reproduit et
antérieur à cette PR. Dans les deux cas, la transaction d'import est annulée après l'écriture de board : les lignes
restent, `finally` rend les prises, et le rejeu est idempotent. Aucune perte.

**Lots avec le pilote 3.5.11 (prouvé)** :

| Lot | Envoi | Échec d'une ligne sur 3 (attente de verrou) |
|---|---|---|
| `DELETE`, hors transaction | 3 instructions | les 2 autres lignes sont supprimées, `BatchUpdateException` |
| `DELETE`, en transaction | 3 instructions | `BatchUpdateException`, le `ROLLBACK` rétablit les 3 lignes |
| `INSERT` | 1 instruction groupée | tout échoue |

**Correction fonctionnelle** : aucune ligne perdue ni prise d'autrui supprimée (tests et mutations ci-dessus). Un
abandon complet d'une page de 500 sur 5 000 lignes prend 415 ms et environ 500 `fsync` (prouvé, Mac).

## 4. Bloquants

Aucun.

## 5. Mineurs

**m1. `deleteExpired` fait encore attendre entre tableaux (prouvé).**
`services/import-service/.../adapter/out/persistence/JdbcFileClaim.java:52-54`. Ce `DELETE` parcourt toute la table des
prises. Quand la passe d'un autre tableau le lance pendant la suppression d'une page, il attend la prise lue par cette
transaction en gardant les verrous déjà pris : la libération et la nouvelle prise d'un troisième fichier, d'`id`
inférieur, d'un autre tableau échouent alors en 1205 (délai de sonde : 1 s). L'attente dure le temps de la transaction
(déduit : sans effet visible). Antérieur à la PR. I-ADR-14 point 6 dit « une instruction par ligne » sans citer cette
exception. Attendu : l'écrire dans l'ADR, ou supprimer les prises expirées une par une par clé primaire.

**m2. Trois précautions ne sont protégées par aucun test (prouvé).** Mutations restées vertes (30 tests) :
prise de page par `batchUpdate` (`JdbcFileClaim.java:102-104`) ; `deleteAbandoned` revenu à l'ancien `IN (…)` ;
tri des `id` retiré (`JdbcFileClaim.java:136`, `JdbcTrelloImportFile.java:95`). Pour `deleteAbandoned`, ma sonde de
l'ancienne forme ne bloque aucune écriture tierce (6 cas, plan `eq_ref`) : le commentaire
`JdbcTrelloImportFile.java:87-89` énonce un risque non démontré. Attendu : un test par précaution (fichiers sur
plusieurs cartes pour le tri), ou un commentaire qui dit « par prudence ».

**m3. Commentaire de test inexact (lu).** `TrelloCrossWritesIT.java:17-18` : « `done` et `::fail`, vérifiées dans le
PHP ». Seul `done` est extrait ; de `fail`, seul le message du transfert est cherché.

**m4. Portée des tests du lot 2 (lu).** Ils ne sont pas tautologiques pour le service Java, mais le côté Symfony est
réécrit : l'agrégation de `stats` et la requête de `failures` dans `TrelloRoutingStateIT`, les écritures dans
`TrelloCrossWritesIT` et `TrelloSwitchDuringCopyIT`. « L'état que Symfony calcule » promet plus. La spécification le
dit ; le tableau IT2-5 (« même état lu que Symfony ») devrait le répéter. `eachRouteInItsOwnTranche` prouve les motifs
du contrat, pas nginx.

**m5. Signalement SonarCloud nouveau (prouvé).** `TrelloImportAfterSymfonyIT.java:45`, `java:S8786` (expression à
retour arrière super-linéaire), MAJOR, code smell dans un test. La porte passe. Attendu : simplifier l'expression.

**m6. Échéance de 45 s et 500 validations (déduit).** `AbandonFilesService.java:58-70`. La prise n'est pas
interruptible. Au-delà d'environ 90 ms par validation, la page est prise après l'échéance : réponse 200, rien d'écrit,
rien au journal, à chaque essai. Juste en dessous, board reçoit un délai minime et la réponse est 500. Loin des mesures
actuelles. À couvrir par la mesure de répétition déjà demandée (IT2-5).

**m7. `useBulkStmts` n'est interdit que par la documentation (lu).** `ConfigurationGuard` ne refuse pas ce paramètre
dans `IMPORT_DB_URL`. Attendu : le refuser au démarrage.

**m8. Bloc zsh de Q-T2-3** (`docs/specs/phase-6-import-workorder-t2.md`).
- Une redirection `//autre.hôte/…` s'affiche « adresse relative » (prouvé) : l'hôte est perdu, et le tableau ne
  prévoit pas cette ligne. Attendu : traiter `//` comme une adresse absolue.
- Si le Terminal a `set -x` actif, le jeton est tracé à l'écran (déduit). Attendu : `setopt noxtrace` en tête du
  sous-shell.

## 6. Documentation

- I-ADR-14 point 6 : conforme au code et aux sondes, sous réserve de m1.
- Q-T2-3 : les affirmations sur `TrelloFileTransfer.php` et sur `Authorization` envoyé à chaque saut par
  `HttpTrelloClient` sont exactes (lu).
- **Bloc zsh essayé** (zsh 5.9, curl 8.7.1, serveur TLS local factice, identifiants factices, jamais Trello) :
  `Authorization` n'arrive qu'à `trello.com` ; il est retiré sur les redirections vers un seau, `api.trello.com` et
  d'autres hôtes ; aucun secret dans les arguments de `curl` ; seuls statuts et hôtes s'affichent, sans chemin ni
  signature ; une adresse inattendue n'envoie rien (prouvé). Aucun fichier écrit (lu : `-o /dev/null`, `-K -`).

## 7. Intégrité des tests

- `git diff b69dee0..5824fc1 -- ':(glob)services/*/src/test/**'` : **vide**. Le commit de code ne touche que 3 fichiers
  de `src/main`.
- `f4fad44`, postérieur au code : horloge figée dans le seul `timeLimit`, reprise après chaque test ; assertions et
  bornes 44 s et 46 s inchangées. Pas d'affaiblissement.
- Depuis `f101a82` : 2 lignes de test retirées, toutes deux dans l'horloge de `TransferTestBase`. Aucun `@Disabled`,
  seuil, exclusion, `pom.xml` ni workflow modifié.
- Déterminisme des portes (`JdbcGates`) : 5 tours verts. Deux tests ignorent le résultat de `awaitLockWaitOrEnd` :
  voulu, l'attente n'est pas exigée.

## Non vérifié

Symfony exécuté face à ces écritures, commutation nginx et compose (RB4, RB5), volume réel de la file, disque lent,
`useBulkStmts=true`, Dependency-Check, comportement réel de Trello, saisie interactive du bloc (essayé par tube).
