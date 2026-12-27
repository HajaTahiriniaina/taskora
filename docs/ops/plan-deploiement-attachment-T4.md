# Plan attachment-service : bascule de T4 (port de stockage de board) et retour arrière

Auteur : Manuel (DevOps), 24/12/2026. Statut : **plan, rien n'est lancé**. Références : [ordre de travail T4](../specs/phase-4-attachment-workorder-t4.md) §8, [revue](../reviews/2026-12-23-attachment-t4.md), [demande CI](../ci/requests/attachment-t4.md), [plan T3](plan-deploiement-attachment-T3.md), D-SURV-ESSAI dans [decisions.md](../specs/decisions.md).

D-SURV-ESSAI remplace les échéances T+1 h et T+4 h du §8 de l'ordre de travail.

## 0. Ordre imposé

DC (images, secrets, `board` sur l'adresse fixe, amont T4 à `api:80`) → T1 → T2 → T3 basculée, essayée et conforme → **mineurs du §7 levés** → **T4**. Retour arrière dans l'ordre inverse : **T4 d'abord**.

## 1. Ce que la tranche bascule

Une seule clé, `ATTACHMENT_T4_UPSTREAM`, lue par les trois emplacements de l'écoute interne 8088 :

| Appel de `board` | Délai de board | Si l'appel échoue |
|---|---|---|
| `POST /internal/storage/inspect` | 3 s | commentaire avec fichier → 503, rien n'est écrit |
| `POST /internal/attachments/{id}/thumbnail` | 4 s | l'original sert de couverture |
| `POST /internal/storage/release` (outbox `symfony-storage`) | 20 s | 404, 413, 5xx, délai : rejoué ; **400, 401, 409 : `FAILED`, définitif** |

`board` n'est pas recréé à la bascule : il appelle déjà `web:8088` depuis DC.

## 2. Effets sur les données

- `taskora.attachment.thumb_key` posée à la demande ; objets `thumb.webp` écrits.
- **Suppression définitive** d'objets du stockage par `release` (purges et suppressions de `board`).
- `attachment.internal_event_receipt` : un reçu par `eventId` traité. Symfony a sa propre table : un message rejoué d'un côté à l'autre est sans effet (clés jamais réutilisées).
- Clé hors motif : jamais supprimée par `attachment-service` (DV-6). La bascule exige `V-ATT1` = 0 sur les trois compteurs (D-ATT-T4-3).
- Écarts acceptés : DV-28 à DV-31.
- Aucune migration, aucun `GRANT`.

## 3. Retour arrière, et ce qui reste après

```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T4_UPSTREAM=api:80
```
puis `.env` racine (vous seul) : `ATTACHMENT_T4_UPSTREAM=api:80`. **Rien d'autre** : `board` n'est pas recréé, les messages en attente partent vers Symfony.

Restent après un retour : les miniatures créées (utilisées par Symfony), les objets supprimés (définitivement), les reçus. **Interdit tant que `board` utilise le nouveau secret** : remettre une image d'`api` ou de `web` d'avant DC (`release` perdu par 401, commentaires avec fichier en 503).

**Si un message `symfony-storage` passe `FAILED`** : corriger la cause, puis le remettre en `PENDING` (autorisé par D-ATT-T4-4, avec compte rendu).

## 4. Bascule

```
DRY=1 bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/go-attachment-t4.sh
bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/go-attachment-t4.sh
```
Portes propres à T4 : `verify=check` d'`attachment` avec les trois `V-ATT1` à 0 ; outbox de `board` sans `FAILED` ; révision de l'image en service (§7) ; les sondes du §6 vertes sur `api:80`, `attachment:8080` et `web:8088`.

## 5. Essai réel (environ 5 min)

Sur une **carte de recette créée pour l'essai** (elle sera détruite) :

1. **Envoi** : publiez un commentaire avec une image collée d'au moins 1000 pixels de large (appel `inspect`).
2. **Couverture** : choisissez cette image comme couverture (appel `thumbnail`).
3. **Suppression** : archivez la carte dans la corbeille, puis supprimez-la **définitivement** (appel `release`, dans la minute).

Puis `bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/check-attachment-t4.sh essai`. Il exige depuis la bascule les trois appels de `board` servis en 200 par `attachment` (journal de l'écoute 8088), un reçu de `release` écrit par `attachment-service`, et une outbox `symfony-storage` sans `PENDING` ni `FAILED`.

## 6. Besoins du déploiement commun (DC)

DC pose les images et les secrets, amont T4 laissé à `api:80`. L'ordre ci-dessous est imposé : un `401` sur `release` serait définitif.

1. `.env` racine (vous seul) : `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` (32 caractères au moins, distinct de tous les autres, **notification comprise**) ; `STORAGE_INTERNAL_URL=http://web:8088` (c'est elle qui fait transmettre le secret à `board`).
2. `attachment` : image du commit gelé, **construite avec sa révision** : `docker compose --profile attachment build --build-arg SOURCE_REVISION="$(git rev-parse HEAD)" attachment` (A-ATT-27, étiquette `org.opencontainers.image.revision` ; 40 caractères, jamais `unknown`) ; `--attachment.storage-check` vert. DC relève ce commit : `docker image inspect taskora-attachment --format '{{index .Config.Labels "org.opencontainers.image.revision"}}'`.
3. `api` : **recréé** avec la nouvelle image (lot C, second secret accepté sur les trois chemins de stockage seulement).
4. `web` : **nouvelle image** avec les trois emplacements 8088 ; `ATTACHMENT_T4_UPSTREAM=api:80`.
5. **Sondes sans effet** (tableau ci-dessous). Un seul écart : arrêt, `board` n'est pas touché.
6. `board` : **recréé une fois** avec la nouvelle image (lot D) et les deux variables. Il refuse de démarrer si une seule est posée ou si le secret est court ou réutilisé.
7. Recette par l'adresse fixe, encore servie par Symfony : commentaire avec fichier, couverture, suppression définitive d'une carte de recette ; outbox `symfony-storage` : `PENDING = 0`, `FAILED` sans hausse.

| Sonde, avec le nouveau secret, vers `api:80`, `attachment:8080` puis `web:8088` | Attendu |
|---|---|
| `POST /internal/storage/inspect` avec `{}` | **400** `Le champ "keys" est obligatoire.` |
| `POST /internal/storage/release` avec `{}` | **400** `Le champ "eventId" est obligatoire.` |
| `POST /internal/attachments/2147483647/thumbnail` | **404** |
| la même **sans** secret | **401** (nginx rend aussi 404 sur un chemin inconnu : seul le 401 prouve le relais) |

Le secret reste dans les conteneurs : il est lu par le `curl` lancé dans `api` (`$INTERNAL_SECRET_BOARD_TO_ATTACHMENT`), jamais affiché.

## 7. Mineurs à lever avant la bascule

Décision de Paul du 23/12 : les mineurs 1, 2 et 4 sont « à reprendre avant la bascule de T4 ». `go-attachment-t4.sh` le prouve sur **l'image en service** : étiquette de révision (§6) ; commit connu du dépôt ; repères des corrections présents dans ce commit (`LocalObjectStorageSymlinkTest`, `attenteMax` dans `ThumbnailGeneratorPort`, `ImageHeaderProbe` dans `EnsureThumbnailService`) ; ligne `REPETITION_ATTACHMENT_T4_COMMIT=<ce commit>` dans un compte rendu `*repetition-attachment*` (dispense : `SANS_REPETITION=1`, qui ne dispense pas des mineurs). Aucun des quatre points ne fait perdre de donnée.

| Point | Bloque la bascule ? | Motif |
|---|---|---|
| Mineur 1 : place de miniature tenue trop longtemps | **Oui, par décision.** Techniquement : non | dégradation seule (couverture sans miniature, l'original sert) |
| Mineur 2 : original retéléchargé quand aucune miniature n'est possible | **Oui, par décision.** Techniquement : non | parité avec Symfony ; coût en trafic |
| Mineur 4 : `download` suit les liens symboliques | **Oui, par décision.** Sans effet en S3 (la production) | pilote `local` seulement, et exige d'écrire dans le volume |
| DV-31 : précision | **Non** (texte) ; à consigner avant la bascule | l'effet vu par l'utilisateur est celui accepté (503 à 3 s) |

Ordre de correction (BackTesteur d'abord, puis BackCodeur ; aucun test existant modifié). Racine : `services/attachment-service/src/main/java/com/taskora/attachment/`.

**C1, mineur 4** (le plus simple).
- Fichier : `adapter/out/storage/LocalObjectStorage.java`, `download` et `openStream`.
- Comportement : passer par `realFile(key)` (liens résolus, sous la racine réelle, fichier ordinaire) ; vide → `ObjectNotFoundException` ; copie et ouverture faites sur le chemin réel.
- Test attendu, ajouté (nouvelle classe `LocalObjectStorageSymlinkTest`) : une clé dont un segment est un lien vers l'extérieur de la racine → `download` et `openStream` lèvent `ObjectNotFoundException`, la cible n'est pas écrite ; un lien qui reste sous la racine et un fichier ordinaire restent servis.

**C2, mineur 2**.
- Fichier : `application/service/EnsureThumbnailService.java`, `produce`.
- Comportement : avant `download`, lire l'en-tête par `storage.read(key)`, `ImageHeaderProbe.probe(flux)` puis `abort()` ; si l'en-tête est illisible, d'un autre type que la ligne, ou si `ThumbnailRule.plan(dimensions, taille, 1)` est vide (plus de 60 Mpx, petite image légère) → `null` sans téléchargement. Une image corrompue après l'en-tête reste retéléchargée (parité, admis).
- Test attendu (`EnsureThumbnailIT`, ajouts) : objet de plus de 60 Mpx appelé deux fois → `thumbKey: null`, aucun `download` au stockage enregistreur, aucun `put` ; image ordinaire → miniature comme aujourd'hui. Objet absent → toujours `null`.

**C3, mineur 1**.
- Fichiers : `application/port/out/ThumbnailGeneratorPort.java`, `adapter/out/image/WebpThumbnailGenerator.java`, `application/service/FileIngestion.java`, `application/service/EnsureThumbnailService.java`.
- Comportement : budget de 3 s pour tout l'appel interne (place, téléchargement, attente d'un décodeur). `ThumbnailGeneratorPort` reçoit une méthode par défaut `generate(source, plan, attenteMax)` (les doublures existantes restent compilables) ; l'envoi garde 30 s, l'appel interne passe le reste de son budget ; budget épuisé → `null`, place rendue, ligne inchangée.
- Test attendu (`EnsureThumbnailConcurrencyIT`, ajouts) : les deux décodeurs occupés par deux envois retenus → l'appel interne répond 200 `null` en moins de 4 s, sans `put` ; une fois libérés, l'appel suivant rend une clé.
- Limite à consigner : un téléchargement lent d'un original de 100 Mio n'est pas interrompu.

**C4, DV-31** (texte, BackAli et Paul).
- Fichiers : ordre de travail T4 (§2.2 et D-ATT-T4-2), description d'`inspect` dans `attachment-service.internal.yaml`, `decisions.md`.
- Texte proposé : « DV-31 : l'échéance de 2,5 s est vérifiée entre deux clés seulement ; un appel au stockage isolé peut durer jusqu'aux délais S3. board abandonne à 3 s et rend 503, sans rien écrire ; l'inspection, en lecture seule, finit dans le vide. »
- Test : aucun (le comportement ne change pas ; le test à horloge fixe existant le couvre).

Après C1 à C3 : revue, `attachment-compat` vert, fusion, puis la répétition CI de ces bascules (`workflow_dispatch`) sur le **commit gelé du DC**, et les lignes `REPETITION_ATTACHMENT_T4=REUSSIE` et `REPETITION_ATTACHMENT_T4_COMMIT=<commit>` au compte rendu. Tant que les corrections ne sont pas fusionnées, la répétition les remplace par une doublure annoncée dans son journal (`DOUBLURE`).

## 8. Répétition

[rehearsal-attachment-t24.sh](scripts/rehearsal-attachment-t24.sh), en CI (`rehearsal-attachment-t24.yml`), pilotes S3 émulé et local : T1 à T4 enchaînées avec ces scripts, pannes, retours dans l'ordre inverse.
