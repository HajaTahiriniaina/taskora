# Plan attachment-service : déploiement commun (P3-T0, non routé), mesures, bascule de T1

Auteur : Manuel-ops, 16/12/2026 ; refait le 24/12/2026 contre l'état réel. Statut : **plan et scripts, rien n'est lancé en production**.
Références : [ordre de travail T1](../specs/phase-4-attachment-workorder-t1.md) (portes, §1.3, SC-ATTACH-042/043), [ordre de travail T0](../specs/phase-4-attachment-workorder-t0.md), [attachment-migration.md](../architecture/attachment-migration.md) §4.4, §9, [enchaînement des bascules](plan-enchainement-bascules.md) (déploiement commun, **DC**).

## 0. Relecture contre l'état réel (24/12/2026)

Aucune lecture de la production n'a été faite pour ce plan : l'état vient des notes de reprise et des décisions. Les scripts le revérifient.

| Prérequis | État |
|---|---|
| Code T0, T1 (T2 à T4 aussi) dans `main` | fait |
| D-ATT-4 (après T5 de board) : board T1 à T5 basculées, conformes (23/12) ; identity et notification T1 basculées | fait |
| D-ATT-1, 2, 3, 5, 9 (socle), D-ATT-7, 10, 11, D-T1-1 = b (latence bloquante à +20 ms) | tranchées |
| D-SURV-ESSAI (contrôles à chaud, essai, contrôle complet) | tranchée : remplace toute surveillance horaire et l'annonce T-24 h |
| Image, conteneur, base, variables d'attachment en production (P3-T0) | **manquant** : DC |
| Mesures M (D-ATT-10) | **manquantes** : §2 |
| Répétition de T1 avec 100 Mio pendant la bascule et le retour | [compte rendu](../reviews/) `*repetition-attachment-t1*` |
| **Q1** (pilote `s3` ou `local`) | **non tranchée** (`decisions.md`, 09/12) |
| **Q2** (`AWS_S3_PUBLIC_URL` renseignée) | **non tranchée** |
| **Q3** (clé distincte) | décidée (D-ATT-5 = b) ; les droits IAM restent à fournir par l'utilisateur |

**Q1 et Q2 sans lire de `.env`.** `api` lit sa configuration dans `backend/.env` ; `attachment` lit la sienne dans le `.env` **racine** : les deux doivent porter les mêmes valeurs. L'utilisateur obtient la réponse, sans aucun secret à l'écran, par :
```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T api php -r 'require "/app/vendor/autoload.php"; (new Symfony\Component\Dotenv\Dotenv())->bootEnv("/app/.env"); echo "Q1 pilote=", (strtolower(trim($_SERVER["STORAGE_DRIVER"] ?? "")) === "s3" ? "s3" : "local"), " ; Q2 url_publique=", (($_SERVER["AWS_S3_PUBLIC_URL"] ?? "") === "" ? "non" : "oui"), " ; point_acces=", (($_SERVER["AWS_S3_ENDPOINT"] ?? "") === "" ? "non" : "oui"), PHP_EOL;'
```
`mesures-attachment-t1.sh` relève aussi Q1 et Q2 ; `go-attachment-t1.sh` compare pilote, bucket, région, point d'accès, préfixe et URL publique entre `api` et `attachment` et refuse toute différence (R-ATT2), sans afficher de valeur.

**`COMPOSE_FILE`.** La variable **remplace** la liste des fichiers : chaque surcouche active doit y figurer. Celle de notification (T2) est peut-être déjà dans le `.env` : il faut **ajouter** la surcouche d'attachment à la suite, pas remplacer la ligne.
```
COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml:docker-compose.attachment-s3.yml      # pilote s3
COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml:docker-compose.attachment-local.yml   # pilote local
```
Chaque surcouche ne touche que son service (`attachment-s3` : réseau `storage_egress` ; `attachment-local` : volume `uploads` et `uploads-acl`). Une surcouche oubliée ne change rien à l'instant, mais la recréation suivante retire la sortie réseau (ou le volume) du service. `docker-compose.import-egress.yml` s'ajoutera de même pour I1. Une variable `COMPOSE_FILE` du terminal ou l'option `-f` prend le pas sur le `.env`.

## 1. Besoins du déploiement commun

Pour attachment, DC construit, pose et démarre **sans rien router** (`ATTACHMENT_T1..T4_UPSTREAM=api:80`).

| Besoin | Détail |
|---|---|
| Images | `attachment` (`services/attachment-service/Dockerfile`, contexte `services/`) ; `jwt-public` (`docker/attachment-init`) ; `uploads-acl` (même contexte) en pilote `local` seulement ; `web` du commit de DC (emplacements de l'écoute 8088 pour A4). Image neuve : pas d'étiquette de retour à poser pour `attachment`. |
| Base et droits | sauvegarde avant ; `ATTACHMENT_DB_PASSWORD` non vide puis `db-init` : schéma `attachment`, compte, droits d'attachment-migration.md §4.4. **`-e BOARD_GRANT_COMMENT_FILES=on` obligatoire** (board T4 basculée : sans lui, `db-init` retire `INSERT` à `board`) ; `BOARD_GRANT_TRELLO_IMPORT=off` tant qu'I1 n'est pas faite. `db-init` rejoue les droits d'identity et de board : fenêtre de quelques ms sans droits (0 × 5xx le 15/12, non garanti). Tables créées par Flyway au démarrage. |
| Volumes | `attachment_tmp` (neuf) ; `jwt_public` (existe depuis notification) ; `uploads` (existant, monté en pilote `local` ; `uploads-acl` modifie les métadonnées du volume réel : accord au go de DC, après M11). |
| Variables, `.env` racine (noms) | `ATTACHMENT_DB_PASSWORD`, `INTERNAL_SECRET_BOARD_TO_ATTACHMENT`, `STORAGE_DRIVER`, `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_S3_ENDPOINT`, `AWS_S3_PREFIX`, `AWS_S3_PUBLIC_URL` (mêmes valeurs que `backend/.env`), `ATTACHMENT_AWS_ACCESS_KEY_ID`, `ATTACHMENT_AWS_SECRET_ACCESS_KEY` (`s3`), `COMPOSE_FILE` (§0). `ATTACHMENT_ROUTING_MARKER` reste `off`. |
| Secrets | à générer, sans affichage, une seule fois chacun (vérifier qu'aucune ligne du même nom n'existe) : `printf 'ATTACHMENT_DB_PASSWORD=%s\n' "$(openssl rand -hex 32)" >> .env` et de même pour `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` (32 caractères au moins, distinct de tous les autres). |
| Clé de stockage (`s3`) | **distincte de celle d'`api`** ; `s3:GetObject`, `PutObject`, `DeleteObject` sur `<bucket>/<préfixe>*`, `s3:ListBucket` limité au préfixe (sans lui, un objet absent donne 500 au lieu de 404). |
| Recréations pour A4 (lot T2 à T4) | `api` reçoit `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` (recréation) ; `board` ne le reçoit que si `STORAGE_INTERNAL_URL=http://web:8088` est posée (D-ATT-5 : une seule recréation). Sans effet sur T1. Le plan d'A4 dit s'il les faut à DC. |
| Démarrage | `docker compose --profile attachment up -d --no-deps jwt-public attachment` (jamais `up -d` sans nom). |
| `storage-check` | `docker compose --profile attachment run --rm --no-deps -T attachment --attachment.storage-check` : écrit, relit, supprime **un objet réel** ; code 0 exigé. |
| Contrôles de fin | `attachment` sain, 0 redémarrage, uid 10003, aucun port publié ; réseau `storage_egress` (`s3`) ou volume `/srv/uploads` (`local`) ; 401 sur `http://attachment:8080/api/attachments/0/content` depuis `web` ; amonts inchangés ; `notification` toujours sur `push_egress` si T2 est préparée. `DRY=1 bash go-attachment-t1.sh` revérifie l'essentiel. |
| Ressources | `mem_limit` 1 Gio de plus ; disque libre ≥ 10 Gio avant construction. |
| Retour | `docker compose --profile attachment stop attachment` (non routé) ; base et compte peuvent rester ; jamais `down -v`. |

## 2. Mesures (lecture seule, accord de l'utilisateur)

```
bash docs/ops/scripts/mesures-attachment-t1.sh        # jouable avant DC ; T1 sur api:80
```
| Mesure | Ce que le résultat bloque |
|---|---|
| M1 volumes, tailles | rien ; `au_dela_100mio` > 0 : à lire avant la bascule (servis, jamais éprouvés) |
| M2 objets | rien. Compté en pilote `local` ; **non mesuré en `s3`** (T1 ne supprime rien) : écart à l'ordre de travail §1.3, à accepter par Paul |
| M3 formats de clé | **bascule** si `hors_motif` > 0 |
| M4 familles, M7 archives et corbeille, M9 transferts Trello | rien (référence) |
| M5 noms | rien ; `nom_avec_barre` > 0 : ces noms répondent 500 sur `/uploads`, des deux côtés (AF31) |
| M6 clés partagées | **bascule** si miniatures ou aperçus partagés > 0 |
| M11 droits du volume (`local`) | **bascule** : vérifié en direct par le go (tout fichier lisible par `attachment`, après DC) |
| M12 latence de Symfony | **bascule** : le go la remesure juste avant, puis compare (p95 ≤ Symfony + 20 ms, sinon retour) |
| M8, M10 | non rejouées (« utiles ») |

M3 ou M6 non nuls : décision écrite de Paul dans `decisions.md`, sur une ligne qui nomme M3 ou M6, puis `DEROGATION_M3_M6=<sa référence D-...>` (affichée par le go). Le go refuse des mesures de plus de 24 h. Une base sans image ou une image servie autrement qu'en 200 ou 302 (301 avec URL publique) est rouge.

## 3. Bascule de T1 (une clé : `ATTACHMENT_T1_UPSTREAM`)

Périmètre : `GET|HEAD /uploads/{clé}` et `GET /api/attachments/{id}/content`, lecture seule.
```
cd /Users/macos/Sites/wt-attach-t1            # ou le dépôt à jour qui contient les scripts
DRY=1 bash docs/ops/scripts/go-attachment-t1.sh
bash docs/ops/scripts/go-attachment-t1.sh
```
Le go s'arrête **avant** de commuter sur : pré-contrôle ; amont inattendu ; mesures absentes ou rouges ; aucun compte rendu de répétition ; stockage différent d'`api` ; clé d'accès partagée ; `attachment` non sain, sans sortie ou sans volume ; volume illisible ; `push_egress` retiré à `notification` par la configuration résolue ; aucune image en base ; image récente ou plus ancienne non accessible par `attachment` ; board ou notification non conformes ; `storage-check` ; sauvegarde ; référence `verify`.
**Après** la commutation, il remet `api:80` sur : contrôle rouge, interruption ou terminal fermé : autre amont ou conteneur changé ; objet réel non servi ; aucune requête arrivée à `attachment` ; latence ; sondes (0 × 5xx, ≤ 5 sans réponse par route) ; 5xx ; `ERROR` ; URL signée au journal ; `verify`.

**Essai** (fenêtre privée du navigateur), quatre gestes, tous comptés dans le journal de `web` :
1. ouvrir un tableau et une carte qui montre une image ;
2. ouvrir en aperçu une pièce jointe texte, CSV ou JSON ;
3. télécharger une pièce jointe avec « Télécharger » ;
4. avec un second compte **non membre** du tableau : contenu de la pièce jointe du geste 2 refusé en 404 (commande de console donnée par le contrôle). Un 404 qui suit une suppression ne compte que si la pièce est de nouveau servie ensuite.

Puis `bash docs/ops/scripts/check-attachment-t1.sh essai` (0 conforme, 1 rouge, 2 essai incomplet ; conforme, il pose la marque `at1-conforme.txt`, qu'exige T2 et qu'efface tout contrôle rouge relancé), et `.env` : `ATTACHMENT_T1_UPSTREAM=attachment:8080`.

**Retour** (aucune donnée à recopier, les téléchargements en cours se terminent) :
```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T1_UPSTREAM=api:80
```
puis `.env` réaligné. T2 à T4 basculées se reviennent d'abord.

## 4. Répétition

[rehearsal-attachment-t1.sh](scripts/rehearsal-attachment-t1.sh), en CI (`rehearsal-attachment-t1`) : MinIO avec clé distincte, et pilote local ; vrais scripts ; pannes avant et après bascule ; 100 Mio pendant la bascule, le retour et la reprise. Limites : émulateur et non AWS (droits IAM réels, `ListBucket` compris, non éprouvés) ; nginx met le flux en tampon, un téléchargement « en cours » l'est côté client, pas forcément côté service ; pas de navigateur (gestes joués par requêtes).

Anciennes répétitions : [RB0–RB9 et signature MinIO](../reviews/2026-12-15-attachment-t1-rehearsal.md), [latence](../reviews/2026-12-15-attachment-t1-latency.md).
