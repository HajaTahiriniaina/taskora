# Plan attachment-service : bascule de T2 (pièces jointes et téléversements) et retour arrière

Auteur : Manuel (DevOps), 24/12/2026. Statut : **plan, rien n'est lancé**. Références : [ordre de travail T2](../specs/phase-4-attachment-workorder-t2.md), [plan P3-T0 et T1](plan-deploiement-attachment-P3-T0-T1.md), [demande CI](../ci/requests/attachment-t2.md), D-SURV-ESSAI dans [decisions.md](../specs/decisions.md). Plans suivants : [T3](plan-deploiement-attachment-T3.md), [T4](plan-deploiement-attachment-T4.md).

## 0. Ordre imposé

Déploiement commun (DC) → T1 basculée, essayée et conforme → **T2** → T3 → T4. Une seule bascule à la fois. Le retour arrière se fait toujours dans l'ordre inverse : **T2 ne revient que si T3 et T4 sont sur `api:80`**, et T1 ne revient que si T2 est revenue.

## 1. Ce que la tranche bascule

Une seule clé, `ATTACHMENT_T2_UPSTREAM` (`api:80` → `attachment:8080`), lue par les deux emplacements `^/api/(cards/{id}/attachments|attachments/{id}|uploads)$` de `web`. Aucune reconstruction ni recréation à la bascule.

| Route | Effet |
|---|---|
| `GET /api/cards/{id}/attachments` | liste d'une carte |
| `POST /api/cards/{id}/attachments` | ajout d'une pièce jointe, miniature comprise |
| `PATCH /api/attachments/{id}` | renommage |
| `DELETE /api/attachments/{id}` | suppression |
| `POST /api/uploads` | fichier du texte riche (description, commentaire) |

Restent inchangés : `/uploads/**` et `/content` (T1), `/preview` (T3), le port de stockage de board (T4), les routes de board (dont le choix de la couverture, qui appelle encore Symfony pour la miniature tant que T4 n'est pas basculée).

## 2. Effets sur les données

- **`taskora.attachment`** : ajout, renommage (`name`), suppression. **`taskora.activity`** : une ligne par ajout et par suppression, même forme que Symfony. La couverture d'une carte est remise à vide par la clé étrangère à la suppression.
- **`attachment.outbox_message`** : un événement `AttachmentAdded` ou `AttachmentRemoved` à l'état `HELD` par écriture, identifiants seulement. **Rien ne les consomme** : ils s'accumulent. Symfony n'écrit jamais dans cette table ; le contrôle s'en sert pour prouver que c'est bien `attachment-service` qui a servi l'essai.
- **Stockage** : original et miniature écrits sous les mêmes motifs de clé et avec les mêmes options. Les miniatures viennent d'un autre encodeur (octets différents, même rendu). Pilote `local` : fichiers lisibles et supprimables par `api` (SC-ATTACH-051).
- **Comportements qui changent** (acceptés) : DV-12 et DV-15 à DV-21. Visibles : seuls l'auteur ou un gestionnaire renomme et supprime, au lieu de la même règle qu'aujourd'hui avec un 404 sur un identifiant mal formé ; `/` et `\` retirés d'un nom ; pas de miniature pour une très grande image WebP ou JPEG progressif ; une clé hors motif n'est plus supprimée (elle reste, journalisée en nombre).
- **Aucune migration**, aucun droit à ajouter : le compte `attachment` a ses droits depuis le déploiement commun.

## 3. Retour arrière, et ce qui reste après

```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T2_UPSTREAM=api:80
```
puis `.env` racine (vous seul) : `ATTACHMENT_T2_UPSTREAM=api:80`. Les envois en cours finissent sur l'ancien amont. Rien à recopier ni à convertir : Symfony lit les mêmes tables et le même stockage.

Restent après un retour : les pièces jointes, miniatures et fichiers créés (lus, renommés et supprimés par Symfony) ; les événements `HELD` (sans effet) ; les images sans miniature (l'original sert, Symfony en produit une au choix de la couverture) ; les objets d'une clé hors motif non supprimés. Les lignes et objets supprimés le restent.

## 4. Bascule

La porte exige la marque `at1-conforme.txt` de la bascule de T1 en cours et **relance** `check-attachment-t1.sh chaud`, aussi en `DRY=1`, **depuis l'instant jusqu'où vous avez acquitté** (`at1-acquitte.txt`, posé par l'essai conforme : la bascule de T1, ou l'instant donné à `essai`) : tout 5xx ou `ERROR` postérieur est rouge, quel que soit son âge. La lecture ne remonte pas plus loin que les journaux conservés par les conteneurs. Un rouge efface la marque, T2 ne part pas ; pour la reposer, consigner la cause, refaire les gestes puis `check-attachment-t1.sh essai <instant UTC après le 5xx>` : les 5xx ainsi écartés sont notés dans `at1-ecartes.txt`. Il en va de même de T2, T3 et T4 (`atN-ecartes.txt`), et tout contrôle rouge d'une tranche efface sa marque. Les 503 « un autre import est en cours » sont retranchés des 5xx, sauf import bloqué (plus de 3 en une heure, ou aucun import abouti après le dernier). Un contrôle non conforme affiche les tranches à ramener d'abord.


```
DRY=1 bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/go-attachment-t2.sh
bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/go-attachment-t2.sh
```
Portes avant commutation, sauvegarde, référence `verify`, sondes, une seule clé, contrôles à chaud ; au premier rouge ou à toute interruption, retour sur `api:80`.

## 5. Essai réel (un compte, un tableau de recette, environ 5 min)

Préparez une image, un PDF et un document bureautique (`.docx`, `.xlsx` ou `.odt`), sans donnée sensible. Sur une carte de recette :

1. **Envoi** : joignez l'image, le PDF et le document.
2. **Aperçu** : ouvrez l'image, puis le PDF.
3. **Couverture** : choisissez l'image comme couverture de la carte.
4. **Suppression** : supprimez le PDF (gardez le document et l'image).

Puis `bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/check-attachment-t2.sh essai`. Il exige depuis la bascule : trois ajouts écrits par `attachment-service`, dont un document bureautique encore présent ; l'affichage d'une image et d'un PDF ; une couverture posée avec l'image envoyée pendant l'essai (lue en base : le journal ne distingue pas un autre `PATCH` de carte ; laisser cette couverture en place jusqu'au contrôle) ; une suppression écrite par `attachment-service`. S'il manque un geste : `ESSAI INCOMPLET` (code 2, sans retour arrière). Sans essai puis contrôle `CONFORME`, T3 ne part pas.

## 6. Besoins du déploiement commun (DC)

DC pose tout ce qui suit **sans rien router** : les quatre clés `ATTACHMENT_Tn_UPSTREAM` restent à `api:80`.

| Sujet | Besoin pour T2 |
|---|---|
| `.env` racine (vous seul) | `ATTACHMENT_DB_PASSWORD` ; `ATTACHMENT_AWS_ACCESS_KEY_ID`, `ATTACHMENT_AWS_SECRET_ACCESS_KEY` (clé distincte d'`api` : `PutObject`, `GetObject`, `DeleteObject` sur le préfixe et `ListBucket` sur le compartiment) ; `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` (32 caractères au moins, distinct : `attachment` refuse de démarrer sans) ; `STORAGE_DRIVER` et `AWS_S3_*` déjà lus par `api` ; `COMPOSE_FILE` avec `docker-compose.attachment-s3.yml` |
| `attachment` | image du commit gelé, démarré et `healthy` ; `jwt-public` ; `--attachment.storage-check` vert (écrit, relit et supprime un objet de contrôle) ; `ATTACHMENT_UPLOAD_CONCURRENCY=4` (au moins 840 Mo libres sur `attachment_tmp`, contrôlé au démarrage) |
| Base | `db-init` avec `ATTACHMENT_DB_PASSWORD` ; `BOARD_GRANT_COMMENT_FILES=on` et, si import est installé, `BOARD_GRANT_TRELLO_IMPORT=on` |
| `web` | routage T1 à T3 déjà présent ; corps de 105 Mo sur les routes d'envoi |
| `api`, `board` | rien pour T2 (voir [T4](plan-deploiement-attachment-T4.md) §6) |
| 8088 | aucun emplacement pour T2 |

**Sondes sans effet** après DC, depuis un conteneur de la pile, sans jeton, contre `http://attachment:8080` :

| Requête | Attendu |
|---|---|
| `GET /api/cards/1/attachments` | 401 |
| `POST /api/uploads` sans corps | 401 |
| `GET /api/uploads` | 405 |

Un autre résultat : arrêt, T2 ne part pas.

## 7. Répétition

[rehearsal-attachment-t24.sh](scripts/rehearsal-attachment-t24.sh), en CI (`rehearsal-attachment-t24.yml`), pilotes S3 émulé et local : T1 à T4 enchaînées avec ces scripts, pannes, retours dans l'ordre inverse.
