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

**Si un autre hôte apparaît : ne pas basculer.** Transmettre le nom d'hôte : le code doit changer (ordre de travail, « Liste sûre si la réponse est oui »), donc nouveau déploiement et nouvelle répétition. Sinon, lancer le go avec `TRELLO_REDIRECTION=verifiee` ; c'est une attestation, le script ne peut pas la vérifier.

## 3. Droits

| Variable du `.env` racine (vous seul) | Valeur |
|---|---|
| `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT` | posée au déploiement commun (lue par `import` et `attachment`) |
| `ATTACHMENT_GRANT_TRELLO_FILES` | `on`, **à laisser** : tout rejeu de `db-init` sans lui retire les droits |
| `IMPORT_T2_UPSTREAM` | absente ou `api:80` avant ; `import:8080` après |

Après la sauvegarde, et sans rejouer `db-init` sur des services en marche, les deux droits additifs (depuis le checkout de production, le mot de passe reste dans le conteneur) :

```
docker compose exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -e "GRANT SELECT (description, cover_attachment_id), UPDATE (description, cover_attachment_id, cover) ON taskora.card TO \`attachment\`@\`%\`; GRANT SELECT (id, card_id, content), UPDATE (content) ON taskora.comment TO \`attachment\`@\`%\`"'
```

Si le nom de la base n'est pas `taskora` (`DB_NAME`), l'adapter. Sans ces droits, toute copie échoue en 500 et rien n'est écrit. Le go vérifie les neuf droits par colonne.

## 4. Bascule

```
DRY=1 TRELLO_REDIRECTION=verifiee bash docs/ops/scripts/go-import-t2.sh
TRELLO_REDIRECTION=verifiee bash docs/ops/scripts/go-import-t2.sh
```

Portes : Q-T2-3 attestée, mémoire, services sains, amonts, marques (T1 d'import, T2 et T4 d'attachment), répétition et étiquette de révision des images `import`, `attachment`, `board`, droits, secret accepté par attachment (requête refusée en 400, rien d'écrit), sortie vers Trello, état de la dernière heure. Puis sauvegarde, références `verify` (import, board, attachment), commutation, contrôles. Un rouge, un Ctrl-C ou la fermeture du terminal remet `api:80`.

## 5. Essai réel, à l'écran

Avec un compte de recette et un compte Trello d'essai (clé et jeton saisis dans l'application seulement, à révoquer ensuite). Deux tableaux Trello d'essai, avec une image en couverture, un PDF et un lien vers une pièce jointe dans une description.

1. « Importer de Trello » avec la copie des pièces jointes : la barre de progression va au bout ; les fichiers sont sur les cartes, la couverture est posée, le lien de la description ouvre la copie.
2. Importer le second tableau, fermer le transfert avant la fin (ou avant de le lancer), puis « Laisser sur Trello » : chaque carte porte « Pièces jointes restées sur Trello : » et ses liens, une seule fois.
3. S'il y a un échec affiché, « Réessayer ». Pas d'échec à provoquer.

Puis `bash docs/ops/scripts/check-import-t2.sh essai` : 0 conforme, 2 essai incomplet, 1 non conforme. Conforme : inscrire `CONFORME import-T2 T0=… <référence>` (exigé par la gateway quand T2 est routée).

## 6. Retour arrière

```
docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=api:80
```
puis le `.env` (vous seul). La passe en cours finit dans import-service ; le front continue avec Symfony, qui ne voit pas les prises : au plus un fichier copié deux fois (R-I5). Pièces jointes, liens et couvertures écrits par import-service restent, ce sont des données ordinaires. Les reçus et prises restent sans effet. Droits et variable restent en place.

## 7. Limites

- Q-T2-3 n'est vérifiable qu'avec un vrai compte ; la répétition simule Trello sans redirection externe.
- Un fichier qui ne tient pas en 45 s finit en échec à la troisième passe (Q-T2-1) ; une passe peut durer 105 s (Q-T2-2).
- Une description dépassant 8 Mio fait échouer « Laisser sur Trello » (Q-T2-6).
- Une seule copie à la fois chez import-service et chez attachment-service : des transferts simultanés avancent à tour de rôle.
- Derrière la gateway, le contrôle à chaud ne prouve pas quel service répond ; la preuve est le reçu de l'essai.
- La répétition ne joue ni la gateway, ni le stockage S3, ni les disques lents de la production.
