# Demande CI : e2e `@notif` et `@attachment` (FrontPierre, 16/12/2026)

Destinataire : Manuel. PR concernée : #59 (`test/e2e-attachment-notif`). Fichiers :
`frontend/e2e/notifications-panel.spec.ts`, `attachments-read.spec.ts`, `attachments-write.spec.ts`.

**Constat** : aucun job actuel ne lance `@notif` ni `@attachment`. Le `ci-gate` vert de la PR #59 ne prouve
donc pas ces tests. Le critère de bascule de T1 de notification (phase-5-notification-cadrage.md §7,
« e2e du panneau 🔔 verts sur les deux amonts ») exige un job dédié.

## Job 1 : `frontend-e2e-notif-attachment (symfony)`, requis par `ci-gate`
- Pile jetable `-p taskora-ci-e2e-notif-att`, profil par défaut (aucune bascule, amont Symfony) ;
  secrets éphémères comme `frontend-e2e-board` ; `down -v` dans un `always()`.
- Contournement apt et installation de Chromium identiques à `frontend-e2e-identity`.
- Commande, depuis `frontend/` :
  `E2E_BASE_URL=<web> CI=true npx playwright test --project=chromium --grep "@notif|@attachment"`
- Contrôle préalable : `--list` non vide (32 tests attendus aujourd'hui) et aucun test ignoré dans le junit.
- Durée observée en local : environ 1 min à 4 workers (sondage de 15 s de SC-NOTIF-006 inclus).
- Rapports : mêmes contrôles anti-fuite (secrets, `eyJ…`) et mêmes artefacts que les jobs e2e existants.

## Job 2 : `frontend-e2e-attachment (attachment-service T1)`
- Comme le job 1, plus `-f docker-compose.attachment-local.yml --profile attachment`,
  `ATTACHMENT_ROUTING_MARKER=on`, `ATTACHMENT_DB_PASSWORD` et `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` éphémères,
  puis `taskora-upstream set ATTACHMENT_T1_UPSTREAM=attachment:8080` **sur la pile jetable uniquement**.
- Commande : `E2E_ATTACHMENT_T1_BACKEND=attachment E2E_ATTACHMENT_T2_BACKEND=symfony npx playwright test --project=chromium --grep @attachment`
  (23 tests, ~20 s en local).
- Les assertions strictes (Content-Disposition, `/uploads/<clé>/` en 404, SVG en téléchargement) ne
  sont jouées que si ces variables sont posées. Sans elles, une annotation `assertions-sautées` apparaît.

## Job 3 (plus tard) : notification-service T1
- À ajouter quand T1 de notification-service sera livré sur main (il ne l'est pas aujourd'hui) :
  profil `notification`, `taskora-upstream set` de la route T1 de notification sur la pile jetable,
  `E2E_NOTIFICATION_T1_BACKEND=notification npx playwright test --grep @notif`.
- Ce job, une fois vert, remplit le critère « verts sur les deux amonts » pour T1 de notification.

## Garde-fou demandé
`playwright.config.ts` a pour `baseURL` par défaut `http://127.0.0.1:8080`, c'est-à-dire la pile de
production locale, et ces tests écrivent des données. En CI, toujours poser `E2E_BASE_URL`. La décision
de changer ce défaut est proposée à Paul (revue du 16/12/2026, §7). Le fichier n'est pas modifié ici.
