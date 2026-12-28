# Répétition de la bascule de T2, T3 et T4 d'attachment (après T1, RB0–RB9)

REPETITION_ATTACHMENT_T2=REUSSIE
REPETITION_ATTACHMENT_T3=REUSSIE
REPETITION_ATTACHMENT_T4=REUSSIE

- **Run en vigueur** : `rehearsal-attachment-t24` [`52258317525`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52258317525) (PR #102), commit `eecc523`, 28/12 : six jobs verts, 204 contrôles par passage, 0 échec. `s3` passage 1 a d'abord échoué avant toute répétition (`up -d` : 502 de Docker Hub au tirage de l'image gotenberg), puis a réussi à la relance de ce seul job. `rehearsal-attachment-t1` [`52258317580`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52258317580) vert six fois sur le même commit.
- **Ajouts du 28/12** : porte de T2 relue depuis l'instant acquitté (un 5xx ancien jamais acquitté reste rouge) ; essai refait depuis un instant postérieur : la marque porte la bascule et les 5xx écartés sont consignés (`atN-ecartes.txt`) ; 503 « import en cours » retranché à T2 et à la porte de T4, import bloqué rouge ; sondes arrêtées par une vraie interruption envoyée dès la première sonde lancée. La doublure des mineurs de T4 ne s'est plus appliquée : ils sont présents dans le commit joué.
- **Run précédent** : `rehearsal-attachment-t24` 52132997531 (PR #102), commit `fe6e1bb`, 27/12/2026. Six jobs verts : pilotes `s3` et `local`, trois passages chacun. `rehearsal-attachment-t1` 52132997533 vert six fois sur le même commit.
- **Pile jetable** du runner, images du commit joué, vrais scripts `go-` et `check-` de T1 à T4. Aucune action en production, aucun `.env` existant lu.
- **Commit de T4 non désigné** : au run précédent les mineurs de T4 étaient remplacés par une doublure (`DOUBLURE` au journal). Aucune ligne `REPETITION_ATTACHMENT_T4_COMMIT` n'est écrite : la porte de T4 refuse. À rejouer sur le commit gelé du déploiement commun (plan de T4 §7).

| Passage | Vérifications OK / échec |
|---|---|
| s3 1, 2, 3 | 159 / 0 à chaque passage |
| local 1, 2, 3 | 159 / 0 à chaque passage |

| Étape | Contenu, réussie à chaque passage |
|---|---|
| RB1 | T1 par `mesures-`, `go-` et `check-attachment-t1.sh` ; refus sans commuter : T2 sans T1 basculée, sans marque de T1, marque effacée par un contrôle rouge, contrôle de T1 relancé rouge, sans compte rendu ; T3 avant T2 |
| RB2 | T2 : un 500 au journal provoque le retour automatique ; bascule ; contrôle « essai incomplet » (code 2) puis conforme après envois, aperçus d'image et de PDF, couverture, suppression ; un `PATCH` de titre ne compte pas comme couverture ; marque de T2 effacée par un contrôle rouge ; ordre de retour T2 puis T1 affiché |
| RB3 | T3 : bascule ; un document en 502 signalé sans rouge, deux sans aperçu réussi : rouge ; essai ; convertisseur arrêté : aperçu 502, envoi 201, contrôle rouge ; après retour, un document pas encore converti reste en 502 tant que le convertisseur est arrêté, puis Symfony le convertit (200) ; nouvelle bascule et essai |
| RB4 | T4 : refus sur image sans révision, de révision inconnue, sans les mineurs, répétée sur un autre commit ; 502 d'aperçu signalé à la porte ; bascule ; contrôle incomplet puis conforme ; suppression définitive : objet supprimé, outbox `symfony-storage` vide |
| RB5 | attachment arrêté avec T4 basculée : envoi 502, commentaire avec fichier 503 sans écriture, libération en attente sans `FAILED` ; porte refusée ; après retour de T4, outbox vidée et objet supprimé ; nouvelle bascule et essai |
| RB6–RB8 | retours T4, T3, T2 puis T1 : image, miniature, aperçu converti et document toujours présents ; Symfony renomme et supprime une pièce jointe écrite par attachment ; outbox finale vide ; 0 signature dans le journal d'attachment |
| RB9 | `down -v` du projet jetable, 0 conteneur et 0 volume restant |

**Limites.** Pas AWS : droits IAM réels non éprouvés (MinIO). Gestes joués par requêtes, sans navigateur : l'interface n'est pas éprouvée. `date`, `sysctl`, `df` et `docker` passent par des doublures sur le runner : les scripts n'ont pas été exécutés sur macOS. La pile part de l'état attendu après le déploiement commun, posé par la répétition et non par le script de ce déploiement. Panne d'attachment jouée à l'arrêt franc, pas en service lent.

**Passages rouges précédents** (défauts des scripts ou de la répétition, aucun défaut Java constaté) : variable inutilisée signalée par shellcheck ; preuve d'amont de T1 lue du mauvais côté (corrigée par la branche de T1) ; l'essai ne comptait pas les images d'une des deux formes de clé ; les 5xx de la panne du convertisseur tombaient dans la fenêtre jugée après sa relance.
