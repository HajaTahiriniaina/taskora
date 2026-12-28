# Répétition de la bascule de T1 d'attachment (RB0–RB9, SC-ATTACH-042)

REPETITION_ATTACHMENT_T1=REUSSIE

- **Run en vigueur** : `rehearsal-attachment-t1` [`52258307658`](https://github.com/HajaTahiriniaina/taskora/actions/runs/52258307658) (PR #101), commit `3983503`, 28/12 : six jobs verts, 136 contrôles par passage `s3` et 132 par passage `local`, 0 échec. Il ajoute : 503 « import en cours » retranché des 5xx et import bloqué rouge au contrôle de T1 ; dérogation dont la décision citée nomme M6 acceptée. Le tableau de mesures ci-dessous est celui du run du 27/12.
- **Run des mesures** : `rehearsal-attachment-t1` 52132704742 (PR #101), commit `364f6e2`, 27/12/2026. Six jobs verts : pilotes `s3` et `local`, trois passages chacun.
- **Pile jetable** du runner, images du commit joué, vrais scripts. Aucune action en production, aucun `.env` existant lu.
- **S3** : MinIO (`bitnamilegacy/minio`, digest épinglé), clé propre à attachment, chiffrement AES256.

| Passage | Vérifications OK / échec | p95 `/uploads/` Symfony → attachment (ms), mesure du go | Sondes à 10/s (requêtes, 5xx, sans réponse) |
|---|---|---|---|
| s3 1 | 119 / 0 | 9,0 → 4,7 | 484 et 456 ; 0 ; 0 |
| s3 2 | 119 / 0 | 9,3 → 4,0 | 482 et 453 ; 0 ; 0 |
| s3 3 | 119 / 0 | 7,4 → 4,5 | 494 et 464 ; 0 ; 0 |
| local 1 | 115 / 0 | 0,7 → 2,4 | 503 et 485 ; 0 ; 0 |
| local 2 | 115 / 0 | 0,9 → 3,1 | 496 et 478 ; 0 ; 0 |
| local 3 | 115 / 0 | 1,4 → 4,0 | 492 et 473 ; 0 ; 0 |

Commutations au retour et à la reprise : 0,5 s au plus.

| Étape | Contenu, réussie à chaque passage |
|---|---|
| RB1 | mesures ; dérogation M3 refusée sans référence écrite puis affichée par le go ; refus sans commuter : mesures de plus de 24 h, base sans image, `push_egress` retiré à notification, mesures absentes, compte rendu absent, service arrêté, stockage différent d'`api`, écriture refusée ; en S3 : clé partagée, stockage muet (en pause) ; en local : volume illisible ; `DRY=1` sans sauvegarde ni référence |
| RB2 | contrôle à chaud rouge : retour automatique, téléchargement de 100 Mio servi par attachment terminé et identique |
| RB3 | Ctrl-C puis service tué après la bascule : retour automatique |
| RB4 | bascule par le go pendant un téléchargement de 100 Mio servi par Symfony : terminé, identique |
| RB5 | retour puis reprise à la main, chacun pendant un téléchargement de 100 Mio : en cours avant et après, identique ; `web` ni recréé ni redémarré |
| RB6 | essai incomplet (code 2) sans les gestes ou sans le refus d'un compte non membre (404), conforme avec, marque `at1-conforme.txt` posée puis effacée par un contrôle rouge ; 5xx et retour détectés ; preuve d'amont non nulle quand T1 est routée, 0 après le retour |
| RB7 | 0 nom de fichier, clé, signature ou secret dans les sorties des scripts et le journal d'attachment |

**Limites.** Pas AWS : droits IAM réels (dont `ListBucket`) non éprouvés. nginx met le flux en tampon : « téléchargement en cours » est prouvé côté client, pas côté service. Gestes joués par requêtes, sans navigateur. `date`, `sysctl` et `df` de macOS remplacés par des doublures sur le runner : les scripts n'ont pas été exécutés sur macOS. En local, attachment est plus lent que Symfony de 1,7 à 2,6 ms au p95, sous le seuil de 20 ms (D-T1-1 = b).

**Passages rouges précédents** (corrigés avant ce run, défauts des scripts, aucun défaut Java) : MinIO sans clé KMS (500 au téléversement) ; preuve d'amont lue du mauvais côté de la connexion (bascule annulée à tort, le retour automatique a fonctionné) ; message peu clair avec le service arrêté ; puis, sur `76b6158`, deux passages `s3` rouges en RB1 parce que la répétition redémarrait MinIO, dont l'image lance d'abord une instance provisoire (le go a refusé sans commuter).
