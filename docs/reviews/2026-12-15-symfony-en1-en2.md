# Revue EN1/EN2 Symfony (PR #54, branche fix/symfony-notification-en1-en2)

Périmètre : tests 8f61993, correctif 5c0f887 (`backend/src/Service/Trash.php`, `backend/src/Controller/NotificationController.php`).
Références : cadrage phase 5 (EN1/EN2, SC-NOTIF-022), notification-migration.md §2, D-NOTIF-7.

## 1. Verdict

**Aucun point bloquant.** Correctif exact, limité à EN1 et EN2, sans effet de bord sur les autres appelants.

## 2. Outils

Projet PHP : les outils Java ne s'appliquent pas. Pas de Docker, donc la suite PHPUnit (base MySQL) n'a pas été exécutée par la revue : l'exécution reste celle de la CI de la PR.

| Contrôle | Résultat |
|---|---|
| `php -l` Trash.php, NotificationController.php | aucune erreur de syntaxe |
| PHPStan | non installé dans `backend/vendor` (seul `phpunit` l'est) : non exécuté |
| PHPUnit | non exécuté localement (base requise) ; à voir en CI |

## 3. Intégrité des tests

- `git diff 8f61993 HEAD -- backend/tests` : vide, sauf l'ajout du fichier de test lui-même dans 8f61993 (rien après lui).
- `git diff origin/main HEAD --name-status -- backend/tests` : une seule ligne, `A backend/tests/Controller/NotificationEn1En2Test.php`. Aucun test existant touché.
- Aucun `@Disabled`, skip, seuil ou exclusion ajouté.

## 4. Les tests couvrent-ils EN1 et EN2 ?

Oui, avec des assertions strictes :
- EN1 : jeu de données `board_invite`, `member_joined`, `member_removed`, destinataire. Read : 200, corps `read` true, `is_read` = 1 en base. DELETE : 204, ligne absente en base. Un témoin avec carte (`card_assigned`) garde 200/204.
- EN2 : le compte tiers reçoit 404 avec le corps exact `{"error":"Ressource introuvable."}` en read et en DELETE, avec et sans carte. La ligne reste inchangée (`id`, `is_read` = 0). Le test d'indistinguabilité compare le triplet (statut, corps, Content-Type) de la notification d'un autre à celui d'un id inexistant (999999).
- Non complaisant : les valeurs sont relues en SQL, le corps est comparé en égalité stricte. Aucune assertion ne passerait sur un 500. EN3 et EN4 ne sont pas testés, ce qui est conforme au périmètre.

## 5. Correctif

- `Trash::isTrashed` : la branche `method_exists($o, 'getCard')` passait `null` à `isTrashed(object)`. C'est un `TypeError` qui donne un 500 pour toute notification sans carte (cause d'EN1). Elle devient `null !== ($c = $o->getCard()) && self::isTrashed($c)`. C'est correct : un objet sans carte n'est pas dans la corbeille.
- Entités ayant `getCard()` : seule `Notification` retourne `?Card`. `Activity`, `Attachment`, `ChecklistItem`, `Comment`, `CustomFieldValue` et `TrelloImportFile` ont `getCard(): Card`, non nul. Leur chemin est donc identique à avant et la branche `null` ne s'y déclenche jamais. Pour elles, il n'y a pas de changement de comportement. Avant, `Notification` avec carte nulle donnait un `TypeError`.
- Appelants de `isTrashed` : `ApiController::find` (l. 58), `ApiController::findForMember` (l. 86), `Trash::restoreCard` (liste), et la récursion interne. `TrashController` ne l'utilise pas directement. Seul changement observable : `find(Notification, id)` d'une notification sans carte renvoie l'objet au lieu de lever un 500. `findForMember` n'a pas de chemin vers `Notification` sans carte non nulle (pas de régression).
- `NotificationController` (read et delete) : `NotFoundHttpException(BoardAccess::RESOURCE_NOT_FOUND)` pour un autre destinataire. Le message est identique à celui de `find` pour l'inexistante (« Ressource introuvable. »). `ApiExceptionListener` reprend `getMessage()` pour les statuts < 500 : le corps est donc identique.
- EN3 (carte en corbeille, 404 « Cet élément est dans la corbeille. » avant le contrôle du destinataire) et EN4 (id non numérique) restent inchangés, comme voulu.
- Cohérence avec notification-service : le service ne porte qu'une ébauche (le seul texte repéré est l'assertion `{"error":"Ressource introuvable."}` d'un test). Le message 404 attendu est le même. Aucune divergence.

## 6. Risques de déploiement

- Faible. Quelques lignes, aucune migration ni changement de schéma ou de route.
- Effet visible côté client : les notifications `board_invite`, `member_joined`, `member_removed` deviennent marquables lues et supprimables (200/204 au lieu de 500). La notification d'un autre passe de 404 `Erreur` à 404 `Ressource introuvable.`. Un client qui dépendrait de l'ancien texte `Erreur` est improbable.
- Le correctif doit partir avec le prochain déploiement d'`api` (D-NOTIF-7, sous-question). Sans lui, un retour arrière de T1 réintroduit EN1.
- À confirmer en CI : la suite PHPUnit complète verte (la revue n'a pas pu l'exécuter).

## 7. Points non bloquants

1. PHPStan non installé dans `backend/vendor` : l'analyse statique n'a pas pu servir. À signaler à BackAli comme manque d'outillage, non bloquant pour ce correctif.
2. Le test `testRecipientMarksCardlessNotificationRead` vérifie `is_read` par `countSql` : cela marche, mais `row()` offre une lecture plus explicite. Cosmétique.
3. La branche `method_exists($o, 'getCard')` reste fragile par conception (duck typing). Une interface explicite serait plus sûre. Hors périmètre, à traiter à part.
4. Le 404 « Erreur » devenu « Ressource introuvable. » : le front ne s'appuie pas dessus (non vérifié côté frontend). À confirmer par Paul si besoin.
