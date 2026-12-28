# Gateway : commandes à coller

À lancer après l'import T1, sans attendre l'import T2 (qui reste sur Symfony). Plan complet : [plan-deploiement-gateway.md](plan-deploiement-gateway.md). Production déployée au commit `16946a84b529a5e5fc88320e845e84dbbf310c60`.

- Une application **Terminal**, une seule fenêtre. Un bloc = une commande, à coller seule, en lisant le résultat avant la suivante.
- Au premier rouge, on s'arrête. Avant la bascule, un refus ne change rien ; après, le retour est automatique.
- Si la fenêtre porte un `COMPOSE_FILE` exporté : `unset COMPOSE_FILE`.

## 1. Construire l'image à l'avance (possible dès maintenant)

Rien n'est créé ni recréé : seule l'image `taskora-gateway` est construite, depuis les sources du checkout de production, après vérification qu'il est au commit déployé et propre. À lancer **en dehors d'une bascule** (la construction charge Docker). Ensuite, ne pas la supprimer ni vider le cache de construction (`docker builder prune`), sinon le go la reconstruit. Estimation sur le Mac : 3 à 10 minutes à froid, réseau requis.

```bash
cd /Users/macos/Sites/TrelloScoplan && test "$(git -C /Users/macos/Sites/TrelloScoplan rev-parse HEAD)" = 16946a84b529a5e5fc88320e845e84dbbf310c60 && test -z "$(git -C /Users/macos/Sites/TrelloScoplan status --porcelain --untracked-files=all -- services docker-compose.yml)" && SOURCE_REVISION=16946a84b529a5e5fc88320e845e84dbbf310c60 docker compose --profile gateway build gateway && echo "IMAGE CONSTRUITE, aucun conteneur touche" || echo "ARRET : checkout ailleurs, sources modifiees ou construction en echec"
```

À voir : `IMAGE CONSTRUITE`. Preuve de l'étiquette de révision :

```bash
docker image inspect taskora-gateway --format '{{index .Config.Labels "org.opencontainers.image.revision"}}'
```

À voir : `16946a84b529a5e5fc88320e845e84dbbf310c60`. Toute autre valeur (`unknown`) : ne pas basculer. Le go relit cette étiquette sur le conteneur.

## 2. Essai identity et board-T1 (2 minutes, navigateur)

Leurs lignes du registre reposent sur des preuves indirectes. Compte A, sur un tableau de recette :

1. ouvrir le menu du compte, « Déconnexion » ;
2. « Se connecter » avec A ;
3. « Mon profil » : ajouter une lettre au nom, « Enregistrer » ; la retirer, « Enregistrer » ;
4. revenir à la liste des tableaux, ouvrir le tableau de recette ;
5. cliquer sur son titre (« Renommer »), le changer, Entrée ; puis remettre l'ancien titre.

Contrôle en lecture seule, dans les 15 minutes (mettre le dossier des scripts à jour d'abord, blocs du §4) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-preuve-t1.sh
```

À voir : cinq lignes `essai` à 1 ou plus, `5xx : 0`, `ERROR : 0` pour identity et board, `PREUVE identity et board-T1 : CONFORME`. Il atteste que `/api/auth`, `/api/me` et `/api/boards` sont routés vers identity et board (amonts, en-têtes de leurs refus) et que les gestes ont répondu 200. Code 2 : un geste manque, le refaire et relancer.

## 3. Registre de conformité

| Ligne | Quand | Qui |
|---|---|---|
| `CONFORME notification-T3 T0=… référence` | dès que `check-notification-t3.sh essai` affiche `CONTROLE essai : CONFORME` | l'utilisateur transmet le T0 ; l'agent DevOps (Manuel) ouvre la PR qui ajoute la ligne dans [conformite-tranches.md](conformite-tranches.md) |
| `CONFORME import-T1 T0=… référence` | dès que `check-import-t1.sh essai` affiche `CONTROLE essai : CONFORME` | idem |

Une seule PR pour les deux, après l'import T1. Une tranche revenue en arrière puis basculée de nouveau change de T0 : la ligne est à refaire. Lire les T0 :

```bash
f="$HOME/taskora-backups/bascule-notification/nt3-T0.txt"; test -f "$f" && cat "$f" || echo absent
```

```bash
f="$HOME/taskora-backups/bascule-import/i1-T0.txt"; test -f "$f" && cat "$f" || echo absent
```

## 4. Bascule

Après la fusion de la PR du registre, mettre le dossier des scripts à jour :

```bash
git -C /Users/macos/Sites/wt-dc-go fetch origin
```

```bash
git -C /Users/macos/Sites/wt-dc-go checkout --detach origin/main
```

```bash
export COMMIT_ATTENDU=16946a84b529a5e5fc88320e845e84dbbf310c60
```

Portes seules, rien n'est construit ni modifié :

```bash
DRY=1 bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-gateway.sh
```

À voir : `tranches : 14 preuves de conformité`, `répétition : réussie sur …`, `DRY : portes vertes`. La porte 4 refuse s'il y a eu une réponse 5xx ou une ligne `ERROR` dans la dernière heure (recréations et retours compris) : attendre que l'heure soit passée.

Facultatif, à l'avance, une fois toutes les portes vertes : démarrer la gateway **sans la router**.

```bash
PREPARE=1 bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-gateway.sh
```

Basculer :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-gateway.sh
```

À voir : `image en service : révision 16946a84b529a5e5fc88320e845e84dbbf310c60`, `gateway saine ; ses 15 amonts sont ceux de web`, puis `GATEWAY BASCULEE, contrôles à chaud verts. T0=…`.

Ligne du `.env` racine (vous seul, dans un éditeur ; modifier la ligne si la clé existe) : `API_GATEWAY_UPSTREAM=gateway:8080`. Ne pas toucher à `COMPOSE_PROFILES`.

## 5. Essai par écran

Recharger la page (Cmd+Maj+R). Chaque ligne est cherchée dans le journal de la gateway.

| Écran | Gestes |
|---|---|
| Connexion | se déconnecter, se reconnecter |
| Profil | « Mon profil », « Enregistrer » |
| Accueil | afficher les tableaux |
| Tableau | créer une carte ; créer une étiquette |
| Carte | commenter ; joindre un `.docx` ; le télécharger ; ouvrir son aperçu |
| Corbeille | mettre la carte à la corbeille, puis « Supprimer définitivement » |
| Notifications | « tout marquer comme lu » |
| Profil, notifications du navigateur | activer ce navigateur |
| Import Trello | importer un export JSON, case de copie des pièces jointes décochée (tableau à supprimer ensuite) |

## 6. Contrôle, sonde et retour

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-gateway.sh essai
```

À voir : `CONTROLE essai : CONFORME`. Code 2 : essai incomplet, finir et relancer. Code 1 : rouge, le retour est lancé seul.

Écrans qui tournent sans fin (quelques secondes, retour automatique si la gateway ne répond pas) :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-gateway.sh sonde
```

Retour arrière :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/retour-gateway.sh
```

À défaut du script :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy
```

Puis `API_GATEWAY_UPSTREAM=legacy` dans le `.env`. Reprise : relancer le bloc de bascule quand la cause est corrigée (une heure après la dernière réponse 5xx).

**Après une bascule ultérieure de l'import T2** : n'utiliser que `sonde`. `check-gateway.sh chaud` et `essai` comparent les amonts à ceux d'avant la bascule de la gateway : un amont changé depuis les rend rouges et **retire la gateway**.

## 7. Redémarrage du Mac

- **Après la bascule** : la gateway a `restart: unless-stopped`, Docker la relance avec les autres services ; le choix `gateway:8080` reste sur le volume. `/api/` répond 502 ou 503 environ 40 secondes. Ensuite, lancer la sonde.
- Un conteneur arrêté à la main ou supprimé ne revient pas seul :

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose --profile gateway up -d --no-deps --no-build gateway
```

- **Avant la bascule** : le pré-contrôle exige 24 h sans redémarrage, sauf redémarrage **voulu** et déclaré. Taper dans la fenêtre du go, avec l'heure réelle du Mac (deux au plus, séparées par une virgule : Mac, puis Docker) : `export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"`, puis `unset REDEMARRAGE_VOULU` après. Sans redémarrage voulu, ne rien poser. Il faut aussi réexporter `COMMIT_ATTENDU` dans une fenêtre neuve. L'image construite au §1 reste.

## 8. Mémoire

Limites des conteneurs avec la gateway : identity 768, board 1024, attachment 1024, notification 512, import 1536, gateway 512, soit **5376 Mio (5637144576 octets)**. Docker dispose de 10379169792 octets (9898 Mio) : il reste 4522 Mio pour la base, Symfony, le convertisseur et web (sans limite, environ 2 Gio) et pour le conteneur `verify` que le go lance un à la fois (1536 Mio au plus). **Rien à ajouter.** SonarQube doit rester arrêté (profil `quality`).

## 9. Durées (estimation sur le Mac)

| Étape | Durée | Coupure |
|---|---|---|
| Construction à l'avance | 3 à 10 min | aucune |
| Essai identity et board-T1 | 2 min | aucune |
| Portes | 1 min | aucune |
| Sauvegarde, références, bascule, contrôles à chaud | 4 à 7 min | aucune attendue |
| Essai et contrôle complet | 10 à 13 min | aucune |
| Retour | moins de 10 s | aucune attendue |
