# Répétition de la bascule T2 d'import — réussie

REPETITION_IMPORT_T2=REUSSIE
REPETITION_IMPORT_T2_COMMIT=72b43ed35604f6f90c6946d4d8163b8aafe73e9e

Auteur : Manuel (DevOps), 29/12/2026. Run CI `rehearsal-import-t2` 52352021823, trois passages sur le commit ci-dessus (pile jetable du runner Linux, Trello simulé sans sortie).

## Résultat

Trois passages verts : RB0 à RB9 et journaux, 0 échec.

Ajouts après la revue de la PR #115, joués dans les trois passages :
- RB1 : `web` et `api` prouvés par leur étiquette de révision ; `web` sans étiquette : la porte passe et le dit ;
- RB4 : les 10 pièces comparées une à une (carte, nom, taille) ; 10 pièces jointes, aucun doublon ;
- RB5 : les deux côtés ont copié (import-service : 2 fichiers sur 8 en partant de Symfony, 5 sur 8 en partant d'import-service) ;
- RB6 : terminal fermé seul (HUP), retour confirmé ;
- RB7 : contrôle rouge après la commutation, retour automatique sur `api:80`.

## Mesures de RB8 (IT2-4)

Critère de la décision de Paul du 28/12/2026 ([decisions.md](../specs/decisions.md)) : mémoire anonyme, `oom_kill` à 0, aucun redémarrage ni code 137 ; `memory.peak` affiché sans juger. Le relevé couvre désormais aussi « Laisser sur Trello » sur 1 200 fichiers.

| Mesure | Passage 1 | Passage 2 | Passage 3 | Seuil |
|---|---|---|---|---|
| Mémoire anonyme d'`attachment`, au plus (Mio) | 212 | 215 | 208 | 921 |
| Mémoire anonyme d'`import`, au plus (Mio) | 292 | 285 | 287 | 1229 |
| `memory.peak` d'`attachment` (Mio) | 1024 | 1024 | 1024 | aucun |
| dont cache de fichiers relevé, au plus (Mio) | 787 | 783 | 791 | aucun |
| `memory.peak` d'`import` (Mio) | 416 | 410 | 408 | aucun |
| `oom_kill`, redémarrages, codes 137 | 0 | 0 | 0 | 0 |
| Relevés par service | 386 | 609 | 497 | |
| Intervalle le plus long entre deux relevés (ms) | 41 | 59 | 146 | 1000 |
| « Laisser sur Trello », 1 200 fichiers (s) | 0,63 | 0,85 | 0,47 | 45 |
| Durée du job | 11 min 13 | 12 min 32 | 11 min 51 | |

Relevé : pause de 20 ms entre deux lectures de `memory.stat` depuis l'hôte, maximum gardé. Un pic plus bref que l'intervalle le plus long pourrait échapper. La marge sous la limite est de plus de 700 Mio.

## Historique

Répétition précédente verte sur 137f5c6 (run 52338630086), avant les ajouts ci-dessus. Avant la décision, RB8 échouait sur le seul `memory.peak` d'`attachment` (runs 52322672111, 52326115700 et 52329070619 : 1024 Mio pour 921, cache de fichiers compris, `oom_kill` à 0). Le run 52308119306 avait en plus la référence `verify` de board absente de la pile jetable (RB1, RB2), corrigée depuis.

## Limites

Ni gateway, ni stockage S3, ni disques de production. Q-T2-3 reste à vérifier avec un vrai compte Trello avant la bascule.
