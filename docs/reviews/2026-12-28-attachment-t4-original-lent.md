# Revue : attachment-service, original à lecture lente (PR #106)

BackReviewer, 28/12/2026. Périmètre `git diff 066f627..83da97b`, et contrôle de la fusion `066f627`.

## 1. Verdict : ACCEPTÉ

Aucun bloquant, aucun majeur, cinq mineurs. Le verdict suppose la CI de la PR verte (Sonar, couverture, CVE, suite complète : non lancés ici).

L'exigence est tenue (`EnsureThumbnailService.java:118-130`) : budget épuisé avant le téléchargement, `null` sans téléchargement ; épuisé après, un seul essai de décodeur avec une attente nulle. La Javadoc d'`InspectStorageService` dit « entre deux clés ».

## 2. Constats demandés

### Ce qui borne le temps ajouté, la place et le décodeur

| Étape après un téléchargement tardif | Tenu | Borne réelle |
|---|---|---|
| Attente d'un décodeur | place | nulle |
| Décodage, réduction, encodage | place et décodeur | aucune en durée ; seulement en taille (60 Mpx, 12,6 Mpx pour WebP et JPEG non séquentiel, 32 Mio pour WebP) |
| `put` de la miniature | place (décodeur déjà rendu) | pas de délai global : connexion 5 s, inactivité 60 s, 300 s par tentative, rejeux par défaut du SDK |
| Écriture de `thumb_key` ; si course perdue, relecture et `deleteMany` | ni place ni décodeur | connexion Hikari (aucun réglage, 30 s par défaut), verrou de ligne, délais S3 |

Board abandonne à 4 s et nginx à 5 s : la réponse tardive est perdue, mais `thumb_key` est écrite, ce qui est le but de la décision.

### Décodeurs partagés avec les envois
Les appels tardifs décodent désormais au lieu de renoncer : ils peuvent tenir un ou deux décodeurs pendant qu'un envoi attend (30 s au plus, puis pas de miniature). Deux places au plus, comme avant, pour les appels à la demande. Si S3 est lent en écriture, les deux places restent tenues pendant le `put` et les autres appels rendent `null` après 3 s. C'est la conséquence attendue de la décision.

### `tryAcquire(0)` sur le sémaphore équitable
La forme temporisée (`WebpThumbnailGenerator.java:77`) respecte la file. Sonde jetable (JDK 25) : permis libre sans file, `true` ; un permis libre avec un fil en file, `false` (la forme sans délai, elle, double la file). Un appel tardif ne passe donc jamais devant un envoi qui attend.

### Courses et fuites
Aucune trouvée. Place, décodeur, copie temporaire et WebP sont rendus en `finally`. Deux appels tardifs sur la même image : première clé retenue, l'autre objet retiré (DV-28) ; ligne supprimée entre-temps : 404 et objet retiré (chemins inchangés).

### Fusion `066f627`
Son arbre est identique à la fusion automatique de `ac06148` et `8483244` (`git merge-tree`, sans conflit). Seul `backend-hexagonal.md` était modifié des deux côtés. Rien n'est perdu. `LocalObjectStorageSymlinkTest`, `attenteMax` et `ImageHeaderProbe` sont présents.

## 3. Contrôles

| Contrôle (`services/`, `-pl attachment-service -am`) | Résultat |
|---|---|
| `spotless:check checkstyle:check` | OK |
| `clean compile -Pquality` | OK |
| `test-compile rewrite:dryRun` | aucun changement |
| `verify -Djacoco.skip=true`, architecture, `*Thumbnail*`, `InspectStorage*IT` | 166 unitaires et architecture, 92 IT, 0 échec |
| Nouveaux tests sur le service de `066f627` (copie jetable) | 2 rouges (un unitaire, un IT), les témoins restent verts |

Stabilité (lecture, une exécution sous macOS) : le cas unitaire laisse 1 s à une lecture d'en-tête en mémoire ; les IT laissent 3 s à une lecture locale et 2,5 s après le téléchargement. Faux rouge improbable, même sur un runner lent ; pas de faux vert relevé.

## 4. Mineurs

- **m1. ADR incomplet sur les bornes** (`docs/architecture/backend-hexagonal.md:1115-1116`). « Seulement un décodage, un encodage et un `put` » omet l'écriture de `thumb_key` (et la relecture, la suppression d'une course perdue). La « Limite » ne cite pas le `put`, et ne dit pas qu'il n'a pas de délai global. Attendu : compléter d'après le tableau du §2.
- **m2. ADR trop affirmatif** (`docs/architecture/backend-hexagonal.md:1116`). « Obtient sa miniature dès qu'un décodeur est libre » suppose aussi une image décodable et un `put` réussi. La liste « restent sans miniature » omet ces cas ; le seuil de 3 s avant téléchargement compte l'attente d'une place en plus de l'en-tête. Attendu : « peut obtenir », et liste complétée.
- **m3. Contrat interne non mis à jour** (`docs/contracts/openapi/attachment-service.internal.yaml:38-39`, et DV-29 ligne 54). « Attente ≤ 3 s, puis `thumbKey: null` » ne dit pas qu'après un téléchargement tardif un décodeur libre est pris, ni que la réponse peut alors dépasser 3 s avec une clé. Attendu : une phrase.
- **m4. Équité non verrouillée par les tests** (`WebpThumbnailGenerator.java:77`). Mutant essayé : `tryAcquire()` quand l'attente est nulle ; les 2 tests unitaires et les 6 de `EnsureThumbnailBudgetIT` restent verts, alors que ce mutant double les envois en file. Attendu : un test du générateur avec un envoi en file.
- **m5. Javadoc d'`inspect`** (`InspectStorageService.java:18-19`). « La dépasser fait échouer toute la requête » est faux si le dépassement se produit sur la dernière clé (ou la seule) : l'échéance n'est lue qu'au début de chaque tour (ligne 47). Attendu : « un dépassement constaté entre deux clés ».

## 5. Intégrité des tests

`git diff 71603b4..HEAD` sur les tests, les `pom.xml` et `.github` : vide. Le commit de tests n'ajoute que des cas ; aucun `@Disabled`, exclusion ni seuil modifié. Aucun code de production conditionné aux tests. Domaine et application : aucune dépendance nouvelle (ArchUnit vert). Aucun point d'accès ni journal modifié.

## 6. Non vérifié

- Sonar, couverture JaCoCo, OWASP Dependency-Check, suite complète et Linux : CI.
- Durées réelles d'un décodage aux limites de taille et d'un `put` S3 lent ou en panne ; nombre de rejeux du SDK (lu dans la configuration, non mesuré).
- Envois concurrents avec des appels tardifs en charge.
- Les deux échecs d'IT propres à macOS (`LocalObjectStorageIT.localFileDelivery`, `LocalDeliveryIT.differentCaseFileAbsent`) : non rejoués.
