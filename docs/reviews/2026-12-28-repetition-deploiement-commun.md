# Répétition du déploiement commun sur le commit gelé (28/12/2026)

REPETITION_DC=REUSSIE 16946a84b529a5e5fc88320e845e84dbbf310c60

Run [52306612641](https://github.com/HajaTahiriniaina/taskora/actions/runs/52306612641), workflow `rehearsal-deploiement-commun`, au premier essai : tous les jobs verts (`scripts` et les deux variantes), **RB0 à RB5 réussies, 0 échec**. Départ : images et compose de `a2b018a`, notification aux sources de la production (`30e0049`), correctif #109 en place. À déployer : `16946a8`. Pile jetable du runner, aucune action en production.

Sur le même commit : `rehearsal-attachment-t24` [52306619398](https://github.com/HajaTahiriniaina/taskora/actions/runs/52306619398) (six jobs verts), `rehearsal-import-t1` [52306432891](https://github.com/HajaTahiriniaina/taskora/actions/runs/52306432891) (trois passages verts), `ci` de `main` [52306433265](https://github.com/HajaTahiriniaina/taskora/actions/runs/52306433265) verte.

## Variantes

| Variante | Contrôles réussis | Échecs |
|---|---|---|
| `s3`, avec import | 257 | 0 |
| `local`, sans import | 247 | 0 |

## Contrôles joués
- Variables, construction et pré-contrôle sans toucher un conteneur ; refus d'un commit sans #107, #110 ou la limite de 2 Mo, d'un web sans la limite, d'un déploiement sans compte rendu.
- Panne à chacune des étapes (`releve`, `checkout`, `base`, `attachment`, `import` avec-import, `notification`, `api`, `web`, `identity`, `sondes`, `board`, `controles`) : retour automatique à l'état de départ.
- Double Ctrl-C ; Ctrl-C pendant `compose up` (non coupé) ; retour de board impossible (`api` et `web` gardés) puis complété.
- Arrêts brutaux pendant la preuve de restauration (copie de la base retirée) et après `api` ; reprise ; amonts illisibles (refus sans rien toucher) ; retour à la demande avec web arrêté ; correctif #109 rejoué ; écriture par board en 201.
- Après déploiement : sauvegarde prouvée restaurable, amonts inchangés hors clés ajoutées, gateway ni démarrée ni routée, base et convertisseur non recréés, checkout sur le commit gelé, révision de l'image d'`attachment` égale au commit gelé (porte de T4), corps annoncé refusé (401 sur `board:8080`, 413 de l'extérieur), outbox vide, relance sans effet ; jamais d'ancienne image d'`api` ou de `web` avec board nouveau.

## Coupures mesurées (déploiement complet, environ 5 requêtes par seconde)
Plus longue coupure par route ; toutes les routes sont rétablies.

| Route | s3, avec import | local, sans import |
|---|---|---|
| page | 0,7 s | 0,7 s |
| `/api/health` (Symfony) | 0,7 s | 0,5 s |
| `/api/boards` | 7,4 s | 4,5 s |
| `/api/me` | 10,7 s | 6,9 s |
| `/api/notifications/unread-count` | 6,0 s | 3,6 s |
| écriture d'un commentaire | 7,4 s (8 refus sur 157) | 5,2 s (5 refus sur 110) |

Réponses `INATTENDU` pendant ces coupures : des 502 (service en cours de recréation). Les requêtes en échec comptent aussi quelques connexions refusées (code 000). Le journal de web garde en outre des 502 sur `/api/boards` antérieurs à RB5, pendant les arrêts brutaux et retours de RB4.

## Durées et ressources (runner GitHub)

| | s3, avec import | local, sans import |
|---|---|---|
| construction (cache chaud) | 97 s | 66 s |
| déploiement, portes et contrôles | 129 s | 78 s |
| cycle panne puis retour | 27 à 169 s | 21 à 133 s |

- Mémoire au repos après DC (s3) : board 250 Mio, identity 331, attachment 234, notification 207, import 189, base 159, Symfony 56.
- Images du DC : environ 1 Gio au total ; cache de construction 4,9 Go.

## Limites (non prouvé sur le Mac)
- Runner Linux : les scripts n'ont pas été exécutés sur macOS avec Docker Desktop (bash 3.2, outils BSD, mémoire allouée, redémarrage voulu). Les blocs du plan sont collés dans `zsh` avec des bouchons seulement.
- Durées, coupures et mémoire du Mac non mesurées ; la construction à froid y sera bien plus longue.
- Stockage `s3` simulé (MinIO) : droits IAM réels non éprouvés.
- Les données sont un jeu de référence : durée de sauvegarde et de restauration de la base réelle inconnues.
- Gestes joués par requêtes, sans navigateur.
