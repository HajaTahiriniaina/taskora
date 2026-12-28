# Répétition de la bascule T2 d'import — NON réussie (mémoire d'attachment)

REPETITION_IMPORT_T2=ECHEC

Auteur : Manuel (DevOps), 28/12/2026. Run CI `rehearsal-import-t2` 52326115700, trois passages sur le commit `1dbda40c9c2120092b8cfcf71500f491478454b6` (pile jetable du runner Linux, Trello simulé sans sortie). La bascule reste fermée : `go-import-t2.sh` refuse sans compte rendu réussi.

## Résultat

Trois passages identiques : RB0 à RB7, journaux et RB9 réussis ; **RB8 en échec sur un seul critère**, `attachment` au plus à 90 % de sa limite (IT2-4, 921 Mio).

## Mesures

| Mesure | Passage 1 | Passage 2 | Passage 3 | Seuil |
|---|---|---|---|---|
| `memory.peak` d'`attachment` (Mio) | 1024 | 1024 | 1024 | 921 |
| dont mémoire anonyme relevée, au plus (Mio) | 223 | 204 | 218 | aucun (information) |
| dont cache de fichiers relevé, au plus (Mio) | 775 | 783 | 778 | aucun (information) |
| `memory.peak` d'`import` (Mio) | 424 | 417 | 416 | 1229 |
| Redémarrages, arrêts pour mémoire (`attachment`, `import`) | 0 | 0 | 0 | 0 |
| « Laisser sur Trello », 1 200 fichiers (s) | 0,29 | 0,66 | 0,48 | 45 |
| Durée du passage | 10 min 21 | 12 min 10 | 10 min 57 | |

Le run précédent (52322672111, commit `041effd`) donne le même échec : pic de 1024 Mio aux trois passages.

## Cause de l'échec

`memory.peak` du cgroup compte le cache de fichiers. Quatre transferts de 100 Mio écrivent chacun le fichier dans `/tmp` (sur disque) puis dans le stockage local : le noyau garde ces pages jusqu'à la limite de 1 Gio puis les reprend (`memory.events` : `max` de 514 à 1127, `oom` et `oom_kill` à 0). La mémoire du processus relevée reste vers 220 Mio. Le relevé est pris toutes les 0,2 s : un pic bref peut lui échapper.

Ce n'est pas un défaut du produit observé ici. C'est le critère tel qu'il est écrit, mesuré par `memory.peak`, qui ne peut pas être tenu dès que le volume écrit dépasse la limite. **Critère et mesure inchangés.**

## Décision attendue (Paul, avec BackAli)

1. Recommandé : juger `attachment` sur la mémoire non récupérable (anonyme, relevée pendant les transferts) au plus à 921 Mio, avec `oom_kill` à 0 et aucun redémarrage.
2. Garder `memory.peak` : il faudrait changer la limite ou la façon d'écrire d'`attachment` (`docker-compose.yml` ou le service, gelés en `16946a8`).

La répétition joue le stockage local. Avec le stockage S3, les écritures diffèrent : non mesuré.

## Causes corrigées depuis le premier rouge (52308119306)

- RB1 et RB2 : la référence `verify` de board (`verify-t5`), exigée par `check-t2.sh` et présente sur la machine depuis la bascule T5, manquait à la pile jetable. La répétition la prend après le premier compte. Le go annonçait « réponses 5xx, ou journal de web illisible » : message trompeur, la cause était la référence absente.
- RB5 : les lignes sont comptées et comparées sans dédoublonnage ; aucun doublon observé.
- Droits : posés par `db-init` seul (`ATTACHMENT_GRANT_TRELLO_FILES=on`), vérifié en RB0 ; le plan ne demande plus de `GRANT` à la main.

## Limites

Ni gateway, ni stockage S3, ni disques de production. Q-T2-3 reste à vérifier avec un vrai compte Trello avant la bascule.
