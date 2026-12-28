# Répétition de la bascule T2 d'import — réussie

REPETITION_IMPORT_T2=REUSSIE
REPETITION_IMPORT_T2_COMMIT=137f5c681cd9086b0bae2bff7593389c7cf93b7b

Auteur : Manuel (DevOps), 28/12/2026. Run CI `rehearsal-import-t2` 52338630086, trois passages sur le commit ci-dessus (pile jetable du runner Linux, Trello simulé sans sortie).

## Résultat

Trois passages verts : RB0 à RB9 et journaux, 0 échec.

## Mesures de RB8 (IT2-4)

Critère de la décision de Paul du 28/12/2026 ([decisions.md](../specs/decisions.md)) : mémoire anonyme, `oom_kill` à 0, aucun redémarrage ni code 137 ; `memory.peak` affiché sans juger.

| Mesure | Passage 1 | Passage 2 | Passage 3 | Seuil |
|---|---|---|---|---|
| Mémoire anonyme d'`attachment`, au plus (Mio) | 205 | 215 | 225 | 921 |
| Mémoire anonyme d'`import`, au plus (Mio) | 298 | 285 | 283 | 1229 |
| `memory.peak` d'`attachment` (Mio) | 1024 | 1024 | 1024 | aucun |
| dont cache de fichiers relevé, au plus (Mio) | 793 | 784 | 775 | aucun |
| `memory.peak` d'`import` (Mio) | 422 | 412 | 409 | aucun |
| `oom_kill`, redémarrages, codes 137 | 0 | 0 | 0 | 0 |
| Relevés par service | 468 et 469 | 533 | 274 | |
| Intervalle le plus long entre deux relevés (ms) | 219 | 60 | 29 | 1000 |
| « Laisser sur Trello », 1 200 fichiers (s) | 0,42 | 0,68 | 0,55 | 45 |
| Durée du job | 10 min 38 | 11 min 36 | 11 min 35 | |

Relevé : pause de 20 ms entre deux lectures de `memory.stat` depuis l'hôte, maximum gardé. Au passage 1, un intervalle a atteint environ 0,2 s (runner chargé) : un pic plus bref que cela pourrait alors échapper. La marge sous la limite est de plus de 690 Mio.

## Historique

Avant la décision, RB8 échouait sur le seul `memory.peak` d'`attachment` (runs 52322672111, 52326115700 et 52329070619 : 1024 Mio pour 921, cache de fichiers compris, `oom_kill` à 0). Le run 52308119306 avait en plus la référence `verify` de board absente de la pile jetable (RB1, RB2), corrigée depuis.

## Limites

Ni gateway, ni stockage S3, ni disques de production. Q-T2-3 reste à vérifier avec un vrai compte Trello avant la bascule.
