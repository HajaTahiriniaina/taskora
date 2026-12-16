# Répétition de la bascule de T1 d'attachment-service (RB0–RB9, version pile) et contrôle de la signature MinIO

Auteur : Manuel-ops, 16/12/2026 (04:14 à 04:25 UTC). Piles jetables `taskora-att-rehearsal-s3mock` et `taskora-att-rehearsal-minio`, sous le verrou Docker partagé, détruites (`down -v`, volumes, images de la pile supprimés). **Aucune action sur la pile `taskora`** ; aucun `.env` lu ; secrets éphémères (`openssl rand`), jamais écrits. Script : [rehearsal-attachment-t1.sh](../ops/scripts/rehearsal-attachment-t1.sh) (commit de la branche `docs/ops-go-pack`). Code : `origin/main` `b6474b0`. Nombres seulement.

## 1. Portée honnête

Répété ici (pile complète : database, api Symfony, identity, board, attachment, web nginx, émulateur S3 sur le réseau interne) : démarrage, `storage-check`, `verify`, **commutations de `ATTACHMENT_T1_UPSTREAM` sous sondes à 10 requêtes/s** (RB2, RB4, RB7), corpus de statuts comparés, `verify=check`, journaux, latence, URL présignées contre MinIO.
**Non répété dans ce compte rendu** (couvert par la CI `attachment-compat` de la PR #42, passes T1 avec les deux pilotes, mais pas rejoué sur cette pile) : RB3 e2e Playwright de lecture, RB5 écritures croisées (téléversement, renommage, suppression par Symfony puis lecture par attachment), téléchargement de **100 Mio** coupé en cours de route par un retour arrière (SC-ATTACH-042 « téléchargements en cours »), pilote `local` (Q1 inconnue). Ces points restent à jouer **après la fusion** si Paul veut une RB0–RB9 complète ; le critère SC-ATTACH-042 sur le téléchargement de 100 Mio n'est donc **pas** prouvé ici.

## 2. Résultats (pilote `s3`, émulateur adobe/s3mock de la CI)

| Étape | Résultat |
|---|---|
| RB0 pile neuve | construction + démarrage en 36 s ; `database`, `api`, `identity`, `board`, `attachment` `healthy` ; `show` : 15 clés, `ATTACHMENT_T1..T4=api:80` ; `TRASH_PURGE_OWNER=api` |
| RB1 | `--attachment.storage-check` code 0 ; `--attachment.verify=baseline` code 0 (formes : `run --rm --no-deps -T attachment --attachment.storage-check` et `--attachment.verify=baseline --attachment.verify.baseline-file=/verify/baseline.json`, dossier `/verify` en 0777 pour l'uid 10003) |
| RB2, RB4, RB7 | 4 commutations (`attachment:8080` → `api:80` → `attachment:8080` → `api:80`), **0,28 à 0,33 s** chacune ; marqueur `X-Taskora-Backend: attachment` présent après RB2 et RB7, **absent** après RB4 (Symfony) : preuve de l'amont |
| Sondes 10/s pendant les 4 commutations (de 3 s avant à 15 s après) | `/uploads/<clé>` : 197 requêtes, `/uploads/<autre clé>` : 197, `/api/attachments/0/content` : 202, `/api/health` : 202 ; **0 sans réponse, 0 × 5xx** sur chaque route (seuil : 0 × 5xx, ≤ 5 sans réponse) |
| Aucun conteneur recréé | `identity`, `board`, `web` : mêmes `Id`, `StartedAt`, `RestartCount` avant et après |
| RB3 (corpus réduit) | 5 requêtes (clé valide 302, clé absente hors motif 404, chemin avec `..` : 200 = **repli SPA du frontend, curl normalise le chemin**, dossier 404, clé hors motif 404) : statuts **identiques** Symfony et attachment (`302 404 200 404 404`) |
| RB6 | `--attachment.verify=check` code 0 |
| RB8 journaux | `attachment`, `api`, `web` : 0 × 5xx, 0 `ERROR` ; **0 `X-Amz-Signature`** dans le journal d'attachment |

Pas d'écart. Mesures de commutation à retenir pour le plan de production : `set` 0,3 à 0,4 s (comme les 0,3 à 0,5 s de board).

## 3. « Signature MinIO » : les URL présignées (302) sont valides contre MinIO (signature v4)

Pourquoi : l'émulateur de la CI (`adobe/s3mock`) **ne contrôle pas les signatures** : une URL présignée fausse y passerait. Les images officielles `minio/minio` (Docker Hub) et `quay.io/minio/minio` ne sont **plus accessibles** (« pull access denied », « unauthorized », 16/12/2026) ; la répétition a utilisé **`bitnamilegacy/minio`** (`sha256:451fe685…`, `minio version DEVELOPMENT.2025-05-24T17-08-30Z`), serveur MinIO réel qui vérifie la signature v4. Pile : mêmes `api` et `attachment`, endpoint `http://s3:9000`, région `eu-west-3`, bucket créé par `MINIO_DEFAULT_BUCKETS`, clé d'accès éphémère commune (la répétition ne teste pas la distinction des clés, Q3), objet de 22 octets déposé sous `ci-pref/2026/12/<hex32>/…`.

| Amont de `/uploads/<clé>` | Statut | Algorithme | `Location` suivie depuis le réseau de la pile | Même `Location`, dernier caractère de la signature altéré |
|---|---|---|---|---|
| Symfony (`api:80`) | 302, pas de marqueur | `AWS4-HMAC-SHA256` | **200** | **403** |
| attachment (`attachment:8080`) | 302, marqueur `attachment` | `AWS4-HMAC-SHA256` | **200** | **403** |

**Conclusion** : les URL présignées d'attachment-service sont acceptées par un stockage qui contrôle la signature v4, au même titre que celles de Symfony, et une signature altérée est refusée (403). Limites : une seule paire d'identifiants (pas de clé distincte), pas de `AWS_S3_PUBLIC_URL` (mode 302 seulement ; le mode 301 est un URL publique sans signature), pas de test d'expiration (durée de validité non éprouvée), AWS S3 réel non éprouvé (une clé sans `s3:ListBucket` y change le comportement des objets absents, voir SC-ATTACH-041).

## 4. À reporter dans le plan de production

1. Formes exactes des commandes `storage-check` et `verify` : reprises dans le [plan](../ops/plan-deploiement-attachment-P3-T0-T1.md).
2. Le journal public de `web` n'a pas de temps de requête : M12 par chronométrage `curl` (plan §0).
3. Rejouer après fusion : RB3 e2e, RB5, 100 Mio coupé, pilote `local` (selon Q1).
