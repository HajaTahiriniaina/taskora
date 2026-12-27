# Enchaînement des bascules restantes (Paul, 24/12/2026)

Demande de l'utilisateur : « Tout ce qui peut se faire en parallèle doit se faire pour accélérer ». Le développement, les répétitions et les revues avancent en parallèle. En production, une seule clé change à la fois : un défaut doit pouvoir être attribué à une tranche et annulé seul.

## 1. Dépendances

```
Board T1-T5 (fait) ─┬─ Notification T1 (fait) ── N2 ─────────┐
                    │                                        ├─ N3 ─────────────┐
                    └─ DC : déploiement commun ──────────────┤                  │
                       (images et secrets, rien de routé)    ├─ A1 ─ A2 ─ A3 ─ A4 ─┴─ Gateway
                                                             └─ I1 ────────────── I2 (après A4)
```

| Bascule | Attend | Pourquoi |
|---|---|---|
| **N2** (appareils push) | N1 | seule prête ; indépendante du déploiement commun |
| **DC** | N2 de préférence avant | recrée `api`, `web`, `board`, `notification` une seule fois, au lieu d'une fois par tranche |
| **N3** (création et envoi) | N2, DC | second secret ; `board` appelle notification |
| **A1 à A3** (pièces jointes) | DC | chaque tranche attend la précédente |
| **A4** (stockage pour board) | A3, DC | secret partagé avec `api` et `board` |
| **I1** (import) | DC | `board` à 1024 Mio et tas à 60 % ; indépendante de N3 et de A1 à A4 |
| **I2** (fichiers importés) | I1, A4 | code à écrire ; copie les fichiers par attachment-service |
| **Gateway** | N3, A4 | toute l'API change de chemin ; en dernier |

N3, A1 à A4 et I1 n'ont pas d'ordre imposé entre les trois familles ; seulement à l'intérieur de chacune.

## 2. Séances
- **Séance 1, prête : N2.** Environ 20 min.
- **Séance 2 : DC, puis N3, A1, A2, A3, A4, I1**, d'un trait si tout est vert. DC : 30 à 45 min de construction et une coupure courte. Puis, par tranche : sauvegarde, bascule, contrôles à chaud, essai de quelques gestes, contrôle complet (estimation : 10 min).
- **Séance 3 : gateway**, puis I2 quand son code est fusionné.

Au premier rouge, la séance s'arrête et la tranche revient en arrière. Le retour se fait toujours dans l'ordre inverse, à l'intérieur d'une famille.

## 3. Règles du déploiement commun
- Un seul commit de `main`, gelé et répété en entier dans la CI avec les mêmes scripts.
- `board` : limite de 1024 Mio et nouvelle image ensemble.
- Après DC, une image d'`api` ou de `web` antérieure est interdite tant que `board` utilise les nouveaux secrets.
- Étiquettes de retour pour chaque image, sauvegarde de la base avant toute recréation.

## 4. Ce que l'utilisateur prépare
| Quand | `.env` racine |
|---|---|
| N2 | `NOTIFICATION_VAPID_PUBLIC_KEY`, `NOTIFICATION_VAPID_PRIVATE_KEY`, `NOTIFICATION_VAPID_SUBJECT` (valeurs `VAPID_*` de `backend/.env`) ; après la préparation, `COMPOSE_FILE` ; après la bascule, `NOTIFICATION_T2_UPSTREAM` |
| DC | secrets internes et variables d'attachment et d'import : la liste exacte et la commande qui génère les secrets viendront avec le script de DC |
| Après chaque bascule | la clé `*_UPSTREAM` de la tranche |

Essais : deux comptes (A et B), un tableau de recette, deux navigateurs, une image, un PDF et un document bureautique ; un export Trello pour I1.

## 5. Chantiers parallèles (un agent et un worktree chacun)
| Lot | Contenu | Fichiers propres |
|---|---|---|
| P1 | DNS (PR #96) : test qui appelle `main` dans la JVM pour identity et board | `services/{identity,board}` |
| P2 | N3 : script, contrôle, répétition SC-NOTIF-039 en CI, SC-NOTIF-003 | `*notification-t3*` |
| P3 | A1 : plan à jour, scripts, répétition en CI | `*attachment-t1*` |
| P4 | A2 à A4 : plans, scripts, répétitions ; mineurs 1, 2, 4 et DV-31 de T4 | `*attachment-t[234]*`, `services/attachment-service` |
| P5 | I1 : trois points de clôture, script, répétition en CI | `*import-t1*` |
| P6 | I2 : ordre de travail et contrat, puis tests et code (SC-IMPORT-009, 015, 021, 023, 024) | `services/import-service`, `services/attachment-service` après P4 |
| P7 | Gateway : lots GT2 et INF, tests critiques SC-GW-010, 012, 014, 015, 020, 022, 023 | `services/gateway`, `nginx.conf`, compose |
| P8 | DC : script unique, liste des variables, répétition complète en CI ; commence après P2, P3 et P5 | `*deploiement-commun*` |

Aucune image construite sur le Mac : les répétitions tournent dans la CI.
