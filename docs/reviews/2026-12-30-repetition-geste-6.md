# Répétition du geste 6 du retrait de Symfony (30/12/2026)

Script : `docs/ops/scripts/go-retrait-6.sh`. Répétition : `rehearsal-retrait.sh geste-6` (scénario dans
`rehearsal-retrait-6.sh`), pile jetable. CI GitHub (Linux) : run 52718485309 de `rehearsal-retrait`, jobs `geste-6`
(172 contrôles), `gestes` et `neuf` verts, 0 échec.

## Commit répété et scripts figés

`c9e5c771ad3def56329cf2463c93064e9ce7c363`

| Script de `docs/ops/scripts/` | Objet git |
|---|---|
| `go-retrait-6.sh` | `2ff7b5179b46e3ac04ba7137256e14d622c72da4` |
| `go-retrait.sh` | `410e1b35ef4a83b93cc2a6965be9c87b917afa14` |
| `commun-retrait.sh` | `216f683860ce07950dbaa498a89597cb00d45a62` |
| `session.sh` | `88249ceeb8fbc1dc45b3e0b4cf3d46d5a623f590` |
| `precontrole.sh` | `b2ec619003685ae89acf1c120e40854cc9b60d0b` |
| `recette.sh` | `6f8f346616ffb45e7a852dc9ee701a339f0d2983` |
| `rehearsal-retrait.sh` | `565509939e5ba3fb9dda994eed0920b5d48282e6` |
| `rehearsal-retrait-6.sh` | `b95256da22edf560092b784343ec890445083ca1` |

## Pile de départ

La pile de la répétition des gestes 1 à 5 (`web` à `f0876a2`, autres images à `16946a8`, surcouche compose hors du
dépôt), sur laquelle le vrai `go-retrait.sh` joue les gestes 1 à 5 vers `a5b3a23`, dernier commit avant le lot R6. Les
secrets de Symfony et 17 réglages d'amont restent dans le `.env`.

## Cas joués

| Cas | Résultat |
|---|---|
| `identity` sans préparation, puis sans sauvegarde | refusé, rien de touché |
| Un message d'outbox `FAILED`, puis `PENDING` | refusé, rien de touché |
| `DRY=1` de chaque commande | portes vertes, rien de changé |
| Panne après la recréation d'`identity`, puis de `board` | retour confirmé, image et checkout d'avant |
| `kill -9` pendant `identity`, puis pendant `board` ; relance | retour d'abord, puis geste réussi |
| Message d'outbox remis en attente pendant la recréation (`symfony-invitations`, `symfony-notifications`) | livré par la nouvelle version |
| `verify=check` de `board` | aucun invariant dégradé |
| E-mail inconnu invité puis inscrit (`identity` neuf et `board` d'avant ; `board` revenu ; geste terminé) | tableau ouvert à chaque fois |
| Retour d'`identity` avant `board` | refusé |
| Retour de `board`, puis d'`identity`, puis geste rejoué | conformes |
| Anciennes variables restées dans le `.env` | absentes des nouveaux conteneurs |
| Données, schéma, clés JWT, amonts, volumes, jeton d'avant le geste 1 | inchangés ; jeton accepté |
| `docker compose up -d` final, simulé puis réel | rien de recréé |

## Durées et coupures mesurées

Observation de 10 s (60 s en production), images construites avec un cache, pile presque vide.

| Commande | Durée | Coupure |
|---|---|---|
| `preparer` ; `sauvegarde` | 43 s ; 12 s | aucune |
| `identity` | 70 à 72 s | 9,8 à 10,1 s (session et connexion) |
| `board` | 41 s (68 s avec la reprise d'un geste coupé) | 6,6 à 6,8 s (tableaux et cartes) |
| Retour d'`identity` ; de `board` | 14 s ; 14 s | environ 11 s ; environ 7 s |

Pages et fichiers envoyés : aucune requête en échec pendant le geste 6. Aucun échec hors des gestes.

## Limites

- Rien n'est mesuré sur le Mac : la page annonce une minute de coupure par service, par prudence.
- Après un retour de `board` seul, `docker compose up` casserait `board` (ancienne image, réglages du geste 6). Seule
  la consigne du script et de la page protège ; cas non joué.
- La porte du compte rendu exige un commit de fusion : après une fusion « squash », le commit répété serait absent.
- Joués seulement avec des bouchons, sous macOS (`test-gardes-retrait-6.sh`) : double Ctrl-C, fenêtre fermée, secret
  refusé, `.env` changé, `verify=check` rouge, service figé après son retour, voisin redémarré.

REPETITION_GESTE_6=REUSSIE
REPETITION_GESTE_6_COMMIT=c9e5c771ad3def56329cf2463c93064e9ce7c363
