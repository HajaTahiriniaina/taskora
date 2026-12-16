# Revue frontend — PR #59, e2e `@notif` et `@attachment`

Date : 16/12/2026. Relecteur : FrontReviewer (mandat de FrontPierre).

**Verdict : REFUSÉ** (5 points bloquants, tous corrigeables dans les fichiers neufs de la PR, sans toucher à un test existant).

## 1. Périmètre

- PR #59, branche `test/e2e-attachment-notif`, worktree `/Users/macos/Sites/wt-front`, commits `0efb1ba..8b36ae8` sur `origin/main` `edeff1b` (merge-base vérifiée).
- Fichiers relus, sous `frontend/e2e/` : `notifications-panel.spec.ts`, `attachments-read.spec.ts`, `attachments-write.spec.ts`, `support/notif-attach.ts`, `support/attach.ts`.
- Méthode : analyse statique, lecture des specs, du contrat `attachment-service.yaml` et du code front et Symfony concernés. **Aucun e2e, aucun Docker, aucune requête vers une pile.** Les résultats d'exécution (32/32 sur Symfony, 23/23 sur attachment-service) sont ceux déclarés par le testeur dans la PR ; ils n'ont pas été rejoués.

## 2. Résultats outils

| Contrôle | Résultat |
|---|---|
| `npx tsc -p e2e/tsconfig.json --noEmit` | OK |
| `npx eslint` sur les 5 fichiers neufs | OK avec Node 24.13.1. Avec le Node par défaut du poste (16.20.1), ESLint 10 ne démarre pas (`ERR_REQUIRE_ESM` sur `eslint-plugin-perfectionist`) : problème de poste, pas de la PR |
| `npx prettier --check` sur les 5 fichiers neufs | OK |
| Tests unitaires, build, `npm audit`, e2e | Non lancés (hors mandat). Sur `8b36ae8`, la CI affiche `frontend-unit` et `frontend-build` en succès |
| e2e `@notif` / `@attachment` en CI | **Aucun job ne les lance** (`frontend.yml` filtre `@identity` et `@board`). Le `ci-gate` vert ne prouve rien sur cette PR. À traiter comme manque d'infrastructure (voir §7) |

## 3. Intégrité

- `git diff --name-status edeff1b..HEAD` : 5 lignes, toutes `A`, toutes sous `frontend/e2e/`. Aucun test, helper, `playwright.config.ts`, `e2e/tsconfig.json` ni fichier de `src/` existant n'est modifié ou supprimé.
- Aucun `test.skip`, `test.only`, `test.fixme`, `test.fail`, `xit`, `waitForTimeout`, `eslint-disable` ni `@ts-*` dans les fichiers ajoutés. Aucune exclusion ajoutée.
- **Conforme.**
- Commit `0efb1ba` : son message dit « sur les deux amonts » alors que notification-service n'a pas été joué. Le corps de la PR le corrige explicitement. À conserver tel quel (pas de force-push) ; le rappeler dans le message de fusion. Le critère de bascule de T1 (cadrage phase 5 §7, « e2e du panneau verts sur les deux amonts ») **n'est pas satisfait** par cette PR seule.

## 4. Points BLOQUANTS

### B1. Le cadre EML passe le test même sans aucun attribut `sandbox`
`frontend/e2e/attachments-read.spec.ts:446-448`

`(await frameElement.getAttribute('sandbox')) ?? ''` transforme un attribut absent en chaîne vide, pour laquelle les deux `not.toContain` sont vrais. Une régression qui supprime `sandbox` (cadre avec tous les droits) reste verte, d'autant que DOMPurify retire déjà le `<script>`. SC-ATTACH-010 exige « un cadre isolé sans scripts ».

Correction attendue : exiger la présence de l'attribut (`not.toBeNull()`, ou `toHaveAttribute('sandbox', /.*/)`) avant de vérifier l'absence de `allow-scripts` et `allow-same-origin`. Idéalement comparer la liste de jetons à une liste blanche.

### B2. « Images distantes bloquées par défaut » n'est pas vérifié
`frontend/e2e/attachments-read.spec.ts:460-462`

Seuls le bandeau « Les images externes sont masquées » et le bouton sont observés. Si la CSP du `srcdoc` autorisait `https:` tout en affichant le bandeau, le pixel serait chargé et le test resterait vert. C'est le cœur de l'attendu de SC-ATTACH-010.

Correction attendue : prouver le blocage, soit en vérifiant que la CSP du document du cadre porte `img-src data:` sans `http:` ni `https:`, soit en comptant les requêtes vers `tracker.example.invalid` (0 avant le clic, au moins 1 après « Afficher les images » ; une interception de cet hôte est ici justifiée par la spec).

### B3. L'écart « clé suivie de `/` → 301 » est masqué
`frontend/e2e/attachments-read.spec.ts:301-314` (corpus) et `:247`

Le testeur signale que sur Symfony une clé suivie de `/` répond 301 alors que le contrat demande 404 (hors motif). Ce cas est absent du corpus de SC-ATTACH-007 (`${hex}/` à la ligne 309 est le dossier, pas `<clé>/`), aucun commentaire ne le mentionne et le corps de la PR non plus. Le test est vert parce que le cas défaillant n'est pas joué.

Correction attendue : ajouter `${valid}/` au test. Exiger 404 quand l'amont est attachment-service ; pour Symfony en pilote local, affirmer l'écart explicitement (statut constaté, aucun octet du fichier dans la réponse, `maxRedirects: 0`), avec commentaire et `test.info().annotations` renvoyant à l'écart. Ajouter l'écart à la section « Limites » de la PR.

### B4. Sur attachment-service, un `Content-Disposition` absent est accepté comme `inline`
`frontend/e2e/attachments-read.spec.ts:67`

`headers['content-disposition'] ?? 'inline'` rend l'assertion vraie quand l'en-tête manque, dans la seule branche où la règle exacte est censée être exigée. SC-ATTACH-006 attend `Content-Disposition: inline; filename=…` et le contrat calcule l'en-tête pour toute réponse 200 locale.

Correction attendue : supprimer le repli `?? 'inline'` et exiger l'en-tête présent, commençant par `inline` ou `attachment` selon le cas.

### B5. SC-NOTIF-006 ne vérifie pas la borne des 15 s
`frontend/e2e/notifications-panel.spec.ts:333-341`

La première réponse `unread-count` en 200 est acceptée jusqu'à 20 s (quel que soit son contenu), puis le badge dispose de 20 s supplémentaires à partir de cette réponse. Le test accepte donc un sondage à 19 s, et jusqu'à environ 40 s si la première réponse précède l'événement, alors que le titre et la spec disent « au plus 15 s ».

Correction attendue : prendre l'horodatage après le retour de `assignedCard`, attendre la réponse `unread-count` dont le corps vaut `{ unread: 2 }`, affirmer un délai inférieur ou égal à 15 s plus une marge explicite et courte (2 s), puis n'accorder au badge que quelques secondes après cette réponse.

## 5. Points mineurs

1. `attachments-read.spec.ts:47-49,65` et `attachments-write.spec.ts:209` : les assertions strictes dépendent de `E2E_ATTACHMENT_T1_BACKEND`. Lancées contre attachment-service sans la variable, elles sont sautées sans aucun signal. Préférer conditionner au marqueur `x-taskora-backend` de la réponse, ou poser une annotation quand la branche stricte n'est pas jouée.
2. `attachments-write.spec.ts:208-213` : sur Symfony local, le SVG est servi en `image/svg+xml` sans `Content-Disposition`, contrairement à l'acceptation de SC-ATTACH-003 (« aucun contenu actif servi inline »). L'écart est documenté (commentaire `attachments-read.spec.ts:52-56`, PR, DV-10 / D-ATT-13 ouverte), donc non masqué, mais il n'apparaîtrait pas dans le rapport Playwright. Ajouter une annotation citant DV-10.
3. `attachments-read.spec.ts:169` : `[403, 404]` est justifié par E1. Quand l'amont est déclaré, exiger le statut exact (403 Symfony, 404 attachment) ; en l'état une route cassée en 404 sur Symfony passe.
4. `attachments-write.spec.ts:58,508,510` : `[400, 403]` est justifié par E3 et D-ATT-6 = b. Même remarque, avec `E2E_ATTACHMENT_T2_BACKEND`.
5. `attachments-read.spec.ts:323-324` : `>= 400` accepte un 500. Borner à `< 500` au minimum (contrat : 404 ; FrankenPHP : 405).
6. `attachments-read.spec.ts:320` : l'assertion `not.toContain('v.txt contenu')` ne peut jamais échouer (le fichier contient `v`). Utiliser un contenu sentinelle distinctif. Par ailleurs la plupart des clés du corpus n'existent pas : leur 404 ne distingue pas « refusée par le motif » de « absente ». La traversée non encodée de la spec (`/uploads/../../etc/passwd`) n'est pas jouée (normalisée par le client).
7. `attachments-read.spec.ts:428-430,459` : le lien `javascript:` piégé n'est jamais vérifié (`__eml_link` jamais lu, `href` non contrôlé) ; `page.title() !== 'pwn'` est vrai par construction, le script s'exécuterait dans le document du cadre.
8. `notifications-panel.spec.ts:203-207` : « aucune fuite d'existence » n'est prouvé que par le statut. Ne pas comparer de corps sur Symfony (EN2, non corrigé dans `NotificationController`) est correct ; sur notification-service, ajouter l'égalité des corps « d'un autre » et « inexistante » (comparaison interne à un même amont).
9. Couverture partielle à ne pas inscrire « validé » dans la traçabilité :
   - SC-ATTACH-006 : la spec porte sur S3 (302 présigné, 301 CloudFront) ; les tests ne jouent que le pilote local (200).
   - SC-ATTACH-010 : DOCX, XLSX multi-feuilles et « Mise en page », code, MP4, repli de l'arbre JSON, pièces jointes d'un EML non couverts ; le PDF n'est vérifié que par le `src` de l'iframe.
   - SC-ATTACH-002 : 100 Mo, 100 Mo + 1 côté serveur et fichier vide non joués.
   - SC-ATTACH-005 : ni dimensions de la miniature, ni orientation EXIF, ni 80 mégapixels.
   - SC-ATTACH-013 : aperçu PDF non couvert. SC-ATTACH-017 : route `/preview` non couverte.
10. `attachments-write.spec.ts:451-454` et `attachments-read.spec.ts:481` : `suggestedFilename()` peut venir de l'attribut `download` posé par le front ; cela ne prouve pas le nom servi par l'amont.
11. `attachments-read.spec.ts:384-393` : après Échap, le clic suivant part sans attendre la fermeture de la visionneuse (l'attente existe en 385 et 406, pas en 391 ni 396). Risque d'instabilité.

Robustesse, par ailleurs conforme : comptes, tableaux et cartes créés par test (compatible `fullyParallel`) ; pas de sleep fixe arbitraire (`afterSecondOf` est lié à la granularité de `createdAt`, la fenêtre de 17 s est une assertion négative justifiée par le sondage de 15 s) ; les deux interceptions sont justifiées (500 du sondage demandé par SC-NOTIF-006, rétention sans simulation des POST pour observer la progression) ; aucun secret, aucun jeton écrit en dur ni journalisé, mots de passe aléatoires.

## 6. Constats sur le front (sans correction dans cette PR)

Les sélecteurs CSS (`.notif`, `.badge`, `.notif-list`, `li.file`, `.v-title b`, `iframe.mail-body`) sont acceptables en l'état : le front n'offre pas de rôle ou de nom accessible équivalent pour plusieurs d'entre eux.

1. `shell.component.html:78` : chaque notification est une `div` avec `(click)`, sans rôle, `tabindex` ni gestion clavier. Elle n'est pas activable au clavier. C'est ce qui impose `.notif`.
2. `shell.component.html:26-30` : le badge n'est pas annoncé (`aria-label` fixe « Notifications »), alors que notifications-push.md §6 demande « 5 notifications non lues ». C'est ce qui impose `.badge`. Le test fige aussi ce nom exact (`notifications-panel.spec.ts:27`) : la correction du front imposera d'ajuster ce localisateur ; une expression `/^Notifications/` l'éviterait dès maintenant.
3. `shell.component.html:35` : le panneau n'a pas `role="dialog"` (exigé par notifications-push.md §6). Les filtres « Toutes » / « Non lues » n'exposent ni `aria-pressed` ni rôle d'onglet ; l'état non lu n'est porté que par une classe et un point visuel.
4. `shell.component.html:97` et `card-modal.component.html:584,592,600` : les boutons « Supprimer », « Renommer », « Télécharger » ont le même nom accessible sur toutes les lignes, sans le nom de l'élément, ce qui impose le filtrage par `li.file`.
5. `file-viewer.component.html:266` : le cadre EML porte `allow-popups allow-popups-to-escape-sandbox`. Pas de script ni d'origine commune, mais un lien du message ouvre une fenêtre hors bac à sable ; à confirmer comme voulu.

## 7. Décisions proposées à Paul

1. Ne pas fusionner avant correction de B1 à B5.
2. Demander à Manuel, dans un nouveau fichier `docs/ci/requests/`, un job e2e `@notif|@attachment` sur Symfony et sur attachment-service (avec les variables `E2E_*_BACKEND` déclarées). Sans lui, ces tests ne protègent aucune bascule en CI.
3. Conditionner le go de T1 de notification-service à un passage de `@notif` avec `E2E_NOTIFICATION_T1_BACKEND=notification`, consigné dans la répétition.
4. Consigner les écarts du pilote local de Symfony sur `/uploads` (pas de `Content-Disposition`, SVG et HTML servis avec leur type, `<clé>/` en 301) sous DV-10 / D-ATT-13, ou leur donner un identifiant, pour que les tests y renvoient.
5. `playwright.config.ts` a pour `baseURL` par défaut `http://127.0.0.1:8080`, qui est la pile de production, et ces tests écrivent comptes, tableaux et fichiers. La PR l'avertit dans sa description seulement. Envisager de refuser un lancement sans `E2E_BASE_URL` (modification de configuration existante, à autoriser séparément).

## Boucle 2 (00e5272)

Date : 16/12/2026. Périmètre : `git diff 8b36ae8..00e5272` (4 fichiers sous `frontend/e2e/`, +249 / -32), tête de la PR vérifiée sur GitHub.

**Verdict : ACCEPTÉ.** Les 5 bloquants sont levés, aucun nouveau bloquant.

### Outils

| Contrôle | Résultat |
|---|---|
| `tsc -p e2e/tsconfig.json --noEmit` | OK |
| `eslint` sur les 5 fichiers neufs (Node 24.13.1) | OK |
| `prettier --check` sur les 5 fichiers neufs | OK |
| CI de la PR sur `00e5272` | `ci-gate` vert, `frontend-quality`, `frontend-unit`, `frontend-build` en succès. Toujours aucun job `@notif` / `@attachment` |
| Tests unitaires en local, build en local, `npm audit`, e2e, Docker | Non lancés (hors mandat). 32/32 Symfony et 23/23 attachment-service sont déclarés par le testeur, non rejoués |

### Bloquants

| Point | Statut | Constat |
|---|---|---|
| B1 cadre EML sans `sandbox` | Levé | Présence exigée (`toHaveAttribute` puis `not.toBeNull()`), absence de `allow-scripts` / `allow-same-origin`, liste blanche des jetons (`allow-popups`, `allow-popups-to-escape-sandbox`) |
| B2 images distantes | Levé | CSP du cadre avec `img-src data:` sans `http(s):`, `naturalWidth` à 0, 0 requête avant le clic ; contrôle positif après « Afficher les images » (au moins 1 requête, image décodée) |
| B3 `<clé>/` en 301 | Levé | Cas joué avec `maxRedirects: 0` et sentinelle : 404 exigé sur attachment, 301 affirmé et annoté sur Symfony, `[301, 404]` annoté sans amont déclaré. Écart inscrit dans « Limites » de la PR |
| B4 `Content-Disposition` absent | Levé | Repli `?? 'inline'` supprimé, en-tête exigé présent |
| B5 borne des 15 s | Levé | Délai mesuré depuis le retour de `assignedCard` jusqu'à la réception de la réponse `{ unread: 2 }` (listener posé avant l'action), puis jusqu'au badge ; les deux bornés à 17 s. Le test peut échouer : un sondage à 20 ou 30 s le fait tomber. Précision : la minuterie démarre avant `createdAt`, un intervalle de 17 s augmenté du temps déjà écoulé depuis son départ passerait encore ; acceptable pour un e2e, la valeur exacte relève du test composant (minuterie simulée) |

### Mineurs

| Point | Statut |
|---|---|
| 1. assertions sautées sans signal | Levé (annotation `assertions-sautées`) |
| 2. SVG inline sur Symfony | Levé (annotation DV-10 / D-ATT-13, comportement de Symfony affirmé) |
| 3. `[403, 404]` non-membre | Levé (404 exact et corps exact, voir ci-dessous) |
| 4. `[400, 403]` pièce jointe d'un autre | Levé (400 Symfony, 403 attachment selon `E2E_ATTACHMENT_T2_BACKEND` ; 403 conforme à D-ATT-6 = b, decisions.md:147) |
| 5. `>= 400` acceptait 500 | Levé (`< 500`) |
| 6. assertion de non-fuite vide, corpus | Partiel : sentinelle en place ; la plupart des clés du corpus n'existent toujours pas et la traversée non encodée n'est pas jouée. Non bloquant |
| 7. lien `javascript:`, titre | Levé (`href` nul, aucun `[href^="javascript:"]`, titre lu dans le document du cadre) |
| 8. corps des 404 de notification | Levé (égalité exigée sur notification-service, annoté sinon) ; branche stricte jamais jouée à ce jour, T1 non implémenté |
| 9. couverture partielle | Inchangé, sans objet pour le code de la PR : rappel à Paul pour la traçabilité |
| 10. nom servi prouvé par l'attribut `download` | Levé (`expectServedName` sur `?download=1`, strict sur attachment, annoté sinon) |
| 11. Échap sans attente | Levé (`toHaveCount(0)` après chaque fermeture) |

### Non-membre : 404 et non 403

Fondé.

- Code sur main : `backend/src/Service/BoardAccess.php:51-54` (`memberOfChild` lève `NotFoundHttpException('Ressource introuvable.')`), appelé par `ApiController::findForMember` (`backend/src/Controller/ApiController.php:85`), lui-même appelé par les six routes de `AttachmentController` avant toute lecture de corps ou de stockage. Commit `43c03c1` (27/11), ancêtre de `origin/main`.
- Décision : U8 = a (`docs/specs/decisions.md:29`). La ligne E1 (`decisions.md:12`) ne maintenait Symfony en 403 que « jusqu'à la migration de board-service ».
- Contrat : `attachment-service.yaml:37` (U8-a, A-ATT-6), même statut et même message.
- `docs/specs/attachments.md:159` (SC-ATTACH-017, 403) est en retard ; `phase-4-attachment-workorder-t1.md:89` le surcharge déjà en 404. Mise à jour documentaire seulement.

### Intégrité et indépendance de l'amont

- `git diff --name-status edeff1b..00e5272` : 5 lignes, toutes `A`, toutes sous `frontend/e2e/`. Aucun fichier existant modifié ou supprimé. **Conforme.**
- Aucun `skip`, `only`, `fixme`, `fail`, `waitForTimeout`, `eslint-disable` ni `@ts-*`.
- Entre les deux boucles, aucune assertion affaiblie. Les deux assertions remplacées (`page.title()` de la page hôte, contenu `v.txt contenu`) ne pouvaient pas échouer ; leurs remplaçantes le peuvent.
- Indépendance de l'amont conservée : statut et corps communs exigés là où les deux amonts coïncident (U8-a) ; là où ils diffèrent (DV-10, E3, EN2), l'assertion stricte est conditionnée à l'amont déclaré.

### Nouveaux bloquants

Aucun.

### Décisions proposées à Paul

1. Mettre `docs/specs/attachments.md:159` en 404 `Ressource introuvable.` (U8-a).
2. Mettre `attachment-service.yaml` à jour avant les tests de T2 : E3 y est encore « ouverte », avec 400 sur `PATCH` / `DELETE` (lignes 126, 230, 257), alors que D-ATT-6 = b est décidée et que ces e2e exigent 403 avec `E2E_ATTACHMENT_T2_BACKEND=attachment`.
3. Les propositions 2 à 5 de la boucle 1 (job CI, go de T1 notification, consignation DV-10, `baseURL` par défaut sur la production) restent valables.
