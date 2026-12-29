# Après le déploiement commun : commandes à coller

Chaîne : notification T3, attachment T1, T2, T3, T4, puis import T1, puis import T2 (§8, après le reste). La gateway n'est pas couverte ici.

- Une application **Terminal**, une seule fenêtre du début à la fin. Un bloc = une commande, à coller seule.
- Au premier rouge, on s'arrête. Un go rouge avant bascule ne change rien. Un rouge après bascule revient seul en arrière. Ne pas enchaîner la tranche suivante.
- Pas d'attente fixe entre deux tranches (D-SURV-ESSAI) : contrôle à chaud, essai, contrôle complet `CONFORME`, puis la suivante.
- Après chaque bascule, le `.env` racine (`/Users/macos/Sites/TrelloScoplan/.env`, vous seul, dans un éditeur) reçoit la ligne indiquée. Si la clé existe déjà, on modifie la ligne au lieu d'en ajouter une.
- Code des contrôles : 0 conforme ; 2 essai incomplet (finir les gestes, relancer le même bloc) ; 1 non conforme (la commande de retour s'affiche).
- L'essai peut être fait par un agent dans le navigateur. Il doit passer par le navigateur : les requêtes `curl` ne comptent pas.

## 0. A préparer avant la séance

| Quoi | Détail |
|---|---|
| Deux comptes | A et B, dans deux fenêtres ou deux navigateurs. B autorise les notifications de son navigateur |
| Deux tableaux de recette | « Recette » : A et B membres. « Recette privée » : A seul, B n'en est pas membre |
| Fichiers, sans donnée sensible | une image PNG ou JPG d'au moins 1000 pixels de large ; un PDF ; un `.docx` qui s'ouvre normalement ; un `.txt` ou `.csv` |
| Import | un petit export JSON d'un tableau Trello ; un fichier `refus.json` qui contient seulement `{}` |
| Notification T2 | basculée et essayée (le go la vérifie) |
| Docker | 10 Gio alloués |

Les mesures d'attachment T1 lisent la base sans rien écrire. Elles peuvent être jouées la veille, pour découvrir un `VERDICT_T1=ROUGE` (décision de Paul nécessaire) avant le jour de la bascule. Le go d'attachment T1 refuse des mesures de plus de 24 h.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/mesures-attachment-t1.sh
```

A voir : `VERDICT_T1=OK`.

L'import T1 refuse un checkout de production qui porte des fichiers non suivis dans le code. Cette commande ne doit rien afficher.

```bash
git -C /Users/macos/Sites/TrelloScoplan status --porcelain -- services frontend backend docker-compose.yml
```

## 1. Juste après le déploiement commun

1. Faire la ligne `COMPOSE_FILE` du `.env` demandée à la fin de `dc-deployer.sh`. Sans elle, les go refusent ou recréent sans les surcouches.
2. Si la fenêtre de Terminal portait un `COMPOSE_FILE` exporté, il passe devant le `.env` :

```bash
unset COMPOSE_FILE
```

3. Redémarrage de Docker ou du Mac dans les dernières 24 h : chaque go passe par le pré-contrôle, qui refuse sans déclaration. Taper dans la même fenêtre `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"` (heure réelle du Mac ; deux heures au plus, séparées par une virgule). La valeur sert à tous les go de la fenêtre ; `unset REDEMARRAGE_VOULU` à la fin.
4. Mettre le dossier des scripts à jour. **Obligatoire avant l'import T1** : `go-import-t1.sh` a été corrigé après le gel, et l'ancienne version peut rester rouge une heure après le déploiement commun. Les images déployées ne changent pas.

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach origin/main
```

5. Laisser passer 3 minutes après la fin du DC : les go d'attachment et d'import ignorent les 180 premières secondes d'un service recréé et s'arrêtent avec « relancer après … » s'ils sont lancés trop tôt.

## 2. Notification T3 (création et envoi)

**Geste exigé avant le go** : sur « Recette », A commente une carte assignée à B, et B voit la notification. Le go exige un tel appel depuis la fin du DC, et dans la dernière heure.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-notification-t3.sh
```

A voir : les portes vertes ; la question « Avez-vous vu vous-même « CONTROLE essai : CONFORME » pour T2 ? » (le DC a recréé `web`, son journal ne remonte plus jusqu'à T2), taper `OUI` seulement si c'est vrai ; puis `T3 BASCULEE, contrôles à chaud verts`.
`.env` : `NOTIFICATION_T3_UPSTREAM=notification:8080`.

Essai :
1. B : dans « Mon profil », réactiver les notifications de ce navigateur avec « Activer les notifications » (s'il est déjà activé : « Désactiver », puis « Activer les notifications » ; l'essai de T2 a pu désactiver ou retirer l'appareil).
2. A : sur une **nouvelle** carte de « Recette », assigner B, puis commenter la carte (« Enregistrer »), puis la déplacer dans une autre liste (liste déroulante « Déplacer vers une autre liste »). Attendre 5 secondes entre deux gestes et ne pas refaire deux fois le même.
3. B : voir les trois notifications et recevoir les bannières. Attendre 30 secondes.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-notification-t3.sh essai
```

A voir : `CONTROLE essai : CONFORME`.
Retour :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80
```

## 3. Attachment T1 (diffusion et contenu des fichiers)

Avant le go : au moins une image en pièce jointe dans la base (c'est le cas en production), et les mesures de moins de 24 h (bloc du §0).

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-attachment-t1.sh
```

A voir : `storage-check : OK`, puis `T1 BASCULEE, contrôles à chaud verts`.
`.env` : `ATTACHMENT_T1_UPSTREAM=attachment:8080`.

Essai, A sur « Recette privée », dans une **fenêtre privée** (le cache masquerait les images) :
1. ouvrir une carte qui porte l'image (la joindre si besoin avec « Ajouter ») et l'afficher ;
2. joindre le `.txt` ou `.csv`, puis l'ouvrir en aperçu ;
3. le télécharger avec le bouton « Télécharger » ;
4. lancer le contrôle ci-dessous : il affiche une ligne `fetch(...)` à coller dans la console du navigateur de **B** (non membre de « Recette privée »). Réponse attendue : `404`. Puis relancer le contrôle.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-attachment-t1.sh essai
```

A voir : `CONTROLE essai : CONFORME`.
Retour (T4, puis T3, puis T2 d'abord, si elles sont basculées ; chacune avec le bloc « Retour » de sa section) :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T1_UPSTREAM=api:80
```

## 4. Attachment T2 (pièces jointes et envois)

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-attachment-t2.sh
```

A voir : le contrôle de T1 relancé et conforme, puis `T2 BASCULEE, contrôles à chaud verts`.
`.env` : `ATTACHMENT_T2_UPSTREAM=attachment:8080`.

Essai, sur une carte de recette :
1. joindre l'image, le PDF et le `.docx` (« Ajouter ») ;
2. ouvrir l'image, puis le PDF ;
3. sur l'image envoyée à l'instant, « Utiliser comme couverture », et la **laisser** en place ;
4. « Supprimer » le PDF et confirmer (garder le `.docx` et l'image).

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-attachment-t2.sh essai
```

A voir : `CONTROLE essai : CONFORME`.
Retour (T4, puis T3 d'abord, si elles sont basculées) :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T2_UPSTREAM=api:80
```

## 5. Attachment T3 (aperçus PDF)

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-attachment-t3.sh
```

A voir : `converter joignable`, puis `T3 BASCULEE, contrôles à chaud verts`.
`.env` : `ATTACHMENT_T3_UPSTREAM=attachment:8080`.

Essai. N'ouvrir en aperçu **que des documents sains** : un 502 d'aperçu fait rougir la porte de l'import T1 pendant une heure.
1. joindre un `.docx` **neuf**, jamais prévisualisé (renommer une copie), une image et le PDF ;
2. ouvrir le `.docx` : le PDF converti s'affiche ; fermer et rouvrir ;
3. ouvrir l'image, puis le PDF ;
4. « Supprimer » le `.docx`.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-attachment-t3.sh essai
```

A voir : `CONTROLE essai : CONFORME`.
Retour (T4 d'abord, si elle est basculée) :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T3_UPSTREAM=api:80
```

## 6. Attachment T4 (stockage pour board)

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-attachment-t4.sh
```

A voir : `révision de l'image : …` et `répétition T4 : jouée sur ce commit`, puis `T4 BASCULEE, contrôles à chaud verts`.
`.env` : `ATTACHMENT_T4_UPSTREAM=attachment:8080`.

Essai, sur une carte **créée pour l'essai** (elle sera détruite) :
1. publier un commentaire avec l'image d'au moins 1000 pixels collée dedans (« Enregistrer ») ;
2. sur cette image, « Utiliser comme couverture » ;
3. « Supprimer la carte » (menu « Plus d'actions »), « Mettre à la corbeille » ; puis, dans les paramètres du tableau, onglet « Corbeille », « Supprimer définitivement » ; attendre une minute.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-attachment-t4.sh essai
```

A voir : `CONTROLE essai : CONFORME`.
Retour :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set ATTACHMENT_T4_UPSTREAM=api:80
```

## 7. Import T1 (export Trello et vérification des identifiants)

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-import-t1.sh
```

A voir : `sortie ouverte`, puis `T1 D'IMPORT BASCULEE, contrôles à chaud verts`.
`.env` : `IMPORT_T1_UPSTREAM=import:8080`.

Essai, avec A, sur la page des tableaux. Le bouton « Importer depuis Trello » ouvre la fenêtre. La case « Copier les pièces jointes dans Taskora » y est **cochée par défaut**.
1. ouvrir la fenêtre, choisir le petit export, **décocher** la case, « Importer » ;
2. le tableau créé s'ouvre : le parcourir ;
3. revenir à la page des tableaux, rouvrir la fenêtre, choisir `refus.json`, **décocher à nouveau**, « Importer » : « Ce fichier n'est pas un export JSON de tableau Trello. » ;
4. dans la même fenêtre, choisir le petit export et laisser la case **cochée** (la recocher : après l'étape 3 elle reste décochée), clé = 32 fois `0`, jeton = 64 fois `0`, « Importer » : « Trello a refusé la clé ou le jeton (expiré ou révoqué ?)… », rien d'importé.

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-import-t1.sh essai
```

A voir : `CONTROLE essai : CONFORME`.
Retour :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=api:80
```

Après un retour, quelle que soit la tranche : remettre `api:80` sur la même ligne du `.env`, puis relancer le go quand la cause est corrigée.

## 8. Import T2 (transfert des fichiers Trello)

A lancer après l'import T1, et seulement si elle est conforme. Détail : [plan T2](plan-deploiement-import-T2.md).

**8.1. En premier, vous seul : Q-T2-3 (Trello redirige-t-il ses téléchargements ?).** Choisir une petite pièce jointe téléversée dans Trello, copier son adresse, coller ce bloc entier dans votre Terminal, répondre aux trois demandes :

```zsh
(
set +x
read -r "U?Adresse du fichier : "; read -rs "K?Clé Trello : "; echo; read -rs "T?Jeton Trello : "; echo
if [[ ! $U =~ '^https://(api\.)?trello\.com/1/cards/[a-f0-9]{24}/attachments/[a-f0-9]{24}/download/[A-Za-z0-9._~%-]+$' ]]; then echo "Adresse inattendue : rien n'est envoyé."
elif [[ ! $K =~ '^[a-f0-9]{32}$' || ! $T =~ '^[A-Za-z0-9]{32,}$' || ${#T} -gt 256 ]]; then echo "Clé ou jeton mal formé : rien n'est envoyé."
else
printf 'url = "%s"\nheader = "Authorization: OAuth oauth_consumer_key=\\"%s\\", oauth_token=\\"%s\\""\n' "$U" "$K" "$T" |
curl -q -sSL --proto '=https' --proto-redir '=https' --max-redirs 3 --max-time 120 -o /dev/null -D - -K - |
awk '{ sub(/\r$/, "") }
/^HTTP\// { print "statut " $2 }
tolower($1) == "location:" { u = $2; if (u ~ /^\/\//) u = "https:" u
  if (u !~ /^[A-Za-z][A-Za-z0-9+.-]*:\/\//) { print "  redirige vers : adresse relative"; next }
  sub(/^[^:]*:\/\//, "", u); sub(/[\/?#].*/, "", u); sub(/^.*@/, "", u); print "  redirige vers : " u }'
fi
)
```

A voir : `statut 200` seul, ou des redirections vers `trello.com` ou `api.trello.com` seulement, puis 200. Recommencer avec une image et un fichier ancien. **Si un autre hôte apparaît : ne pas basculer**, transmettre le nom d'hôte seul (tableau de lecture : plan T2 §2).

**8.2. Avant le go.** La ligne `CONFORME import-T1 T0=… <référence>` est dans `docs/ops/conformite-tranches.md` du dossier `wt-dc-go`. Mettre ce dossier à jour, pour avoir les scripts T2 et le compte rendu de leur répétition :

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach origin/main
```

**8.3. Portes seules, puis la bascule.**

```bash
DRY=1 TRELLO_REDIRECTION=verifiee bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-import-t2.sh
```

```bash
TRELLO_REDIRECTION=verifiee bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-import-t2.sh
```

A voir : `sortie ouverte`, puis `T2 D'IMPORT BASCULEE, contrôles à chaud verts`. Si une ligne dit qu'une image est sans étiquette de révision, son code en service n'est pas prouvé : le signaler.
`.env` : `IMPORT_T2_UPSTREAM=import:8080`.

**8.4. Essai**, avec A, un compte Trello d'essai et deux exports dont les cartes ont des fichiers téléversés. Sur la page des tableaux, « Importer depuis Trello » ; la case « Copier les pièces jointes dans Taskora » est **cochée par défaut**.
1. premier export : laisser la case cochée, saisir la clé, « Générer un jeton (lecture seule, valable 1 jour) », « Autoriser », coller le jeton, « Importer » ;
2. attendre « Toutes les pièces jointes Trello » sans recharger, puis ouvrir une carte et son fichier ;
3. revenir à la page des tableaux, second export, **décocher** la case, « Importer » ;
4. sur le tableau : ne pas lancer la copie (si elle tourne, « Pause » d'abord), « Laisser sur Trello », puis, dans « Laisser les fichiers sur Trello ? », confirmer « Laisser sur Trello » ;
5. s'il y a un échec affiché, « Réessayer ».

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-import-t2.sh essai
```

A voir : `CONTROLE essai : CONFORME`. Révoquer ensuite le jeton dans Trello.
Retour :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=api:80
```

Pendant 2 minutes après le retour : ne pas relancer la copie des pièces jointes (« Reprendre », « Copier maintenant », « Réessayer »), ne pas cliquer « Laisser sur Trello », ne pas recharger le tableau ; cela vaut aussi pour tout autre onglet ou administrateur.

Puis remettre `IMPORT_T2_UPSTREAM=api:80` dans le `.env`.

## 9. Durées

Mesurées par la répétition enchaînée (CI, `rehearsal-chaine`, pile presque vide, essais par l'API : run 52331607782, vert, aucune attente entre les portes). Sur le Mac, la base et les images sont plus grosses : les valeurs « avec l'essai » sont des estimations.

| Étape | Go en CI | Sur le Mac, avec l'essai à la main (estimation) |
|---|---|---|
| Déploiement commun (hors cette page) | 3 min 25 s, dont 94 s de construction | 45 à 60 min, surtout la construction |
| Notification T3 | 86 s | 10 min |
| Attachment T1 | 113 s | 10 min |
| Attachment T2, T3, T4 | 85 à 89 s chacune | 8 min chacune |
| Import T1 | 93 s | 10 min |
| Total après le DC | 11 min avec les contrôles | environ 1 h |
