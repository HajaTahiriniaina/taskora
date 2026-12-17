# Demande CI — notification-service, tranche T1 (BackAli → Manuel, 16/12/2026)

Ordre de travail : [phase-5-notification-workorder-t1.md](../../specs/phase-5-notification-workorder-t1.md) ; ADR N-ADR-11. Les jobs `notification-service`, `notification-security` et `notification-quality` sont **inchangés** : les nouveaux tests unitaires et IT de T1 y tournent déjà (`./mvnw -B -ntp -pl notification-service -am verify`). Seul `notification-compat` reçoit des passes T1, sur le modèle des passes T1 d'`attachment-compat` (AT9).

## NT1-T1. Passes de `notification-compat` (pile jetable existante, sans surcouche nouvelle)
1. **Propriétés supplémentaires** des tests compat de T1 : `-Dcompat.db.url=jdbc:mariadb://database:3306/taskora -Dcompat.db.user=root` ; mot de passe transmis au conteneur des tests par `-e COMPAT_DB_ROOT_PASSWORD="$DB_ROOT_PASSWORD"` (secret éphémère existant, masqué, jamais affiché). Aucun socket Docker monté. Le `services/pom.xml` ne transmet pas encore `compat.db.url` ni `compat.db.user` aux tests (Surefire `systemPropertyVariables`) : à ajouter avec les autres `compat.*`, ou passer `-D` explicitement (essai local du 16/12/2026 : passes A, B, C exécutées ainsi).
2. **Passe A — tout sur Symfony** (après SC-NOTIF-008 actuel) : `T1MirrorCompatibilityTest,MirrorScopeTest,CrossWritersCompatTest` (les deux amonts sont appelés directement : `http://api:80` et `http://notification:8080`).
3. **Passe B — T1 basculée** : `taskora-upstream set NOTIFICATION_T1_UPSTREAM=notification:8080` (avec `trap` de retour à `api:80`), puis `NotificationRoutingT1CompatTest` et `NotificationRoutingCompatTest#internalNotExposed+othersUnchanged+markerActiveOnDirectPort`.
4. **Passe C — retour** : `taskora-upstream set NOTIFICATION_T1_UPSTREAM=api:80`, puis `NotificationRoutingCompatTest` complet (SC-NOTIF-008 de nouveau vrai).
5. **Gardes** : pour chaque classe, rapport de CETTE exécution, au moins 1 test, 0 ignoré, 0 échec (comme `compat-run.sh` d'attachment) ; minimums : `T1MirrorCompatibilityTest` ≥ 40 cas, `NotificationRoutingT1CompatTest` ≥ 10 ; `identity`, `board`, `attachment`, `api`, `web` ni recréés ni redémarrés entre A et C ; contrôle de fuite actuel (passe 4) inchangé, plus : aucun texte de message semé (préfixe `msg-t1-compat-`) dans les journaux de `notification`.
6. **Artefacts** : `notification-compat-reports` (rapports des 3 passes, suffixe par passe).

## NT2-T1. Mesure SC-NOTIF-023 (avant la répétition, pas dans la CI de PR)
Pile jetable, sous le verrou : 20 clients × `GET /api/notifications/unread-count` toutes les 15 s pendant 10 min, 500 non lues pour un compte, contre `api:80` puis `notification:8080` ; p50/p95 côté nginx ; critère : p95 notification ≤ p95 Symfony + 20 ms (D-T1-1 = b repris). Compte rendu chiffré dans `docs/reviews/`.

## NT3-T1. Hors CI, pour mémoire (portes de bascule)
Mesures N1–N7 (D-NOTIF-10 = a, accord de l'utilisateur au moment de les lancer), répétition RB0–RB9 de T1 (`--notification.verify=baseline` en RB1, `check` en RB6), e2e `@notif` sur les deux amonts (FrontPierre).
