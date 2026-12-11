# Mesure `board-facts.sql` n° 2 bis (10/12/2026, après la bascule de T1)

- Auteur : Manuel. Accord explicite de l'utilisateur donné dans le chat au moment de la lancer (Q1, U11, D3).
- Exécution : `docs/architecture/board-facts.sql` (non modifié, checkout `8ec276d`), sur la base réelle `taskora` de la pile locale, via `docker exec` sur le conteneur `database`. Session et transaction en lecture seule (le script les déclare), compte applicatif, mot de passe lu dans l'environnement du conteneur (jamais affiché). Durée : environ 0,2 s. Aucun conteneur arrêté, recréé ni redémarré ; aucun build ; `.env` non lu.
- Sortie : agrégats uniquement (nombres, noms de colonnes et de collations). Sortie brute supprimée après lecture ; seuls les nombres sont recopiés ici.
- Rôle : point D3 du [compte rendu du 07/12](2026-12-07-bascule-identity-t1.md). Cette mesure est prise **après** la bascule de T1 (07/12) et sa surveillance : elle couvre les écritures de board-service. C'est la mesure que la porte P7 attendait.

## Résultats et comparaison avec la mesure du 07/12 (avant T1)

| Réf. | Mesure du 07/12 | Mesure du 10/12 | Écart |
|---|---|---|---|
| F0 | 11.8.9, UTC, `utf8mb4_unicode_ci`, REPEATABLE-READ, 50 s | identique (11.8.9, même `sql_mode`, `SYSTEM` = UTC, 50 s) | aucun |
| F1 user | 6 | 8 | +2 |
| F1 board | 8 | 9 | +1 |
| F1 board_member | 10 | 12 | +2 |
| F1 board_list | 352 | 357 | +5 |
| F1 label | 56 | 62 | +6 |
| F1 notification | 13 | 14 | +1 |
| F1 autres tables | invitation 0, card 15 075, card_assignee 7 502, card_label 8 154, custom_field 6, custom_field_value 3 904, checklist_item 2, comment 681, activity 1 038, attachment 22, trello_import_file 243 | identiques | aucun |
| F2 maxima | 6 tableaux/utilisateur, 2 membres/tableau, 300 listes/tableau, 9 000 cartes/tableau, 501 cartes/liste, 48 activités/carte, 0 invitation/tableau | identiques | aucun |
| F3 | 0 / 0 / 0 | 0 / 0 / 0 | aucun |
| F4 | 0 / 0 | 0 / 0 | aucun |
| F5 | 0 / 0 / 0 | 0 / 0 / 0 | aucun |
| F6 | 0 / 0 (écart max 0) / 0 | 0 / 0 (écart max 0) / 0 | aucun |
| F7 | 0 sur les 8 contrôles | 0 sur les 8 contrôles | aucun |
| F8 | owner 8, member 2 ; 0 / 0 | owner 9, member 3 ; 0 / 0 | +1 / +1 |
| F9 | 3 931 échéances, 3 900 avec secondes, 21 à l'heure ronde, 29 au quart d'heure, 3 902 à 08 h | identique ; F9c : aucune échéance d'été | aucun |
| F10, F10b | 4 colonnes JSON en `utf8mb4_bin`, F10b vide | identique (activity.data, custom_field.options, custom_field_value.value, user.roles ; F10b sans ligne) | aucun |
| F11 | INTEGER 3 900, STRING 3, DOUBLE 1 ; 0 / 0 / 0 / 0 ; 22 types d'activité | identique (22 types, effectifs de F11c inchangés au total 1 038 lignes) | aucun |
| F12 | 2 tableaux et 1 carte en corbeille, 0 liste ; 0 en retard de purge ; 0 archive | 3 tableaux et 1 carte en corbeille, 0 liste ; 0 en retard de purge ; 0 archive | +1 tableau en corbeille |
| F13 | 0 | 0 | aucun |

## Lecture pour la bascule de T2

- **Critères chiffrés de P7 tenus** : V3, V4, V5, V7 = 0 (F6, F7) ; F3, F4, F5 = 0, sans hausse ; F0 et F10 identiques à FA5 et FA6 ; 0 élément en retard de purge (F12).
- **Positions** : 0 doublon de position de carte, de liste, de checklist ou de champ ; 0 liste non contiguë ; 0 position négative ; 0 carte archivée ou en corbeille avec une position différente de -1. L'état initial de `verify` pour T2 (V1, V2) est propre : aucun écart hérité à tolérer.
- **Numérotation** : `card_seq` en phase avec `MAX(number)` sur tous les tableaux, 0 numéro en double.
- **Volumes** : les cartes (15 075), assignations, étiquettes de cartes, commentaires, activités (1 038) et pièces jointes sont strictement identiques à la mesure du 07/12. Le périmètre de données de T2 ne bouge donc pas : les écritures depuis T1 ne portent que sur ce que T1 gère (utilisateurs, tableaux, adhésions, étiquettes) et sur 5 listes créées. Les maxima (9 000 cartes par tableau, 501 par liste) dimensionnent toujours les tests de T2 et la migration des positions.
- **Anomalies** : aucune. Les hausses (+2 utilisateurs, +1 tableau, +2 adhésions, +5 listes, +6 étiquettes, +1 notification, +1 tableau en corbeille) correspondent aux contrôles à chaud et à l'usage depuis T1 et ne touchent aucun invariant. Le relevé ne contient aucune donnée individuelle ; il ne permet pas d'attribuer chaque ajout, ce qui n'est pas nécessaire ici.
- **Conséquence** : la porte P7 est franchissable sur cette mesure (point D3 résolu par la mesure refaite après T1). La mesure du 07/12 reste l'état « avant T1 ». La décision de franchir P7 et de basculer T2 reste à Paul et à l'utilisateur ; rien n'a été commuté.

## À reporter

Les nombres ci-dessus peuvent être ajoutés à [board-migration.md §1.4](../architecture/board-migration.md) (ligne « Mesure 3 ») ; ce fichier ne modifie pas ce document.
