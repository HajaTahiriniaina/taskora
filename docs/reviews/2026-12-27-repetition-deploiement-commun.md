# Répétition du déploiement commun, état des branches au 27/12/2026

Run [52134740490](https://github.com/HajaTahiriniaina/taskora/actions/runs/52134740490), workflow `rehearsal-deploiement-commun`, commit déployé `2a65d4e` (main `f101a82` et les scripts de DC). Départ : images d'api, web, identity et board construites à `a2b018a`, notification au commit `0721bc3` (N2), amonts et droits de la production. Deux variantes : `s3` avec import, `local` sans import. **RB0 à RB5 réussies, 0 échec.**

Ce compte rendu ne porte **pas** la ligne attendue par `dc-deployer.sh` : la répétition qui autorise le go se rejoue sur le commit gelé (plan §10).

## Joué
- Variables, construction et pré-contrôle sans toucher un conteneur ; DRY sans effet.
- Panne à chacune des étapes (`releve`, `checkout`, `base`, `attachment`, `import`, `notification`, `api`, `web`, `identity`, `sondes`, `board`, `controles`) : retour automatique, images, amonts, checkout, `.env`, fichier non suivi, base et convertisseur identiques au départ, écriture par board en 201.
- Double Ctrl-C pendant le déploiement ; retour de board rendu impossible (`api` et `web` gardés) puis complété ; arrêt brutal après `api`, reprise, retour à la demande.
- Relevé chaque seconde : jamais d'ancienne image d'`api` ou de `web` avec board sur les nouveaux secrets.

## Coupures mesurées (déploiement complet, environ 5 requêtes par seconde)
| Route | s3, avec import | local, sans import |
|---|---|---|
| page | 0,4 s | 0,2 s |
| `/api/health` (Symfony) | 0,2 s | 0,4 s |
| `/api/boards` | 4,4 s | 4,7 s |
| `/api/me` | 7,2 s | 6,9 s |
| `/api/notifications/unread-count` | 3,8 s | 3,8 s |
| écriture d'un commentaire | 4,1 s (5 refus sur 113) | 4,1 s (4 sur 104) |

## Durées et ressources (runner GitHub ; le Mac peut différer)
- Construction : environ 1 min (cache chaud après les images de départ, donc optimiste). Déploiement, portes et contrôles compris : 72 à 81 s. Cycle panne puis retour : 16 à 133 s.
- Images ajoutées : environ 0,93 Gio ; cache de construction 4,8 Go.
- Mémoire au repos après DC : board 235 Mio, identity 320, notification 200, attachment 223, import 197, base 150, Symfony 56.
