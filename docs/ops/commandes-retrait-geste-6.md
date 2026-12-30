# Geste 6 : identity et board sans variables Symfony

Pile locale, sans utilisateur : pas de répétition ni de retour codé. Coller les blocs dans l'ordre, dans la **même**
fenêtre. S'arrêter à la première erreur et la transmettre. Remplacer `COMMIT` par le commit donné.

1. Se placer, avec les fichiers compose déjà utilisés par la pile :

```bash
cd /Users/macos/Sites/TrelloScoplan && export COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml:docker-compose.attachment-s3.yml:docker-compose.import-egress.yml
```

2. Sauvegarder les bases (attendu : une ligne `Dump completed`) :

```bash
F=~/taskora-backups/avant-geste-6-$(date +%Y%m%d-%H%M%S).sql; mkdir -p ~/taskora-backups && (umask 077; docker compose exec -T database sh -c 'exec mariadb-dump -uroot -p"$MARIADB_ROOT_PASSWORD" --all-databases --single-transaction --quick --routines --triggers --events' > "$F") && tail -n 1 "$F" | grep 'Dump completed'
```

3. Prendre le nouveau code et construire les deux images (la pile tourne toujours) :

```bash
git fetch origin && git checkout --detach COMMIT && docker compose build identity board
```

4. Recréer les deux services, et eux seuls :

```bash
docker compose up -d --no-deps --no-build --wait identity && docker compose up -d --no-deps --no-build --wait board
```

Attendu : `Healthy` pour chacun. Puis essai à l'écran : se reconnecter, ouvrir un tableau, créer une carte,
commenter avec un fichier, chercher dans les archives, inviter une personne et l'inscrire.

Ne jamais lancer `docker compose up` sans `--no-deps` et le nom du service : database et converter seraient recréés.

Après l'essai, ces lignes du `.env` sont sans effet et peuvent être retirées par l'utilisateur : `SYMFONY_INTERNAL_URL`,
`INTERNAL_API_SECRET`, `INTERNAL_SECRET_BOARD_TO_SYMFONY`, `APP_SECRET`, `API_BIND`, `API_PORT`.
