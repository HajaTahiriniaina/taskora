# Revue : lot 4, Flyway sur `taskora` (`eb037b5..607ee0a`)

## 1. Verdict : ACCEPTÉ

Sous réserve de la CI verte (non attendue ici : image, compose, pile, shellcheck, actionlint). Trois points importants à traiter.

## 2. Contrôles
| Contrôle | Statut |
|---|---|
| Spotless, Checkstyle, Checker, OpenRewrite, Sonar, JaCoCo, Dependency-Check | sans objet (aucun Java) |
| shellcheck, actionlint | non joués (absents du poste) |
| Docker (image, compose, pile) | interdit sur ce Mac |
| `db-schema.sh` sur `mariadbd` 12.0.2 jetable, bash 3.2, awk BSD, Flyway bouchonné | joué |

Constaté sur `mariadbd` : le schéma rejoué depuis les 13 migrations Doctrine (`f3f9d9a~1`) passe sans écart bloquant. Sont refusés (code 1) : commentaire de colonne ou de table, colonne invisible, index ignoré, descendant ou préfixé, versionnage système, vue à la place d'une table, clé étrangère vers une autre base. Historique vide : contrôle puis `baseline`. Mauvais mot de passe et compte sans TRIGGER : code 2.

## 3. Bloquants
Aucun trouvé.

## 4. Importants
- **I1. SC-PROD-404 sur pile démarrée : preuve sans portée** (`docker/mariadb/tools/test-db-schema-stack.sh:216-229`). Le bouchon `identity` est identique entre les deux `up -d` : compose n'a aucune raison de le recréer. Lors d'une vraie mise à jour (image changée), `docs/ci/README.md` dit lui-même que `up -d` recrée avant les dépendances et laisse le service arrêté. La procédure qui évite cela n'est jouée par aucun test. Attendu : changer la configuration du bouchon et jouer la séquence documentée (`run --rm --no-deps db-schema` en échec, ancien conteneur intact). Déduit.
- **I2. Procédure introuvable depuis le point d'entrée** (`README.md:16`). Le README ne donne que `up -d --build`. Un opérateur qui l'applique à une pile existante, avec un `DB_PASSWORD` différent de celui du volume ou un écart de schéma, verrait ses services recréés et non démarrés. Attendu : renvoi vers la procédure de `docs/ci/README.md:197`. Déduit.
- **I3. Garde TRIGGER et lectures après connexion sans test** (`docker/mariadb/schema/db-schema.sh:113,304,331` ; `test-db-schema.sh:496`). Le cas « compte sans droit » s'arrête à la connexion (1044). Constaté : sans `require_trigger_privilege`, un compte `SELECT` sur une base avec déclencheur obtient « schéma conforme », code 0 ; aucun test ne le verrait. Attendu : un cas avec un compte sans TRIGGER, code 2.

## 5. Mineurs
- `db-schema.sh:453` : `flyway repair` réaligne aussi les sommes de contrôle, donc accepte une migration publiée modifiée ; à écrire dans la doc. Déduit.
- `docs/ci/README.md:200-202` : aucune commande de sauvegarde ; « `up -d` habituel » à préciser.
- `db-schema.sh` (« table en trop ») : une table résiduelle avec clé étrangère vers `user`, ou un déclencheur écrivant dans une table de référence, passe en SANS EFFET (constaté, conforme à la règle retenue).
- Un déploiement par `up -d --no-deps <service>` ne joue jamais `db-schema` : l'étape 4 reste obligatoire dès la première migration.

## 6. Intégrité des tests
`git diff 1abed7a..607ee0a -- .github docker/mariadb/tools` : vide. Aucun test désactivé ni affaibli ; jobs existants inchangés. Bloc `database` et script de `db-init` inchangés (seul `depends_on` de `db-init` ajouté). `DB_PASSWORD` : `database` et `db-schema` seulement ; aucune fuite trouvée dans les sorties.

## Non vérifié
MariaDB 11.8, mawk, bash 5, Flyway réel (options, `baseline`, `repair`, image en lecture seule), comportement de compose, affirmation de la doc sur les versions vérifiées par Redgate.
