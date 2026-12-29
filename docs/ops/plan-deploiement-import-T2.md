# Plan de déploiement et de bascule — import-service T2 (transfert des fichiers Trello)

Auteur : Manuel (DevOps), 28/12/2026. Statut : **plan, rien n'est lancé**. Références : [ordre de travail T2](../specs/phase-6-import-workorder-t2.md), [demande CI](../ci/requests/import-t2.md), [plan T1](plan-deploiement-import-T1.md), [enchaînement des bascules](plan-enchainement-bascules.md).

Scripts : [`go-import-t2.sh`](scripts/go-import-t2.sh), [`check-import-t2.sh`](scripts/check-import-t2.sh) ; répétition : [`rehearsal-import-t2.sh`](scripts/rehearsal-import-t2.sh) (workflow `rehearsal-import-t2`).

## 1. Effets

Une seule clé change : `IMPORT_T2_UPSTREAM`, de `api:80` à `import:8080`. Aucun conteneur n'est recréé.

| Route | Avant | Après |
|---|---|---|
| `GET`, `DELETE /api/boards/{id}/trello-files` | Symfony | import-service (abandon écrit par board-service) |
| `POST …/trello-files/transfer`, `…/retry` | Symfony | import-service (copie par attachment-service) |

Transfert en cours à la bascule : nginx recharge sans couper ; la passe commencée finit chez Symfony, la suivante va à import-service.

## 2. Préalables

1. **Import T1 basculée et conforme** : `check-import-t1.sh essai` conforme, et la ligne `CONFORME import-T1 T0=<contenu de ~/taskora-backups/bascule-import/i1-T0.txt> <référence>` dans [conformite-tranches.md](conformite-tranches.md).
2. **attachment T2 et T4 basculées et conformes** (marques `at2-conforme.txt`, `at4-conforme.txt`).
3. **Docker : 9472 Mio au moins**, `import` avec la surcouche `import-egress` (posée pour T1).
4. **Droits et secret** (§3).
5. **Répétition réussie** sur le code déployé (`REPETITION_IMPORT_T2=REUSSIE` et `REPETITION_IMPORT_T2_COMMIT=<sha>` dans `docs/reviews/`).
6. **Q-T2-3, à lancer par vous avant la bascule** : le bloc ci-dessous.

### Q-T2-3 : Trello redirige-t-il ses téléchargements ?

import-service refuse toute redirection hors de `trello.com` et `api.trello.com` : si Trello redirige vers un autre hôte, **aucun fichier ne serait copié**. A faire par vous seul, dans votre Terminal (zsh).

1. Choisir une petite pièce jointe **téléversée** dans Trello (pas un lien) et copier son adresse, de la forme `https://trello.com/1/cards/…/attachments/…/download/…`.
2. Coller ce bloc, puis répondre aux trois demandes :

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

3. Recommencer avec une image et un fichier ancien : l'hôte peut différer. Transmettre seulement les lignes affichées, jamais l'adresse. Révoquer le jeton s'il a été créé pour l'essai.

| Affichage | Conclusion |
|---|---|
| `statut 200` seul | pas de redirection : la liste actuelle suffit |
| `redirige vers :` `trello.com` ou `api.trello.com`, puis 200 | la liste actuelle suffit |
| `redirige vers :` un autre hôte, puis 200 | liste à compléter, voir ci-dessous |
| 401, 404 ou message de curl | essai non concluant |

**Si un autre hôte apparaît : ne pas basculer.** Transmettre le nom d'hôte : le code doit changer (ordre de travail, paragraphe *Liste sûre si la réponse est oui*), donc nouveau déploiement et nouvelle répétition. Sinon, lancer le go avec `TRELLO_REDIRECTION=verifiee` ; c'est une attestation, le script ne peut pas la vérifier.

## 3. Droits

| Variable du `.env` racine (vous seul) | Valeur |
|---|---|
| `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT` | posée au déploiement commun (lue par `import` et `attachment`) |
| `ATTACHMENT_GRANT_TRELLO_FILES` | `on`, posé par le déploiement commun, **à laisser** : tout rejeu de `db-init` sans lui retire les droits |
| `IMPORT_T2_UPSTREAM` | absente ou `api:80` avant ; `import:8080` après |

**Aucun `GRANT` à la main.** Les droits par colonne sur `card` et `comment` pour `attachment` sont accordés par `db-init` au déploiement commun. Le go contrôle seulement que les neuf droits sont là et que la variable vaut `on` : s'il est rouge sur ce point, ne rien ajouter à la main, transmettre la ligne `ARRET`.

## 4. Bascule

Un bloc = une commande. D'abord les portes seules :

```bash
DRY=1 TRELLO_REDIRECTION=verifiee bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-import-t2.sh
```

Si elles sont vertes, la bascule :

```bash
TRELLO_REDIRECTION=verifiee bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/go-import-t2.sh
```

Portes : Q-T2-3 attestée, mémoire, services sains, amonts, marques (T1 d'import, T2 et T4 d'attachment), répétition et étiquette de révision des images `import`, `attachment`, `board`, et de `web` et `api` quand elles la portent (sinon le go écrit que leur code n'est pas prouvé), droits, secret accepté par attachment (requête refusée en 400, rien d'écrit), sortie vers Trello, état de la dernière heure. Puis sauvegarde, références `verify` (import, board, attachment), commutation, contrôles. Un rouge, un Ctrl-C ou la fermeture du terminal remet `api:80`.

## 5. Essai réel, à l'écran

Avec un compte de recette et un compte Trello d'essai (clé et jeton saisis dans l'application seulement, à révoquer ensuite). Deux exports de tableaux Trello d'essai, avec des pièces jointes téléversées : une image en couverture, un PDF et un lien vers une pièce jointe dans une description. Sur la page des tableaux, « Importer depuis Trello » ouvre la fenêtre ; la case « Copier les pièces jointes dans Taskora » y est **cochée par défaut**.

**Premier tableau : la copie.**
1. ouvrir la fenêtre, choisir le premier export, laisser la case cochée, saisir la clé, puis « Générer un jeton (lecture seule, valable 1 jour) », « Autoriser », coller le jeton, « Importer » ;
2. le tableau s'ouvre avec le bandeau « Copie des pièces jointes Trello… » : attendre le message « Toutes les pièces jointes Trello » (rester dans l'onglet, sans recharger) ;
3. vérifier : les fichiers sont sur les cartes, la couverture est posée, le lien de la description ouvre la copie.

**Second tableau : laisser sur Trello.** Après la fin de la première copie.
1. revenir à la page des tableaux, « Importer depuis Trello », choisir le second export, **décocher** la case, « Importer » ;
2. le tableau s'ouvre ; son bandeau propose « Reprendre » (ou « Copier maintenant ») et « Laisser sur Trello ». Ne pas lancer la copie. Si elle tourne, cliquer d'abord « Pause » et attendre que ces boutons reviennent ;
3. « Laisser sur Trello », puis, dans « Laisser les fichiers sur Trello ? », confirmer avec « Laisser sur Trello » ;
4. vérifier : chaque carte concernée porte « Pièces jointes restées sur Trello » et ses liens, une seule fois.

S'il y a un échec affiché dans le bandeau, « Réessayer ». Pas d'échec à provoquer.

Puis le contrôle complet :

```bash
bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/check-import-t2.sh essai
```

Code 0 conforme, 2 essai incomplet, 1 non conforme. Conforme : inscrire `CONFORME import-T2 T0=… <référence>` (exigé par la gateway quand T2 est routée).

## 6. Retour arrière

```bash
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=api:80
```

puis le `.env` (vous seul).

Pendant 2 minutes après le retour : ne pas relancer la copie des pièces jointes (« Reprendre », « Copier maintenant », « Réessayer »), ne pas cliquer « Laisser sur Trello », ne pas recharger le tableau ; cela vaut aussi pour tout autre onglet ou administrateur.

**Ce qui peut être copié deux fois.** La passe commencée chez import-service continue après le retour (105 s au plus) et Symfony ne voit pas ses prises.
- Un seul onglet copie et on n'y touche pas : il attend la réponse de la passe avant d'appeler Symfony, les passes ne se suivent donc pas en parallèle (répétition RB4 : un doublon au plus sur 10 fichiers).
- Si une copie part chez Symfony pendant cette passe (tableau rechargé puis copie relancée, second onglet, autre administrateur) : **il n'y a plus de borne à un fichier**. Chaque fichier que la passe copie encore peut l'être une seconde fois : au pire tous ceux qu'elle prend (elle en commence pendant 40 s, 500 au plus).
- « Laisser sur Trello » pendant cette passe : une carte peut recevoir à la fois le lien et la copie du même fichier.

Pièces jointes, liens et couvertures écrits par import-service restent, ce sont des données ordinaires. Les reçus et prises restent sans effet. Droits et variable restent en place.

## 7. Limites

- Q-T2-3 n'est vérifiable qu'avec un vrai compte ; la répétition simule Trello sans redirection externe.
- Un fichier qui ne tient pas en 45 s finit en échec à la troisième passe (Q-T2-1) ; une passe peut durer 105 s (Q-T2-2).
- Une description dépassant 8 Mio fait échouer « Laisser sur Trello » (Q-T2-6).
- Une seule copie à la fois chez import-service et chez attachment-service : des transferts simultanés avancent à tour de rôle.
- Derrière la gateway, le contrôle à chaud ne prouve pas quel service répond ; la preuve est le reçu de l'essai.
- Derrière la gateway, un changement d'amont (bascule, retour manuel ou automatique) ne prend effet qu'à sa relecture, 2 s au plus après la commande ([mesures](../reviews/2026-12-29-repetition-import-t2-gateway.md)). La consigne des 2 minutes reste inchangée.
- **Après la bascule de T2, avec la gateway : n'utiliser que `check-gateway.sh sonde`.** `essai` (et `chaud` dans les 15 minutes après la bascule de la gateway) compare les amonts à ceux d'avant celle-ci : il est rouge et retire la gateway.
- Remettre la gateway après un retour exige la ligne `CONFORME import-T2 T0=…` au registre du dossier des scripts (PR, puis mise à jour du dossier), même si T2 a été basculée après elle.
- import-service n'émet aucun en-tête `Retry-After` : sur T2, le délai avant une nouvelle passe est le champ `retryAfter` d'une réponse 200.
- La [répétition derrière la gateway](scripts/rehearsal-import-t2-gateway.sh) (workflow `rehearsal-import-t2-gateway`) joue la gateway ; aucune répétition ne joue le stockage S3, ni les disques lents de la production.
