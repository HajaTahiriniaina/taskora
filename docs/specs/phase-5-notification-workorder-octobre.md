# Ordre de travail court — notification-service : heure ambiguë d'octobre (LegacyClock)

```
Fonctionnalité : aligner la copie de LegacyClock de notification-service sur PHP (heure ambiguë d'octobre lue en +01:00 ; purgeAt = date lue résolue puis +30 jours), comme board (PR #50, D-BOARD-OCT-1 = a) et attachment (PR #52, D-ATTACH-OCT-1)
Mesure : docs/reviews/2026-12-15-board-heure-ambigue-octobre.md (même image api, même php.ini, mêmes fonctions PHP)
Architecture : docs/architecture/backend-hexagonal.md, N-ADR-8 (amendement du 15/12/2026), A-ATT-5, B-ADR-11
Service : notification-service seul (aucun contrat OpenAPI, aucun déploiement, aucune bascule)
Branche : fix/notification-legacyclock-heure-ambigue-octobre depuis main (41e7d04)
Décision : D-NOTIF-OCT-1 (docs/specs/decisions.md)
```

1. **BackTesteur** : test miroir NOUVEAU `LegacyClockPhpParityTest` dans `services/notification-service/src/test/java/com/taskora/notification/adapter/out/persistence/`, mêmes 25 cas mesurés chez PHP que board et attachment (SC-NOTIF-010, R-N3) : `fromWall` (12), `purgeAt` (12), `instantOf` (1) sur les heures ambiguë (octobre), inexistante (mars) et voisines, et un `purgeAt` qui tombe dans l'heure ambiguë. Commit `test(notification): …` seul, rouge attendu sur l'ambiguë et sur `purgeAt` de mars. **Aucun test existant modifié.**
2. **BackCodeur** : `LegacyClock` de notification = celle d'attachment (PR #52, commit `41e7d04`) hors en-tête, `package` et éléments propres à notification (`implements LegacyClockPort`, import du port, `@Override`). En-tête d'origine mis à jour (commit d'attachment corrigé). Ne touche aucun test.
3. **BackReviewer** : périmètre = `LegacyClock.java` de notification et le test nouveau ; Spotless, Checkstyle, ArchUnit, OpenRewrite, `verify` complet (Testcontainers) ; intégrité des tests par rapport au commit du point 1 ; comparaison de la copie N-ADR-8 avec la normalisation du job `notification-quality`.
4. Effet sur la production : aucun. Dans notification-service, `LegacyClock` est déclarée comme bean (`PersistenceConfig#legacyClock`) mais **aucune classe de production ne l'injecte**, ni elle ni `LegacyClockPort` : aucune de ses méthodes n'est appelée hors des tests. La présentation ATOM (`NotificationView`, N-ADR-8 point 2) applique déjà `withLaterOffsetAtOverlap()`. Le correctif évite que l'écart apparaisse le jour où `fromWall`, `instantOf` ou `purgeAt` serviront.
5. CI (point annexe) : la normalisation des jobs `notification-quality` et `attachment-quality` ne retirait que la première ligne de l'en-tête « Copie de … » ; elle retire désormais tout ce qui précède la ligne `package`. Celle de `notification-quality` retire aussi les lignes propres au port (`import …LegacyClockPort;`, `implements LegacyClockPort`, `@Override`).
