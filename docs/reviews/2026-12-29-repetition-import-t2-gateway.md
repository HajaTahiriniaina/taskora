# Répétition de la bascule T2 d'import derrière la gateway — réussie

Auteur : Manuel (DevOps), 29/12/2026. Run CI `rehearsal-import-t2-gateway` 52480955043 (commit `ee0e4577684c73538d7f83c0257d7dd1ea861984`), trois passages verts, 0 échec. Sur le même commit : `rehearsal-import-t2` 52480955025 (inchangée, trois passages), `ops-scripts` 52480955060 et `ci` 52480955195 verts.

Joué sur une pile jetable du runner Linux, Trello simulé sans sortie : **code et images de `16946a84b529a5e5fc88320e845e84dbbf310c60`**, **scripts, registre et comptes rendus de `dda19b1`** (le dossier d'où l'utilisateur les lance). Aucun de ces scripts n'est modifié, aucune porte dispensée, aucun compte rendu fabriqué. Départ comme en production : gateway routée par `go-gateway.sh`, T2 sur `api:80`.

Scripts de la répétition : [`rehearsal-import-t2.sh`](../ops/scripts/rehearsal-import-t2.sh) avec `REH_GATEWAY=1`, puis [`rehearsal-import-t2-gateway.sh`](../ops/scripts/rehearsal-import-t2-gateway.sh).

## Résultats

| Point | Prouvé |
|---|---|
| 1. Bascule | `go-import-t2.sh` DRY puis réel, `.env` de la pile aligné, essai (transfert, copie, échec puis « Réessayer », « Laisser sur Trello »), `check-import-t2.sh essai` : `CONFORME`. T2 servie par import-service derrière la gateway : marqueur `X-Taskora-Backend: import` sur la réponse publique, ligne `IMPORT_T2` au journal de la gateway, 5 copies au journal d'import-service |
| 2. Délais et tailles | passe longue et fichier de 100 Mio par web, gateway, import, sans coupure ; import de 20 Mio ; 422 identique avec et sans web et gateway |
| 3. Retour | `api:80` gateway routée, consigne des 2 minutes, reprise : 10 pièces pour 10 fichiers, aucun doublon ; rouge injecté après commutation : retour automatique, gateway toujours routée ; seconde bascule et second essai conformes |
| 4. Après la bascule | `check-gateway.sh sonde` vert, amonts et conteneurs inchangés ; `retour-gateway.sh` : T2 reste servie par import-service ; gateway remise (voir ci-dessous), T2 toujours sur import-service |
| 5. Mémoire | gateway sous 80 % de sa limite, `oom_kill` 0, aucun redémarrage |

## Mesures (trois passages)

| Mesure | Valeur | Borne |
|---|---|---|
| Relecture d'un amont par la gateway, après la commande (six commutations par passage) | 0,03 à 1,24 s | 5 s (relecture toutes les 2 s) |
| Retour manuel effectif | 0,17 à 0,43 s | |
| Retour automatique effectif, après la fin du script | 0,32 à 1,49 s | 5 s |
| Passe longue | 99,06 à 99,15 s, réponse 200 | 95 à 110 s |
| Transfert d'un fichier de 100 Mio | 1,15 à 1,58 s (simulateur local) | |
| Relecture de ce fichier par la gateway | 0,71 à 0,88 s, identique | |
| Import de 20 Mio par la gateway | 1,37 à 1,59 s | |
| Mémoire anonyme de la gateway, au plus | 228 à 234 Mio | 409 Mio (80 % de 512) |
| `memory.peak` de la gateway | 232 à 249 Mio | 409 Mio |

La passe longue est obtenue par un téléchargement d'environ 43 s puis une copie retenue (attachment-service gelé) jusqu'à 100 s. Les 105 s exactes ne sont pas jouées : les délais de nginx et de la gateway sont de 300 s.

## 503, 422 et `Retry-After`

- **import-service n'émet aucun en-tête `Retry-After`.** Sur T2, « réessayer plus tard » est le champ `retryAfter` d'une réponse 200 (429 de Trello avec `Retry-After: 30` : `retryAfter` 30, à travers la gateway).
- 503 réel d'import-service (« Un autre import est en cours », T1) : transmis par web et gateway, sans `Retry-After`.
- 422 réel (jeton refusé) : statut et corps identiques à un appel direct à import-service.
- 503 avec `Retry-After: 17` et 422 : émis par un bouchon mis à la place d'import-service sur les routes de T2 ; statut, en-tête et corps identiques à un appel direct.

## Ce que la gateway change

1. **Un changement d'amont prend effet quelques instants après la commande** (2 s au plus) : le go peut annoncer « de nouveau servie par Symfony » un peu avant que ce soit vrai pour la gateway. La consigne des 2 minutes le couvre ; aucun geste ne change.
2. **Après la bascule de T2, `check-gateway.sh chaud` est rouge** (« un autre amont a changé depuis la bascule », joué avec `RETOUR_AUTO=0`). `essai`, et `chaud` dans les 15 minutes suivant la bascule de la gateway, retireraient la gateway. Seul `sonde` convient ([commandes](../ops/commandes-gateway.md) §7).
3. **Remettre la gateway après un retour est bloqué tant que la ligne `CONFORME import-T2 T0=…` manque au registre** : `go-gateway.sh` refuse (`tranche non conforme : import-T2`), avant toute commutation. Marche à suivre : transmettre le T0 (`bascule-import/i2-T0.txt`), PR du registre fusionnée, mettre à jour le dossier des scripts, puis `go-gateway.sh`. Joué : avec la ligne, 15 preuves et bascule conforme.

## Défaut

Aucun dans les scripts de go et de contrôle ni dans le code. Deux corrections de la répétition elle-même entre les premiers runs et le run retenu : elle jugeait les routes avant la relecture du retour automatique (run 52478312429, passages 1 et 2) ; un témoin qu'elle cherchait au journal de Symfony n'existe pas, Symfony ne journalisant pas ses requêtes, et l'assertion « aucune requête chez Symfony » qui allait avec ne prouvait rien : les deux sont retirés.

## Limites

Pile jetable Linux, ni Mac ni Docker Desktop ; marqueur de routage activé (coupé en production, où la preuve est le reçu de copie de l'essai) ; marques et T0 des tranches précédentes écrits par la répétition ; ni stockage S3 ni disques de production ; Trello simulé, Q-T2-3 reste à vérifier avec un vrai compte.
