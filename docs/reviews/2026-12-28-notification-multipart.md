# Revue : multipart de notification-service, recalage de l'AUTO_INCREMENT

Branche `fix/notification-multipart`, `8483244..e42c13c`, tests de référence `d1bcc21`. Date : 28/12/2026. Relecteur : BackReviewer.

## 1. Verdict : ACCEPTÉ

Aucun point bloquant, un point majeur à arbitrer par Paul. La suite complète, la couverture, Sonar et Dependency-Check relèvent de la CI, non contrôlée ici.

## 2. Contrôles exécutés

| Contrôle | Commande ou méthode | Résultat |
|---|---|---|
| Formatage, style, nullité, tests ciblés | `-pl notification-service -am -Pquality verify -Dit.test=BodyNotReadBeforeAuthIT` (JaCoCo sauté) | vert : Spotless sans écart, 0 violation Checkstyle, Checker vert, 45/45 |
| Refactorings | `compile rewrite:dryRun` | aucun changement proposé |
| Rouge sans le correctif (copie jetable) | réglage multipart retiré | 10 échecs sur 45 (`/error`, chemins refusés) |
| Mutation du filtre de formulaires (copie jetable) | `formcontent.filter` réactivé | 11 échecs sur 45 |
| Autres lecteurs de corps avant authentification | lecture des filtres ; sonde sans jeton, corps de 1 000 000 octets annoncé et non envoyé, 7 méthodes, 12 chemins, 4 types | aucune attente |
| Routes authentifiées avec multipart | sonde avant et après | voir M1 |
| PHP, `php://input` en multipart | `php -S` jetable (8.5) | vide en `POST`, brut en `DELETE` |
| Commandes du §6.2 point 6 | copiées telles quelles, MariaDB 11.8 jetable | exactes (tables vides, Symfony en avance, compteur déjà plus haut, compte supprimé) ; contrôle à 0 sur un compteur en retard |
| Dependency-Check, Sonar | non exécutés ; aucun `pom.xml` modifié | CI |

## 3. Bloquants

Aucun.

## 4. Majeur

**M1. Deux routes push en `POST` multipart authentifié répondent désormais autrement que Symfony** (`application.yml:12`, `PushController.java:115` et `:173`). Le corps brut est lu alors que PHP le voit vide.

| Requête multipart avec jeton | Avant (comme Symfony) | Après |
|---|---|---|
| `POST /api/push/subscriptions` | 400 « Service de notification du navigateur non reconnu. » | 400 « JSON invalide. » |
| `POST /api/push/test` | 404 « Ce navigateur n’est pas abonné aux notifications. » | 400 « JSON invalide. » |
| `DELETE /api/push/subscriptions` | 204 | 400 « JSON invalide. » (rejoint Symfony, qui lit le corps brut en `DELETE`) |

`read-all` est inchangé ; `/internal/notifications` en multipart reste à 400. Un JSON étiqueté multipart est maintenant traité.
L'écart accepté le 28/12/2026 (`decisions.md:448`, `backend-hexagonal.md:358`) ne nomme que board. Le front n'envoie que du JSON. Attendu : étendre la décision à notification, ou traiter un `POST` multipart comme un corps vide dans `PushController` ; dans les deux cas, un test authentifié.

## 5. Mineurs

- **m1.** `identity-migration.md`, §6.2 point 6 : « ce recalage couvre le cas où elle n'a pas été rejouée » contredit la consigne « après `legacy-import=run` » et le `verify` vert exigé (sans reprise, les comptes créés par Symfony manquent dans identity). Dire que `run` puis `verify` restent obligatoires et que le recalage est un filet.
- **m2.** `BodyNotReadBeforeAuthIT` : 35 des 45 cas passent sans le correctif multipart ; les cas des routes protégées (l. 132-152) ne sont que des garde-fous, la preuve tient aux 10 cas des l. 154-166. Les 6 cas « méthode non servie » passent aussi avec le filtre de formulaires réactivé.
- **m3.** Même test : pas de `POST` urlencodé sans jeton. La taille `HUGE` ne le prouverait pas (Tomcat ne lit pas les paramètres au-delà de sa limite) ; prendre moins de 2 Mo. La sonde ne montre aucune attente aujourd'hui.

## 6. Intégrité des tests

`git diff d1bcc21..HEAD` : aucun fichier de test ni `pom.xml` modifié ; seuls la documentation et `application.yml` changent. Aucun `@Disabled`, exclusion ni seuil baissé dans le périmètre.

## 7. Non vérifié

Suite complète, couverture, Sonar, Dependency-Check ; réponses de Symfony complet (déduites de `ApiController::body` et de l'essai PHP) ; corps en `chunked` sans jeton ; persistance du compteur après redémarrage de MariaDB ; exécution contre la pile réelle ; accord d'accès Internet d'import consigné dans `decisions.md`.
