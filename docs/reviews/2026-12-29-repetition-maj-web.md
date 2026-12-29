# Répétition de la mise à jour de web seul (29/12/2026)

Script : `docs/ops/scripts/go-maj-web.sh`. Répétition : `docs/ops/scripts/rehearsal-maj-web.sh`, pile jetable avec toutes les tranches et la gateway routées, images du commit déployé `16946a84b529a5e5fc88320e845e84dbbf310c60`. CI GitHub (Linux) : [run 52504427893](https://github.com/HajaTahiriniaina/taskora/actions/runs/52504427893), vert, 0 échec, après les corrections de revue (M1 à M3, m1 à m3).

| Cas | Résultat |
|---|---|
| Portes rouges (registre, import T2, gateway, compte rendu, périmètre, origin/main, checkout modifié, transfert, requête en cours, pré-contrôle) et `DRY=1` | web non touché |
| Configuration nginx refusée par la nouvelle image | refus avant recréation |
| web qui ne démarre pas, rouge après recréation, double Ctrl-C, terminal fermé | retour confirmé |
| Journal de web après un rouge injecté | sauvegardé avant la recréation et avant le retour, en 0600, chemin affiché |
| Script tué après la recréation puis relancé, Ctrl-C pendant cette reprise | retour puis succès ; retour confirmé |
| Relance après succès, retour à la main, reprise | conformes |
| `retour` sur un checkout à un autre commit | `RETOUR REFUSE`, web et checkout non touchés |
| Commande « à défaut », jouée telle qu'affichée, sans les variables compose de la répétition | image, checkout, amonts et autres conteneurs d'avant ; puis mise à jour verte |
| SC-IMPORT-003 (Playwright) | rouge sur l'image d'avant, vert sur l'image construite par le script |

Coupure mesurée : 0,5 s (page et `/api/health`). Mise à jour nominale : 22 s ; reprise après arrêt brutal et mise à jour : 27 s (images construites avec les couches en cache, observation de 8 s au lieu de 30). Rien de tout cela n'est mesuré sur le Mac.

Joués seulement avec des bouchons (`test-gardes-maj-web.sh`, macOS, bash 3.2), pas sur la pile : git illisible, redémarrage de web pendant l'observation, docker figé sur le chemin de retour, web muet, journal impossible à écrire, Ctrl-C pendant la recréation.

REPETITION_MAJ_WEB=REUSSIE
REPETITION_MAJ_WEB_COMMIT=5bfc69ac137534c44143a47a9d150aa2fb478964
