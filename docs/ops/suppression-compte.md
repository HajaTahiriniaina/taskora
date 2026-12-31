# Supprimer un compte sur demande (procédure manuelle)

SC-PROD-603. Taskora n'a ni bouton ni API de suppression de compte (prévu au lot 9). La demande arrive au contact affiché sur `/confidentialite`.
Ce document décrit et repère ; **il ne contient volontairement aucune commande qui efface**. Le jour venu, les requêtes d'effacement s'écrivent pour le cas précis, après sauvegarde, et sont relues par une seconde personne.

Requêtes de repérage, en lecture seule : [reperage-compte.sql](reperage-compte.sql).

## Où sont les données

| Donnée | Où | Si la ligne `taskora.user` disparaît |
|---|---|---|
| Compte (nom, e-mail, empreinte du mot de passe) | `identity.user_account` **et** sa copie `taskora.user` | chaque copie s'efface à part : aucune clé étrangère entre les deux schémas |
| Tableaux possédés, avec listes, cartes, commentaires de tous, champs, étiquettes, invitations | `taskora.board.owner_id` | **supprimés pour tous les membres** |
| Commentaires écrits chez les autres, et leurs pièces jointes en base | `taskora.comment.author_id` | supprimés ; les fichiers restent dans S3 |
| Participations, assignations, notifications reçues, abonnements push | `board_member`, `card_assignee`, `notification.recipient_id`, `push_subscription` | supprimés |
| Cartes créées, fichiers joints, historique, chez les autres | `card.created_by_id`, `attachment.uploader_id`, `activity.actor_id` | gardés, auteur vidé |
| Nom écrit dans un texte (mention, historique d'assignation), et extrait de ses commentaires dans les notifications des autres (80 caractères) | `comment.content`, `activity.data`, `notification.message` | **gardé** ; la notification n'est plus reliée au compte |
| Nom d'auteur importé de Trello | `comment.external_author`, `activity.external_actor` | **gardé** (aucun lien avec le compte) |
| Traces d'inscription et de profil (nom, e-mail) | `identity.outbox_message`, tous statuts, livrés compris | **gardées** : la purge existe dans le code mais rien ne l'appelle |
| Messages entre services | `board.outbox_message` | livrés : effacés après 30 jours ; en échec (`FAILED`, avec le texte de la notification) et `HELD` (identifiants) : gardés |
| Fichiers Trello à copier (nom, adresse Trello) | `trello_import_file.uploader_id` | gardés, auteur vidé ; supprimés avec le tableau ou la carte |
| Traces de pièces jointes | `attachment.outbox_message` (`HELD`, identifiants), `attachment.import_file_receipt` (clés, donc noms de fichiers) | gardées, sans purge |
| Messages push | `notification.push_delivery` | effacés par la purge après 7 jours |
| Invitation reçue par e-mail | `taskora.invitation.email` | gardée (aucun lien avec le compte) |
| Fichiers | S3, clés dans `attachment.storage_key`, `thumb_key`, `preview_key` | **jamais effacés par une suppression en base** |
| Journaux et sauvegardes | hors base | selon leur durée de conservation, à décider |

## Marche à suivre

1. **Vérifier l'identité** : réponse à un message envoyé à l'adresse du compte. Noter la date de la demande, sans copier de contenu.
2. **Prévenir** : les tableaux possédés disparaissent aussi pour leurs membres. La propriété d'un tableau **ne se transfère pas** aujourd'hui.
3. **Repérer** : session `mariadb` interactive, compte administrateur, `SET @email = '…';` puis `SOURCE` avec le chemin du fichier. `SOURCE` lit sur la machine où tourne le client : dans un conteneur, y copier d'abord le fichier, ou coller son contenu. La sortie contient des données personnelles : la garder jusqu'à l'étape 7, puis la supprimer.
   - `C0` : `coherent` doit valoir 1. Sinon, s'arrêter et comprendre.
   - `C1` : tableaux possédés, et nombre d'autres membres touchés.
   - `C5` et `C7` : fichiers à relever **maintenant**. Dès l'étape 4, des lignes disparaissent et plus rien ne relie ces fichiers au compte. `C7` ne donne que des identifiants : ouvrir chaque texte et noter les clés `/uploads/…`.
   - `C8` : notifications des autres qui citent la personne. À traiter avant la suppression, qui coupe le lien.
4. **Faire faire par la personne, dans l'application**, tout ce qui peut l'être : c'est le seul chemin qui libère les fichiers proprement.
   1. Supprimer les fichiers qu'elle a joints aux cartes, et ses commentaires. Un fichier joint à un **commentaire** reste dans S3, qu'on supprime le fichier ou le commentaire : son fichier d'origine est à effacer à l'étape 6 (relevé `C5`).
   2. Mettre ses tableaux à la corbeille, puis « Supprimer définitivement ». Les pièces jointes partent alors de S3.
   3. Retirer ses appareils (Profil, Notifications), supprimer ses notifications, quitter les tableaux des autres. En dernier : on ne peut plus supprimer ses commentaires d'un tableau quitté.
5. **Repérer de nouveau**, sans jeter le premier relevé, puis sauvegarder la base.
6. **Effacer le reste**, avec un compte administrateur : aucun compte de service n'a le droit de supprimer une ligne de `taskora.user`.
   - Les deux copies du compte, dans la même intervention. S'il ne reste que `identity.user_account`, une modification du profil recrée l'autre copie.
   - Ses lignes d'`identity.outbox_message`, les invitations à son adresse, ses lignes de `notification.push_delivery`, les messages `FAILED` de `board.outbox_message` dont il est l'auteur ou le destinataire.
   - Les fichiers S3 relevés en `C5` et `C7` à l'étape 3 et encore présents, un par un, après avoir vérifié qu'aucune autre carte ne les cite.
   - Au choix du responsable : les mentions et textes où son nom subsiste, et les fichiers laissés chez les autres (`C6`).
7. **Contrôler** : le repérage ne trouve plus le compte ; un ancien jeton reçoit 401 ; un fichier effacé n'est plus dans S3 (`/uploads/…` peut encore rediriger : l'erreur vient alors de S3). Un navigateur, ou un cache devant S3, a pu garder une copie.
8. **Répondre** à la personne, et garder une trace minimale (date, identifiant numérique) pour **refaire la suppression si une sauvegarde antérieure est restaurée**.

## Ce qui n'est pas possible proprement aujourd'hui

| Manque | Conséquence |
|---|---|
| Transférer la propriété d'un tableau | supprimer le compte détruit un tableau partagé |
| Relier au compte un fichier inséré dans un texte (`POST /api/uploads`) | ni l'auteur ni la clé ne sont en base : un fichier retiré du texte est introuvable, sauf en comparant S3 et la base |
| Effacer un fichier joint à un commentaire, en supprimant le fichier ou le commentaire | il reste dans S3, lisible par qui possède le lien (sauf si la carte entière est supprimée définitivement avant) |
| Purger les traces d'identity | nom et e-mail gardés sans limite |
| Retirer un nom des textes déjà écrits | à la main, texte par texte |
| Couper une session (jeton de 7 jours) | sans effet ici : sans compte, le jeton est refusé |
| Effacer une personne d'une sauvegarde | attendre l'expiration de la sauvegarde |
| Exporter les données d'une personne (droit d'accès) | aucun outil : réponse préparée à la main, à partir du même repérage |

## Vérification

Requêtes jouées le 31/12/2026 sur une MariaDB locale jetable (12.0.2, alors que le projet utilise la 11.8), créée avec les schémas du dépôt et des données fictives, jamais sur une base réelle. Les effets « supprimé » et « auteur vidé » des tableaux, commentaires, pièces jointes et cartes y ont été constatés ; les autres sont lus dans les clés étrangères de `docker/mariadb/initdb.d/05-taskora-schema.sql`. La marche à suivre complète n'a jamais été jouée.
