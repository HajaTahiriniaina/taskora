# Compte rendu de bascule : identity-service (04/12) et T1 de board-service (07/12) — Paul

Rédigé le 07/12/2026 à partir des faits relevés par le fil principal, consignés tels quels. Aucune donnée personnelle, aucun secret, aucune valeur de `.env`.

Références : [identity-migration.md](../architecture/identity-migration.md) §5 et §6 ; [board-migration.md](../architecture/board-migration.md) §1.4, §5.3, §6, §8, §9 ; [decisions.md](../specs/decisions.md) U4, U9, U11, U14 à U17 ; [déclaration « T1 prête »](2026-12-02-board-t1-ready-paul.md) §5 ; [ordre de travail T2](../specs/phase-3-board-workorder-t2.md) §1 et §10.

**État** : les deux bascules sont faites. La surveillance de 48 h de T1 **est en cours** (fin le 09/12). Rien n'est validé au-delà de ce qui est mesuré ci-dessous.

## 1. Environnement cible

- **Exploitation = pile Docker locale `taskora`** sur le Mac de l'utilisateur, désignée par lui comme cible. C'est la pile qui contient les données personnelles de la démonstration client (board-migration.md §1.1).
- Images construites depuis `fe15fd5` (déclaration « T1 prête » §4).
- Copie de travail qui sert la pile : HEAD détachée sur `fe15fd5`.

## 2. Bascule d'identity-service (04/12/2026)

### 2.1 Préalables
- Sauvegarde `mariadb-dump` des bases `taskora` et `identity`, hors dépôt.
- Images précédentes étiquetées pour le retour arrière.

### 2.2 Déroulé
| Étape | Résultat |
|---|---|
| Déploiement `api` → `web` | migration `Version20261128000100` appliquée |
| `db-init` | fait |
| identity démarré, **non routé** | — |
| `verify` à blanc | rouge, **attendu** (cible vide) |
| Gel (identity-migration.md §5, étape 3) | 503 sur l'inscription |
| `--identity.legacy-import=run` | source = 5, insérés = 5 |
| `verify` | cohérent |
| Routage | `IDENTITY_UPSTREAM=identity:8080` (ligne ajoutée au `.env`), recréation de `web` |
| Durée gel → routage | **20 s** |

### 2.3 Mesures pendant la recréation de `web`
- Sondes : 5 sans réponse sur 29 par route (≈ 1 s), **0 × 5xx**.
- Coupure de la **première** recréation de `api` et `web` (déploiement) : **non mesurée**.

### 2.4 Contrôles à chaud
| Contrôle | Résultat |
|---|---|
| Jeton Symfony émis avant la bascule, présenté à identity | accepté (même id) |
| Login via identity | 200 |
| Jeton identity présenté à Symfony (`GET /api/boards`) | 200 |
| Tableau de recette créé | oui |
| Invitation | 202 |
| Inscription de l'invité | 201 |
| Adhésion visible | oui |
| `verify` | cohérent (6 comptes) |
| Outbox d'identity | invitations livrées (une retentée à +60 s, livrée) ; `UserRegistered` en `HELD` (destination broker, attendu en phase 1) |

## 3. Relecture d'identity et déploiement du lot U14 (07/12/2026)

### 3.1 Relecture d'identity sur 2,5 jours
0 `ERROR`, 0 × 5xx, `verify` cohérent.

### 3.2 Secrets
`BOARD_DB_PASSWORD`, `INTERNAL_SECRET_IDENTITY_TO_BOARD` et `INTERNAL_SECRET_BOARD_TO_SYMFONY` générés (openssl, valeurs distinctes) et ajoutés au `.env` à la demande de l'utilisateur.

### 3.3 Ordre U15 et mesures
| Étape | Mesure |
|---|---|
| `api` recréé | **1 × 502** sur `/api/health` sur 9 sondes |
| `web` | **non recréé** (configuration inchangée) |
| `db-init` | schéma `board` et compte `board` créés |
| identity recréé (une seule fois) | `/api/auth/login` : **502 sur 31 des 39 sondes**, soit **≈ 12 s** |
| board démarré | **non routé** |

### 3.4 Contrôles préalables à la bascule de T1 (déclaration « T1 prête » §5, point 4)
| Contrôle | Résultat |
|---|---|
| `INVITATION_CLAIM_URL` d'identity | `http://web:8088` |
| Empreinte du secret d'identity | identique chez identity, board, `api` et dans `.env` |
| Secret board → Symfony | défini des deux côtés |
| Claim par `web:8088` sans secret | 401 (Symfony joignable) |

## 4. Mesure `board-facts.sql` n° 2 (07/12/2026)

Lancée avec l'accord explicite de l'utilisateur (U11). Nombres recopiés dans [board-migration.md §1.4](../architecture/board-migration.md), comparés à la mesure 1 du 01/12.

- **Invariants** : V3, V4, V5, V7 = 0 (F6, F7). F3, F4, F5 = 0, sans hausse depuis la mesure 1. F0 et F10 identiques à FA5 et FA6. F12 : 0 élément en retard de purge.
- **Volumes en hausse** : `user` 4 → 6, `board` 7 → 8, `board_member` 8 → 10, `board_list` 348 → 352, `label` 50 → 56, `notification` 12 → 13 ; rôles owner 8, member 2 ; corbeille : 2 tableaux (1 à la mesure 1). Les autres volumes sont inchangés. Ces hausses sont des ajouts. Aucune ne touche un invariant.
- **Moment** : la mesure a été prise **avant** la bascule de T1. C'est l'ordre du relevé, et F1 le confirme : `user` = 6 et `board` = 8 ne comptent ni l'invité ni le tableau créés par les contrôles à chaud de T1.

**Écart qui touche T2** : la porte P7 demande cette mesure **après la surveillance de T1** (ordre de travail T2 §1 et §11, étape 6). La mesure n° 2 est conforme sur tous les critères chiffrés. Elle ne couvre pourtant pas les écritures de board-service pendant T1. La porte P7 n'est donc **pas franchie**. Décision à prendre : point D3 du §10.

F10b n'apparaît pas dans la sortie. Le client SQL n'affiche rien pour un résultat vide, ce qui correspond à la mesure 1 (« F10b vide »).

## 5. Bascule de T1 (07/12/2026, 06:24 UTC)

### 5.1 Déroulé et mesures
| Étape | Résultat |
|---|---|
| `--board.verify=baseline` | vert : 12 compteurs à 0, 2 migrations Flyway validées |
| Commutation | `BOARD_T1_UPSTREAM=board:8080` ajouté au `.env`, recréation de `web` (commande : 3 s) |
| Coupure | plus longue absence de réponse **2,6 s** (9 sondes sans réponse sur 44 par route), **0 × 5xx** |
| Gabarit nginx | 2 × `board:8080` |
| identity | **non redémarré** (mêmes `Id`, `StartedAt`, `RestartCount`) |
| Routage | en-têtes de `/api/boards` passés de ceux de Symfony à ceux de Spring Security (`BOARD_ROUTING_MARKER=off` en exploitation) |

### 5.2 Contrôles à chaud
| Contrôle | Résultat |
|---|---|
| Lecture d'un tableau | 200 |
| Création | 201 |
| Lecture | 200 |
| Renommage | 200 |
| Favori | 200 |
| Liste T2 (servie par Symfony) sur ce tableau | 201 |
| Invitation | 202 |
| Inscription de l'invité (claim → board par `web:8088`) | 201 |
| Adhésion visible | oui |
| Corbeille | 204 |
| `--board.verify=check` | `regressed` = 0 |
| Outbox de board | notification livrée ; 3 `HELD` (broker) |
| Outbox d'identity | invitations livrées après la fenêtre de retentative ; 0 `FAILED` |

### 5.3 T+1 h (07:31 UTC)
Santé 200, gabarit 2, 0 redémarrage, 103 requêtes sur `web` dont 0 × 5xx, 0 `ERROR`, 0 `FAILED`, `verify` `regressed` = 0.
**Trafic très faible : la preuve est réduite.** Une heure presque sans utilisateurs ne montre pas le comportement sous charge réelle.

## 6. Surveillance en cours

| Point | Échéance | État |
|---|---|---|
| T+1 h | 07/12, 07:31 UTC | **fait**, vert (§5.3) |
| T+24 h | 08/12, 09:30 heure locale (UTC+3) | programmé |
| T+48 h | 09/12, 09:30 heure locale (UTC+3) | programmé |

Signaux et seuils : board-migration.md §9 (5xx de la tranche, outbox de board `PENDING` > 60 s ou `FAILED` ≥ 1, claims d'identity `PENDING` > 120 s ou `FAILED` ≥ 1, `verify` ≠ 0, interblocages abandonnés ≥ 1).

**P4 (ordre de travail T2) n'est pas atteinte.** Elle le sera seulement si les contrôles T+24 h et T+48 h sont verts. Tant que la surveillance n'est pas finie, aucun déploiement (N1, N2 + m1, Q4, correction des secrets par défaut) ne doit avoir lieu (déclaration « T1 prête » §6).

## 7. Retour arrière (documenté, non joué sur cette pile)

| Cible | Commande | Points d'attention |
|---|---|---|
| **T1** (board-migration.md §6.2) | `BOARD_T1_UPSTREAM` remis à `api:80` (ou ligne retirée du `.env`), puis `docker compose up -d --no-deps --no-build web` | le claim suit par `web:8088` ; identity n'est **pas** redémarré ; board reste démarré jusqu'à `PENDING` = 0 vers Symfony (les `HELD` broker n'en font pas partie) ; `--board.verify=check` vert ; micro-coupure de `web` attendue (1 à 3 s) |
| **identity** (identity-migration.md §6.2) | `IDENTITY_UPSTREAM` remis à `api:80` (ou ligne retirée), recréation de `web` | rien à recopier (projection dans `taskora.user`) ; relais d'outbox jusqu'à `PENDING` = 0 ; les jetons restent valides des deux côtés |
| Images | images précédentes étiquetées | n'est utile que si une image de `fe15fd5` est en cause |
| Données | sauvegarde `mariadb-dump` du 04/12, hors dépôt | dernier recours seulement. Une restauration perdrait toutes les écritures faites depuis le 04/12 |

Règle U16 : au-delà de 5 s sans réponse, ou dès une 5xx, aucune nouvelle commutation sans analyse, sauf incident fonctionnel. Chaque retour arrière recrée `web` : la coupure est alors mesurée avec les mêmes sondes.

Le retour arrière n'a été répété qu'en recette (`taskora-rehearsal`, répétitions du 01/12). Il n'a pas été joué sur la pile `taskora`.

## 8. Écarts à la procédure et aux décisions

| # | Écart | Référence | Gravité (Paul) |
|---|---|---|---|
| G1 | **Aucune annonce à T-24 h**, ni pour identity (04/12), ni pour le lot U14 et T1 (07/12). La fenêtre a été fixée par l'utilisateur | U4, U9-a, U15, U17 ; identity-migration.md §5 étape 1 ; board-migration.md §6.1 étape 1 | consigné. Sur une pile locale où l'utilisateur est le seul à décider, l'impact se limite aux éventuels utilisateurs de la démonstration |
| G2 | **Coupure U15 plus longue que prévu et visible en 5xx** : ≈ 12 s avec 31 × 502 sur 39 sondes de `/api/auth/login`. U15 annonçait ≈ 7 s et ne mentionnait pas de 5xx explicites | U15 | **à soumettre à l'utilisateur** (point D2). L5 (0 × 5xx) ne s'appliquait qu'ensuite, mais l'utilisateur a accepté 7 s, pas 12 s avec des 502 |
| G3 | 1 × 502 sur `/api/health` à la recréation de `api` | U17 (« contrôles du déploiement verts ») | mineur : hors bascule, une seule sonde |
| G4 | **Exploitation = pile locale du Mac**, et non un serveur | U17 (environnement « à fixer ») | consigné comme choix de l'utilisateur. Conséquence : la disponibilité dépend du Mac (veille, redémarrage, Docker Desktop) |
| G5 | **Mots de passe des bases et `APP_SECRET` par défaut du dépôt** sur une pile qui contient des données personnelles. Signalé à l'utilisateur, non corrigé | sécurité (spec, exigences non fonctionnelles) | **à décider** (point D1) |
| G6 | e2e `@identity` **non rejoués** sur la pile | identity-migration.md §5 étape 6 (contrôles à chaud faits à la main) | mineur : les contrôles à chaud manuels couvrent le parcours |
| G7 | Coupure de la première recréation de `api` et `web` (04/12) non mesurée | U16 (sondes à chaque commutation) | mineur : c'était un déploiement, pas une commutation |
| G8 | Routage d'identity par une ligne `.env` et la **recréation** de `web`, au lieu de `nginx -s reload`. Coupure ≈ 1 s, 0 × 5xx | identity-migration.md §5 étape 5 | conforme au mécanisme réel de la pile (lot N2 pas encore livré) |
| G9 | T1 : 2,6 s sans réponse, au-dessus du seuil de référence de 2,0 s. C'est dans la plage attendue d'U16 (1 à 3 s, 0 × 5xx) | U16, board-migration.md §6.1 | conforme à U16 |
| G10 | Mesure board-facts n° 2 prise **avant** T1 au lieu d'après sa surveillance | P7, U11 | **à décider** (point D3) |
| G11 | Les deux opérations du 07/12 (lot U14 et T1) ont eu lieu dans la même journée, sans annonce | U17 | une seule fenêtre au sens d'U17 ; seule l'annonce manque (G1) |

## 9. Ce qui reste à faire pour T2 (rappel, sans changement de portes)

- **P4** : surveillance de 48 h verte (09/12).
- **P5** : N1 (fusionné après `fe15fd5`, PR #16) n'est **pas** dans l'image `api` d'exploitation. Son déploiement recrée `api` : il demande l'accord de l'utilisateur et doit avoir lieu après P4.
- **P6** : lot N2 + m1 à livrer, puis à déployer.
- **P7** : voir D3.
- **P9** : l'image `web` d'exploitation (`fe15fd5`) **ne contient pas `ac469a7`** (contrôle `git merge-base --is-ancestor ac469a7 fe15fd5` : non). Elle doit être reconstruite avant la fenêtre de T2 (D-T2-F1).

## 10. Décisions à soumettre à l'utilisateur

| # | Question | Recommandation de Paul |
|---|---|---|
| **D1** | Mots de passe des bases (root, `taskora`, `identity`) et `APP_SECRET` restés aux **valeurs par défaut du dépôt** | Les changer **après** T+48 h (09/12) et avant N1, dans une opération annoncée. Toute recréation de service pendant la surveillance fausserait les mesures. Un changement de mot de passe d'une base demande `ALTER USER` puis la recréation des services qui l'utilisent, donc une coupure à mesurer. HYPOTHÈSE: changer `APP_SECRET` n'invalide pas les jetons JWT, signés par une paire de clés distincte ; BackAli le confirme avant l'opération |
| **D2** | Coupure U15 : ≈ 12 s avec des 502, au lieu des ≈ 7 s acceptées | Accepter a posteriori : l'événement est unique, n'a plus lieu d'être et n'a laissé aucune erreur durable. À l'avenir, toute recréation d'identity ou de `api` passe par les sondes, et le seuil est annoncé avec mention des 502 possibles (nginx répond 502 tant que l'amont redémarre) |
| **D3** | Mesure board-facts n° 2 prise avant T1, alors que P7 la demande après la surveillance | **Refaire** la mesure après P4 (0,7 s, lecture seule, accord au moment de la lancer). La mesure n° 2 sert alors d'état « avant T1 » ; la porte P7 sera jugée sur la mesure suivante. Option : l'accepter telle quelle et s'appuyer sur `verify=check` à T+48 h, qui couvre V1 à V7 mais pas F0, F5 et F10 |
| **D4** | Annonce absente (G1) | Pour T2 : annonce à T-24 h maintenue (P9), même si l'utilisateur reste le seul à fixer la fenêtre. Sinon, l'utilisateur dispense explicitement de l'annonce pour la pile locale |
| **D5** | Exploitation sur le Mac local (G4) | Confirmer que cette pile reste la cible de T2 à T5, ou désigner un autre environnement avant la répétition de T2 |
