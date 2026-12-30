# Répétition du retrait de Symfony, gestes 1 à 5 (29/12/2026)

Script : `docs/ops/scripts/go-retrait.sh`. Répétition : `docs/ops/scripts/rehearsal-retrait.sh`, piles jetables.
CI GitHub (Linux) : run 52579470442 de `rehearsal-retrait`, jobs `gestes` et `neuf` verts, 0 échec.

## Commit répété et scripts figés

`acc0aa2769d0790ab0404f3d2823b54096d8fb69`

| Script de `docs/ops/scripts/` | Objet git |
|---|---|
| `go-retrait.sh` | `410e1b35ef4a83b93cc2a6965be9c87b917afa14` |
| `commun-retrait.sh` | `216f683860ce07950dbaa498a89597cb00d45a62` |
| `session.sh` | `88249ceeb8fbc1dc45b3e0b4cf3d46d5a623f590` |
| `precontrole.sh` | `b2ec619003685ae89acf1c120e40854cc9b60d0b` |
| `recette.sh` | `6f8f346616ffb45e7a852dc9ee701a339f0d2983` |
| `rehearsal-retrait.sh` | `c5adc6e78078ff5dce19e372333ce9184f932caa` |

## Pile de départ

`web` construit à `f0876a2`, les autres images à `16946a8`, checkout à `f0876a2`, une surcouche compose hors du
dépôt. `.env` sans réglage d'amont jusqu'au geste 2 compris, puis avec les 17 réglages restés sur Symfony.

## Cas joués

| Cas | Résultat |
|---|---|
| `DRY=1` sur l'état de départ | portes vertes, rien de construit |
| Geste 1 puis 2 | aucun avis `.env` avant l'avance du checkout, aucun après avec un `.env` sans amont |
| `docker compose up -d` après le geste 2 | `web` recréé ; `database`, `converter` intacts ; `api` en marche ; tout servi |
| Abandon au geste 3 puis `up -d` | rien de recréé, tout servi, geste 3 ensuite réussi |
| Geste 3 avec les réglages restés | les 17 clés nommées |
| `.env` sans les adresses internes, `board` recréé | geste 4 refusé, `api` toujours en marche ; réussi après correction |
| Geste 5 | retour prouvé avant la suppression ; retour recréé avec la surcouche hors dépôt |
| Pannes et arrêt brutal au geste 2, panne au geste 3 | retour confirmé |
| Retour de chacun des gestes 2 à 5, puis reprise | conformes |
| Données, schéma, clés JWT, amonts, volumes, jeton d'avant le geste 1 | inchangés ; jeton accepté |
| Installation neuve depuis `.env.example` | tous les services sains, sans PHP |

## Durées et coupures mesurées

Images construites avec un cache, pile presque vide, observation de 10 s (60 s en production). Sondes à 10/s sur
huit familles de routes.

| Commande | Durée | Coupure |
|---|---|---|
| `preparer` | 17 s | aucune |
| Geste 1 | 10 s | aucune |
| Geste 2 ; retour | 41 s ; 20 s | aucune |
| Geste 3 ; retour | 17 s ; 4 s | 0,6 s (`/api/health`, 5 requêtes) ; environ 1 s |
| Geste 4 ; retour | 22 s ; 6 s | aucune |
| Geste 5 ; retour | 8 s ; 7 s | aucune |

## Limites

- Rien n'est mesuré sur le Mac, et la pile de répétition ne contient presque aucune donnée.
- Un `up -d` tapé entre deux gestes recrée `web` : la coupure n'est pas mesurée à part.
- Une surcouche hors dépôt qui nommerait `api` rendrait le compose d'après le retrait invalide : le geste 2 échoue
  alors et revient seul en arrière. Cas non répété.
- La porte du compte rendu exige un commit de fusion : après une fusion « squash », le commit répété serait absent.
- Joués seulement avec des bouchons (`test-gardes-retrait.sh`) : valeurs d'adresse erronées, copies compose
  absentes, simulation du retour en échec, refus de la porte du compte rendu.

REPETITION_RETRAIT=REUSSIE
REPETITION_RETRAIT_COMMIT=acc0aa2769d0790ab0404f3d2823b54096d8fb69
