# Mettre Taskora en production

Marche à suivre complète, de haut en bas, pour une personne seule : **un petit serveur privé (VPS) est le seul achat**. Le nom, le certificat HTTPS et le service d'alerte sont gratuits ; les fichiers et les copies vont sur un compte S3 existant (facturé à l'usage). Rien ne se fait tout seul : publication et déploiement sont lancés à la main. Spécification : [mise-en-production.md](specs/mise-en-production.md).

Dans les commandes, remplacer ce qui est entre `<…>`. Les étapes 1 à 12 se font une fois, dans l'ordre.

## 1. Le serveur à louer
| | Minimum | Conseillé |
|---|---|---|
| Processeur | 2 cœurs **amd64 (x86-64)** : aucune image pour ARM | 2 à 4 cœurs |
| Mémoire | 4 Go, avec 2 Go de mémoire d'échange (créée à l'étape 3) | 8 Go |
| Disque | 40 Go | 80 Go, surtout avec les fichiers joints sur le serveur |
| Système | Debian 12 ou 13, Ubuntu 24.04 | |
| Réseau | une adresse IPv4 fixe | |

Mesuré en CI, sur un serveur simulé de 2 processeurs avec 3,3 Gio pour tous les conteneurs (ce qui reste d'un serveur de 4 Go) : 1,5 Gio au repos, 1,8 avec 40 personnes actives, **2,9 au plus fort** (imports Trello de 20 Mo simultanés), sans arrêt ni redémarrage. **2 Go ne suffisent pas.** Avec 4 Go, tout passe, mais la marge est mince si plusieurs grosses opérations tombent ensemble ; 8 Go la donnent. Un vrai serveur, au disque plus lent ou au processeur partagé, sera moins rapide.

Disque : une version pèse environ 2,3 Go, deux sont gardées ; s'y ajoutent la base, 10 sauvegardes locales et la place d'une nouvelle version (8 Go libres exigés avant chaque déploiement). Avec les fichiers joints sur le serveur, ajouter leur taille.

## 2. Le nom du site
Il faut un **nom**, sans rien acheter. Une adresse IP seule n'est **pas prise en charge**.

- **Nom fourni par l'hébergeur** (souvent `vps-xxxx.<hébergeur>`) : rien à régler. Il doit mener au serveur : `getent ahostsv4 <nom>`. Risque : Let's Encrypt limite à 50 nouveaux certificats par semaine et par domaine ; cette limite peut être partagée avec les autres clients de l'hébergeur.
- **Sous-domaine gratuit**, par exemple DuckDNS, qui a sa propre limite : créer le sous-domaine sur le site du service, puis, sur le serveur, lui donner l'adresse du serveur. L'adresse est fixe : une seule fois suffit.
```sh
read -rsp 'Jeton DuckDNS : ' JETON; echo
curl -fsS --config - <<< "url = \"https://www.duckdns.org/update?domains=<sous-domaine>&token=$JETON&ip=\""; echo; unset JETON
```
La réponse attendue est `OK`. Ne pas créer d'adresse IPv6 (AAAA) : tous les visiteurs IPv6 partageraient la même limite de connexion.

## 3. Préparer le serveur
Depuis son ordinateur, créer une clé SSH si besoin (`ssh-keygen -t ed25519`), la déposer chez l'hébergeur ou avec `ssh-copy-id <compte>@<serveur>`, puis se connecter : `ssh <compte>@<serveur>`. Ensuite :
```sh
sudo apt-get update && sudo apt-get install -y git
sudo git clone https://github.com/<compte GitHub>/<dépôt>.git /opt/taskora
sudo /opt/taskora/deploy/preparer-serveur.sh taskora
sudo chown -R taskora: /opt/taskora
```
(Connecté en `root` sur un système sans `sudo` : les mêmes commandes sans `sudo`.)

Le script installe les outils et Docker (dépôt officiel), les mises à jour de sécurité automatiques, 2 Go de mémoire d'échange, le pare-feu (SSH, 80 et 443), le compte `taskora`, et coupe la connexion SSH par mot de passe si une clé est présente. Il peut être relancé. **Dans une autre fenêtre**, vérifier la connexion avant de fermer la première ; toute la suite se fait avec ce compte :
```sh
ssh taskora@<serveur>
cd /opt/taskora
```
Si l'hébergeur a son propre pare-feu, y ouvrir aussi 80 et 443. Docker lui-même n'est pas mis à jour tout seul : `sudo apt-get update && sudo apt-get upgrade` de temps en temps (coupure d'une minute ou deux).

## 4. Le stockage S3
Deux buckets privés : les fichiers joints, et les copies de sauvegarde. Chacun garde ses anciennes versions et a sa propre clé, limitée à lui. **Jamais depuis le serveur** : ouvrir AWS CloudShell (console AWS, icône `>_`), déjà connecté au compte, puis :
```sh
git clone https://github.com/<compte GitHub>/<dépôt>.git taskora && cd taskora
```
Changer `NOM` (unique au monde, minuscules, chiffres et tirets) et au besoin `REGION` :
<!-- aws -->
```sh
NOM=taskora-1234 REGION=eu-west-3
for USAGE in fichiers sauvegardes; do
  BUCKET="$NOM-$USAGE"
  aws s3api create-bucket --bucket "$BUCKET" --region "$REGION" --create-bucket-configuration "LocationConstraint=$REGION"
  aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
  aws s3api put-bucket-versioning --bucket "$BUCKET" --versioning-configuration Status=Enabled
  aws s3api put-bucket-lifecycle-configuration --bucket "$BUCKET" --lifecycle-configuration "file://deploy/s3/expiration-$USAGE.json"
  aws iam create-user --user-name "$BUCKET"
  sed -e "s/BUCKET/$BUCKET/g" -e "s/PREFIXE/taskora/g" "deploy/s3/droits-$USAGE.json" > /tmp/droits.json
  aws iam put-user-policy --user-name "$BUCKET" --policy-name taskora --policy-document file:///tmp/droits.json
  aws iam create-access-key --user-name "$BUCKET" --query 'AccessKey.[UserName,AccessKeyId,SecretAccessKey]' --output text
done
```
La dernière ligne de chaque bucket donne son nom, puis les deux parties de sa clé : **montrée une seule fois**, à garder pour l'étape 6 dans un gestionnaire de mots de passe. (En région `us-east-1`, retirer `--create-bucket-configuration …`.)

Un fichier supprimé ou écrasé reste récupérable 30 jours, une ancienne copie 14 jours. Les clés du serveur ne peuvent pas effacer d'anciennes versions : un serveur compromis ne détruit pas l'historique. `s3:ListBucket` est nécessaire : sans lui, S3 répond 403 au lieu de 404 pour un objet absent, et le site y voit une panne. Limite : fichiers et copies sont dans **le même compte** ; le perdre perd les deux. Un bucket de copies chez un autre fournisseur compatible S3 est possible (`BACKUP_S3_REPOSITORY`), pas nécessaire.

**Sans S3 pour les fichiers joints** : ils peuvent rester sur le disque du serveur (`--fichiers-locaux` à l'étape 6). Ils partent alors, chiffrés, avec chaque copie. S3 reste conseillé : disque plus petit, aucun fichier perdu entre deux copies, et une vérification mensuelle qui ne relit pas tous les fichiers (elle est facturée comme un téléchargement).

## 5. Le service d'alerte (gratuit)
Un service de « battement », hébergé ailleurs, prévient par e-mail quand le serveur ne donne plus signe de vie. healthchecks.io est gratuit jusqu'à 20 contrôles ; tout service de même format convient (succès sur l'adresse, échec sur `adresse/fail`). Y créer deux contrôles, et garder leurs deux adresses, qui sont des secrets :

| Contrôle | Variable | Période | Marge |
|---|---|---|---|
| serveur | `MONITOR_PING_URL` | 5 min | 10 min |
| copies | `BACKUP_PING_URL` | 6 h | 2 h |

Sans service : laisser vide. Personne n'est alors prévenu ; il reste `deploy/surveillance.sh --sans-envoi`, à lancer soi-même, et les journaux (étape 11).

## 6. La configuration
```sh
deploy/init-env.sh --domaine <nom du site> --email <votre adresse> --github <compte GitHub> \
  --bucket <NOM>-fichiers --bucket-copies <NOM>-sauvegardes --region eu-west-3
```
Le script demande les deux clés S3 et les adresses d'alerte sans les afficher, crée tous les autres secrets et la paire VAPID des notifications, et écrit `.env` (droits 600). Il n'écrase jamais un `.env`.

**Copier tout de suite `.env` hors du serveur**, dans un gestionnaire de mots de passe, et à chaque changement : il n'est dans aucune sauvegarde, et sans son `BACKUP_PASSWORD` aucune copie n'est lisible, par personne.

## 7. Les informations légales
```sh
sudo install -D -m 644 docs/legal.example.json /etc/taskora/legal.json
sudo nano /etc/taskora/legal.json
```
Remplacer toutes les valeurs. Les treize champs sont obligatoires, sauf l'adresse d'un éditeur non professionnel qui ne veut pas la publier : mettre `"nonProfessionalEditor": true` et retirer `editorAddress`. Les coordonnées de l'hébergeur restent obligatoires. `backupRetention` doit dire la durée réelle : « 3 mois » avec les réglages par défaut (§ Sauvegardes).

Puis contrôler ; ce qui manque est nommé, sans afficher de valeur :
```sh
deploy/check-config.sh
```

## 8. Publier les images
Noter la version à mettre en ligne, sur le serveur :
```sh
git fetch -q origin && git rev-parse origin/main
```
Sur GitHub : onglet **Actions**, `publish-images`, **Run workflow**, branche `main`, coller cette version (40 caractères). Ou, avec `gh` sur son ordinateur : `gh workflow run publish-images.yml --ref main -f sha=<version>`. Le commit doit avoir son contrôle `ci-gate` vert.

Après la première publication, vérifier dans l'onglet **Packages** du compte que les neuf paquets sont **privés** : un paquet rendu public ne redevient pas privé.

Pour que le serveur puisse les lire : GitHub, **Settings**, **Developer settings**, **Personal access tokens (classic)**, un jeton avec le seul droit `read:packages`. Puis, sur le serveur, coller ce jeton quand le mot de passe est demandé :
```sh
docker login ghcr.io -u <compte GitHub>
```

## 9. Déployer
```sh
deploy/taskora.sh deploy <version>
```
Dans l'ordre : configuration, place libre, téléchargement, essai d'écriture dans le bucket, sauvegarde de la base, migration, démarrage, vérification en HTTPS. Un échec s'arrête en nommant son étape et la suite à donner. **Premier déploiement en échec** : corriger, puis relancer la même commande ; `deploy/taskora.sh compose ps` et `compose logs` marchent déjà.

## 10. Le premier compte
L'inscription se fait sur invitation. Le lien s'affiche dans le terminal ; l'ouvrir dans un navigateur (valable 7 jours) :
```sh
deploy/taskora.sh compose run --rm --no-deps identity --identity.invite=<votre adresse>
```
Pour inviter ensuite depuis le site, mettre son adresse dans `.env` (plusieurs : séparées par des virgules), puis l'appliquer :
```sh
sed -i 's/^TASKORA_INVITERS=.*/TASKORA_INVITERS=<votre adresse>/' .env
deploy/taskora.sh compose up -d --no-deps --wait board
```
Inviter une personne sans compte sur un tableau affiche alors un lien à lui envoyer soi-même : Taskora n'envoie pas d'e-mail. Mot de passe oublié (lien valable 1 heure) :
```sh
deploy/taskora.sh compose run --rm --no-deps identity --identity.reset-link=<adresse du compte>
```

## 11. Copies et surveillance automatiques
```sh
deploy/sauvegarde.sh initialiser
deploy/sauvegarde.sh envoyer
deploy/sauvegarde.sh verifier
sudo deploy/systemd/installer.sh
deploy/surveillance.sh
```
La dernière commande doit dire `ok : tout va bien`. Les minuteries lancent une copie toutes les 6 h, la surveillance toutes les 5 min, une vérification complète le 1er du mois.

- État : `systemctl list-timers 'taskora-*'` ; journal : `journalctl -u taskora-surveillance -n 50`.
- Essayer l'alerte une fois : `deploy/taskora.sh compose stop notification`, attendre l'e-mail, puis `deploy/taskora.sh compose up -d --no-deps notification`.
- Sans service d'alerte : `sudo systemctl disable --now taskora-surveillance.timer`, sinon elle échoue toutes les 5 minutes.

## 12. Essayer la restauration
À faire avant d'y mettre de vraies données : créer un tableau, puis
```sh
deploy/sauvegarde.sh envoyer
deploy/sauvegarde.sh recuperer
```
Effacer le tableau dans le site, lancer la commande `deploy/taskora.sh restore … --oui` affichée, recharger : le tableau est revenu. Effacer ensuite `var/recuperation-<copie>/`.

---

# Vie courante

## Mettre à jour, revenir en arrière
Mettre à jour : étapes 8 et 9, avec la nouvelle version. Le site est coupé une minute ou deux.
```sh
deploy/taskora.sh rollback          # version précédente ; ou : rollback <version>
deploy/taskora.sh status
```
Le retour ne touche ni la base ni les volumes. Les images de la version en service et de la précédente sont gardées ; les plus anciennes sont effacées après un déploiement réussi.

- Toute commande compose passe par `deploy/taskora.sh compose …`, jamais par `docker compose` seul.
- Après avoir modifié `legal.json` : `deploy/taskora.sh compose up -d --no-deps --force-recreate web`. Après avoir modifié `.env` : `deploy/taskora.sh deploy <version en service>`.
- **Migration en échec** : aucun service n'est changé. Au besoin, `restore` de la sauvegarde faite juste avant, puis `deploy/taskora.sh compose run --rm --no-deps db-schema repair` (la version en échec est prise d'office), puis redéployer.

## Le certificat n'arrive pas
```sh
deploy/taskora.sh compose logs caddy | grep -i -E 'error|challenge' | tail -n 20
getent ahostsv4 <nom du site>       # doit donner l'adresse du serveur :
curl -4 -fsS https://api.ipify.org
```
| Cause | Que faire |
|---|---|
| le nom ne mène pas au serveur | étape 2, puis attendre quelques minutes |
| port 80 ou 443 fermé (pare-feu de l'hébergeur) ou déjà pris | l'ouvrir ; `sudo ss -ltnp '( sport = :80 or sport = :443 )'` |
| `too many certificates already issued` | limite du nom de l'hébergeur : prendre un sous-domaine gratuit |
| `too many failed authorizations` | attendre une heure |

**Ne pas relancer en boucle.** Let's Encrypt admet 5 essais ratés par heure et par nom, et 5 certificats par semaine pour un même nom. Caddy réessaie tout seul, de plus en plus lentement, et essaie aussi une seconde autorité. Corriger la cause, puis relancer une fois le déploiement. Ne jamais effacer le volume `caddy_data` : il garde le certificat.

## Changer de nom
Mettre le nouveau nom dans `TASKORA_DOMAIN` et `TASKORA_PUBLIC_URL` (`.env`), puis `deploy/taskora.sh deploy <version en service>`. Données et fichiers ne bougent pas. Ce qui casse : chacun doit se reconnecter et réactiver ses notifications ; les liens déjà envoyés ou collés dans des cartes gardent l'ancien nom. Garder l'ancien nom ne sert à rien : le site ne répond qu'au nouveau.

## Sauvegardes
Sur le serveur, dans `var/sauvegardes/` : une avant chaque déploiement, et à la demande (`deploy/taskora.sh backup`). Les 10 dernières, 90 jours au plus (`BACKUP_LOCAL_KEEP`, `BACKUP_LOCAL_MAX_DAYS`) ; jamais effacées : la dernière, celle d'un déploiement non abouti, un fichier d'un autre nom.
```sh
deploy/taskora.sh restore var/sauvegardes/<fichier>.sql.gz --oui   # REMPLACE le contenu de la base
```
Hors du serveur, chiffrées avant l'envoi : la base, `legal.json`, la version, et les fichiers joints s'ils sont sur le serveur.

| Commande | Effet |
|---|---|
| `deploy/sauvegarde.sh envoyer` | copie, contrôle que la base est entière, envoie, puis nettoie |
| `deploy/sauvegarde.sh lister` | copies présentes, avec leur version |
| `deploy/sauvegarde.sh recuperer [copie]` | dernière copie (ou celle demandée) dans `var/recuperation-<copie>/`, sans rien restaurer |
| `deploy/sauvegarde.sh verifier` | contrôle tout le dépôt, restaure la dernière copie dans une base jetable, compare, détruit tout |
| `deploy/sauvegarde.sh restaurer-fichiers [copie]` | fichiers joints sur le serveur seulement : remet ceux qui manquent, n'en efface aucun |

Copies gardées : les 4 dernières, puis une par jour (7), semaine (4) et mois (3) (`BACKUP_KEEP_*`). Une donnée effacée du site disparaît donc des copies en 3 mois et 14 jours au plus, soit « 3 mois » environ dans `backupRetention` ; à revoir si ces réglages changent. Rien n'est nettoyé tant que les envois échouent.

Avec S3, après la restauration d'une base plus ancienne, rétablir les fichiers supprimés depuis (30 jours au plus), dans CloudShell :
```sh
deploy/s3/retablir.sh <NOM>-fichiers 2026-01-31T06:17:00          # compte ; ajouter --oui pour rétablir
```

## Ce que contrôle la surveillance
Conteneurs présents, sains, sans redémarrages en boucle ; disque et mémoire ; site et API en HTTPS ; certificat ; âge de la dernière copie et de la dernière vérification ; messages internes en échec ou bloqués. L'absence de signal alerte aussi : un serveur mort est vu. Les messages ne contiennent ni donnée personnelle ni adresse du site. Pendant un déploiement ou une copie (30 minutes au plus), services et site ne sont pas jugés. Limite : le site est contrôlé depuis le serveur ; une panne vue de certains réseaux seulement passe inaperçue.

## Disque plein
```sh
df -h / && docker system df && du -sh var
```
Pendant de gros envois de fichiers, jusqu'à 5,2 Go sont occupés un moment puis rendus tout seuls : garder cette place libre. Les anciennes versions de Taskora partent toutes seules. Peuvent être effacés à la main : `var/recuperation-*`, puis `docker image prune` (images sans nom). **Jamais** `docker system prune --volumes` ni `docker volume rm` : la base et les certificats sont des volumes. Sinon, agrandir le disque chez l'hébergeur. `TASKORA_DISK_MIN_GB` règle la place exigée avant un déploiement.

## Nouvelle version de MariaDB
Elle arrive avec une version de Taskora ; il n'y a rien à lancer. La base en marche est sauvegardée, puis la nouvelle image met ses tables système à niveau à son premier démarrage (`MARIADB_AUTO_UPGRADE`). `rollback` ne ramène pas l'ancienne base. Avant un changement de version majeure (11.8 vers une autre), lancer d'abord `deploy/sauvegarde.sh envoyer`.

## Reprendre après la perte totale du serveur
Il faut : `.env` gardé hors du serveur, l'accès au dépôt et aux images, l'accès au nom du site.

1. Nouveau serveur : étape 3, puis `docker login` (étape 8). Remettre `.env` dans `/opt/taskora` (`chmod 600 .env`).
2. Faire mener le nom au nouveau serveur (étape 2). Avec un nom d'hébergeur, il change : corriger `.env` (§ Changer de nom).
3. Récupérer la dernière copie ; la commande affiche la version à déployer et la suite :
```sh
deploy/sauvegarde.sh recuperer
sudo install -D -m 644 var/recuperation-<copie>/legal.json /etc/taskora/legal.json
deploy/taskora.sh deploy <version affichée>
deploy/taskora.sh restore var/recuperation-<copie>/base.sql.gz --oui
deploy/sauvegarde.sh restaurer-fichiers        # seulement si les fichiers joints étaient sur le serveur
```
4. Ouvrir le site, un tableau et une pièce jointe. Puis `deploy/sauvegarde.sh envoyer && deploy/sauvegarde.sh verifier && sudo deploy/systemd/installer.sh`, et effacer `var/recuperation-<copie>/`.

Si le serveur perdu a pu être compromis, changer tous les secrets du `.env` avant le déploiement (sauf `BACKUP_PASSWORD`, nécessaire pour lire les copies). Si le registre n'a plus cette version, la republier (étape 8). Tout le monde doit se reconnecter.

| | Annoncé |
|---|---|
| Perte de données (base, et fichiers joints s'ils sont sur le serveur) | 6 heures au plus si les copies réussissent ; une copie en échec est signalée aussitôt |
| Fichiers joints sur S3 | aucune, sauf perte du compte S3 |
| Durée | compter une demi-journée : **jamais mesurée sur un vrai serveur** ; la CI joue l'étape 3 en quelques minutes, avec une base minuscule |

## À savoir
- Le réseau `10.213.80.0/29` doit être libre sur le serveur (sinon : `docker-compose.prod.yml` et `deploy/nginx/real-ip.conf`).
- Docker ouvre ses ports sans passer par le pare-feu du système : seuls 80 et 443 sont publiés, c'est contrôlé en CI.
- `TASKORA_REGISTRATION=public` ne doit pas servir sur Internet pour l'instant.
