# Ordre de travail court — board-service : heure ambiguë d'octobre (LegacyClock)

```
Fonctionnalité : aligner LegacyClock sur PHP pour l'heure ambiguë d'octobre (lecture en +01:00) et pour purgeAt (date lue résolue puis +30 jours) — Q-T0-2 = a, Q-T0-3
Mesure : docs/reviews/2026-12-15-board-heure-ambigue-octobre.md
Architecture : docs/architecture/backend-hexagonal.md, B-ADR-11 (amendement proposé)
Service : board-service seul (aucun contrat OpenAPI, aucun déploiement, aucune bascule)
Branche : fix/board-legacyclock-heure-ambigue-octobre depuis main (2f3bb90), PR en brouillon, aucune fusion sans l'utilisateur
```

1. **Fait (15/12/2026)** : mesure contre PHP (écart confirmé), correctif de `LegacyClock`, test miroir nouveau `LegacyClockPhpParityTest`.
2. **Bloqué : accord écrit de l'utilisateur** pour modifier les tests existants qui disent le contraire de PHP : `LegacyClockTest#ambiguousOctoberHour`, `TrashDisplayOracleTest` (retrait de `KNOWN_GAP_Q_T0_2` et `KNOWN_GAP_Q_T0_3`), `GetBoardIT#invitationsVisibleToMember`, `DateCompatibilityIT` l. 73, commentaire de `board-reference.sql`. Voir la revue §4. Sans cet accord, `board-build` reste rouge.
3. Après l'accord : BackTesteur corrige ces assertions (un commit `test(board): …`, sans autre changement), BackReviewer vérifie l'intégrité des tests, CI verte, l'utilisateur fusionne selon ses règles.
4. Livraison : board-service est en production (T1) et en bascule (T2 à T5) : **aucun déploiement ici** ; la correction part avec le prochain déploiement de board que l'utilisateur déclenchera. Effet attendu sur les données : nul (F13 = 0 ligne dans l'heure ambiguë).
5. Suite possible, hors de cet ordre : même correctif sur la copie de `LegacyClock` d'attachment-service.
