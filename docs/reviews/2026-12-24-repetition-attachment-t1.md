# Répétition de la bascule de T1 d'attachment (RB0–RB9, SC-ATTACH-042)

REPETITION_ATTACHMENT_T1=REUSSIE

- **Run** : `rehearsal-attachment-t1` 51610612836 (PR #101), commit `546743f`, 24/12/2026. Six jobs verts : pilotes `s3` et `local`, trois passages chacun.
- **Pile jetable** du runner, images du commit joué, vrais scripts. Aucune action en production, aucun `.env` existant lu.
- **S3** : MinIO (`bitnamilegacy/minio`, digest épinglé), clé propre à attachment, chiffrement AES256.

| Passage | Vérifications OK / échec | p95 `/uploads/` Symfony → attachment (ms), mesure du go | Commutations au retour et à la reprise (s) | Sondes à 10/s (requêtes, 5xx, sans réponse) |
|---|---|---|---|---|
| s3 1 | 91 / 0 | 9,3 → 3,7 | 0,33 ; 0,32 | 486 et 454 ; 0 ; 0 |
| s3 2 | 91 / 0 | 5,1 → 2,7 | 0,26 ; 0,26 | 502 et 485 ; 0 ; 0 |
| s3 3 | 91 / 0 | 7,9 → 3,7 | 0,32 ; 0,33 | 484 et 460 ; 0 ; 0 |
| local 1 | 87 / 0 | 0,8 → 2,6 | 0,32 ; 0,32 | 500 et 484 ; 0 ; 0 |
| local 2 | 87 / 0 | 1,0 → 4,8 | 0,31 ; 0,32 | 498 et 479 ; 0 ; 0 |
| local 3 | 87 / 0 | 0,9 → 2,8 | 0,30 ; 0,31 | 500 et 481 ; 0 ; 0 |

| Étape | Contenu, réussie à chaque passage |
|---|---|
| RB1 | mesures ; refus sans commuter : mesures absentes, compte rendu absent, service arrêté, stockage différent d'`api`, écriture refusée ; en S3 : clé partagée, stockage arrêté ; en local : volume illisible ; `DRY=1` sans sauvegarde ni référence |
| RB2 | contrôle à chaud rouge : retour automatique, téléchargement de 100 Mio servi par attachment terminé et identique |
| RB3 | Ctrl-C puis service tué après la bascule : retour automatique |
| RB4 | bascule par le go pendant un téléchargement de 100 Mio servi par Symfony : terminé, identique |
| RB5 | retour puis reprise à la main, chacun pendant un téléchargement de 100 Mio : en cours avant et après, identique ; `web` ni recréé ni redémarré |
| RB6 | essai incomplet (code 2) sans les gestes, conforme avec ; 5xx et retour détectés ; preuve d'amont non nulle quand T1 est routée, 0 après le retour |
| RB7 | 0 nom de fichier, clé, signature ou secret dans les sorties des scripts et le journal d'attachment |

**Limites.** Pas AWS : droits IAM réels (dont `ListBucket`) non éprouvés. nginx met le flux en tampon : « téléchargement en cours » est prouvé côté client, pas côté service. Gestes joués par requêtes, sans navigateur. `date`, `sysctl` et `df` de macOS remplacés par des doublures sur le runner : les scripts n'ont pas été exécutés sur macOS. En local, attachment est plus lent que Symfony de 2 à 4 ms au p95, sous le seuil de 20 ms (D-T1-1 = b).

**Passages rouges précédents** (corrigés avant ce run, défauts des scripts, aucun défaut Java) : MinIO sans clé KMS (500 au téléversement) ; preuve d'amont lue du mauvais côté de la connexion (bascule annulée à tort, le retour automatique a fonctionné) ; message peu clair avec le service arrêté.
