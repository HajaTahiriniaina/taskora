# Mettre Taskora en production

Un seul serveur, `docker compose`, Caddy devant `web` pour le TLS. Rien ici ne se fait tout seul : **la publication des images et le déploiement sont lancés à la main**. Spécification : `docs/specs/mise-en-production.md`.

## 1. Préparer le serveur
- Linux, 8 Go de mémoire au moins (les limites des services totalisent environ 7,5 Go), disque pour la base et ses sauvegardes.
- Docker Engine avec `docker compose` 2.24.4 au moins, `git`, `jq`, `curl`, `gzip`.
- Pare-feu : entrées 80 et 443 (et SSH) seulement.
- DNS : un enregistrement A vers le serveur. **Pas d'AAAA** tant qu'IPv6 n'est pas activé sur le réseau `edge` : sinon tous les visiteurs IPv6 auraient la même adresse, et partageraient la limite de connexion.
- Le réseau `10.213.80.0/29` doit être libre sur le serveur (sinon, le changer dans `docker-compose.prod.yml` et `deploy/nginx/real-ip.conf`).
- Cloner le dépôt. Accès aux images privées : un jeton GitHub limité à `read:packages`, puis `docker login ghcr.io` sur le serveur.

## 2. Remplir la configuration
```sh
cp .env.production.example .env && chmod 600 .env
openssl rand -hex 32          # une valeur par « change_me_… » de secret
```
Fichiers : bucket S3 et clé propres à la production (`AWS_S3_*`, `ATTACHMENT_AWS_*`, `TASKORA_STORAGE_ORIGIN`).

Informations légales, hors du dépôt, au chemin `TASKORA_LEGAL_FILE`, lisible par tous (`chmod 644`) :
```json
{
  "editorName": "…",
  "editorAddress": "…",
  "contactEmail": "contact@exemple.test",
  "publicationDirector": "…",
  "hostName": "…",
  "hostAddress": "…",
  "hostContact": "…",
  "logRetention": "…",
  "backupRetention": "…",
  "legalBasis": "…",
  "supervisoryAuthority": "…",
  "dataCountry": "…",
  "requestDelay": "…"
}
```
Les treize champs sont obligatoires, sauf l'adresse d'un éditeur non professionnel qui ne veut pas la publier : ajouter `"nonProfessionalEditor": true` (booléen, sans guillemets) et retirer `editorAddress`. Les pages affichent alors « Non publiée (éditeur non professionnel) ». Les coordonnées de l'hébergeur restent obligatoires. Contrôler : `deploy/check-config.sh`. Il nomme ce qui manque, sans afficher de valeur.

## 3. Publier les images
Aucune publication automatique. Avec le SHA complet d'un commit de `main` dont le `ci-gate` est vert :
```sh
gh workflow run publish-images.yml --ref main -f sha=<sha>
gh run list --workflow publish-images.yml --limit 1
```
Neuf images partent sur `ghcr.io`, privées (visibilité par défaut de GitHub à la première publication). **Un paquet rendu public ne redevient pas privé** : contrôler leur visibilité dans l'onglet Packages après la première publication. Le workflow échoue si un paquet est lisible sans identifiants, mais après l'avoir poussé.

## 4. Déployer
Prendre le SHA publié, puis :
```sh
deploy/taskora.sh deploy <sha>
```
Dans l'ordre : contrôle de la configuration, téléchargement des images, sauvegarde de la base, migration (`db-schema` puis droits), démarrage, vérification en HTTPS. Un échec s'arrête avec son étape et la commande de retour. Le dépôt du serveur reste sur le SHA déployé.

Migration en échec : aucun service n'est changé, et les déploiements suivants sont refusés tant que la base n'est pas remise en état (au besoin `restore` de la sauvegarde faite juste avant), puis, si l'échec reste inscrit, `deploy/taskora.sh compose run --rm --no-deps db-schema repair` (voir `docker/mariadb/migrations/README.md`).

- État et journal : `deploy/taskora.sh status`, `var/deploiements.log`.
- Toute commande compose : `deploy/taskora.sh compose logs gateway` (ne pas lancer `docker compose` seul).
- Après avoir modifié `legal.json` : `deploy/taskora.sh compose up -d --no-deps --force-recreate web`.
- Inscription : invitation par défaut (`TASKORA_INVITERS`, ou la commande serveur du lot 1).

## 5. Revenir à la version précédente
```sh
deploy/taskora.sh rollback          # ou : rollback <sha>
```
Ni la base ni les volumes ne sont touchés : les migrations restent compatibles avec la version précédente.

## 6. Sauvegarder et restaurer
Une sauvegarde est faite avant chaque déploiement, et à la demande (`deploy/taskora.sh backup`), dans `var/sauvegardes/` (données personnelles, fichiers en 600). Elles restent **sur le serveur** : la copie hors site est le lot 5 ; rien n'est supprimé automatiquement. Les fichiers joints sont dans S3, pas dans ces sauvegardes.
```sh
deploy/taskora.sh restore var/sauvegardes/<fichier>.sql.gz --oui   # REMPLACE le contenu de la base
```
Conserver aussi, hors du serveur : `.env` (sans `JWT_PASSPHRASE`, les clés du volume `jwt_keys` sont inutilisables) et `legal.json`.
