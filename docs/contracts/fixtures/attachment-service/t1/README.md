# Références exactes de la tranche T1 (contrat `attachment-service.yaml`)

Relevées par BackAli le 09/12/2026, miroir exploratoire sur la pile jetable `taskora-att-t1-mirror` (image `api` de `main`, sources Symfony identiques au dépôt par sha256, Symfony 8.1.12, FrankenPHP 1.14.0). Aucune donnée réelle ; les URL sont celles de la pile jetable.

| Fichier | Octets | sha256 (16 premiers) | Réponse |
|---|---|---|---|
| `error-404.html` | 993 | `25d3409669519dee` | page d'erreur HTML de Symfony, 404 (`/uploads` : clé hors motif, méthode refusée, fichier local absent) |
| `error-400.html` | 997 | `970cf9a798715ece` | 400 (`?download=` invalide) |
| `error-500.html` | 1017 | `8fb39446777baac5` | 500 (nom avec `/` ou `\`, erreur imprévue) |
| `redirect.html.tmpl` | — | — | corps de `RedirectResponse` ; `{url}` = URL de `Location` passée par `htmlspecialchars(…, ENT_QUOTES, 'UTF-8')` (`&` → `&amp;`, `'` → `&#039;`, `"` → `&quot;`, `<` → `&lt;`, `>` → `&gt;`) |
| `redirect-301-exemple.html` | 562 | `2027c5cdab935f9f` | exemple de 301 public (`https://cdn.exemple.test/pfx/…/photo.png`) |

Aucun saut de ligne final dans ces fichiers. Ils sont **copiés** (jamais modifiés) par BackTesteur dans `services/attachment-service/src/test/resources/t1/` ; le test vérifie que la copie est identique à ce dossier.
