# Répétition de la mise à jour de web seul (29/12/2026)

Script : `docs/ops/scripts/go-maj-web.sh`. Répétition : `docs/ops/scripts/rehearsal-maj-web.sh`, pile jetable avec toutes les tranches et la gateway routées, images du commit déployé `16946a84b529a5e5fc88320e845e84dbbf310c60`. CI GitHub (Linux) : [run 52489893556](https://github.com/HajaTahiriniaina/taskora/actions/runs/52489893556), vert.

| Cas | Résultat |
|---|---|
| Portes rouges (registre, import T2, gateway, compte rendu, périmètre, origin/main, checkout modifié, transfert, requête en cours, pré-contrôle) et `DRY=1` | web non touché |
| Configuration nginx refusée par la nouvelle image | refus avant recréation |
| web qui ne démarre pas, rouge après recréation, double Ctrl-C, terminal fermé | retour confirmé |
| Script tué après la recréation puis relancé, Ctrl-C pendant cette reprise | retour puis succès ; retour confirmé |
| Relance après succès, retour à la main, reprise | conformes |
| SC-IMPORT-003 (Playwright) | rouge sur l'image d'avant, vert sur l'image construite par le script |

Coupure mesurée : 0,5 s (0,3 s au run précédent). Mise à jour nominale : 23 s, image reconstruite avec les couches en cache, observation de 8 s au lieu de 30. Rien de tout cela n'est mesuré sur le Mac.

REPETITION_MAJ_WEB=REUSSIE
REPETITION_MAJ_WEB_COMMIT=b9f47ce0fad0625a67e9ee1eacf6153979b49eeb
