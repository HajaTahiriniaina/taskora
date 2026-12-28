# Demande CI — attachment-service, tranche T4 (BackAli → Manuel, 22/12/2026)

Ordre de travail : [phase-4-attachment-workorder-t4.md](../../specs/phase-4-attachment-workorder-t4.md) (lot E, §8) ; ADR A-ATT-26. Les jobs `attachment-service`, `attachment-security`, `attachment-quality`, ceux de board-service et les tests PHPUnit gardent leurs commandes et leurs seuils : les tests de T4 y tournent d'eux-mêmes. Aucune image Testcontainers nouvelle, aucun `.env` lu. **Départ : `main` après la fusion de la PR #77** (mêmes fichiers).

## AT0-T4. Infrastructure à livrer (lot E)
1. `frontend/nginx.conf`, écoute 8088, amont `$upstream_attachment_t4`. Même forme que `/internal/notifications` : POST seul (sinon 404 JSON), URI fixe sans chaîne de requête, `proxy_connect_timeout 1s`, `proxy_next_upstream off`, `proxy_intercept_errors off`.

   | Emplacement | Corps (limite et tampon mémoire) | `proxy_read_timeout` (board) |
   |---|---|---|
   | `= /internal/storage/inspect` | 32 Kio | 5 s (3 s) |
   | `~ ^/internal/attachments/(?<storage_attachment_id>[0-9]+)/thumbnail$` | 4 Kio | 5 s (4 s) |
   | `= /internal/storage/release` | 2 Mio | 25 s (20 s) |

   L'URI du deuxième est reconstruite avec la capture nommée, jamais avec l'URI brute. `location /` reste à 404 ; écoute 80 inchangée. Commentaires d'en-tête et du bloc 8088 à mettre à jour.
2. `docker-compose.yml`, **vides par défaut** : `api` reçoit `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` (`${…:-}`) ; `board` reçoit `STORAGE_INTERNAL_URL` et `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` sous la forme `${STORAGE_INTERNAL_URL:+${INTERNAL_SECRET_BOARD_TO_ATTACHMENT:-}}` (le secret existe déjà pour `attachment` : board ne doit ni changer ni refuser de démarrer). `.env.example` : noms et commentaires, aucune valeur.
3. `frontend/docker/tests/nginx-routing-storage-internal.sh` (SC-ATTACH-066), sur le modèle de `nginx-routing-notification-internal.sh`, branché dans le même job.
4. `.github/scripts/attachment-compose-check.sh` : porteurs exacts du secret et de l'adresse (à vide, secret seul, adresse seule, les deux), exception d'`api` au point 5 pour cette seule variable. À faire, comme le script du point 5, après l'accord de Paul (ordre de travail §6).

## AT1-T4. Passes d'`attachment-compat`
Pilotes `local` **et** émulateur S3. Secrets synthétiques générés dans le job, masqués. `api` et `board` reçoivent le nouveau secret, `STORAGE_INTERNAL_URL=http://web:8088`.

| Passe | Amont T4 | Classes |
|---|---|---|
| **A4** | `api:80` | `T4MirrorCompatibilityTest`, `ReleaseCrossReplayCompatTest` (amonts appelés directement) |
| **B4** | `attachment:8080` (avec `trap` de retour) | `AttachmentRoutingT4CompatTest`, et trois parcours de board par `web:8088` : commentaire avec fichier, couverture, suppression définitive |
| **C4** | retour à `api:80` | `AttachmentRoutingT4CompatTest` |

- **Gardes** : par classe, rapport de cette exécution, 0 ignoré, 0 échec, nombre de tests > 0 ; aucun conteneur recréé entre A4 et C4 ; à la fin, outbox `symfony-storage` `PENDING = 0` et `FAILED = 0`, aucun objet des cartes purgées dans le stockage.
- **Contrôle de fuite** : aucun secret, clé de stockage (`[0-9]{4}/[0-9]{2}/[a-f0-9]{32}`) ni nom semé (préfixe `t4-compat-`) dans les lignes d'`api`, `board`, `web` et `attachment` relatives à `/internal/`.
- **Artefacts** : `attachment-compat-reports`, suffixe par passe.

## AT2-T4. Répétition et bascule (hors CI de PR)
- Répétition du §8 de l'ordre de travail sur pile jetable, port 8080 exclu. À mesurer : durée de la coupure de `board`, 5xx par commutation, durée d'`inspect` pour 50 clés et de `release` pour 5 000 clés sur chaque amont.
- Contre-épreuve : `api` sans le nouveau secret → la sonde de l'étape 4 répond 401 et la procédure s'arrête **avant** la recréation de `board`.
- Mémoire d'`attachment` : deux miniatures internes pendant quatre envois de 100 Mio ; pic à comparer à `mem_limit: 1g`. Espace `/tmp` : 2 × 100 Mio de plus au maximum.
- Runbook et ligne de `docs/ops/go-list.md` (n° 14) : à écrire par Manuel après les réponses D-ATT-T4-1 à T4-5.

## Révision de l'image (A-ATT-27 point 4)
- Avec compose : `SOURCE_REVISION="$(git rev-parse HEAD)" docker compose build attachment`.
- Avec docker build : `--build-arg SOURCE_REVISION=…`. Sans valeur, l'étiquette `org.opencontainers.image.revision` vaut `unknown`.
