# Supprimer les fichiers orphelins du stockage

Un fichier orphelin n'est plus cité nulle part : ni pièce jointe, ni miniature, ni aperçu, ni texte (cartes, commentaires, tableaux, champs, historique, import Trello ; archives et corbeille comprises). Exemples : commentaires supprimés avant le 31/12/2026, images retirées d'une description. Outil à lancer à la main ; aucune tâche planifiée ne le fait.

La suppression est **définitive**.

## Avant de commencer

- **Une installation = un bucket ou un préfixe (`AWS_S3_PREFIX`) à elle seule.** Rien ne distingue un orphelin du fichier d'une autre installation rangé au même endroit.
  - Même bucket et même préfixe (ou les deux sans préfixe) pour deux installations : **ne pas lancer la suppression**. Le garde-fou de la moitié (ci-dessous) ne suffit pas : si l'autre installation est la plus petite, ses fichiers passent dessous.
  - Préfixe vide : tout le bucket est lu. Les fichiers rangés sous le préfixe d'une autre installation, et tout ce qui n'a pas la forme d'une clé Taskora, sont ignorés.
- Ne pas supprimer juste après avoir restauré une ancienne sauvegarde de la base : les fichiers ajoutés depuis sembleraient inutilisés.
- `attachment` et `board` doivent être à une version qui connaît ces commandes. Une image plus ancienne ignore l'option et démarre un second service, sans rien afficher : Ctrl-C.
- En S3, la clé d'accès doit avoir `s3:ListBucket` (voir le README).
- La pile reste allumée. Chaque commande ajoute deux conteneurs pour quelques instants (1 Gio au plus chacun) et n'ouvre aucun port.

## 1. Compter

Depuis la racine du dépôt, en zsh ou en bash. N'écrit rien.

```bash
( set -o pipefail
docker compose run --rm --no-deps -T attachment --attachment.storage-list < /dev/null |
docker compose run --rm --no-deps -T board --board.unused-files=count
echo "exit=$?" )
```

A voir, au milieu des journaux : `exit=0` et

```
fichiers.total=120
fichiers.utilises=112
fichiers.inutilises=8
fichiers.confirmation-requise=0
```

`total` ne compte que les fichiers de plus de 7 jours : les plus récents peuvent appartenir à un brouillon. La ligne `Fichiers listés : …` donne aussi le nombre de fichiers ignorés.

## 2. Supprimer

Les usages sont cherchés de nouveau : un fichier réutilisé depuis le comptage est gardé.

```bash
( set -o pipefail
docker compose run --rm --no-deps -T attachment --attachment.storage-list < /dev/null |
docker compose run --rm --no-deps -T board --board.unused-files=delete
echo "exit=$?" )
```

A voir : `exit=0` et `fichiers.envoyes=8`. Le service `board` en marche transmet la demande à `attachment` en quelques secondes ; en cas de panne du stockage, il réessaie. Relancer le comptage une minute après : `fichiers.inutilises=0`.

## 3. Si la suppression est refusée

| Affiché | Sens | Que faire |
|---|---|---|
| `refus=confirmation-requise` (`exit=2`) | plus de la moitié des fichiers semblent inutilisés, ou la base n'en connaît aucun | vérifier le bucket, le préfixe et la base. **Seulement si** ce stockage n'appartient qu'à cette installation : ajouter `--board.unused-files.confirm=N` après `--board.unused-files=delete`, avec le nombre `fichiers.inutilises` exact |
| `refus=confirmation-differente` (`exit=2`) | le nombre a changé | recompter |
| `refus=liste-incomplete`, `compte-faux`, `ligne-non-conforme` ou `cle-repetee` (`exit=1`) | liste coupée ou mêlée à autre chose ; rien n'est supprimé | lire la ligne `Échec : …` ou l'erreur de `attachment` juste au-dessus |
| `refus=option-invalide`, `erreur=…` (`exit=1`) | option mal écrite, ou base en erreur ; rien n'est supprimé | corriger, relancer |

Relancer est sans danger : un fichier déjà supprimé est ignoré.

## En production

Mêmes blocs, avec `deploy/taskora.sh compose run` à la place de `docker compose run`, aux deux endroits.

## Limites

- Un brouillon de plus de 7 jours, jamais enregistré, perd ses images.
- Un texte enregistré dans les secondes entre la recherche et la suppression, et qui cite un fichier orphelin, n'est pas vu.
- Local : un dossier illisible arrête la liste ; un lien symbolique n'est jamais suivi.

Scénarios : SC-ATTACH-070, SC-TRASH-024, SC-TRASH-025.
