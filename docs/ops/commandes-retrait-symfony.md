# Retrait de Symfony : commandes à coller (gestes 1 à 5)

Cette page sert à retirer l'ancien serveur de Taskora (Symfony, appelé `api`), que les nouveaux services
remplacent. Cinq étapes, appelées « gestes », une commande chacune. Aucune donnée n'est modifiée ni effacée.

## À lire avant de commencer

- Coller **une ligne à la fois** dans le Terminal, et attendre la fin avant la suivante.
- Ne passer au geste suivant qu'après la ligne « attendu » **et** l'essai à l'écran.
- **Rien entre les gestes** : ne pas lancer `docker compose up`, ne jamais ajouter `--remove-orphans`, ne pas
  redémarrer le Mac ni Docker, ne rien changer dans le dossier TrelloScoplan ni dans son fichier `.env`.
- Si quelque chose échoue pendant un geste, le script revient seul en arrière et écrit `RETOUR CONFIRME`.
- Si le script écrit `ARRET`, `ROUGE` ou `RETOUR NON CONFIRME` : ne rien lancer d'autre, copier tout ce qui est
  affiché et le transmettre.
- Le journal de chaque commande est gardé dans le dossier `taskora-backups/retrait-symfony` de votre dossier
  personnel, avec la sauvegarde.

**Attendre 24 h après un redémarrage.** Le script refuse de commencer si le Mac ou Docker a redémarré depuis
moins de 24 h. Si vous avez redémarré vous-même, exprès, inutile d'attendre : avant la commande, dans la même
fenêtre, déclarez l'heure du redémarrage sous la forme `export REDEMARRAGE_VOULU="2026-12-30 09:15"` (votre date
et votre heure, à 30 minutes près ; deux heures possibles, séparées par une virgule).

## Une seule fois : le compte de recette

Le **compte de recette** est un compte Taskora ordinaire réservé aux essais. Au geste 2, le script s'en sert
pour se connecter et vérifier que le nouveau serveur répond correctement. Il doit déjà être inscrit dans Taskora.

Son mot de passe se range dans le trousseau du Mac (le coffre à mots de passe). Coller la ligne suivante en
remplaçant ADRESSE par l'adresse du compte. La commande demande alors le mot de passe **sans l'afficher**, puis
une seconde fois.

```bash
security add-generic-password -s taskora-recette -a ADRESSE -w
```

Si la réponse est « already exists », le mot de passe est déjà rangé : c'est normal, continuer.

## Avant le jour du go

Dans les lignes ci-dessous, remplacer le mot `COMMIT` par les 40 caractères qu'on vous donne (la version à
installer).

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach COMMIT
```

```bash
git -C /Users/macos/Sites/TrelloScoplan fetch origin
```

Vérification seule, sans rien construire ni changer. Elle affiche la version actuellement installée.

```bash
DRY=1 bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh preparer COMMIT
```

Attendu : `DRY : portes vertes`. Puis la préparation (la nouvelle version est construite à côté, rien ne change
en production) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh preparer COMMIT
```

Attendu : `PREPARE : images de … prêtes. Production inchangée.`

Si une ligne `AVERTISSEMENT : le geste 4 refusera` s'affiche, ne pas commencer : transmettre la sortie.

## Le jour du go

Avant le premier geste, dans la fenêtre qui servira à tous les gestes, indiquer l'adresse du compte de recette
(remplacer `adresse-du-compte-de-recette`). Dans une nouvelle fenêtre, la coller à nouveau.

```bash
export RECETTE_EMAIL=adresse-du-compte-de-recette
```

## Geste 1 : sauvegarde

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh sauvegarde
```

Attendu : `restauration prouvée : …` puis `GESTE 1 FAIT`. Rien n'a changé : pas de retour.

## Geste 2 : nouvelle porte d'entrée (gateway)

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh gateway
```

Attendu : `route inconnue : 404 exact` puis `GESTE 2 FAIT`. À l'écran : se connecter, ouvrir un tableau, créer
une carte.

Une ligne `A CHANGER PAR VOUS dans le .env racine` peut apparaître, suivie de noms de réglages. Ces réglages
désignent encore l'ancien serveur, mais ils sont sans effet pendant les gestes. Noter les noms et **ne les retirer
qu'après le geste 5**. Aucune autre ligne du `.env` ne se touche avant le geste 6 (un lot à part).

Retour :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour gateway
```

## Geste 3 : serveur des pages (web)

Coupure de quelques secondes. **Personne ne doit importer ni envoyer de fichier pendant ce geste.**

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh web
```

Attendu : `fichier d'amonts identique à l'octet près`, `coupure mesurée : …`, `GESTE 3 FAIT`. À l'écran :
recharger la page (Cmd+Maj+R), ouvrir une carte et l'aperçu d'un document. Retour :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour web
```

## Geste 4 : arrêt de l'ancien serveur

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh arret-api
```

Attendu : `api : aucune requête d'un autre conteneur …` puis `GESTE 4 FAIT`. Essai complet à l'écran :
connexion ; créer une carte ; commenter avec un fichier ; ouvrir l'aperçu d'un document ; voir la notification
arriver ; importer un export Trello ; mettre une carte à la corbeille puis la restaurer. Retour :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour arret-api
```

## Geste 5 : suppression de l'ancien serveur

Avant de supprimer quoi que ce soit, le script vérifie qu'il saura recréer l'ancien serveur.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh supprime-api
```

Attendu : `retour du geste 5 : possible`, puis `aucune recréation` ou `aucune nouvelle recréation`,
`volumes identiques`, `GESTE 5 FAIT`.

Une ligne `déjà différents avant le geste, non touchés : …` peut apparaître, suivie de noms de conteneurs (par
exemple `database` et `converter`). Leurs réglages avaient changé avant le retrait : le script ne les touche pas
et continue. Un futur `docker compose up -d` les recréerait ; les données restent sur leur volume.

Si le geste 5 a déjà échoué avec `un « up -d » recréerait` puis `RETOUR CONFIRME` : ne pas relancer `preparer`.
Installer la version des scripts qu'on vous donne (les deux premières lignes de « Avant le jour du go »), puis
relancer la seule commande du geste 5.

Retour (il
recrée l'ancien serveur et le laisse arrêté ; le retour du geste 4 le relance ensuite) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait.sh retour supprime-api
```

## Revenir en arrière

Toujours en partant du dernier geste fait, dans l'ordre 5, 4, 3, 2. Exemple : après le geste 4, coller le retour
du geste 4, puis celui du geste 3, puis celui du geste 2.

## Après un arrêt brutal

Terminal fermé, Mac éteint : relancer la même commande. Le script annule d'abord le geste coupé, puis le
rejoue. Si le Mac a redémarré, voir la règle des 24 h en haut de la page.

## Après le geste 6 seulement, et si vous le voulez (vos actions)

Supprimer l'image d'api, `backend/.env`, révoquer la clé AWS propre à api, et retirer du `.env` racine les
lignes devenues sans effet : `APP_SECRET`, `API_BIND`, `API_PORT`. Aucune de ces suppressions n'est réversible.
