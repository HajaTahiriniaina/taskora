# Ordre de travail court — attachment-service : heure ambiguë d'octobre (LegacyClock)

```
Fonctionnalité : aligner la copie de LegacyClock d'attachment-service sur PHP (heure ambiguë d'octobre lue en +01:00 ; purgeAt = date lue résolue puis +30 jours), comme board (PR #50, D-BOARD-OCT-1 = a)
Mesure : docs/reviews/2026-12-15-board-heure-ambigue-octobre.md (même image api, même php.ini, mêmes fonctions PHP)
Architecture : docs/architecture/backend-hexagonal.md, B-ADR-11 (amendement du 15/12/2026), A-ATT-5 (copie tenue identique à board)
Service : attachment-service seul (aucun contrat OpenAPI, aucun déploiement, aucune bascule)
Branche : fix/attachment-legacyclock-heure-ambigue-octobre depuis main (dd12b2e)
Décision : D-ATTACH-OCT-1 (docs/specs/decisions.md)
```

1. **BackTesteur** : test miroir NOUVEAU `LegacyClockPhpParityTest` dans `services/attachment-service/src/test/java/com/taskora/attachment/adapter/out/persistence/`, mêmes valeurs mesurées chez PHP que board (SC-ATTACH-029, reprise de SC-BOARD-028) : `fromWall`, `purgeAt`, `instantOf` sur les heures ambiguë (octobre), inexistante (mars) et voisines, et un `purgeAt` qui tombe dans l'heure ambiguë. Commit `test(attachment): …` seul, rouge attendu sur l'ambiguë et sur `purgeAt` de mars. **Aucun test existant modifié.**
2. **BackCodeur** : `LegacyClock` d'attachment = celle de board (PR #50) hors en-tête, `package` et `month()` : `resolve()` avec `withLaterOffsetAtOverlap()`, `fromWall` → `resolve`, `purgeAt` → `resolve(...).plusDays(30)`. En-tête d'origine mis à jour (commit de board corrigé). Ne touche aucun test. Copie A-ATT-5 identique à board après normalisation du job `attachment-quality`.
3. **BackReviewer** : périmètre = `LegacyClock.java` d'attachment et le test nouveau ; Spotless, Checkstyle, ArchUnit, `verify` complet (Testcontainers) ; intégrité des tests par rapport au commit du point 1 ; comparaison des copies A-ATT-5.
4. Effet sur la production : aucun. Dans attachment-service, seules `nowWall`, `toWall` et `month` servent au code de production ; la présentation ATOM (`AttachmentView`) applique déjà `withLaterOffsetAtOverlap()` (SC-ATTACH-029). Le correctif évite que l'écart réapparaisse si `fromWall` ou `purgeAt` sont utilisés avant ou après la bascule.
5. Hors de cet ordre : la copie de notification-service (N-ADR-8) porte le même défaut ; son job `notification-quality` signalera (sans bloquer) qu'elle diffère désormais d'attachment.
