#!/bin/bash
set -e

cd /app

echo "⏳ Attente de la base de données..."
until php bin/console dbal:run-sql "SELECT 1" >/dev/null 2>&1; do
  sleep 1
done
echo "✅ Base de données disponible"

# JWT keys are persisted in a volume so tokens survive restarts
php bin/console lexik:jwt:generate-keypair --skip-if-exists
chmod 644 config/jwt/*.pem || true

php bin/console doctrine:migrations:migrate --no-interaction --allow-no-migration
php bin/console cache:warmup

# Trash: boards / lists / cards deleted more than 30 days ago are purged for good, every 6 hours,
# by the loop below (T5: it follows the TRASH_PURGE_OWNER switch and its output reaches the container log)
bash /usr/local/bin/trash-purge-loop.sh &

exec docker-php-entrypoint "$@"
