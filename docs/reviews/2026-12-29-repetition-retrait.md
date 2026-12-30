# Répétition du retrait de Symfony, gestes 1 à 5 (29/12/2026)

Script : `docs/ops/scripts/go-retrait.sh`. Répétition : `docs/ops/scripts/rehearsal-retrait.sh`, piles jetables.
CI GitHub (Linux) : run 52730658109 de `rehearsal-retrait` (30/12), jobs `gestes`, `derive` et `neuf` verts, 0 échec.

## Commit répété et scripts figés

`9a8128edecf1aabc78d0acdd5d50a4565dda84dc`

| Script de `docs/ops/scripts/` | Objet git |
|---|---|
| `go-retrait.sh` | `fd917a712c063d2164afc2e6decca42a4899418d` |
| `commun-retrait.sh` | `216f683860ce07950dbaa498a89597cb00d45a62` |
| `session.sh` | `88249ceeb8fbc1dc45b3e0b4cf3d46d5a623f590` |
| `precontrole.sh` | `b2ec619003685ae89acf1c120e40854cc9b60d0b` |
| `recette.sh` | `6f8f346616ffb45e7a852dc9ee701a339f0d2983` |
| `rehearsal-retrait.sh` | `3d463af1a57efc2453f6c9b93121f0ae86cae8fb` |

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

## Geste 5 avec des écarts de configuration antérieurs (job `derive`)

En production, le geste 5 a rougi (« un up -d recréerait converter et database ») puis est revenu : les deux
conteneurs différaient de la configuration avant le retrait. La pile neuve de `gestes` ne pouvait pas le voir.
`database` et `converter` sont ici recréés avec une étiquette de plus, retirée ensuite de la surcouche.

| Cas | Résultat |
|---|---|
| Préparation et gestes 1 à 4 avec les scripts de `a5b3a23`, puis geste 5 | rouge reproduit, les deux nommés, retour confirmé |
| Même état, checkout resté à `a5b3a23`, scripts nouveaux, `DRY=1` | écarts antérieurs affichés, rien de changé |
| Étiquette ajoutée à `board` pendant le geste (après la première simulation) | rouge sur `board` seul, retour confirmé |
| Geste 5, retour, geste 5 rejoué | `GESTE 5 FAIT` deux fois |
| `database` et `converter` | mêmes conteneurs, jamais redémarrés |
| Schéma, lignes, volumes, jeton d'avant le geste 1 | inchangés ; jeton accepté |

## Durées et coupures mesurées

Images construites avec un cache, pile presque vide, observation de 10 s (60 s en production). Sondes à 10/s sur
huit familles de routes.

| Commande | Durée | Coupure |
|---|---|---|
| `preparer` | 19 s | aucune |
| Geste 1 | 11 s | aucune |
| Geste 2 ; retour | 44 s ; 21 s | aucune |
| Geste 3 ; retour | 17 s ; 4 s | 0,6 s (`/api/health`, 5 requêtes) ; environ 1 s |
| Geste 4 ; retour | 23 s ; 7 s | aucune |
| Geste 5 ; retour | 9 s ; 7 s | aucune |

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
