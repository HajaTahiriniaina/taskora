# Correctif urgent : corps lus avant l'authentification (board, image du 15/12)

**Défaut** (PR #107) : board lit en mémoire tout corps `x-www-form-urlencoded` en PUT, PATCH ou DELETE avant
de vérifier le jeton ; nginx laisse passer 105 Mo et la JVM s'arrête à la première saturation mémoire. Des
requêtes sans compte peuvent arrêter board. Reproduit en CI sur `a2b018a` seulement, jamais sur la production.

## Commandes

Depuis le Mac, hors du checkout de production (qui n'est ni modifié ni changé de commit) :

```sh
cd /Users/macos/Sites/wt-correctif
bash docs/ops/scripts/correctif-corps.sh verifier   # lecture seule
bash docs/ops/scripts/correctif-corps.sh nginx      # A, à chaud, sans coupure
bash docs/ops/scripts/correctif-corps.sh board      # B, recrée board : coupure des tableaux (mesurée, affichée)
```

Puis à la main : ouvrir un tableau, modifier une description, ajouter un commentaire, téléverser un fichier.

Retour, étape par étape : `... correctif-corps.sh retour-nginx` et `... correctif-corps.sh retour-board`.
Un rouge ou un Ctrl-C pendant `nginx` ou `board` défait l'étape en cours tout seul.

## Ce que fait chaque étape

| | A `nginx` | B `board` |
|---|---|---|
| Change | 2 Mo sur les 5 emplacements de board, `/api/notifications`, `/api/push` (conteneur `web`) | même image, `SPRING_MVC_FORMCONTENT_FILTER_ENABLED=false` et `SPRING_SERVLET_MULTIPART_ENABLED=false` |
| Ferme | gros corps venant de l'extérieur, avec ou sans compte | toute lecture avant authentification, réseau interne compris |
| Laisse | rafale de nombreux corps de moins de 2 Mo ; réseau interne | gros corps **avec** compte (lus en `byte[]`) |
| Preuve | 413 JSON sur 3 Mo annoncés | 401 immédiat sur un corps annoncé, droit sur `board:8080` |
| Se perd si | `web` est **recréé** (un redémarrage la garde) | board est recréé **sans la surcouche** |

Lancer les deux. Non touchés : téléversements, `/api/import`, `location /api/` (Symfony), amonts.

## Refus (rien n'est modifié)

Emplacements nginx différents de ceux attendus ; état partiel ; étiquette `taskora-board` qui ne désigne pas
l'image en service ; `COMPOSE_FILE` du `.env` ou environnement qui ne redonnent pas le board en service ;
santé rouge au départ. Étiquette de retour posée par B : `taskora-board:avant-correctif-corps`.
La surcouche est copiée dans `~/taskora-backups/correctif-corps/board.override.yml` : ne pas la supprimer.

## Jusqu'au déploiement commun (DC)

- Tout `docker compose up` de board sans la surcouche (DC sans #107, `dc-retour.sh`, commande à la main)
  **retire B** ; toute recréation de `web` avec une image antérieure à ce correctif **retire A**.
  Relancer alors le mode voulu : les deux sont sans effet s'ils sont déjà en place.
- Le commit déployé par DC doit contenir **#107** (rend B inutile) et ce correctif de `frontend/nginx.conf`
  (rend A permanent).

## Limites

- Un corps de plus de 2 Mo sur ces routes reçoit 413 (avant : description ou commentaire tronqué à
  200 000 octets). L'éditeur du front n'envoie pas d'image en base64 (`allowBase64: false`, téléversement à part).
- B change aussi des réponses aux clients qui se trompent de type (multipart ou urlencoded au lieu de JSON) :
  400 « JSON invalide. » ; le front envoie du JSON (revue 2026-12-27-filtre-et-inscription, M1).
- notification-service a le même filtre : seule A le couvre, pour l'extérieur.
