# Validation de Paul : tranche T0 de notification-service (14/12/2026)

Branche `feat/notification-t0`, PR #45. Ordre de travail : [phase-5-notification-workorder-t0.md](../specs/phase-5-notification-workorder-t0.md). Décisions : D-NOTIF-1 à 6 = a, D-NOTIF-7 = a (14/12). D-NOTIF-8 à 10 restent ouvertes : aucune bascule, aucune mesure sur la base réelle, aucune route commutée.

## 1. EN1 (critère 7)
**Confirmé** par mesure sur pile jetable (Manuel, `-p taskora-notif-t0-en1`, supprimée) et par lecture du code (BackAli). Marquer comme lue ou supprimer une notification sans carte (`board_invite`, `member_joined`, `member_removed`) répond 500 (`TypeError` dans `Trash::isTrashed(null)`). La ligne reste non lue et n'est pas supprimée. Seul contournement : `read-all`. Résultat consigné dans le cadrage, §1.7. **Incident remonté à l'utilisateur.** La correction Symfony (D-NOTIF-7, sous-question) se fera au déploiement d'`api` ; elle n'est pas dans T0.

## 2. Critères de sortie (§9)
| # | Critère | État |
|---|---|---|
| 1 | SC-NOTIF-008 à 019 couverts par des tests verts, dont tous les critiques ; aucun test ignoré | tenu : voir [traceability.md](../specs/traceability.md). Local : 1 174 tests unitaires et 102 IT, 0 ignoré ; compat 4/4 |
| 2 | Oracle PHP généré par le vrai PHP, régénérable ; divergences relues par Paul | tenu : voir §3 |
| 3 | Contrats publiés, garde de couverture, N-ADR-1 à 8 | tenu (N-ADR-1 à 10) |
| 4 | Routage tout sur Symfony en CI ; board, attachment et identity inchangés | tenu : `notification-compat` vert en CI (§5) |
| 5 | Revue sans bloquant ; intégrité des tests | tenu : boucle 2 ACCEPTÉE ; intégrité vérifiée par Paul (§4) |
| 6 | `traceability.md` | tenu (lignes SC-NOTIF-008 à 019) |
| 7 | EN1 mesuré | tenu (§1) |
| 8 | P3-T0 | non lancé : demande l'accord de l'utilisateur |

## 3. Relecture des divergences voulues ([notification-migration.md](../architecture/notification-migration.md) §5)
- **EN5, EN6, N-DV-1 à N-DV-3** : relues et acceptées. Elles vont toutes dans le sens « PHP accepte, Java refuse ». Sur 300 000 endpoints aléatoires et 201 entrées d'oracle, Java n'accepte aucun endpoint que Symfony refuse.
- **N-DV-4 et N-DV-5** : acceptées. **À signaler à l'utilisateur (Q-N2)** : notification-service refusera de démarrer avec des clés VAPID en base64 standard (`+/=`), que Symfony acceptait. Le format produit par `app:push:keys` passe tel quel. À vérifier avant P3-T0, sans lire `.env` : l'utilisateur dira de quel format sont ses clés.
- **EN9, EN10, EN11, N-DV-6, N-DV-9, N-DV-10** : retenus. HYPOTHÈSE : ils prolongent D-NOTIF-7 = a (« tout corriger dans notification-service ») ; ce sont des comportements d'erreur, pas des règles métier. En T0, seul EN9 entre dans les tests (`NotificationRequestedRulesTest`), marqué hypothèse. **Confirmation de l'utilisateur demandée avant T1** (N-DV-10), T2 (N-DV-6, N-DV-9) et T3 (EN9 à EN11).
- **NF17** : pour l'heure ambiguë d'octobre, PHP donne `+01:00`, alors que B-ADR-11 point 1 et `LegacyClockTest#ambiguousOctoberHour` de board attendent `+02:00`. C'est un défaut probable de board, hors T0. Il sera traité dans un ordre de travail board séparé (le test de board ne sera modifié qu'avec l'accord de l'utilisateur).

## 4. Intégrité des tests (vérifiée par Paul)
Le commit de référence des tests est `f27e960`. Trois commits ultérieurs touchent `services/notification-service/src/test/**`, tous autorisés par écrit et consignés dans `docs/ci/requests/backend.md` NT6 :
- `e44c30b` : corrections après l'arbitrage `db319f0`. L'upsert passe en écriture en deux temps, parce que `ON DUPLICATE KEY UPDATE` est refusé (1143) avec des droits `UPDATE` par colonne. `Retry-After` est ajouté à `PushResult.Refused`. Le corps 404 exact de nginx remplace la recherche du mot « nginx ». Ces trois changements rendent les tests plus stricts.
- `4e19ab8` : 73 entrées ajoutées au jeu E de l'oracle (régénérées par PHP), pour la couverture des branches de `parse_url`. Recettes OpenRewrite de forme sur 6 fichiers (`get(0)` devient `getFirst()`, `TimeUnit` devient `Duration`, références de méthode). Aucune assertion n'est retirée : le diff a été relu par Paul.
- `fc705c3` : ajouts de la boucle 2 (échéance de 8 s, `NOT_CONFIGURED`, `PAYLOAD_TOO_LARGE`) et second hôte lent `SLOW_DNS_BIS` (accepté par BackAli). Une modification : `ArchitectureTest` l. 350, où `matches(".*(…).*")` devient `find()` sur la même alternative. Le résultat est identique ou plus strict. Accord de Paul.

Les commits de code (`9d2a679`, `431289a`, `51339eb`) et d'infrastructure ne touchent aucun test.

**Test existant hors du module** : Manuel a étendu `frontend/docker/tests/taskora-upstream-migration.sh` (liste attendue complétée par les trois clés `NOTIFICATION_*`, cas (j) et (k) ajoutés). C'est l'extension prévue au §5.3 de l'ordre de travail, sans rien retirer. Elle est **signalée à l'utilisateur pour autorisation**.

## 5. CI (critère 4, P2-T0)
CI verte sur la PR #45 : run 49331064781, sha `854f94a` (fusion de `origin/main` comprise), **43 checks sur 43**. Parmi eux : `notification-build (verify)`, `notification-quality`, `notification-sonar`, `notification-image (build, Trivy)`, `notification-security`, `notification-compose-check`, `notification-compat` et `ci-gate`. Les jobs de board, identity, attachment et frontend sont tous verts.

**Verdict : T0 validée** (P1-T0 et P2-T0 franchies). P3-T0 attend l'accord de l'utilisateur. La PR n'est pas fusionnée.

## 6. Réserves reportées
- R4 / m9 : test « pool saturé puis envois réussis » (BackTesteur, avant T3).
- R5 : sortie brute de `docker inspect` pour SC-NOTIF-019, à joindre à P3-T0 (Manuel).
- R6 : remesure de la mémoire avec `memswap_limit`, et contrôle de la comparaison en temps constant du secret interne (T3).
