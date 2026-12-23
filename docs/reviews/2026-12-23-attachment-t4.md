# Revue — attachment-service, tranche T4 (lots A à E)

BackReviewer, 23/12/2026. Périmètre : `git diff 29db8a7...3b3788d`.

## 1. Verdict

| Lot | Verdict | Motif |
|---|---|---|
| A — inspection, libération | **REFUSÉ** | un changement proposé par `rewrite:dryRun` sur du code neuf (B1) |
| B — miniature | **ACCEPTÉ** | |
| C — Symfony | **ACCEPTÉ** | PHPUnit non exécuté par cette revue (§6) |
| D — board | **ACCEPTÉ** | |
| E — nginx, compose, scripts, CI | **REFUSÉ** | à `3b3788d`, la CI appelle des classes absentes (B2) |

Aucun défaut majeur de comportement trouvé dans le code de production.

## 2. Contrôles outillés

| Contrôle | Commande | Résultat |
|---|---|---|
| Formatage | `./mvnw -o -pl attachment-service,board-service -am spotless:check` | OK |
| Style | idem, `checkstyle:check` | OK, 0 violation |
| Nullité et typage | `clean compile -Pquality -DskipTests -DskipITs` | OK |
| Refactorings | `clean test-compile rewrite:dryRun` | **1 changement proposé** (B1) |
| Tests attachment ciblés | `clean verify -Djacoco.skip=true`, classes T4 et `ArchitectureTest` | OK, IT : 82 tests, 0 échec, 0 ignoré |
| Tests board ciblés | idem : configuration de stockage et de notification, adresse fixe, nginx statique, architecture | OK, 56 unitaires et 23 IT, 0 échec |
| nginx | `nginx-routing-storage-internal.sh`, `nginx-routing-notification-internal.sh` | OK, tous les cas |
| `InternalCaller` | script PHP jetable, matrice des secrets (sans Dotenv) | conforme à SC-ATTACH-068, aucun secret journalisé |
| Couverture JaCoCo | | **non mesurée** (lancements ciblés, JaCoCo désactivé) |
| Sonar | | **non exécuté** (aucune pile démarrée) |
| OWASP Dependency-Check | | **non exécuté** ; aucun `pom.xml` ni `composer.json` modifié |
| PHPUnit | | **non exécuté** : `tests/bootstrap.php` charge un `.env` |
| `attachment-compose-check.sh` | | **non exécuté** : commande bloquée par le mode automatique, non relancée |
| `attachment-compat.yml` | | **non exécuté** (pile compose interdite) |

## 3. Bloquants

**B1 (lot A)** — `services/attachment-service/src/main/java/com/taskora/attachment/adapter/in/web/InternalStorageController.java:80`.
`rewrite:dryRun` propose `ReplaceLambdaWithMethodReference`. Attendu : `found.map(InternalStorageController::json)`. Le build reste vert ; le blocage vient de la règle de revue.

**B2 (lot E)** — `.github/workflows/attachment-compat.yml:102-103` (appels aux lignes 255 à 380).
Les étapes T4 lancent `T4MirrorCompatibilityTest`, `ReleaseCrossReplayCompatTest` et `AttachmentRoutingT4CompatTest`, absentes à `3b3788d`. Scénario : la garde de `docker/compat-runner/compat-run.sh:87` signale « rapport absent » et le job `attachment-compat` de la PR échoue. SC-ATTACH-069 n'a alors aucun test.
Attendu : intégrer les classes. Le commit `eee8e58` (« classes compat »), arrivé sur `feat/attachment-t4` pendant la revue (11 h 24), les ajoute et modifie `compat-run.sh`. **Il n'est ni relu ni exécuté ici** : il faut le fusionner, le relire, puis obtenir la CI verte.

## 4. Mineurs

1. `EnsureThumbnailService.java:107-127` et `WebpThumbnailGenerator.java:51-61` : la place de miniature (2) est tenue pendant le téléchargement puis pendant l'attente d'un décodeur partagé avec les envois (jusqu'à 30 s). Scénario : deux gros envois en cours de décodage ; l'appel interne dépasse les 4 s de board et les 5 s de nginx, et les appels suivants reçoivent `thumbKey: null` au bout de 3 s. Effet : couverture sans miniature, l'original sert.
2. `EnsureThumbnailService.java:113` : l'original (jusqu'à 100 Mio) est téléchargé à chaque appel quand aucune miniature n'est possible (plus de 60 Mpx, image corrompue). Parité avec `Uploads::thumbnailFor`.
3. `LocalObjectStorage.java:191-198` et `S3ObjectStorage.java:211` : une racine locale absente, ou un compartiment S3 inexistant (404 sur `HeadObject`), est rendu « absent ». Scénario : `inspect` répond 200 avec `null`, et le commentaire est refusé comme fichier introuvable au lieu d'un 503. Comportement de T1 ; le `storage-check` de l'étape 1 du §8 couvre le déploiement.
4. `LocalObjectStorage.java:164` : `download` suit les liens symboliques sans le contrôle de racine de `realFile` (DV-9). La miniature interne emprunte ce chemin. Exige un accès en écriture au volume.
5. `StorageEndpointProperties.java:59-61` et `InternalCaller.php:117-118, 142` : avec `NOTIFICATION_INTERNAL_URL` vide, board ne reçoit pas le secret de notification. Scénario : nouveau secret de stockage égal à celui de notification ; board démarre, `api` ignore le nouveau secret, `release` répond 401 et le message passe `FAILED`. La sonde de l'étape 4 du §8 (nouveau secret sur `api:80`) l'arrête avant la recréation de board : ne pas la sauter.

## 5. Intégrité des tests

- `d41a64e`, `4fae85f`, `a21e835`, `1378b90`, `d95c526` ne modifient aucun test.
- Depuis `966bd6d` : seuls changent `EnsureThumbnailIT` (`ac4489e`, ajout) et des tests board (`462acdf`, `8129247`).
- Depuis `78b9928` : aucun changement sous `backend/tests`.
- Tests préexistants modifiés : les trois du §6 seulement (`NginxClaimListenerStaticTest`, `nginx-routing-notification-internal.sh`, `attachment-compose-check.sh`). La liste exacte reste exacte ; le chemin remplacé reste en 404 ; l'exception d'`api` est compensée par des contrôles de porteurs.
- Aucun `@Disabled`, aucune exclusion, aucun seuil modifié, aucun code de production conditionné aux tests.

## 6. Points contrôlés à la lecture et limites

- Secret avant méthode, route et corps ; `MessageDigest.isEqual(attendu, reçu)` en temps constant ; chaîne `/api/**` inchangée hors `@Order(2)`.
- Reçu écrit après la suppression, aucun reçu en cas d'échec ; clé hors motif jamais transmise ; rejeu croisé sans effet nuisible (tables distinctes, clés jamais réutilisées).
- Aucun stockage ni décodage en transaction ; requêtes paramétrées ; `thumb_key` seule colonne écrite ; journaux sans clé ni secret.
- Coûts en temps et en mémoire : aucune analyse quadratique trouvée (corps JSON, déduplication, sonde d'en-tête, EXIF, marqueurs JPEG, motif de clé).
- nginx et compose : emplacements et limites conformes ; variables vides, board garde l'ancienne adresse et l'ancien secret (test) ; la substitution compose est lue, non exécutée.
- Non vérifié : suites complètes T0 à T3, couverture, Sonar, CVE, PHPUnit, compose, passes compat, miroir, répétition du §8, mémoire sous charge.

## Contre-revue (23/12/2026, à `04c0af6`)

BackReviewer. Périmètre : `git diff 3b3788d..HEAD`, hors apports de `main` (fusion `f90dadc`, sans résolution de conflit).

### Verdict : ACCEPTÉ (lots A à E). Aucun bloquant, aucun majeur.

- **B1 levé** : `InternalStorageController.java:80-81` utilise la référence de méthode ; `rewrite:dryRun` ne propose aucun changement.
- **B2 levé** : classes intégrées ; CI de la PR #82 verte à `04c0af6`, `attachment-compat` compris (S3 et local : miroir 72 cas, rejeux 7, routage 6 en B4 et 6 en C4, aucun ignoré ; appels de board servis en 200 ; outbox `PENDING = 0`, `FAILED = 0`).
- **Mineur 3 levé** : compartiment ou racine absents et sonde en échec (403, 500, 503, coupure, délai) → erreur, jamais « absent » ; rien n'est mémorisé après un échec. Mémoire de 30 s conforme à la décision de Paul. `HEAD /content` garde son 404 si le contenant est absent. Appelants d'`info` : `inspect`, `HEAD /content`, `StorageCheckService` (objet présent, donc sans sonde).

### Exécuté

| Contrôle | Résultat |
|---|---|
| `spotless:check`, `checkstyle:check` (attachment et dépendances) | OK |
| `clean compile -Pquality` | OK |
| `clean test-compile rewrite:dryRun` | aucun changement |
| `clean verify -Djacoco.skip=true`, sélection | 28 unitaires et architecture, 211 IT, 0 échec, 0 ignoré |
| CI (`gh`) | build (`verify`), qualité, Sonar, Trivy, compose-check, compat, PHPUnit : verts |

### Classes compat (`eee8e58`, `8a48a2c`, `07fc72a`)
- Comparaisons réelles : statut et corps JSON décodé entre les deux amonts ; miniature : présence, dimensions et `thumb_key` en base.
- Divergences : seul le type des fichiers non affichables est masqué (DV-7, local) ; DV-6 et DV-12 ont leur test ; DV-28 à DV-31 hors corpus. Aucun écart masqué trouvé. En local, le type rendu par attachment-service pour txt, csv et svg n'est pas affirmé (couvert par DV-7).
- Purge : cinq objets présents avant, attendus absents après ; l'appel de board est constaté dans le journal de l'écoute 8088.
- Hors compat : charge continue et nouvelle bascule de SC-ATTACH-069 (répétition du §8).

### Délai d'`inspect`
Conforme à la lettre du §2.2 (échéance vérifiée avant chaque clé). La formule « 500 à 2,5 s » de DV-31 n'est vraie qu'entre deux clés : un appel lent peut durer jusqu'aux délais S3 (connexion 5 s, lecture 60 s, tentative 300 s, avec rejeux sur `HEAD`), et l'échéance n'est pas revérifiée après la dernière clé. Côté board : abandon à 3 s, 503, aucun commentaire écrit (inspection hors transaction) ; même effet que DV-31 pour l'utilisateur. attachment-service continue seul, en lecture, et sa réponse est perdue ; nginx coupe à 5 s.

### Mineurs
1. `InspectStorageService.java:42-47` : ci-dessus. Attendu : préciser DV-31 (« vérifiée entre les clés ») ou borner l'appel.
2. `S3ObjectStorage.java:254-259` avec `ReadAttachmentContentService.java:50` : `HEAD /content` d'un objet absent, sonde en échec → 500 au lieu du 404 de T1. Cohérent avec « jamais absent », mais non écrit dans la décision et sans test sur `HEAD`. Attendu : le consigner.
3. Mineurs 1, 2 et 4 de la première revue : toujours ouverts, à reprendre avant la bascule (décision de Paul).

### Intégrité des tests
- `7ddcfcf` et `04c0af6` ne modifient aucun test.
- `82bd78a` et `c1b3436` : ajouts seuls ; ils vérifient l'erreur, l'absence de clé dans les journaux et la durée de 30 s.
- `07fc72a` : réécritures équivalentes, aucune assertion perdue. Depuis `c1b3436`, seuls `T2Tmp*` changent, apportés par `main`.
- Aucun `@Disabled` ni exclusion ajouté.

### Non vérifié
Tests `compat` en local, PHPUnit en local, couverture mesurée ici, OWASP Dependency-Check (`attachment-security` sauté ; aucun `pom.xml` modifié par la tranche), images et compose en local, répétition du §8.

Note : la copie `wt-attach-t4-cd` était sur la branche `feat/attachment-t4-cd` à `3b3788d` ; détachée sur `04c0af6` pour cette contre-revue (branche inchangée).
