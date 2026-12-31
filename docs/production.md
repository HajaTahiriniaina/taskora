# Mettre Taskora en production

Un seul serveur, `docker compose`, Caddy devant `web` pour le TLS. Rien ici ne se fait tout seul : **la publication des images et le déploiement sont lancés à la main**. Spécification : `docs/specs/mise-en-production.md`.

## 1. Préparer le serveur
- Linux, 8 Go de mémoire au moins (les limites des services totalisent environ 7,5 Go), disque pour la base et ses sauvegardes.
- Docker Engine avec `docker compose` 2.24.4 au moins, `git`, `jq`, `curl`, `gzip`, `openssl`, `flock` (paquet `util-linux`), systemd.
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

Migration en échec : aucun service n'est changé, et les déploiements suivants sont refusés tant que la base n'est pas remise en état (au besoin `restore` de la sauvegarde faite juste avant, protégée de l'effacement automatique), puis, si l'échec reste inscrit, `deploy/taskora.sh compose run --rm --no-deps db-schema repair` (voir `docker/mariadb/migrations/README.md`).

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
### Sur le serveur
Une sauvegarde de la base est faite avant chaque déploiement, et à la demande (`deploy/taskora.sh backup`), dans `var/sauvegardes/` (données personnelles, fichiers en 600).
```sh
deploy/taskora.sh restore var/sauvegardes/<fichier>.sql.gz --oui   # REMPLACE le contenu de la base
```
Les 10 dernières sont gardées, 90 jours au plus (`BACKUP_LOCAL_KEEP`, `BACKUP_LOCAL_MAX_DAYS`). Ne sont jamais effacées : la dernière, celle d'un déploiement qui n'a pas abouti, et tout fichier d'un autre nom.

### Hors du serveur
Toutes les 6 heures, la base, `legal.json` et la version déployée partent, **chiffrés sur le serveur**, vers un bucket S3 ou compatible. À préparer une fois :

1. Créer un bucket privé **chez un autre fournisseur que le serveur**, avec ses versions et leur expiration, et une clé limitée à ce bucket (§8, fichiers `*-sauvegardes.json`). Elle ne peut pas effacer d'anciennes versions : un serveur compromis ne détruit pas l'historique avant 14 jours.
2. Remplir `BACKUP_S3_*`, `BACKUP_PASSWORD` (`openssl rand -hex 32`) et `BACKUP_PING_URL` dans `.env`, puis `deploy/check-config.sh`.
3. **Garder `.env` hors du serveur** (gestionnaire de mots de passe) et le remettre à jour à chaque changement. Il n'est dans aucune copie. Sans `BACKUP_PASSWORD`, aucune copie n'est lisible, par personne.
4. Lancer une première fois :
```sh
deploy/sauvegarde.sh initialiser
deploy/sauvegarde.sh envoyer
deploy/sauvegarde.sh verifier
```

| Commande | Effet |
|---|---|
| `deploy/sauvegarde.sh envoyer` | copie, contrôle que la base est entière, envoie, puis nettoie |
| `deploy/sauvegarde.sh lister` | copies présentes, avec leur version déployée |
| `deploy/sauvegarde.sh recuperer [copie]` | dernière copie (ou celle demandée) dans `var/recuperation-<copie>/`, sans rien restaurer ; affiche la commande `restore` à lancer. À effacer après usage |
| `deploy/sauvegarde.sh verifier` | contrôle tout le dépôt, restaure la dernière copie dans une base jetable sans réseau, compare tables et nombres de lignes, détruit tout |

Copies gardées : les 4 dernières, puis la dernière de chacun des 7 jours, 4 semaines et 3 mois (`BACKUP_KEEP_*`). Le nettoyage n'a lieu qu'après un envoi réussi.

**`backupRetention` de `legal.json` doit dire la durée réelle.** Avec les réglages par défaut, une donnée effacée du site disparaît des copies hors site en 2 mois et demi environ (3 mois civils, plus 14 jours d'anciennes versions) et des sauvegardes locales en 90 jours : « 3 mois ». Deux exceptions : la dernière sauvegarde locale reste jusqu'à la suivante, et rien n'est nettoyé tant que les envois échouent. Changer `BACKUP_*` ou une règle d'expiration oblige à revoir ce champ.

## 7. Surveiller
`deploy/surveillance.sh` contrôle : conteneurs présents, sains et sans redémarrages en boucle ; disque et mémoire ; site et API en HTTPS ; certificat ; âge de la dernière copie et de la dernière vérification ; messages internes en échec ou bloqués.

Le résultat part vers un service de type « battement », hébergé ailleurs : succès sur l'URL, échec sur `URL/fail`. **L'absence de signal alerte aussi**, donc un serveur mort est vu. Créer deux contrôles, avec deux adresses différentes :

| Variable | Période attendue | Marge |
|---|---|---|
| `MONITOR_PING_URL` | 5 min | 10 min |
| `BACKUP_PING_URL` | 6 h | 2 h |

Ces adresses sont des secrets : elles ne sont ni affichées ni journalisées. Les messages ne contiennent ni donnée personnelle, ni adresse du site.

Après le premier déploiement, la première copie et la première vérification, une seule commande installe les trois minuteries (copie toutes les 6 h, surveillance toutes les 5 min, vérification le 1er du mois) :
```sh
sudo deploy/systemd/installer.sh      # --depot <dossier> si le dépôt est ailleurs ; --retirer pour les enlever
```
- État : `systemctl list-timers 'taskora-*'` ; journal : `journalctl -u taskora-surveillance -n 50`.
- Contrôle à la main, sans rien envoyer : `deploy/surveillance.sh --sans-envoi`.
- Essayer l'alerte une fois : `deploy/taskora.sh compose stop notification`, attendre 5 minutes, puis `deploy/taskora.sh compose up -d notification`.
- Pendant un déploiement ou une copie (30 minutes au plus), services et site ne sont pas jugés.
- Sans URL, `surveillance.sh` refuse de tourner. `check-config.sh` avertit à chaque déploiement si la production part sans copie hors site ou sans alerte, sans le bloquer.
- Limite : le site est contrôlé depuis le serveur lui-même. Une coupure entre Internet et le serveur se voit par l'absence de signal, pas une panne vue de certains réseaux seulement.

## 8. Buckets S3 : fichiers joints et copies
Les fichiers joints ne sont dans aucune copie de la base : ils sont dans le bucket de production, protégés par ses versions. Un fichier supprimé ou écrasé reste récupérable 30 jours. **Ils n'ont pas de copie chez un autre fournisseur** : la perte du compte S3 les perd.

À lancer depuis le poste de l'utilisateur, avec sa clé d'administration, jamais depuis le serveur :
```sh
BUCKET=<bucket des fichiers>
aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
aws s3api put-bucket-versioning --bucket "$BUCKET" --versioning-configuration Status=Enabled
aws s3api put-bucket-lifecycle-configuration --bucket "$BUCKET" --lifecycle-configuration file://deploy/s3/expiration-fichiers.json
aws s3api get-bucket-versioning --bucket "$BUCKET"
aws s3api get-bucket-lifecycle-configuration --bucket "$BUCKET"
```
`put-bucket-lifecycle-configuration` remplace toutes les règles du bucket. Ne pas lancer la première commande si `AWS_S3_PUBLIC_URL` sert le bucket directement. Pour le bucket des copies : mêmes commandes avec `expiration-sauvegardes.json` (14 jours), plus `--endpoint-url https://<hôte S3>` chez un fournisseur compatible. S'il ne gère ni versions ni expiration, les copies marchent, mais sans protection contre un serveur compromis.

Une clé par bucket, limitée au nécessaire :
```sh
sed "s/BUCKET/$BUCKET/g" deploy/s3/droits-fichiers.json > /tmp/droits.json      # droits-sauvegardes.json pour les copies
aws iam put-user-policy --user-name <utilisateur de la clé> --policy-name taskora --policy-document file:///tmp/droits.json
```
| Clé | Appels du code | Droits |
|---|---|---|
| fichiers (`ATTACHMENT_AWS_*`) | `PutObject`, `GetObject`, `HeadObject`, `DeleteObject`, `DeleteObjects`, liens signés en lecture | `s3:PutObject`, `s3:GetObject`, `s3:DeleteObject`, `s3:ListBucket` |
| copies (`BACKUP_S3_*`) | restic | les mêmes, plus `s3:GetBucketLocation` |

`s3:ListBucket` n'est pas un luxe : sans lui, S3 répond 403 au lieu de 404 pour un objet absent. `attachment` ne reconnaît que 404 comme « absent » ; un 403 devient une panne du stockage (erreur 5xx). Ne pas y ajouter de condition sur le préfixe : `HeadObject` n'en envoie pas. Aucune des deux clés n'a `s3:DeleteObjectVersion`.

Après la restauration d'une base plus ancienne, rétablir les fichiers supprimés depuis (date de la copie, en UTC, 30 jours au plus) :
```sh
deploy/s3/retablir.sh <bucket> 2026-01-31T06:17:00          # compte ; ajouter --oui pour rétablir
```

## 9. Reprendre après la perte totale du serveur
Il faut : `.env` gardé hors du serveur, l'accès au dépôt et aux images, l'accès au DNS.

1. Préparer un nouveau serveur (§1), cloner le dépôt, y remettre `.env` (`chmod 600 .env`).
2. Pointer le DNS vers le nouveau serveur : le certificat en dépend.
3. Récupérer la dernière copie ; la commande affiche la version à déployer :
```sh
deploy/sauvegarde.sh recuperer
sudo install -D -m 644 var/recuperation-<copie>/legal.json /etc/taskora/legal.json      # TASKORA_LEGAL_FILE
```
4. Déployer la **même version**, puis restaurer :
```sh
deploy/taskora.sh deploy <sha affiché>
deploy/taskora.sh restore var/recuperation-<copie>/base.sql.gz --oui
```
5. Ouvrir le site, un tableau et une pièce jointe. Puis relancer copies et alertes :
```sh
deploy/sauvegarde.sh envoyer && deploy/sauvegarde.sh verifier
sudo deploy/systemd/installer.sh
```
6. Effacer `var/recuperation-<copie>/`. Si le serveur perdu a pu être compromis, changer tous les secrets du `.env` **avant** l'étape 4 (sauf `BACKUP_PASSWORD`, nécessaire pour lire les copies ; en créer un nouveau dépôt ensuite).

Si le registre d'images n'a plus cette version, la republier (§3) avec le même SHA.

| | Annoncé |
|---|---|
| Perte maximale de données (base) | 6 heures d'écritures si les copies réussissent ; une copie en échec est signalée aussitôt, mais allonge la perte d'autant |
| Fichiers joints | aucune perte, sauf perte du bucket lui-même |
| Durée | compter une demi-journée : **jamais mesurée sur un vrai serveur**. Les étapes 3 et 4 sont jouées par la CI en quelques minutes, avec une base minuscule ; s'y ajoutent la commande du serveur, le DNS et la taille réelle de la base |

Les clés de session sont recréées : tout le monde doit se reconnecter.
