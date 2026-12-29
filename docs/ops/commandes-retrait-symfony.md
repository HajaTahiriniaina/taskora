# Retrait de Symfony : commandes à coller (gestes 1 à 5)

Spécification : `docs/specs/phase-8-retrait-symfony.md` §5. Une commande par geste, une ligne par bloc. Ne passer
au geste suivant qu'après la ligne attendue **et** l'essai à l'écran. En cas de rouge pendant un geste, le script
revient seul à l'état d'avant ce geste et écrit `RETOUR CONFIRME`. Le geste 6 (identity et board sans variables
Symfony) est un autre lot : **ne rien nettoyer dans le `.env` avant sa fin**.

Aucune donnée n'est modifiée et aucun volume supprimé. Le journal de chaque commande est dans
`~/taskora-backups/retrait-symfony/`, avec la sauvegarde (hors dépôt, mode 600).

## Avant le jour du go

`COMMIT` ci-dessous : le commit de `origin/main` qui porte le retrait, répété par `rehearsal-retrait.yml`.
Remplacer le mot `COMMIT` par ses 40 caractères avant de coller.

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach COMMIT
```

```bash
git -C /Users/macos/Sites/TrelloScoplan fetch origin
```

Construction des images à part (rien ne change en production) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh preparer COMMIT
```

Attendu : `PREPARE : images de … prêtes. Production inchangée.`

Le geste 2 se connecte avec le compte de recette (mot de passe dans le trousseau, voir `scripts/recette.sh`) :
coller la ligne suivante en remplaçant l'adresse.

```bash
export RECETTE_EMAIL=adresse-du-compte-de-recette
```

## Geste 1 : sauvegarde

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh sauvegarde
```

Attendu : `restauration prouvée : …` puis `GESTE 1 FAIT`. Retour : sans objet, rien n'a changé.

Si une ligne `A CHANGER PAR VOUS dans le .env racine` s'affiche, retirer les clés nommées du `.env` avant de
continuer (le script ne lit ni n'affiche aucune valeur), puis noter lesquelles.

## Geste 2 : gateway

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh gateway
```

Attendu : `route inconnue : 404 exact` puis `GESTE 2 FAIT`. À l'écran : se connecter, ouvrir un tableau, créer
une carte. Retour :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour gateway
```

## Geste 3 : web

Coupure de quelques secondes. **Personne ne doit importer ni téléverser pendant ce geste.**

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh web
```

Attendu : `fichier d'amonts identique à l'octet près`, `coupure mesurée : …`, `GESTE 3 FAIT`. À l'écran :
recharger la page (Cmd+Maj+R), ouvrir une carte et son aperçu. Retour :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour web
```

## Geste 4 : arrêt d'api

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh arret-api
```

Attendu : `api : aucune requête d'un autre conteneur …` puis `GESTE 4 FAIT`. Recette complète à l'écran :
connexion ; créer une carte ; commenter avec un fichier ; ouvrir l'aperçu d'un document ; voir la notification
arriver ; importer un export Trello ; mettre une carte à la corbeille puis la restaurer. Retour :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour arret-api
```

## Geste 5 : suppression du conteneur d'api

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh supprime-api
```

Attendu : `aucune recréation`, `volumes identiques`, `GESTE 5 FAIT`. L'image d'api est gardée. Retour (recrée le
conteneur et le laisse arrêté ; `retour arret-api` le relance ensuite) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour supprime-api
```

## Après un arrêt brutal

Relancer la même commande : le geste coupé est d'abord annulé, puis rejoué. Les retours se font dans l'ordre
inverse des gestes (5, puis 3, puis 2).

## Après le geste 6 seulement, et si vous le voulez (vos actions)

Supprimer l'image d'api, `backend/.env`, révoquer la clé AWS propre à api, et retirer du `.env` racine les
lignes devenues sans effet : `APP_SECRET`, `API_BIND`, `API_PORT`. Aucune de ces suppressions n'est réversible.
