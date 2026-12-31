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
| 1 | Inscription sur invitation ou publique, mot de passe perdu par lien | lancé |
| 2 | Durcissement : surcouche de production, Caddy, secrets, en-têtes, limites, journaux | lancé |
| 3 | Images GHCR privées, scripts de déploiement et de retour, sans serveur | lancé |
| 4 | Flyway sur le schéma `taskora` | lancé |
| 5 | Sauvegardes hors site et surveillance | attend un achat ou un compte |
| 6 | Pages légales, polices hébergées | lancé |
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
