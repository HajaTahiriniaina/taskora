# Mise à jour de web seul : commandes à coller

Premier usage : le correctif du front (PR #120), message de refus d'import affiché dans la fenêtre. Commit à mettre en service : `f0876a20f2c95a9ba233b6c86b69a7e912492f83`. Production déployée au commit `16946a84b529a5e5fc88320e845e84dbbf310c60`.

- **Pas avant** l'import T2 basculé et conforme (`check-import-t2.sh essai` : `CONTROLE essai : CONFORME`) et sa ligne `CONFORME import-T2 T0=…` fusionnée dans [conformite-tranches.md](conformite-tranches.md). Le script le vérifie et refuse sinon.
- Lancer `check-import-t2.sh essai` et faire enregistrer son résultat **AVANT** la mise à jour de web (ligne ci-dessus, fusionnée) : la recréation de web efface le journal que ce contrôle lit, il ne pourrait plus être rejoué sur la même période.
- Une application **Terminal**, une seule fenêtre. Un bloc = une commande, à coller seule, en lisant le résultat avant la suivante.
- Personne ne doit importer ni téléverser pendant la mise à jour.
- Au premier rouge, on s'arrête. Avant la recréation, un refus ne change rien ; après, le retour est automatique.

## Ce qui se passe

- L'image est construite à part (réseau requis ; quelques minutes au plus, non mesuré sur le Mac), sans toucher au conteneur.
- Durée d'ensemble en répétition : 23 s (couches de construction en cache, 8 s d'observation au lieu de 30) ; estimation sur le Mac : 2 à 5 minutes, non mesurée.
- Seul `web` est recréé. Le [compte rendu de répétition](../reviews/2026-12-29-repetition-maj-web.md) vaut pour ce front et pour les scripts `go-maj-web.sh`, `session.sh` et `precontrole.sh` tels quels : un octet de différence et le script refuse. **Coupure de tout le site** (pages et `/api/`) le temps que nginx redémarre : mesurée et affichée par le script (0,3 à 0,5 s en répétition sur la CI ; compter quelques secondes au plus sur le Mac, non mesuré). Recharger la page si elle affiche une erreur.
- Le checkout de production est ensuite **avancé au nouveau commit** : un `docker compose build` y reconstruit le front en service, et `go-import-t2.sh` ne voit pas une image d'un autre code que le checkout. Seuls `frontend/` et la documentation changent ; le script le vérifie.
- Limite : après la mise à jour, une reprise de l'import T2 par `go-import-t2.sh` demandera que sa répétition soit rejouée sur ce commit.

## 1. Dossier des scripts

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach origin/main
```

```bash
git -C /Users/macos/Sites/TrelloScoplan fetch origin
```

## 2. Portes seules

Rien n'est construit ni modifié.

```bash
DRY=1 bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-maj-web.sh f0876a20f2c95a9ba233b6c86b69a7e912492f83
```

À voir : `PRE-CONTROLE VERT`, `import T2 : conforme`, `répétition : réussie sur …`, `DRY : portes vertes`.

Après un redémarrage **voulu** du Mac ou de Docker depuis moins de 24 h, déclarer son heure dans la même fenêtre, comme pour les autres go : `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"`.

## 3. Mise à jour

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-maj-web.sh f0876a20f2c95a9ba233b6c86b69a7e912492f83
```

À voir : `coupure mesurée : …`, puis `WEB MIS A JOUR`. Si le terminal a été fermé ou le script tué, relancer la même commande : il revient d'abord à l'image d'avant, puis reprend. La sortie est aussi gardée dans `taskora-backups/maj-web`.

La recréation efface le journal de web : le script le sauvegarde d'abord dans ce même dossier (`web-avant-….log`, lisible par vous seul) et s'arrête s'il ne peut pas l'écrire. Avant un retour, il le sauvegarde aussi (`web-retour-….log`), sans bloquer le retour. Le chemin est affiché.

## 4. Essai à l'écran (1 minute)

Créer le fichier d'essai (il contient `{}`) :

```bash
printf %s '{}' | tee "$HOME/Downloads/essai-refus.json"
```

1. Recharger la page (Cmd+Maj+R).
2. Accueil, « Importer depuis Trello ».
3. Décocher « Copier les pièces jointes dans Taskora », choisir `essai-refus.json` (dossier Téléchargements), « Importer ».
4. Le message « Ce fichier n'est pas un export JSON de tableau Trello. » doit **rester affiché dans la fenêtre**, même après la disparition de la notification.
5. Fermer la fenêtre. Aucun tableau n'est créé.

```bash
rm "$HOME/Downloads/essai-refus.json"
```

## 5. Retour

**Personne ne doit importer ni téléverser pendant le retour** : il recrée web et couperait l'envoi.

Remet l'image et le checkout d'avant, puis le confirme (`RETOUR CONFIRME`). Il refuse sans rien toucher (`RETOUR REFUSE`) si git est illisible ou si le checkout n'est ni au commit mis à jour ni à celui d'avant. `RIEN NE PROUVE QUE WEB SERT` : ouvrir le site et vérifier tout de suite.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-maj-web.sh retour
```

À défaut du script (dans cet ordre). Si le script a affiché une ligne `à défaut : …`, coller plutôt celle-là : elle nomme aussi les fichiers compose.

```bash
git -C /Users/macos/Sites/TrelloScoplan checkout --detach 16946a84b529a5e5fc88320e845e84dbbf310c60
```

```bash
cd /Users/macos/Sites/TrelloScoplan && docker tag taskora-web:retour-maj-f0876a20f2c9 taskora-web:latest && docker compose up -d --no-deps --no-build web
```
