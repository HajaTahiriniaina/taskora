# Retrait de Symfony, geste 6 : commandes à coller

Dernière étape du retrait. Deux services de Taskora, `identity` (les comptes et la connexion) puis `board` (les
tableaux et les cartes), sont remplacés par une version qui ne connaît plus l'ancien serveur. Aucune donnée n'est
modifiée ni effacée.

## À lire avant de commencer

- Les **gestes 1 à 5 doivent être terminés** (page `commandes-retrait-symfony.md`). Le script le vérifie.
- Coller **une ligne à la fois** dans le Terminal, et attendre la fin avant la suivante.
- Ne passer à la suite qu'après la ligne « attendu » **et** l'essai à l'écran.
- Choisir un moment calme : chaque service s'arrête environ une minute. Pendant `identity`, la connexion ne répond
  pas ; pendant `board`, les tableaux ne répondent pas. Prévenir les personnes connectées.
- **Rien entre les deux services** : ne pas lancer `docker compose up`, ne jamais ajouter `--remove-orphans`, ne pas
  redémarrer le Mac ni Docker, ne rien changer dans le dossier TrelloScoplan ni dans son fichier `.env`.
- Si quelque chose échoue, le script revient seul en arrière et écrit `RETOUR CONFIRME`.
- Si le script écrit `ARRET`, `ROUGE` ou `RETOUR NON CONFIRME` : ne rien lancer d'autre, copier tout ce qui est
  affiché et le transmettre. Attendre la réponse avant de relancer quoi que ce soit, même si le script propose une
  commande.
- Le journal de chaque commande est gardé dans le dossier `taskora-backups/retrait-symfony` de votre dossier
  personnel, avec la sauvegarde.

**Attendre 24 h après un redémarrage** du Mac ou de Docker. Si vous avez redémarré vous-même, exprès, déclarez
l'heure avant la commande, dans la même fenêtre : `export REDEMARRAGE_VOULU="2026-12-30 09:15"` (votre date et votre
heure, à 30 minutes près).

## Préparation

Remplacer le mot `COMMIT` par les 40 caractères qu'on vous donne (la version à installer).

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach COMMIT
```

```bash
git -C /Users/macos/Sites/TrelloScoplan fetch origin
```

Vérification seule, sans rien construire ni changer :

```bash
DRY=1 bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh preparer COMMIT
```

Attendu : `DRY : portes vertes`. Puis la préparation (la nouvelle version est construite à côté) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh preparer COMMIT
```

Attendu : `PREPARE : images de … prêtes. Production inchangée.`

## Le jour du geste

Indiquer l'adresse du compte de recette, le même qu'aux gestes 1 à 5 (remplacer `adresse-du-compte-de-recette`).
Dans une nouvelle fenêtre, la coller à nouveau.

```bash
export RECETTE_EMAIL=adresse-du-compte-de-recette
```

### Sauvegarde

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh sauvegarde
```

Attendu : `restauration prouvée : …` puis `SAUVEGARDE FAITE`. Rien n'a changé.

### Premier service : identity

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh identity
```

Attendu : `jeton d'avant le geste : accepté`, `coupure mesurée de identity : …`, `IDENTITY FAIT`. À l'écran :
recharger la page (vous devez rester connecté), se déconnecter, se reconnecter.

### Second service : board

Le même jour, juste après.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh board
```

Attendu : `verify=check de board : vert`, `coupure mesurée de board : …`, `GESTE 6 FAIT`. À l'écran : ouvrir un
tableau ; créer une carte ; commenter avec un fichier ; voir la notification arriver ; chercher dans les archives ;
mettre une carte à la corbeille puis la restaurer.

## Revenir en arrière

Toujours `board` d'abord, puis `identity`. Chaque retour remet l'ancienne version et ses réglages, avec la même
coupure d'environ une minute.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh retour board
```

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-retrait-6.sh retour identity
```

**Après un retour de `board`, demandé ou automatique, `docker compose up` reste interdit** : il arrêterait les
tableaux. L'interdiction ne tombe que lorsque `board` est refait (`GESTE 6 FAIT`), ou `identity` revenu lui aussi. Si
la reprise doit attendre plus d'une journée, revenir aussi d'`identity`.

## Après un arrêt brutal

Terminal fermé, Mac éteint : relancer la même commande. Le script remet d'abord en état le service coupé
(`RETOUR CONFIRME`), puis recommence si tous ses contrôles sont verts. S'il écrit ensuite `ARRET`, le service est dans
son état d'avant et n'a pas été refait : transmettre. Si le Mac a redémarré, voir la règle des 24 h en haut de la page.

## Ensuite, si vous le voulez (vos actions)

À la fin, le script nomme les lignes du fichier `.env` devenues inutiles : `SYMFONY_INTERNAL_URL`,
`INTERNAL_API_SECRET`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `APP_SECRET`, `API_BIND` et `API_PORT`. Certaines peuvent
être absentes : c'est normal. Elles sont sans effet. **Ne les retirer que lorsque vous êtes sûr de ne plus revenir en
arrière** : sans elles, l'ancienne version ne démarre plus. Ne toucher à aucune autre ligne.
