# Revue front — lot 1 production (inscription sur invitation, mot de passe perdu)

Branche `feat/prod-inscription-front`, `eb037b5..88e1cdd` (tests `08d5712`, code `88e1cdd`).

## 1. Verdict : ACCEPTÉ

Aucun bloquant. Les mineurs n'empêchent pas la fusion du front ; voir les conditions de la section 6.

## 2. Contrôles (rejoués, Node 24.23.0)

| Contrôle | Résultat |
|---|---|
| `npm run test:ci`, passe 1 | 26 fichiers, 441 tests verts |
| `npm run test:ci`, passe 2 | 26 fichiers, 441 tests verts |
| `npx ng lint` | 0 erreur, 761 avertissements ; 761 aussi à `eb037b5`, même compte par fichier touché |
| `npx prettier --check .` | conforme |
| `tsc` (app, spec, e2e) | 0 erreur |
| `npm run build` | réussi, initial 441,49 ko, aucun dépassement de budget |
| `npm audit --omit=dev` | 0 vulnérabilité |
| `registration-invitation.spec.ts` | 6/6, pile factice sur 127.0.0.1:4317 (port vérifié libre, serveur arrêté ensuite) |
| `registration-public.spec.ts` | non exécuté : demande une pile réelle en mode `public` |

## 3. Bloquants

Aucun.

## 4. Mineurs

1. **Lien collé pendant un envoi** (`register.component.ts:204-231`). Envoyer avec le lien A, coller le lien B avant la réponse : le refus de A s'affiche sous le formulaire de B (e-mail B, focus au mot de passe). Si A réussit, on part sur `/boards` avec le compte A. Attendu : ignorer ou annuler la réponse de l'ancien envoi.
2. **Même course sur `/reset-password`** (`reset-password.component.ts:101-131`). Envoi avec `#token=t1`, fragment remplacé par `#token=t2` : « EXPIRE-1 » (refus de t1) s'affiche pour t2.
3. **Connecté et mot de passe changé** (`reset-password.component.ts:128`, `app.routes.ts:14-18`). Session ouverte, 204 : `navigateByUrl('/login')` est redirigé par `guestGuard` vers `/boards` (vérifié au navigateur : toast visible, session conservée). La spec dit « `/login` ». À faire trancher ou à documenter ; aucun test ne couvre ce cas (seul le 400 est testé connecté).
4. **Fragment mal encodé** (`#invite=%E0%A4%A`, `#invite=abc%`). Le routeur abandonne (`NG04018`) et affiche l'accueil, sans formulaire ni message. Un jeton base64url ne contient pas de `%` : cas théorique.
5. **Contraste, styles déjà présents** (`auth.scss:72`, `auth.scss:84`). Liens `.switch a` : 4,17 en clair, 4,35 en sombre ; `.error` : 3,10 en clair. Seuil 4,5. Ces styles portent maintenant aussi les nouveaux liens et les nouveaux messages. Les autres nouveaux textes sont entre 7,08 et 17,85.
6. **Annonces** : le `role="status"` du chargement (`register.component.ts:123`) est inséré avec son texte, ce que certains lecteurs d'écran n'annoncent pas. Celui de l'encart (`board-settings.component.html:52`) englobe bouton et champ : « Lien copié. » peut faire relire tout l'encart.
7. **Non testé** (comportements vérifiés au navigateur, sauf la garde de copie, lue seulement) : réponse de configuration arrivant après les 5 s (le formulaire et la saisie restent) ; garde de copie périmée (`board-settings.component.ts:343-345`) ; 204 en étant connecté.
8. **Vecteur de test commun** : la spec demande un vecteur dans `docs/contracts/fixtures/` « vérifié par les trois ». Il n'y en a pas dans cette branche ; le front utilise ses propres jetons factices (`e2e/support/invite-token.ts`). À aligner quand BackAli le livre.
9. **Signature des commits** : les deux commits portent `Claude Sonnet 5.6`, l'ordre demandait `Claude Opus 5.6`.

Hors périmètre, déjà là avant : à 375 px, l'icône du logo ne se voit pas sur fond clair et le paragraphe d'accroche de l'accueil est coupé à droite.

## 5. Intégrité des tests

- `git diff 08d5712..HEAD -- 'frontend/**/*.spec.ts' 'frontend/e2e/**'` : vide.
- Aucun `skip`, `only`, `xit`, `todo`, `eslint-disable`, `ts-ignore` ni exclusion de couverture ajouté.
- `login.component.spec.ts` et `register.component.spec.ts` : seul ajout, la réponse à `/api/auth/config` (mode `public`). Aucune assertion retirée.
- Pas d'assertion à vide relevée : les contrôles d'absence du jeton sont précédés de la preuve qu'il a été lu (e-mail prérempli ou corps envoyé).

## 6. Contrôles manuels et conditions

- **Jeton** (Chromium, pile simulée) : aucune trace dans l'adresse, `history.state`, arrière/avant, `localStorage`, `sessionStorage`, cookies, console ni toasts, visiteur anonyme ou connecté, avec deux liens successifs. Après retour ou rechargement, le jeton est oublié (attendu). Aucun appel d'inscription en étant connecté.
- **Courses** : configuration à 8 s (formulaire vers 5 s, réponse tardive sans effet) ; double « Entrée » sur « Inviter » (une seule requête) ; l'encart survit au changement d'onglet, disparaît dès la nouvelle invitation et au changement de tableau.
- **Contrat** : seuls `GET /api/auth/config`, `POST /api/auth/register`, `POST /api/auth/password-reset` et l'invitation existante sont appelés. Aucun `innerHTML` ni `bypassSecurityTrust*` ajouté.
- **Accessibilité et mobile** : libellés et aide reliée corrects, focus rendu au mot de passe après refus, champ de copie focalisé et sélectionné, pas de défilement horizontal à 375 px. Captures regardées : les quatre écrans et l'encart, clair et sombre.
- **Avant une CI verte** : `registration-public.spec.ts` et les e2e existants qui inscrivent des comptes supposent une pile qui répond à `/api/auth/config` en mode `public` (le défaut de la spec est `invitation`). Aucun réglage `TASKORA_REGISTRATION` n'est présent dans ce worktree : à fournir par le backend et DevOps.
