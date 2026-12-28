# Plan attachment-service : bascule de T3 (aperçus PDF) et retour arrière

Auteur : Manuel (DevOps), 24/12/2026. Statut : **plan, rien n'est lancé**. Références : [ordre de travail T3](../specs/phase-4-attachment-workorder-t3.md), [demande CI](../ci/requests/attachment-t3.md), [plan T2](plan-deploiement-attachment-T2.md), D-SURV-ESSAI dans [decisions.md](../specs/decisions.md).

## 0. Ordre imposé

DC → T1 → T2 basculée, essayée et conforme → **T3** → T4. Retour arrière dans l'ordre inverse : **T3 ne revient que si T4 est sur `api:80`** ; T2 ne revient que si T3 est revenue.

## 1. Ce que la tranche bascule

Une seule clé, `ATTACHMENT_T3_UPSTREAM`, emplacement `^/api/attachments/{id}/preview$` de `web` : `GET` et `HEAD` de l'aperçu PDF d'un document bureautique (27 extensions), converti par Gotenberg (`converter`, réseau interne) au premier appel. Aucune reconstruction ni recréation. L'aperçu d'une image ou d'un PDF n'est pas concerné (servi par `/uploads/**`, T1).

## 2. Effets sur les données

- **`taskora.attachment.preview_key`** : posée au premier aperçu, et elle seule (mise à jour conditionnelle : la première clé gagne). Aucune activité, aucun événement.
- **Stockage** : un objet `AAAA/MM/<32 hex>/apercu.pdf` par document converti, mêmes options que Symfony.
- **Comportements qui changent** (acceptés) : conversion en échec → 502 avec « La conversion du document a échoué. Téléchargez-le pour l’ouvrir. » (DV-23) ; original absent → 404 (DV-24) ; deux conversions simultanées au plus, puis 503 après 120 s (DV-26) ; PDF de plus de 100 Mio → 502 (DV-27).
- Aucune migration, aucun droit à ajouter.

## 3. Retour arrière, et ce qui reste après

```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T3_UPSTREAM=api:80
```
puis `.env` racine (vous seul) : `ATTACHMENT_T3_UPSTREAM=api:80`. Une conversion en cours finit sur l'ancien amont.

Restent après un retour : les `preview_key` posées et leurs PDF, que Symfony renvoie, diffuse et supprime tels quels (SC-ATTACH-059). Rien à convertir.

**Si `converter` est en panne** : les aperçus non encore convertis échouent des deux côtés ; revenir en arrière n'y change rien. Relancer `converter`.

**Document corrompu** : un 502 d'aperçu (DV-23) ne provoque pas de retour. Les contrôles et les portes le signalent (« à signaler ») sans rougir, si T3 est routée, si `converter` répond à `/health` et si un aperçu réussit après le dernier 502 (sinon, en ouvrir un sur un document sain puis relancer). Sinon : rouge.

## 4. Bascule

```
DRY=1 bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/go-attachment-t3.sh
bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/go-attachment-t3.sh
```

## 5. Essai réel (environ 3 min)

Un document Word ou PowerPoint **neuf** (jamais prévisualisé ; un tableur s'ouvre en tableau sans passer par la conversion), une image et un PDF, sur une carte de recette :

1. **Envoi** : joignez le document.
2. **Aperçu du document** : ouvrez-le ; le PDF converti s'affiche. Fermez et rouvrez.
3. **Aperçus** : ouvrez une image, puis un PDF.
4. **Suppression** : supprimez le document.

Puis `bash /Users/macos/Sites/wt-attach-t24/docs/ops/scripts/check-attachment-t3.sh essai`. Il exige depuis la bascule : un envoi, un aperçu de document réussi et l'affichage du PDF converti, l'affichage d'une image et d'un PDF, une suppression. S'il manque un geste : `ESSAI INCOMPLET` (code 2). La couverture n'est pas touchée par T3 et n'est pas rejouée.

## 6. Besoins du déploiement commun (DC)

| Sujet | Besoin pour T3 |
|---|---|
| Secrets et variables | aucun de plus que [T2 §6](plan-deploiement-attachment-T2.md) ; `GOTENBERG_URL` est fixée dans compose |
| `attachment` | réseaux `backend` et `converter` (compose) |
| `converter` | en service, non recréé ; aucun port publié |
| `web` | emplacement T3 déjà présent |
| `api`, `board`, 8088 | rien |

**Sondes sans effet** après DC, depuis un conteneur de la pile :

| Requête sur `http://attachment:8080` | Attendu |
|---|---|
| `GET /api/attachments/2147483647/preview` sans jeton | 401 |
| `POST` sur le même chemin | 405 |

La joignabilité de `converter` depuis `attachment` n'a pas de sonde sans effet propre : `go-attachment-t3.sh` l'ouvre en TCP depuis le conteneur, sans rien envoyer.

## 7. Répétition

[rehearsal-attachment-t24.sh](scripts/rehearsal-attachment-t24.sh), en CI (`rehearsal-attachment-t24.yml`), pilotes S3 émulé et local : T1 à T4 enchaînées avec ces scripts, pannes, retours dans l'ordre inverse.
