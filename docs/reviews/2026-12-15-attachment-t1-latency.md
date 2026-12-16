# Latence de `/uploads/` d'attachment-service contre Symfony (SC-ATTACH-043, critère D-T1-1 = b)

Auteur : Manuel-ops, 16/12/2026 (04:16 UTC). Même pile jetable et mêmes conditions que la [répétition de T1](2026-12-15-attachment-t1-rehearsal.md) (`taskora-att-rehearsal-s3mock`, détruite). Nombres seulement.

## Méthode

Pilote `s3` (émulateur de la CI), 200 clés valides par le motif (`AAAA/MM/<hex32>/nom`), **sans objet** : en pilote S3, `/uploads/<clé>` répond 302 sans contrôle d'existence (AF18), le temps mesuré est donc celui de la **génération de l'URL présignée et du passage par nginx**, pas celui d'un transfert. Via `web` (nginx, écoute publique), `curl` depuis l'hôte (`%{time_total}`), 100 requêtes d'échauffement puis **1 000 requêtes mesurées** par série, séquentielles (un seul client), deux tours alternés (Symfony, attachment, Symfony, attachment) avec `taskora-upstream set ATTACHMENT_T1_UPSTREAM=…` entre chaque série. Aucune charge parallèle ; machine partagée (charge moyenne de l'hôte 3 à 4 relevée le 16/12).

## Résultats

| Série | n | p50 | p95 | max |
|---|---|---|---|---|
| Symfony, tour 1 | 1 000 | 6,0 ms | 7,8 ms | 27,4 ms |
| attachment, tour 1 | 1 000 | 3,2 ms | 5,3 ms | 26,7 ms |
| Symfony, tour 2 | 1 000 | 6,0 ms | 8,0 ms | 27,4 ms |
| attachment, tour 2 | 1 000 | 2,8 ms | 3,7 ms | 23,1 ms |

## Lecture et verdict

- **p95 attachment (3,7 à 5,3 ms) < p95 Symfony (7,8 à 8,0 ms)** : écart **−2,5 à −4,3 ms** ; le critère D-T1-1 = b (bloquant si p95 attachment > p95 Symfony + 20 ms) est **tenu avec une large marge** ; la cible d'attachments.md §5 (p95 < 50 ms) l'est aussi.
- **Portée limitée** : (1) chemin 302 uniquement (génération d'URL), pas le streaming d'un fichier local ou de `/content` ; (2) pas d'objets réels ni de base peuplée (une requête SQL par diffusion sur une base presque vide) ; (3) un seul client ; (4) émulateur sans latence réseau vers AWS. Ces mesures **ne remplacent pas M12** (latence actuelle d'exploitation, par chronométrage `curl` sur la pile réelle, go-list ligne 8) ni un suivi de p95 à T+1 h et T+4 h après la bascule.
- **Aucun blocage** pour T1 au titre de SC-ATTACH-043 ; à reprendre sur pile réelle (suivi).
