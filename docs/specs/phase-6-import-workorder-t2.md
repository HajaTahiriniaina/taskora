# Ordre de travail — Phase 6, tranche T2 d'import-service (transfert des fichiers Trello)

```
Fonctionnalité : import-service T2 (GET|DELETE /api/boards/{id}/trello-files, POST …/transfer, POST …/retry) ;
                 attachment-service : POST /internal/imports/files ; board-service : POST /internal/imports/trello/{boardId}/abandon
Spec : trello-import.md (SC-IMPORT-008 à 015) ; phase-6-import-cadrage.md (IF17 à IF21, EI1, EI4 à EI6, EI8, §6, §12) ; présent document (SC-IMPORT-053 à 066)
Architecture : backend-hexagonal.md §13, I-ADR-14 à 17
Contrats : import-service.yaml, attachment-service.imports.internal.yaml, board-service.internal.yaml
CI et infrastructure : docs/ci/requests/import-t2.md — Manuel
Service(s) : import-service, attachment-service, board-service ; Symfony et front : aucun changement
Branche : feat/import-t2 depuis origin/main 30e0049
1. BackTesteur   — lots TA, TI, TB : tests rouges, commits test(…)
2. BackCodeur    — lots CA, CI, puis CB (« laisser sur Trello ») : aucun test modifié
3. BackReviewer  — §8, rapport docs/reviews/2026-12-24-import-t2.md
4. BackAli       — recette (§9) ; répétition et bascule par Manuel, hors de cette PR
```
Auteur : BackAli, 24/12/2026. Une ligne `HYPOTHÈSE:` signale ce que ni le code Symfony ni une décision ne disent.

## 1. Principe : tout reste dormant
- `IMPORT_T2_UPSTREAM=api:80` : Symfony sert les quatre routes. Rien ne change avant la commutation.
- Sans `INTERNAL_SECRET_IMPORT_TO_ATTACHMENT`, attachment-service démarre et répond 401 à tout appel sur `/internal/imports/**`. Même règle que board en T1 (I-ADR-10 point 1).
- Les droits SQL supplémentaires d'`attachment` ne sont pas accordés par défaut (§4).

## 2. Interdits
- Aucun `.env` lu ; rien sur la pile `taskora` (port 8080, conteneurs `taskora-*`) ; aucun appel à Trello réel.
- Aucune construction d'image ni pile compose sur le Mac ; tests ciblés en local, suites complètes et `compat` en CI.
- `frontend/nginx.conf`, `services/gateway/**`, `docker*/**` et `.github/**` ne sont pas modifiés ici : besoins écrits dans [import-t2.md](../ci/requests/import-t2.md).
- Aucun test existant modifié hors de la liste du §7. Aucun DDL sur `taskora`. Aucun appel réseau dans une transaction.

## 3. Comportement attendu

### 3.1 Contrôles communs aux quatre routes
Ordre : jeton (401, corps non lu) → identifiant de tableau → accès → corps (`transfer` seul) → effet.
- Tableau absent, à la corbeille, identifiant hors `INT` ou appelant non membre → **404** `Tableau introuvable.` (D-IMP-8). Membre sans droit de gestion → **403** `Seuls les administrateurs du tableau peuvent transférer les pièces jointes Trello.` `owner` et `admin` gèrent, comme `canManage`.
- L'accès est lu une fois par requête, comme Symfony. HYPOTHÈSE: un rôle retiré ou un tableau jeté pendant une passe n'arrête que la passe suivante (45 s au plus).
- Toute écriture ou lecture de la file porte `board_id = {id}` : un identifiant de fichier ne vient jamais du client.

### 3.2 `transfer`
1. Corps : 64 Kio au plus, sinon 400 `JSON invalide.` ; clé et jeton contrôlés comme `/check` (400).
2. La passe démarre un fichier tant que **40 s** ne sont pas écoulées, et traite **500 fichiers au plus**. HYPOTHÈSE: la borne de 500 n'existe pas chez Symfony ; le front reboucle, l'utilisateur ne voit rien.
3. Pour chaque fichier : place de téléchargement → prise → `bytes` > 100 Mio → échec sans appel ; sinon téléchargement vers `/tmp` → envoi à attachment-service → ligne `done`.
4. Résultats :

| Cas | Ligne | Réponse |
|---|---|---|
| copié | `done`, `attachment_id`, `error` nul | `transferred += {name, cardId}` |
| > 100 Mio annoncé, en-tête ou flux | `failed` `Plus de 100 Mo` | `errors` |
| 404 | `failed` `Introuvable sur Trello (supprimé ?)` | `errors` |
| autre statut | `failed` `Refusé par Trello (HTTP n)` | `errors` |
| réseau, redirection refusée, URL hors motif | `failed` `Téléchargement impossible (réseau)` | `errors` |
| 401 | `pending` | **422** immédiat ; les fichiers déjà copiés le restent |
| 429 | `pending` | fin de passe, `retryAfter` |
| attachment : 400, 413, 500, ou réponse inattendue | `failed` `Copie impossible (stockage)` (EI4) | `errors` |
| attachment : 503, connexion refusée, coupure, délai | `pending` | fin de passe, `retryAfter` 10 |
| attachment : 401 (secret refusé) | `pending` | **500**, un `ERROR` sans valeur : la file entière ne doit pas passer en échec pour une erreur de configuration |
| échéance de 45 s pendant le téléchargement (EI6) | `pending` | fin de passe |
| tous les fichiers en attente sont pris par une autre passe, ou place occupée | inchangée | `retryAfter` 5 |

5. HYPOTHÈSE: `retryAfter` hors 429. Le front boucle sans pause tant que `pending` > 0 ; sans ce délai, un second onglet interrogerait le service en continu. Le champ existe déjà et le front l'applique.
6. **Fichier trop lent (question Q-T2-1)**. À moins de 2,3 Mio/s, un fichier de 100 Mio ne tient jamais en 45 s : laissé `pending` à chaque passe, il bloquerait la file sans fin, car la file suit les `id`. HYPOTHÈSE: chaque échéance **subie par un fichier commencé dans les 5 premières secondes de la passe** est comptée dans la colonne `error` de la ligne, encore `pending` (`délai 1`, `délai 2`) ; la troisième le met en échec `Téléchargement impossible (réseau)`. Un fichier commencé plus tard n'est pas compté. Ni table ni colonne nouvelle ; Symfony ignore `error` sur une ligne `pending`.
7. **Durée** : le téléchargement s'arrête à 45 s de passe. L'envoi à attachment-service a son propre délai de 60 s, car jeter un fichier entièrement reçu obligerait à le reprendre. HYPOTHÈSE: une passe dure donc 45 s dans le cas courant et 105 s au pire, sous les 300 s de nginx (question Q-T2-2).

### 3.3 Prise unique (EI1)
- Table `import.file_claim` (T0). Prise de **120 s** par une instruction atomique : insérée, ou reprise si elle est expirée. Heures de la base (`UTC_TIMESTAMP(3)`), jamais de la JVM.
- Après la prise, la ligne est **relue** : si elle n'est plus `pending`, la prise est rendue et le fichier suivant est cherché.
- `done`, `failed` et le compteur de délai ne s'écrivent que si la prise appartient encore à la passe et que la ligne est `pending`. La prise est supprimée dans la même transaction.
- La prise est rendue sur tous les chemins (401, 429, exception). Après un arrêt brutal, elle expire. Chaque passe supprime d'abord les prises expirées, pour que V-I7 reste à 0.
- Une seule **place de téléchargement** pour tout le service : `/tmp` fait 210 Mio et compte dans la mémoire du conteneur ; deux fichiers de 100 Mio et un export de 20 Mio n'y tiendraient pas. La place est prise avant la prise du fichier, rendue après chaque fichier, et équitable entre les tableaux.

### 3.4 Copie idempotente chez attachment-service
- Clé `trello-file-<id>` ; reçu dans `attachment.import_file_receipt` (migration V4), écrit dans la transaction de la pièce jointe.
- Reçu présent → **200** avec le résultat enregistré, **sans lire le corps** ni toucher au stockage.
- Deux envois simultanés de la même clé : le perdant annule sa transaction, supprime ses objets et rend le résultat du gagnant (200).
- Même clé avec un autre `boardId`, `cardId` ou `trelloId` → 409, rien d'écrit.
- Si l'utilisateur a supprimé la pièce jointe entre-temps, `attachment_id` viole la clé étrangère : import-service écrit `done` avec `attachment_id` nul, l'état que `ON DELETE SET NULL` aurait donné.
- Copie : nom **brut** de la ligne dans `attachment.name` (Symfony ne passe pas par `basename`) ; clé de stockage construite sur ce nom sans NUL, `/` ni `\` (`a/b.png` → `ab.png`) ; type, extension et miniature selon les règles de T2 d'attachment.
- Une transaction : `attachment` (auteur ou nul, `created_at` = date Trello telle quelle), couverture si `cover`, image et carte sans couverture (`cover` mis à nul), liens Trello du tableau réécrits, reçu. **Ni historique, ni notification, ni événement** (IF19). HYPOTHÈSE: pas d'`AttachmentAdded` dans l'outbox, pour la raison d'I-ADR-10 point 6.
- Réécriture : motif de Symfony, dans les descriptions et commentaires **du tableau** seulement. Les identifiants des lignes concernées sont lus d'abord, puis chaque texte est lu, verrouillé et réécrit **un par un** : jamais plus d'un texte en mémoire.
- La carte doit exister et appartenir à `boardId`, l'auteur doit exister : sinon 400, rien d'écrit. Carte à la corbeille ou archivée : acceptée (EI8).
- Échec après stockage → objets supprimés, 500.

### 3.5 `retry` et `GET`
- `retry` : une seule instruction, les 100 premiers échecs par `id` ; `error` effacé, donc le compteur de délai aussi.
- `stats` et 100 premiers échecs `{id, name, error, cardId}` ; aucun autre fichier chargé.

### 3.6 « Laisser sur Trello » (`DELETE`)
1. Fichiers `pending` et `failed` lus par pages de **500**, triés par carte puis `id`. Chaque page est prise (mêmes prises), envoyée à board-service, puis supprimée de la file.
2. HYPOTHÈSE: un fichier en cours de copie dans une autre passe n'est pas abandonné ; il finit d'être copié et la réponse le compte encore en `pending`. Symfony, lui, pourrait produire un lien et une pièce jointe pour le même fichier.
3. board-service ajoute à chaque carte, en une transaction par page, le texte exact de Symfony : description épurée (`trim`), `\n\n---\n` si elle n'est pas vide, `Pièces jointes restées sur Trello :`, puis `- [nom](url)` par ligne.
4. Idempotent par contenu : une ligne déjà présente n'est pas répétée ; si la description se termine par cette section, les lignes s'y ajoutent sans second titre. Rien à ajouter → description inchangée.
5. Carte disparue → ignorée. Carte d'un autre tableau → 400, rien d'écrit. Description résultante de plus de 8 Mio → 400.
6. board en échec → 500, la file garde les fichiers non traités, un nouvel essai reprend. Limite de 45 s : au-delà, la réponse donne l'état restant.

### 3.7 SSRF et jeton
- Règles d'I-ADR-4 inchangées, prouvées cette fois **à travers la route** : motif d'URL recontrôlé au transfert (la ligne peut venir de Symfony), adresse publique, trois redirections HTTPS au plus, liste blanche `trello.com` et `api.trello.com`.
- **Redirection vers un hôte non Trello → refus sans connexion** (ID2) : le fichier passe en échec `Téléchargement impossible (réseau)`. Symfony suivait ces redirections sans `Authorization`. Si Trello redirige réellement vers son stockage, **aucun fichier ne serait copié** : question Q-T2-3, bloquante pour la bascule.
- Clé et jeton : en mémoire de requête, jamais dans la base, un journal, une réponse, un nom de fil, un corps ou un en-tête interne, ni un message d'exception.
- Journaux : id du tableau, id du fichier, résultat, durée. Jamais l'URL, le nom, la clé, le jeton.

## 4. Droits en base
| Compte | Ajout | Interrupteur |
|---|---|---|
| `import` | **aucun** : `SELECT`, `DELETE`, `UPDATE (status, error, attachment_id)` suffisent | — |
| `attachment` | `card` : `SELECT (description, cover_attachment_id)`, `UPDATE (description, cover_attachment_id, cover)` ; `comment` : `SELECT (id, card_id, content)`, `UPDATE (content)` | `ATTACHMENT_GRANT_TRELLO_FILES=on`, défaut `off` |
| `board` | **aucun** : `card` est déjà en lecture et écriture | — |

Sans l'interrupteur, la copie échoue en 500 et rien n'est écrit. Tout rejeu de `db-init` sans `on` retire ces droits.

## 5. Bornes
Règle générale, tirée de T1 : **rien de ce qui vient de Trello, du client ou de la base n'est gardé avant d'avoir été compté.** Chaque borne a un test à la limite et un test juste au-delà.

| Source | Borne | Au-delà |
|---|---|---|
| Corps de `transfer` | 64 Kio | 400 |
| Corps de `retry` et `DELETE` | jamais lu | — |
| Fichier Trello | 100 Mio, annoncés ou lus | échec, flux coupé au premier octet de trop |
| `Location`, en-têtes de Trello | bornes du client HTTP, 3 sauts | échec réseau |
| Corps de Trello autre que 200 | jamais lu | — |
| Réponse d'attachment et de board | 64 Kio | copie : `Copie impossible (stockage)` ; abandon : 500 |
| Fichiers d'une passe | 500 ; 40 s pour démarrer, 45 s de téléchargement | passe suivante |
| `failures` | 100 lignes, lues avec `LIMIT` | — |
| Page d'abandon | 500 fichiers, 45 s | état restant |
| Corps de `/internal/imports/files` | 100 Mio de fichier, 1 Mio pour le reste | 413 |
| Champs du formulaire | 8 parties, 4 Kio par champ, en-têtes de partie 8 Kio, `file` en dernier | 400 |
| Corps d'`abandon` chez board | 4 Mio, 500 fichiers, nom 255, URL 1000 | 413 ou 400 |
| Copies simultanées chez attachment | 1, attente 3 s | 503 |
| Texte réécrit | un à la fois | — |

## 6. Scénarios
Chaque test porte l'identifiant du scénario dans son `@DisplayName`.

### 6.1 Scénarios existants
| Scénario | Priorité | Tests attendus |
|---|---|---|
| SC-IMPORT-009 | critique | 5 fichiers, boucle jusqu'à `pending` 0 ; auteur, date, ordre des `id`, réponse exacte |
| SC-IMPORT-010 | important | messages exacts, les autres fichiers continuent |
| SC-IMPORT-011 | critique | 401 → 422 sans échec ni prise restante ; 429 : 30, 600 → 60, absent → 10 |
| SC-IMPORT-012, 026 | critique | par la route : URL et redirections hostiles, 0 connexion, `Authorization` jamais ailleurs |
| SC-IMPORT-013 | important | couverture, couverture déjà posée, liens `download` et `previews` en description et commentaire, autre tableau intact |
| SC-IMPORT-014 | important | `retry` 2 échecs ; `DELETE` 3 fichiers, texte exact |
| SC-IMPORT-015 | critique | les 4 routes × {non-membre 404, membre 403, corbeille 404, admin et owner 200} ; ni Trello ni attachment appelés |
| SC-IMPORT-008 | critique | clé et jeton absents de la base, des journaux, des réponses et des corps internes après succès, 401, 429, panne et exception |
| SC-IMPORT-021 | critique | 20 fichiers, 2 boucles simultanées, puis 2 prises concurrentes sur la même ligne (20 répétitions) : 20 copies |
| SC-IMPORT-022 | important | coupure entre la copie et `done` : 1 pièce jointe |
| SC-IMPORT-023 | critique | intégration : file au format de Symfony transférée ; résultat comparé à celui de `TrelloFileTransfer` (motif et textes tirés du PHP). Miroir complet : `compat` et répétition RB5 |
| SC-IMPORT-024 | critique | intégration : 10 fichiers dont 3 pris ; les requêtes exactes de Symfony voient les 10 et les traitent ; retour vers import-service : rien n'est recopié. Commutation réelle : répétition RB4 |
| SC-IMPORT-027 | important | Trello lent : réponse en 45 s au plus, ligne `pending`, reprise à la passe suivante |

### 6.2 Nouveaux scénarios

#### SC-IMPORT-053 — Aucune lecture non bornée (critique)
Étant donné, pour **chaque** source du §5, une entrée exactement à la borne puis d'un élément au-delà
Quand le service la reçoit
Alors la première passe, la seconde est refusée sans que la suite soit lue ; une source ajoutée plus tard doit entrer dans ce test paramétré
Validation : unitaire et intégration, trois services — Acceptation : octets et lignes lus comptés par le test, jamais déduits

#### SC-IMPORT-054 — Prise de fichier (critique)
Étant donné une ligne prise, une prise expirée, une prise d'un fichier déjà `done`
Quand une passe cherche un fichier
Alors la première est ignorée, la deuxième reprise, la troisième supprimée sans copie ; `done` écrit par une passe qui a perdu sa prise ne modifie aucune ligne
Validation : intégration — Acceptation : table `file_claim` vide en fin de passe, quel que soit le chemin

#### SC-IMPORT-055 — Fichier toujours trop lent (important, Q-T2-1)
Étant donné un fichier qui n'arrive jamais en 45 s, suivi d'un petit fichier
Quand trois passes se suivent
Alors le premier passe en échec à la troisième et le second est copié ; un fichier interrompu en fin de passe n'est pas compté ; `retry` remet le compteur à zéro
Validation : intégration, horloge réglable — Acceptation : la file finit toujours par se vider

#### SC-IMPORT-056 — Fermé sans secret, un secret par appelant (critique)
Étant donné attachment-service sans secret d'import, avec un secret court, ou égal à un autre
Quand on appelle `/internal/imports/files`, sous forme normale et encodée
Alors le service démarre, répond 401 sans lire le corps, et journalise le **nom** de la variable (`INFO` si absente, `ERROR` sinon) ; le secret de board est refusé ici et celui d'import sur les endpoints de stockage ; les autres chemins de `/internal/imports/**` → 404 avec le bon secret
Validation : sécurité — Acceptation : matrice complète

#### SC-IMPORT-057 — Formulaire interne contrôlé avant le stockage (critique)
Étant donné des champs absents, en double, inconnus, hors format, `file` avant un champ, une clé d'idempotence invalide, une carte d'un autre tableau, un auteur inconnu
Quand attachment-service les reçoit
Alors 400, aucun objet stocké, aucune ligne, aucun fichier temporaire restant, aucune valeur dans les journaux
Validation : API, sécurité — Acceptation : toute la table de cas

#### SC-IMPORT-058 — Copie idempotente (critique)
Étant donné une clé déjà traitée, puis 5 envois simultanés de la même clé (20 répétitions)
Quand attachment-service les reçoit
Alors une ligne, un original et au plus une miniature ; même résultat pour tous ; un rejeu ne lit pas le corps ; même clé pour une autre carte → 409
Validation : intégration, concurrence — Acceptation : objets comptés dans le stockage

#### SC-IMPORT-059 — Copie à l'identique de Symfony (critique)
Étant donné des noms avec `/`, `\`, NUL, sans extension, de 255 caractères, un faux PNG, un JPEG orienté, un auteur nul, une date hors de l'heure d'été
Quand les fichiers sont copiés
Alors nom, clé, type, taille, miniature, auteur et date sont ceux de `Uploads::storeLocal` et `TrelloFileTransfer::attach` ; aucune ligne dans `activity`, `notification` ni l'outbox
Validation : intégration — Acceptation : 0 écart

#### SC-IMPORT-060 — Transaction unique de la copie (critique)
Étant donné une panne après chaque écriture (pièce jointe, couverture, liens, reçu), puis un interblocage
Quand attachment-service copie un fichier
Alors rien n'est écrit et les objets sont supprimés ; l'interblocage est rejoué ; un nouvel envoi réussit
Validation : intégration — Acceptation : comptes de tables et d'objets inchangés après la panne

#### SC-IMPORT-061 — Réécriture sans perte (critique)
Étant donné une description modifiée par un utilisateur pendant la copie, un identifiant Trello cité hors d'une URL, 2 000 cartes qui citent le fichier
Quand les liens sont réécrits
Alors la modification de l'utilisateur est conservée, le texte hors motif est inchangé, un seul texte est en mémoire à la fois
Validation : intégration — Acceptation : textes exacts

#### SC-IMPORT-062 — Pannes d'attachment-service (critique)
Étant donné 400, 401, 413, 500, 503, une connexion refusée, une réponse perdue, une réponse de 1 Mio
Quand une passe copie un fichier
Alors le tableau du §3.2 s'applique ; aucune panne passagère ne met un fichier en échec ; aucun fichier temporaire ne reste
Validation : intégration — Acceptation : statut de ligne et réponse exacts

#### SC-IMPORT-063 — Place unique et disque borné (important)
Étant donné 4 tableaux transférés en même temps avec des fichiers de 100 Mio
Quand les passes tournent
Alors `/tmp` ne contient jamais plus d'un fichier ; chaque tableau avance ; l'import d'un export et `/check` restent servis
Validation : intégration — Acceptation : maximum mesuré sur le dossier temporaire

#### SC-IMPORT-064 — « Laisser sur Trello » sans perte ni doublon (critique)
Étant donné 1 200 fichiers sur 3 cartes, un fichier en cours de copie, puis une panne de board après la première page
Quand on abandonne, puis qu'on recommence
Alors chaque fichier apparaît une seule fois, chaque section n'a qu'un titre, le fichier en cours reste dans la file, aucun lien n'est perdu
Validation : intégration des deux côtés — Acceptation : textes exacts

#### SC-IMPORT-065 — `abandon` chez board (critique)
Étant donné le bon secret, un autre secret, une carte d'un autre tableau, une carte disparue, 501 fichiers, un champ inconnu
Quand board reçoit la requête
Alors 204, 401, 400, 204, 400, 400 ; rien d'écrit sur un refus ; ni historique, ni notification, ni événement
Validation : sécurité, intégration — Acceptation : matrice complète

#### SC-IMPORT-066 — Routage de T2 dans les deux sens (critique)
Étant donné `IMPORT_T2_UPSTREAM=import:8080`, puis `api:80`
Quand on appelle les 6 routes d'import
Alors les 4 routes de T2 suivent la clé et celles de T1 la leur ; l'état lu est le même des deux côtés
Validation : `compat`, répétition [Manuel] — Acceptation : 6/6 dans chaque sens

## 7. Tests existants devenus faux par construction (accord de Paul requis)
Aucune assertion n'est retirée. BackTesteur les adapte dans un commit séparé, `test(import): listes exactes de T2`.

| Test | Pourquoi | Modification |
|---|---|---|
| `ImportAuthIT#otherPaths` | les 4 routes de T2 sont servies : 401 sans jeton, et non plus 404 | retirées de cette liste ; reprises dans SC-IMPORT-015 et `ImportAuthCoverageIT` ; `/api/boards/1/trello-files/x` prend leur place |
| `TaskoraSchemaUntouchedIT` (attachment) | migration V4 | `import_file_receipt` et la version `4` ajoutées aux listes exactes |
| `TrelloImportSecretIT#abandonNotDeclared` (board, lot TB) | l'endpoint existe | 404 devient 400 (`files` vide) avec le secret ; le 401 reste |

`AttachmentDbPrivilegesIT` reste vrai : le nouvel interrupteur vaut `off`. Tout autre test rouge après le code : arrêt et demande écrite.

## 8. Lots et revue
| Lot | Qui | Fichiers | Ordre |
|---|---|---|---|
| TA, TI | BackTesteur | `services/attachment-service/src/test/**`, `services/import-service/src/test/**`, squelettes de signatures dans des fichiers **nouveaux** | 1 |
| CA, CI | BackCodeur | `src/main/**` des deux services | 2 |
| TB, CB | BackTesteur, BackCodeur | `abandon` : board-service, client et cas d'utilisation d'import-service | 3 |
| INF | Manuel | [import-t2.md](../ci/requests/import-t2.md) | hors de cette PR |

Revue : intégrité des tests ; chaque lecture du §5 suivie jusqu'à son compteur ; prise et transactions ; parité avec `TrelloFileTransfer` ligne à ligne ; journaux ; les deux `SecurityConfig`.

## 9. Critères de sortie
1. Scénarios critiques verts en CI, sauf les volets `compat` et répétition de SC-IMPORT-023, 024 et 066.
2. Revue sans bloquant, intégrité prouvée, §7 conforme à l'accord.
3. **Avant la bascule**, en plus : lot INF, mesure de mémoire d'`import` et d'`attachment` pendant 4 transferts de 100 Mio, répétition RB0–RB9, T1 d'import et T2, T4 d'attachment basculées, réponses à Q-T2-1 à Q-T2-3.

**Retour arrière avec un transfert en cours** : `IMPORT_T2_UPSTREAM=api:80`. La passe en cours finit dans import-service ; le front continue avec Symfony, qui ne voit pas les prises. Au plus un fichier copié deux fois (R-I5) : la place unique le garantit. Les reçus et les prises restent sans effet sur Symfony.

## 10. Questions pour Paul
| Réf. | Question | Appliqué en attendant |
|---|---|---|
| **Q-T2-1** | Un fichier qui ne tient jamais en 45 s doit-il finir en échec ? D-IMP-6 et SC-IMPORT-027 le laissent `pending` sans limite, ce qui bloque la file | échec à la troisième échéance (§3.2 point 6) |
| **Q-T2-2** | Accepter jusqu'à 105 s pour une passe quand le dernier fichier est déjà reçu ? D-IMP-6 dit 45 s | oui |
| **Q-T2-3** | Trello redirige-t-il ses téléchargements vers un hôte de stockage ? Si oui, faut-il ajouter cet hôte exact à la liste blanche, sans `Authorization` ? Vérifiable seulement avec un vrai compte (Q-I1) | refus (ID2) ; **bloque la bascule, pas la fusion** |
| **Q-T2-4** | « Laisser sur Trello » pendant une copie : laisser finir le fichier en cours ? | oui |
| **Q-T2-5** | Accord sur les tests du §7 | commit séparé, réversible |

## Précisions de BackAli (24/12/2026, après les tests rouges)
- **Trello muet 10 s avant l'échéance de la passe** : ce n'est pas l'échéance d'EI6. Échec `Téléchargement impossible (réseau)`, comme Symfony sur un délai ; non compté dans `délai n`.
- **`HttpTrelloClient#copy`** (code de T0) vide le reste d'un flux trop gros avant de se fermer : défaut réel, trouvé par `HttpTrelloClientDrainTest`, corrigé dans le lot CI.
- **Droits SQL absents** : 500, rien d'écrit, comme board en T1.

## Décisions de BackAli après la revue (27/12/2026, `0b083f2`)
- **B1** : après une transaction à l'issue inconnue, attachment-service relit le reçu avant de supprimer un objet. Reçu présent avec la clé écrite → succès, rien n'est supprimé. Reçu d'un autre envoi → objets supprimés, résultat du gagnant. Reçu absent → objets supprimés. Relecture impossible → rien n'est supprimé, 500 : un objet orphelin vaut mieux qu'un fichier perdu.
- **B2** : le filtre de formulaires de Spring MVC est coupé dans import-service. SC-IMPORT-053 couvre `PUT`, `PATCH` et `DELETE` urlencodés, sans jeton, sur toute route.
- **B3, B4** : corrigés par BackTesteur, sans changer d'exigence.
- **B5** : le fichier temporaire de téléchargement est créé en `0600` ; à confirmer par SonarCloud.
- **502 et 504 d'attachment** : comme 503 (`pending`, `retryAfter` 10). **404** : comme 401 (file intacte, 500, `ERROR`), car le contrat ne connaît pas de 404 ; il signale une écoute 8088 non déployée.
- **Écritures de la file** : `board_id` ajouté à chaque `UPDATE` (§3.1).
- **Fichier trop lent avec deux tableaux actifs en continu** : l'attente de la place peut empêcher le comptage. Accepté, joint à Q-T2-1.
- **Hors lot, à traiter à part** : board-service et identity-service n'ont pas non plus coupé ce filtre (lu, non essayé).

## Décisions de BackAli après la contre-revue (27/12/2026, `66697c8`)
- **N1** : la relecture du reçu après un échec est verrouillante (`LOCK IN SHARE MODE`). Elle attend une transaction encore en cours ; attente expirée = relecture impossible, rien n'est supprimé. Le rejeu ordinaire reste sans verrou.
- **N2** : les listes d'identifiants passent par des paramètres nommés (`IN (:ids)`), le texte SQL redevient constant. Aucune exclusion Sonar.
- **N3** : flux de la partie `file` ouvert dans un `try`-avec-ressources ; `equal` renommé (HYPOTHÈSE : règle sur les noms proches d'`equals`) ; `partHeadersAtBound` reçoit une assertion explicite (HYPOTHÈSE : règle sur les tests sans assertion).
- **Tests d'abandon** : une prise détenue ou reprise par une autre passe, et une ligne devenue `done`, doivent faire échouer un code qui ne filtre ni `owner` ni statut. `silentBoard` exige 500 quand aucune page n'est écrite.
- **Contrôle d'intégrité** : motif `':(glob)services/*/src/test/**'`. La forme `services/*/src/test` ne compare aucun fichier.
- **Q-T2-6 (Paul)** : une carte dont la description dépasserait 8 Mio (environ 27 000 liens) fait échouer « Laisser sur Trello » à chaque essai, pour sa page et les suivantes. Accepté en l'état faute de réponse.

## Verrous et tests ajoutés (27/12/2026, après la fusion de la PR #98)
- **M1, M2** : corrigés selon I-ADR-14 point 6. Tests à travers l'application : `TrelloAbandonLocksIT`, `TrelloAbandonTailLocksIT` (SC-IMPORT-021 et 064).
- **SC-IMPORT-066, côté service** : `TrelloRoutingStateIT`. **SC-IMPORT-023, sens inverse** : `TrelloCrossWritesIT` et, chez attachment, `TrelloImportAfterSymfonyIT`. **SC-IMPORT-024, commutation pendant une copie** : `TrelloSwitchDuringCopyIT`.
- Le comportement de Symfony y est lu dans le PHP puis réécrit en SQL et en Java : une erreur de lecture passerait inaperçue. Le miroir contre Symfony exécuté et la commutation réelle restent à faire : [import-t2.md](../ci/requests/import-t2.md) IT2-3 et IT2-4.

## Q-T2-3 : redirection des téléchargements de Trello

**Ce que le dépôt prouve : rien sur le comportement réel.**

| Source | Ce qu'elle dit |
|---|---|
| `TrelloFileTransfer.php`, `client()` | un commentaire, « Trello **may** redirect downloads to its storage », et jusqu'à 3 redirections HTTPS suivies vers tout hôte. Aucun hôte n'est nommé |
| `backend/tests` | aucun test du transfert |
| `HttpTrelloClientTest`, `TrelloTransferSsrfIT` | le refus d'import-service, contre un Trello simulé |
| Documentation | la question posée (revue de T0, décisions), jamais une observation |

Un transfert réussi par Symfony ne répondrait pas non plus : Guzzle suit la redirection sans l'écrire nulle part.

**Réponse du 29/12/2026 : pas de redirection** (trois pièces, `statut 200` seul ; D-QT23 dans [decisions.md](decisions.md)). La bascule n'est plus bloquée par cette question.

### Vérification par l'utilisateur
À faire par l'utilisateur seul, dans son Terminal (zsh). Le jeton est saisi sans affichage : il n'est ni dans l'historique, ni dans la liste des processus, ni dans un fichier. Seuls les statuts et les noms d'hôtes sont affichés ; le fichier téléchargé est jeté.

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

### Liste sûre si la réponse est oui
- Hôtes de départ inchangés : `trello.com` et `api.trello.com`, seuls à recevoir `Authorization`.
- Seconde liste, **pour les redirections seulement** : les noms exacts observés, écrits dans le code. Jamais de joker (`*.amazonaws.com`, `*.cloudfront.net`), jamais de suffixe, jamais une propriété d'exploitation.
- Un nom propre à Trello (`<seau>.s3.amazonaws.com`) convient. Un nom partagé par tous les clients d'un hébergeur (`s3.amazonaws.com`, `s3.<région>.amazonaws.com`) ne convient pas seul : exiger aussi le premier segment du chemin (le seau), à relever alors par un second essai.
- **Ajouter l'hôte à `ALLOWED_HOSTS` serait une faute** : `HttpTrelloClient#exchange` envoie `Authorization` à chaque saut, le jeton partirait chez l'hébergeur. Il faut d'abord un test rouge « aucun `Authorization` hors de Trello », puis deux listes distinctes.
- Inchangés : HTTPS, port implicite, adresses publiques seulement, 3 sauts, 100 Mio, 45 s, aucune adresse dans les journaux (elle porte une signature).
