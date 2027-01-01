# Mise en production du web

Plan demandé par l'utilisateur le 30/12/2026, travaux sans achat lancés le 31/12/2026. Ce dépôt est **public** : ni nom, ni adresse, ni hébergeur, ni coût, ni secret ici. Le plan complet (achats, coûts, démarches) est tenu hors du dépôt.

Rappel de l'utilisateur : pas de tarif pour l'instant, donc ni offre payante ni facturation dans Taskora.

## Choix retenus
Recommandations du plan, appliquées par défaut et modifiables par l'utilisateur.

| Sujet | Choix |
|---|---|
| Cible | un serveur unique, docker compose, Caddy devant `web` pour le TLS |
| Inscription | `TASKORA_REGISTRATION=invitation` par défaut, `public` au choix |
| Qui peut inviter une personne sans compte | les adresses de `TASKORA_INVITERS` ; vide : seule la commande serveur |
| Données | base vide, réimport depuis Trello |
| Fichiers | S3, bucket et clé propres à la production |
| Déploiement | déclenché à la main, après CI verte |
| Pages légales | avant l'ouverture, même sur invitation |
| E-mails | après la mise en ligne (lot 8) ; d'ici là, liens copiés à la main |

## Lots
| Lot | Contenu | État |
|---|---|---|
| 1 | Inscription sur invitation ou publique, mot de passe perdu par lien | fait |
| 2 | Durcissement : surcouche de production, Caddy, secrets, en-têtes, limites, journaux | fait |
| 3 | Images GHCR privées, scripts de déploiement et de retour, sans serveur | fait |
| 4 | Flyway sur le schéma `taskora` | fait |
| 5 | Sauvegardes hors site et surveillance | scripts prêts ; comptes à créer par l'utilisateur |
| 6 | Pages légales, polices hébergées | fait |
| 7 | Mise en ligne | attend un achat |
| 8 | E-mails | après 7 |
| 9 | Ouverture publique (vérification d'e-mail, anti-robots, quotas, suppression de compte) | après 8 |

Le mode `public` ne doit pas servir sur Internet avant le lot 9.

## Lot 1 : inscription

### Règles
- `TASKORA_REGISTRATION` (identity) : `invitation` (défaut) ou `public` ; autre valeur : refus de démarrer.
- `SIGNUP_INVITE_SECRET` (identity et board, le même) : au moins 32 caractères et différent des autres secrets. Obligatoire dans identity en mode `invitation`. En mode `public`, facultatif : sans lui, ni lien d'invitation ni lien de mot de passe. Dans board, absent : aucun lien, board démarre.
- `TASKORA_INVITERS` (board) : adresses séparées par des virgules, comparées sans casse ni espaces. Elles seules reçoivent un lien quand elles invitent une personne sans compte. L'invitation au tableau, elle, marche comme avant pour tous.
- Aucun secret, jeton ou lien dans un journal (sauf la sortie de la commande serveur qui le demande). Comparaison des signatures en temps constant.

### Jeton (figé, partagé par identity, board et le front)
`base64url(charge) + "." + base64url(HMAC-SHA256(clé, "taskora:" + usage + ":" + base64url(charge)))`, sans remplissage.
Charge JSON : `{"v":1,"p":"signup"|"reset","e":"<e-mail normalisé>","x":<expiration, secondes epoch>}`. Une version ou un usage inconnu est refusé.
- `signup` : clé `SIGNUP_INVITE_SECRET`, 7 jours.
- `reset` : 1 heure ; la clé dépend aussi du hachage actuel du mot de passe, donc le lien meurt dès que le mot de passe change.
- Un vecteur de test commun est rangé dans `docs/contracts/fixtures/` et vérifié par les trois.

### Contrat
| Route | Comportement |
|---|---|
| `GET /api/auth/config` | public, 200 `{"registration":"invitation"\|"public"}` |
| `POST /api/auth/register` | champ facultatif `inviteToken`. En mode invitation, sans jeton valide pour cet e-mail : 403 `{"error":"L'inscription se fait sur invitation. Demandez un nouveau lien à la personne qui vous a invité."}`, avant toute recherche du compte. En mode public, le champ est ignoré |
| `POST /api/auth/password-reset` | public, `{"token","password"}` : 204 ; jeton invalide, expiré, déjà servi ou compte inconnu : 400 `{"error":"Ce lien n'est plus valable. Demandez-en un nouveau."}`, même réponse dans tous les cas |
| `POST /api/boards/{id}/members`, réponse « invité » | champ `signupToken` en plus, seulement si l'appelant figure dans `TASKORA_INVITERS` et si le secret est posé |
| Commandes | `docker compose run --rm identity --identity.invite=ADRESSE` et `--identity.reset-link=ADRESSE` : affichent le lien, n'ouvrent aucun port, code 0 ou 1. Base des liens : `TASKORA_PUBLIC_URL` |

Liens : `/register#invite=<jeton>` et `/reset-password#token=<jeton>`. Le fragment n'atteint pas le serveur ; le front le retire de la barre d'adresse après lecture.

### Scénarios
| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-PROD-101 | critique | Étant donné le mode invitation, quand l'inscription arrive sans jeton, ou avec un jeton falsifié, expiré, d'un autre usage ou pour un autre e-mail, alors 403 et aucun compte | API, sécurité (backend) |
| SC-PROD-102 | critique | Étant donné un jeton valide, quand la personne s'inscrit (e-mail en autre casse ou avec espaces), alors 201 et accès au tableau qui l'invite ; une seconde fois : 409 | API (backend) |
| SC-PROD-103 | critique | Étant donné le mode invitation, quand un e-mail déjà inscrit est présenté sans jeton, alors la même réponse 403 que pour un e-mail inconnu | sécurité (backend) |
| SC-PROD-104 | critique | Étant donné le mode public, quand on s'inscrit, alors le comportement est celui d'avant | API (backend) |
| SC-PROD-105 | critique | Étant donné une valeur inconnue, ou un secret absent ou trop court en mode invitation, quand identity démarre, alors il refuse en nommant la variable sans sa valeur | unitaire (backend) |
| SC-PROD-106 | critique | Étant donné un membre hors de `TASKORA_INVITERS`, quand il invite une personne sans compte, alors l'invitation est créée, sans jeton dans la réponse | API, sécurité (backend) |
| SC-PROD-107 | important | Étant donné les commandes serveur, quand elles sont lancées, alors elles affichent un lien qui fonctionne et rien d'autre de secret | intégration (backend) |
| SC-PROD-108 | critique | Étant donné un lien de mot de passe, quand il a servi, a expiré ou que le mot de passe a changé, alors 400 et rien ne change | API, sécurité (backend) |
| SC-PROD-109 | important | Étant donné le mode invitation, quand un visiteur sans jeton ouvre l'accueil, la connexion ou `/register`, alors « Créer un compte » est absent et l'inscription sur invitation est expliquée | unitaire, e2e (frontend) |
| SC-PROD-110 | important | Étant donné un lien valide, quand il est ouvert, alors l'e-mail est prérempli et non modifiable, et le jeton quitte la barre d'adresse | unitaire, e2e (frontend) |
| SC-PROD-111 | important | Étant donné une réponse avec `signupToken`, quand l'invitation est envoyée, alors l'écran propose « Copier le lien » | unitaire (frontend) |
| SC-PROD-112 | important | Étant donné un échec de `GET /api/auth/config`, quand la page s'affiche, alors le formulaire reste utilisable et le serveur tranche | unitaire (frontend) |

Limites assumées : annuler l'invitation au tableau ne révoque pas le lien ; changer de mot de passe ne coupe pas les sessions ouvertes (jetons de 7 jours).

## Lot 2 : durcissement
| Id | Priorité | Attendu | Validation (pôle) |
|---|---|---|---|
| SC-PROD-201 | critique | `docker-compose.prod.yml` : tout secret absent, vide ou contenant `change_me` fait échouer le contrôle avant démarrage, en nommant la variable sans sa valeur | contrôle CI (DevOps) |
| SC-PROD-202 | critique | Seuls 80 et 443 de Caddy sont publiés ; ni base, ni `web`, ni 8088, ni SonarQube | contrôle CI (DevOps) |
| SC-PROD-203 | critique | La vraie adresse du client atteint la limite de connexion ; un `X-Forwarded-For` ou `X-Real-IP` forgé par le client est sans effet | API (DevOps) |
| SC-PROD-204 | critique | Limites de connexion actives par défaut en production, par e-mail et par IP : 429 au-delà | API (DevOps) |
| SC-PROD-205 | important | CSP, `X-Content-Type-Options`, `Referrer-Policy`, anti-iframe sur l'application ; HSTS par Caddy ; la CSP propre à `/uploads/` est conservée ; éditeur, visionneuses, aperçus, Web Push et import marchent sous CSP | e2e (DevOps, frontend) |
| SC-PROD-206 | important | Rotation des journaux et `mem_limit` sur tous les services ; aucun jeton dans les journaux d'accès | contrôle CI (DevOps) |
| SC-PROD-207 | critique | Aucune vulnérabilité HIGH ou CRITICAL corrigeable dans les images construites (`web`, `init`, `db-schema`, comme les services Java) ni dans les dépendances livrées du front ; toute exception est écrite, justifiée et datée ; une analyse impossible est un échec | contrôle CI (DevOps) |
| SC-PROD-208 | important | Chaque semaine, toutes les images sont analysées, y compris Caddy, MariaDB et Gotenberg : une image tierce est signalée, et ne met le contrôle au rouge que si l'étiquette publiée en amont corrige des vulnérabilités | contrôle CI (DevOps) |
| SC-PROD-209 | critique | Sans jeton valable, une requête à gros corps reçoit 401 avant que son corps soit lu : des envois parallèles n'écrivent rien sur le disque et rien n'atteint les services. Connexion, inscription et petits corps inchangés ; 401 lisible par l'application mobile ; contrôle impossible → 502 | sécurité (DevOps) |
| SC-PROD-210 | critique | Débit et requêtes simultanées bornés par adresse réelle sur `/api/` : au-delà, 429 en JSON et en français ; un usage normal, à plusieurs derrière une adresse, et les fichiers de l'application ne sont pas gênés | sécurité (DevOps) |
| SC-PROD-211 | important | `/robots.txt` interdit tout ; `X-Robots-Tag: noindex, nofollow` sur l'application et `/uploads/` | API, e2e (DevOps, frontend) |
| SC-PROD-212 | critique | Une personne connectée ne peut pas remplir le disque : corps en cours bornés par adresse et en tout, quelle que soit la route ; un téléchargement lent n'écrit rien. Au plus 5,2 Go de fichiers temporaires, nginx et attachment-service réunis, sous les 8 Go exigés au déploiement | sécurité (DevOps) |
| SC-PROD-213 | critique | Une adresse qui garde toutes ses places n'empêche pas les autres d'envoyer ; un envoi sans jeton valable n'en prend aucune ; un envoi muet est coupé après 60 s ; refus 429 en JSON français avec `Retry-After`, lisible par l'application mobile ; même résultat en HTTP/2 par Caddy | sécurité (DevOps) |
| SC-PROD-214 | critique | Étant donné la limite de mémoire de `web` en production et un disque lent (15 Mo/s), quand 4 puis 10 fichiers de 104 Mio sont envoyés à la fois, alors tous sont acceptés et le noyau n'arrête jamais nginx | pile jetable (DevOps) |

Limites de SC-PROD-210, par adresse (`frontend/nginx.conf`) :
- **50 requêtes par seconde, réserve de 1000** : un tableau à plusieurs centaines d'images, ou dix personnes qui rechargent ensemble, tiennent dans la réserve ; l'actualisation périodique reste très en dessous.
- **300 requêtes simultanées** : un navigateur en ouvre une centaine au plus en HTTP/2 ; chacune occupe deux connexions sur les 1024 d'un processus nginx.

Disque occupé par les corps en cours (SC-PROD-212 et 213, `frontend/nginx.conf`). Le dossier temporaire de nginx est dans la couche du conteneur, donc sur le disque du serveur :

| Corps | Par adresse | En tout | Disque au plus |
|---|---|---|---|
| Pièces jointes, images de l'éditeur (105 Mio), import Trello (21 Mio) | 10 | 30 | 3,3 Go (1,1 Go par adresse) |
| Autres routes, 10 000 octets à 2 Mio | 40 | 200 | 0,4 Go |
| Dossier temporaire d'attachment-service : 4 envois, 1 copie Trello, 2 aperçus, 2 miniatures à la fois | | | 1,5 Go environ |

- Le front envoie trois fichiers à la fois et reprend après un refus : trois personnes derrière une même adresse envoient ensemble sans attendre, les suivantes attendent leur tour sans message (SC-ATTACH-071).
- La place d'un envoi est prise après le contrôle du jeton. Avant le 31/12/2026 : 100 par adresse, sans plafond commun, soit 11 Go par adresse.
- `/api/attachments/{id}/content` et `/uploads/` ne passent plus par le disque de nginx : un client lent occupe un fil d'attachment-service pendant son téléchargement.
- Transfert des fichiers Trello : rien dans nginx (relais sans tampon), un fichier à la fois.
- **Reste possible** : une personne qui a un compte et dispose de trois adresses, avec des envois très lents (un octet par minute suffit), occupe les 30 places et retient les envois de tous ; lectures et autres écritures continuent. nginx ne sait pas borner la durée totale d'un envoi. Remède : bloquer ces adresses. Les 200 places des autres corps sont prises avant le contrôle du jeton : cinq adresses sans compte peuvent les occuper par vagues de 30 s ; les petites écritures (moins de 10 000 octets) passent toujours.
- Borne physique écartée : un volume Docker n'a pas de taille limite sans mémoire vive (`tmpfs`), partition dédiée ou quotas XFS à préparer sur chaque serveur ; plein, il refuserait en 500 les envois de tous.

Le jeton est contrôlé par `GET /api/me` (gateway, ou identity en `legacy`) quand le corps annoncé fait 10 000 octets ou plus, ou n'annonce pas sa taille. Les corps restent mis en tampon par nginx : un client lent n'occupe pas les services. Service d'identité arrêté : ces envois échouent (502) jusqu'à son retour.

La pile locale sans la surcouche garde son comportement.

## Lot 3 : images et déploiement
| Id | Priorité | Attendu | Validation (pôle) |
|---|---|---|---|
| SC-PROD-301 | critique | Images publiées sur GHCR seulement depuis `main` après CI verte, étiquetées par SHA complet, **privées** ; aucun secret dans une image. Publication lancée à la main seulement (`gh workflow run publish-images.yml --ref main -f sha=<sha>`), jamais à la fusion | contrôle CI (DevOps) |
| SC-PROD-302 | critique | Le script de déploiement contrôle la configuration, sauvegarde la base, tire les images du SHA demandé, migre, démarre et vérifie ; un échec s'arrête avec un message et la commande de retour | pile jetable en CI (DevOps) |
| SC-PROD-303 | critique | Le retour au SHA précédent marche en une commande, sans toucher à la base ni aux volumes | pile jetable en CI (DevOps) |
| SC-PROD-304 | important | Le déploiement est refusé tant que les informations légales sont incomplètes | contrôle CI (DevOps) |

Aucun déploiement réel dans ce lot : ni serveur, ni clé SSH, ni workflow qui s'y connecte.

## Lot 4 : Flyway sur `taskora`
| Id | Priorité | Attendu | Validation (pôle) |
|---|---|---|---|
| SC-PROD-401 | critique | Une base neuve et une base existante arrivent au même schéma | intégration (backend) |
| SC-PROD-402 | critique | Sur une base existante remplie, la première exécution pose la référence sans modifier ni tables ni données ; la seconde ne fait rien | intégration (backend) |
| SC-PROD-403 | critique | Les droits limités des comptes de service sont inchangés ; aucun service ne reçoit de droit DDL sur `taskora` | intégration, sécurité (backend) |
| SC-PROD-404 | critique | Une migration en échec arrête le déploiement avant le démarrage des services | intégration (DevOps) |
| SC-PROD-405 | important | Une base dont le schéma diffère de la référence est refusée avec un message clair, sans écriture | intégration (backend) |

Règle : migrations compatibles avec la version précédente (ajouter d'abord, supprimer à la version suivante). Aucune table supprimée dans ce lot (F4 reste à part).

## Lot 5 : sauvegardes hors site et surveillance
Scripts prêts, éprouvés sur une pile et un stockage jetables ; buckets et service d'alerte sont à créer par l'utilisateur. Mode d'emploi : [production.md](../production.md).

| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-PROD-501 | critique | Étant donné la base et la configuration des copies, quand l'envoi est lancé, alors un dump entier de toutes les bases, `legal.json` et la version partent chiffrés dans un dépôt hors site ; `.env` n'y est jamais ; la rétention (7 jours, 4 semaines, 3 mois, réglable) s'applique ensuite | unitaire shell, pile jetable (DevOps) |
| SC-PROD-502 | critique | Étant donné un dump tronqué, un disque plein, une base arrêtée, un dépôt injoignable ou un mauvais mot de passe, quand l'envoi est lancé, alors rien n'est nettoyé, la copie n'est pas datée comme réussie, l'échec est signalé, les fichiers en clair (600) sont effacés | unitaire shell, pile jetable (DevOps) |
| SC-PROD-503 | critique | Étant donné une base altérée après une copie, quand la copie est récupérée puis restaurée par `taskora.sh restore`, alors les données d'avant reviennent ; une copie incomplète n'est jamais proposée à la restauration | unitaire shell, pile jetable (DevOps) |
| SC-PROD-504 | critique | Étant donné la dernière copie, quand la vérification est lancée, alors le dépôt entier est contrôlé, la copie est restaurée dans une base jetable sans réseau ni port, tables et nombres de lignes sont comparés, tout est détruit ; un écart est signalé | unitaire shell, pile jetable (DevOps) |
| SC-PROD-505 | important | Étant donné des sauvegardes locales qui s'accumulent, quand une sauvegarde ou un envoi réussit, alors les N dernières restent, sous un âge maximal ; jamais effacées : la dernière, celle d'un déploiement non abouti, un fichier étranger à l'outil | unitaire shell (DevOps) |
| SC-PROD-506 | critique | Étant donné un conteneur absent, arrêté, malade ou qui redémarre en boucle, un site, une API ou un certificat en défaut, un disque ou une mémoire pleins, une copie ou une vérification trop ancienne, un message d'outbox en échec ou bloqué, quand la surveillance passe, alors l'échec est envoyé avec sa cause ; une lecture impossible est un échec ; au retour à la normale, un succès est envoyé | unitaire shell, pile jetable (DevOps) |
| SC-PROD-507 | critique | Étant donné le serveur arrêté, ou la surveillance interrompue, quand aucun signal n'arrive, alors le service qui reçoit les signaux alerte ; sans URL configurée, la surveillance refuse de tourner | unitaire shell ; alerte réelle à essayer par l'utilisateur |
| SC-PROD-508 | important | Étant donné les unités systemd, quand elles sont installées par une commande, alors copie toutes les 6 h, surveillance toutes les 5 min, vérification mensuelle, rattrapées après un arrêt (`Persistent=true`) | `systemd-analyze verify`, pile jetable (DevOps) |
| SC-PROD-509 | critique | Étant donné la perte totale du serveur, quand un serveur neuf suit la procédure de `docs/production.md`, alors même version, base et `legal.json` retrouvés avec le seul `.env` gardé ailleurs ; la clé du serveur ne peut pas détruire l'historique des copies | pile jetable (DevOps) |
| SC-PROD-510 | important | Étant donné une configuration sans copie hors site ou sans alerte, quand elle est contrôlée avant un déploiement, alors un avertissement net est affiché, sans bloquer ; une configuration incomplète ou une URL sans TLS est refusée | contrôle CI (DevOps) |
| SC-PROD-511 | critique | Étant donné les copies et la surveillance, quand elles réussissent ou échouent, alors aucun secret (URL de signal comprise) ni donnée personnelle dans une ligne de commande, un journal ou un signal ; une seule opération à la fois avec les déploiements | unitaire shell, pile jetable (DevOps) |

Choix :
- restic, en image épinglée : chiffrement sur le serveur, rétention et contrôle intégrés.
- Un ancien message d'outbox en échec (plus de 24 h) et l'absence de copie configurée sont des rappels, pas des alertes : une alerte permanente masquerait la panne suivante.
- Les fichiers joints reposent sur les versions du bucket S3 (30 jours), sans seconde copie ; avec `STORAGE_DRIVER=local`, ils partent dans chaque copie (SC-PROD-520).
- Copies et fichiers peuvent être dans le même compte S3 : deux buckets, deux clés. Limite : perdre le compte perd les deux.

Non prouvé en CI : les vrais fournisseurs, l'application de la règle d'expiration par S3, la réponse 403 de S3 sans `s3:ListBucket` (documentation d'AWS, comportement du code lu), la durée d'une vraie reprise.

## Lot 5 bis : petit serveur, seul achat
Décisions : un petit VPS est le seul achat. Nom prêté par l'hébergeur ou sous-domaine gratuit, jamais une adresse IP ; copies dans le compte S3 existant ; service d'alerte gratuit ou aucun ; fichiers joints sur S3 (conseillé) ou sur le disque du serveur ; images amd64 seulement.

| Id | Priorité | Étant donné / Quand / Alors | Validation (pôle) |
|---|---|---|---|
| SC-PROD-512 | critique | Étant donné un premier déploiement en échec, quand on lance `compose`, `backup`, une copie ou la surveillance, alors la version en échec est utilisée et aucun retour impossible n'est conseillé ; relancer le déploiement suffit. Une réparation de l'historique des migrations utilise toujours l'image de la version en échec | unitaire shell, pile jetable (DevOps) |
| SC-PROD-513 | critique | Étant donné le mode invitation dès le premier démarrage et une base vide, quand la commande de `docs/production.md` est lancée, alors le lien affiché crée le premier compte ; après `TASKORA_INVITERS`, ce compte peut inviter ; le lien de mot de passe s'obtient de même | pile jetable (DevOps) |
| SC-PROD-514 | critique | Étant donné un bucket, une clé ou des droits faux, quand on déploie, alors l'essai d'écriture échoue avant tout changement, avec un message clair | unitaire shell, pile jetable (DevOps) |
| SC-PROD-515 | critique | Étant donné un nom d'exemple ou réservé, une adresse IP ou un e-mail fictif, quand la configuration est contrôlée, alors elle est refusée ; seule la CI l'admet, par une variable explicite, IP exceptée | contrôle CI (DevOps) |
| SC-PROD-516 | important | Étant donné un serveur neuf, quand `deploy/init-env.sh` est lancé, alors un `.env` complet (secrets, paire VAPID, S3, copies) est écrit en 600, accepté par le contrôle, sans secret affiché ni `.env` écrasé | unitaire shell, pile jetable (DevOps) |
| SC-PROD-517 | important | Étant donné un processeur autre qu'amd64 ou un disque presque plein, quand on déploie, alors refus avant tout téléchargement ; après une réussite, seules restent les images de la version en service et de la précédente, aucune autre image n'est touchée | unitaire shell (DevOps) |
| SC-PROD-518 | important | Étant donné un nom partagé avec d'autres, quand le site répond, alors HSTS ne vaut que pour ce nom, sans `includeSubDomains` ni `preload` | contrôle CI, pile jetable (DevOps) |
| SC-PROD-519 | critique | Étant donné un petit serveur, quand 40 personnes travaillent, que 4 fichiers de 100 Mo, des images, des conversions, des imports à la limite, une purge, une copie et un déploiement passent, alors aucun arrêt OOM, aucun redémarrage, et chaque conteneur reste sous 90 % de sa limite | pile jetable (DevOps) |
| SC-PROD-520 | critique | Étant donné `STORAGE_DRIVER=local`, quand le serveur est perdu, alors les fichiers joints reviennent de la dernière copie ; une copie sans eux est signalée | unitaire shell, pile jetable (DevOps) |
| SC-PROD-521 | important | Étant donné un serveur Ubuntu neuf, quand `deploy/preparer-serveur.sh` est lancé une ou deux fois, alors Docker, pare-feu, mises à jour, mémoire d'échange et compte sont prêts ; le mot de passe SSH n'est coupé que si une clé existe | runner jetable (DevOps) |
| SC-PROD-522 | important | Étant donné les commandes `aws` de la documentation, quand elles sont lues par `aws`, alors toutes sont valides et le préfixe des droits est celui du modèle | contrôle CI (DevOps) |
| SC-PROD-523 | important | Étant donné une base en marche, quand un déploiement peut la remplacer, alors elle est sauvegardée avant ; une nouvelle version de MariaDB met ses tables système à niveau seule | unitaire shell, contrôle CI (DevOps) |

Mémoire (SC-PROD-519) : plus haut mesuré hors cache, puis limite, en Mio. identity 348 / 448, board 1 048 / 1 280, attachment 281 / 640, notification 217 / 384, import 816 / 1 280, gateway 236 / 384, converter 267 / 1 024, database 337 / 512, caddy 25 / 128, web 13 / 512 (pages des envois en cours d’écriture, SC-PROD-214) ; ensemble 2 956 au plus. La somme des limites (6 592) dépasse 4 Go : tout ne culmine pas à la fois. `import` et `converter` restent en place : `import` coûte 200 Mio au repos et rend une partie de son tas (G1), LibreOffice s'arrête seul quelques minutes après la dernière conversion ; les arrêter ajouterait un mécanisme et des pannes pour peu de gain.

Non prouvé en CI : un vrai VPS, Debian, le certificat de Let's Encrypt, le vrai S3 d'AWS, une vraie montée de version de MariaDB.

## Lot 6 : pages légales
| Id | Priorité | Attendu | Validation (pôle) |
|---|---|---|---|
| SC-PROD-601 | critique | `/mentions-legales` et `/confidentialite` sont accessibles sans connexion, avec un lien depuis l'accueil, la connexion et l'inscription | unitaire, e2e (frontend) |
| SC-PROD-602 | critique | Nom, adresse, contact, hébergeur, durées de conservation des journaux et des sauvegardes, base légale, autorité de contrôle, pays des données et délai de réponse viennent d'un fichier du serveur, `legal.json`, jamais du dépôt ni de l'image ; un champ absent affiche « À compléter », jamais une valeur devinée | unitaire (frontend) |
| SC-PROD-603 | important | La confidentialité décrit ce que le code fait vraiment : données, `localStorage`, S3, services push, import Trello, liens `/uploads` lisibles par qui les possède, corbeille de 30 jours, suppression de compte sur demande | relecture (Paul), validation (utilisateur) |
| SC-PROD-604 | important | Aucune requête vers un hôte tiers au chargement (polices hébergées) | e2e (frontend) |

`legal.json` : `{"editorName","editorAddress","contactEmail","publicationDirector","hostName","hostAddress","hostContact","logRetention","backupRetention","legalBasis","supervisoryAuthority","dataCountry","requestDelay"}`, chaînes, servi en `/legal.json`. Les treize champs sont obligatoires pour déployer (SC-PROD-304), sauf dans le cas suivant.

Champ facultatif `nonProfessionalEditor`, booléen. À `true` et sans `editorAddress` (absent, nul ou vide), les deux pages affichent pour l'adresse de l'éditeur « Non publiée (éditeur non professionnel) », sans rien affirmer d'autre, et le déploiement est accepté. Une adresse fournie est affichée. Toute autre valeur que le booléen `true` est ignorée : adresse obligatoire, « À compléter » si elle manque. Les autres champs, dont `hostName`, `hostAddress` et `hostContact`, restent obligatoires.

Les six derniers champs ne servent qu'à la page de confidentialité :

| Champ | Ligne de la page |
|---|---|
| `logRetention` | Journaux techniques (durée de conservation) |
| `backupRetention` | Sauvegardes (durée de conservation) |
| `legalBasis` | Base légale des traitements |
| `supervisoryAuthority` | Autorité de contrôle compétente |
| `dataCountry` | Pays où se trouvent les données |
| `requestDelay` | Délai de réponse aux demandes |
