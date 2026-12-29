# Plan — bascule de la gateway (phase 7, G1) : tout `/api/` passe par elle

Auteur : Manuel (DevOps), 28/12/2026. Statut : **plan et scripts, rien n'est lancé en production**. Références : [ordre de travail G1](../specs/phase-7-gateway-workorder-g1.md) (§8, R5), [enchaînement des bascules](plan-enchainement-bascules.md), [revue INF](../reviews/2026-12-27-gateway-inf.md), [decisions.md](../specs/decisions.md) (23 au 28/12).

Blocs à coller : [commandes-gateway.md](commandes-gateway.md). Scripts : [`go-gateway.sh`](scripts/go-gateway.sh), [`check-gateway.sh`](scripts/check-gateway.sh), [`retour-gateway.sh`](scripts/retour-gateway.sh) (fonctions : `commun-gateway.sh`, `session.sh`). Répétition : [`rehearsal-gateway.sh`](scripts/rehearsal-gateway.sh), workflow `rehearsal-gateway`.

Une seule clé change : `API_GATEWAY_UPSTREAM` (`legacy` puis `gateway:8080`). Aucune donnée, aucun service recréé à la bascule ; `/uploads/`, le statique et l'écoute interne 8088 ne passent pas par la gateway.

## 1. Préalables

| # | Préalable | Contrôlé par |
|---|---|---|
| 1 | Déploiement commun fait avec une image de `web` qui connaît `API_GATEWAY_UPSTREAM` et un checkout qui contient `services/gateway` | `go`, portes 2 et 3 |
| 2 | Notification T1 à T3, attachment T1 à T4, import T1 basculées et **prouvées conformes** ; board T1 à T5 et identity. Import T2 : `api:80` ou `import:8080`. Preuves : marques `atN-conforme.txt` (attachment) ; lignes de [conformite-tranches.md](conformite-tranches.md) pour les autres, portant le T0 de la bascule pour notification et import | porte 2 |
| 3 | `GATEWAY_LOGIN_LIMIT=off` (E9 se commute un autre jour, workorder §8.5) | porte 2 |
| 4 | `COMMIT_ATTENDU` : checkout de production à ce commit, sources propres ; image étiquetée avec lui (`SOURCE_REVISION`), étiquette relue sur le conteneur ; `unknown` refusé | portes 3 et 5 |
| 5 | Compte rendu `docs/reviews/<date>-repetition-gateway.md` portant `REPETITION_GATEWAY=REUSSIE` et `REPETITION_GATEWAY_COMMIT=<commit joué>`, ce commit ayant le même code que le déploiement et les mêmes scripts **de la bascule** (`REP_SCRIPTS` de `commun-gateway.sh` : go, check, retour, commun-gateway, session, pré-contrôle). Aucune dispense | porte 3 |
| 5 bis | Parcours e2e absents (§8) écrits et verts **avant** la bascule (décision de Paul, 28/12) | revue, non jugé par le script |
| 6 | Services sains, 0 redémarrage, démon Docker stable depuis 24 h (ou redémarrage voulu déclaré, §3), 5 Gio libres ; dernière heure : 0 réponse 5xx, 0 `ERROR`, 0 envoi `FAILED` | portes 1 et 4 |
| 7 | Mémoire de Docker : la gateway ajoute au plus 512 Mio aux besoins du déploiement commun (10 Gio alloués avec import) ; la prise des références `verify` démarre en plus un conteneur à la fois (jusqu'à 1536 Mio pour import) | affichée par la porte 3, **non jugée** |
| 8 | Accord de l'utilisateur (U-G1-1 : essai réel, sans attente fixe, D-SURV-ESSAI) | — |

## 2. Variables du `.env` racine (l'utilisateur seul) et redémarrage du Mac

| Variable | Valeur | Quand |
|---|---|---|
| `COMPOSE_PROFILES` | **inchangée** : ne pas y ajouter `gateway` | — |
| `COMPOSE_FILE` | inchangée (celle posée par le déploiement commun : stockage, sorties) | — |
| `API_GATEWAY_UPSTREAM` | `gateway:8080` après la bascule ; `legacy` après un retour | après |

La gateway est créée par son profil : `docker compose --profile gateway up -d --no-deps gateway`. `API_GATEWAY_UPSTREAM` du `.env` ne commute rien : elle ne sert qu'à créer le fichier d'amonts d'un volume neuf.

**Après un redémarrage du Mac** : le conteneur `gateway` a `restart: unless-stopped` (porte 3 et porte 5), Docker le relance donc seul avec `web` et les services, sans profil ; le choix `gateway:8080` est gardé sur le volume. Tant que la gateway n'est pas `healthy` (environ 40 s), `/api/` répond 502 ou 503. Deux cas ne le relancent pas : un conteneur arrêté à la main avant le redémarrage, ou supprimé (`docker compose down`, nettoyage). Alors `/api/` répond 502 ou 504 jusqu'à la commande ci-dessus, lancée depuis le checkout de production, ou jusqu'au retour arrière (§5). Après un redémarrage, lancer `check-gateway.sh sonde`.

## 3. Ordre

Depuis un worktree à jour (jamais depuis le checkout de production) :

`COMMIT_ATTENDU` est le commit noté au déploiement commun (`commit=` de `dc-etat.txt`, 40 caractères), celui que la répétition a joué ou un commit de même code. Il n'est pas relu sur le checkout : la porte 3 vérifie que le checkout y est toujours. `DRY=1` ne lit que les portes. `PREPARE=1`, facultatif et à l'avance, construit et démarre la gateway sans la router. Un bloc par commande, à coller un par un, en lisant le résultat avant de passer au suivant.

Lire le commit (il doit s'afficher) :

```bash
export COMMIT_ATTENDU="$(sed -n 's/^commit=//p' "$HOME/taskora-backups/deploiement-commun/dc-etat.txt")"; echo "commit $COMMIT_ATTENDU"
```

Portes seules :

```bash
DRY=1 bash docs/ops/scripts/go-gateway.sh
```

Préparer sans router (facultatif) :

```bash
PREPARE=1 bash docs/ops/scripts/go-gateway.sh
```

Basculer :

```bash
bash docs/ops/scripts/go-gateway.sh
```

Après l'essai (§4) :

```bash
bash docs/ops/scripts/check-gateway.sh essai
```

Après un redémarrage **voulu** du Mac ou de Docker, moins de 24 h avant : coller d'abord la ligne ci-dessous avec l'heure réelle du Mac (deux au plus, séparées par une virgule : Mac, puis Docker). Sans redémarrage voulu, ne rien poser ; la retirer ensuite par `unset REDEMARRAGE_VOULU`.

```text
export REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM"
```

Toute la sortie du go est gardée dans `~/taskora-backups/bascule-gateway/go-<date>.log`, même si le terminal se ferme.

Ce que fait `go-gateway.sh` :
1. portes 1 à 4 (§1) ;
2. construit la gateway avec `SOURCE_REVISION`, la (re)crée **non routée** (`docker compose --profile gateway up -d --no-deps gateway`), attend `healthy`, relit l'étiquette et la politique de redémarrage, exige que ses 15 amonts effectifs soient ceux de `web` ;
3. sauvegarde complète, identifiants des conteneurs, amonts, réponses 401 anonymes d'une route par famille (référence), `verify=baseline` de board, attachment, notification et import, avec leurs invariants attendus à zéro (`invariants_nuls`, `commun-gateway.sh`) ;
4. `taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080` (refusé si la gateway n'est pas `UP`), puis 60 s avec des sondes à 10/s et une sonde courte de la gateway toutes les 3 s ;
5. contrôles à chaud (`check-gateway.sh chaud`) : sonde courte, étiquette de l'image, conteneurs, amonts, 401 identiques à la référence, 0 réponse 5xx, 0 `ERROR`, aucune erreur d'amont de la gateway, pic mémoire sous 80 % de `mem_limit`, 0 envoi `FAILED`.

## 4. Essai utilisateur, écran par écran

Recharger la page (Cmd+Maj+R). `check-gateway.sh essai` cherche chaque ligne **dans le journal de la gateway**, avec la famille attendue.

| Écran | Gestes | Trace exigée |
|---|---|---|
| Connexion | se déconnecter, se reconnecter | connexion 200 |
| Profil | enregistrer le nom | `PATCH /api/me` 200 |
| Accueil | afficher les tableaux | `GET /api/boards` 200 |
| Tableau | créer une carte ; créer une étiquette | 201, 201 |
| Carte | commenter ; joindre un document bureautique (`.docx`, `.odt`, `.rtf`) ; le télécharger ; ouvrir son aperçu | 201, 201, 200, 200 |
| Corbeille | mettre la carte à la corbeille puis la supprimer définitivement | suppression |
| Notifications | « tout marquer comme lu » | 200 |
| Profil, notifications du navigateur | activer ce navigateur (envoyer un test et voir la bannière : à noter au compte rendu) | abonnement 201 |
| Import Trello | importer un export JSON (crée un tableau, à supprimer ensuite) | 201 |

Non exigés par le script, à regarder : déplacer une carte entre listes, inviter un membre avec un second compte, image collée dans un commentaire et miniature (`/uploads/`), fichiers importés (`trello-files`, sur Symfony tant qu'import T2 n'est pas basculée).

Le contrôle `essai` ajoute à `chaud` les `verify=check` des quatre services. Une hausse limitée à V-N4 et V-N5 de notification (usage normal) n'est pas rouge. Code 0 : conforme ; 2 : essai incomplet (finir et relancer, aucun retour) ; 1 : rouge.

**Conforme = contrôles à chaud verts, essai réel fait, contrôle complet vert.** Aucune attente à durée fixe.

## 5. Retour arrière

```bash
bash docs/ops/scripts/retour-gateway.sh
```

À défaut, depuis le checkout de production :

```bash
docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy
```

Une commande, gateway arrêtée ou non ; les clés de tranche gardent leur valeur.

**Automatique** : `go-gateway.sh` après la commutation (contrôle rouge, gateway muette, Ctrl-C même double, terminal fermé) ; `check-gateway.sh` sur tout rouge tant que la gateway est routée (`RETOUR_AUTO=0` pour seulement l'annoncer). Une lecture en échec (journal, amonts, base, mémoire) est rouge. Exception : `chaud` lancé plus de 15 min après T0 annonce seulement le retour si la gateway et `/api/` répondent. Les refus 400, 409 et 422 d'un utilisateur, journalisés « Uncaught » par Symfony, sont écartés (`sans_4xx`).

### Critères de retour
- un 502, 503 ou 504 émis par la gateway sans service arrêté, toute réponse 5xx (hors 503 « import déjà en cours ») ;
- gateway sans réponse en 3 s, arrêtée ou **figée**, redémarrée ou tuée (OOM) ;
- une réponse 401 anonyme différente d'avant, un écran qui ne marche plus, une réponse perdue ;
- un invariant `verify` en hausse, un envoi `FAILED`, une ligne `ERROR`, un autre amont modifié.

### Gateway figée sans être arrêtée
Un processus figé accepte encore les connexions : `/api/` attend alors jusqu'au délai de lecture de nginx (300 s), sans 502, et Docker ne redémarre pas un conteneur `unhealthy`. Détection : `bash docs/ops/scripts/check-gateway.sh sonde` (quelques secondes, retour automatique). **Limite connue, acceptée (Paul, 28/12) : sonde à la demande seulement.** Rien ne surveille en continu après le contrôle : à la moindre page qui tourne sans fin, lancer la sonde. Les requêtes parties avant le retour restent en attente ; `docker compose --profile gateway kill gateway` les libère (502), après le retour. Une écriture en attente a pu ou non être exécutée.

Toute mise à jour de la gateway suit : `legacy`, recréation, `healthy`, `gateway:8080`.

## 6. Durée (estimation, non mesurée sur le Mac)

| Étape | Durée | Coupure |
|---|---|---|
| Portes | 1 min | aucune |
| Construction de la gateway (à l'avance avec `PREPARE=1`) | 3 à 10 min à froid | aucune |
| Sauvegarde, références, quatre `verify` | 2 à 5 min | aucune |
| Bascule et contrôles à chaud | 2 min | aucune attendue (rechargement de nginx) |
| Essai | 10 min | — |
| Contrôle complet | 2 à 3 min | — |
| Retour | moins de 10 s | aucune attendue |

Les valeurs mesurées en répétition sont dans le résumé du workflow `rehearsal-gateway`.

## 7. Répétition RB0 à RB9 (CI, pile `taskora-gw-rehearsal`)

| Étape | Contenu |
|---|---|
| RB0 | pile du commit joué, toutes les tranches basculées, jeu de données ; blocs de ce plan collables en zsh |
| RB1 | portes et refus (tranche sans preuve, compte rendu absent ou d'un autre code, commit absent ou faux, sources modifiées, pas de redémarrage automatique, image `unknown`, tranche non basculée, E9 actif), `DRY`, `PREPARE` |
| RB2, RB3 | bascule avec sondes authentifiées (0 hors 200, au plus 5 sans réponse par route) ; essai par l'API, contrôle ; 413 JSON au-delà de 2 Mo sur board et notification, sans atteindre la gateway |
| RB4, RB5, RB6 | retour (SC-GW-010), carte écrite par la gateway relue en direct, 401 identiques ; mêmes gestes en direct ; `verify` des quatre services ; invariant non nul = arrêt |
| RB7 | seconde bascule à la sortie coupée, journal relu ; commutation d'une tranche (SC-GW-028) ; écritures et lecture en vol pendant une commutation, un rechargement de `web`, un arrêt de la gateway, terminées en 30 s au plus (SC-GW-027) ; `board` recréé avec une autre adresse, délai depuis la recréation (démarrage de `board` déduit, 15 s au plus), aucun POST exécuté deux fois (SC-GW-021) ; E9 |
| RB8, RB9 | journaux sans secret, jeton ni e-mail ; nettoyage |
| PANNES | gateway figée ; arrêtée avec `web` redémarré ; contrôle tardif sans retour ; journal illisible sur un T0 neuf ; fichier d'amonts illisible au démarrage ; script interrompu (simple et double Ctrl-C) |

Une répétition verte écrit `compte-rendu.md` (les deux lignes exigées par la porte 3), à reporter dans `docs/reviews/`.

Le job `gateway-memory` du même workflow rejoue la charge de SC-GW-022 et affiche le `mem_limit` conseillé (1,3 × pic). `mem_limit` reste à 512 Mio (décision de Paul, 28/12 : 384 Mio n'est pas mesuré).

## 8. Parcours e2e encore absents (à écrire avant la bascule, décision de Paul du 28/12)

Aucune suite Playwright n'appelle ces familles ; elles ne sont prouvées que par les tests des services, `gateway-compat` et cette répétition (API, sans navigateur). `import T2` n'a même pas de geste dans la répétition (lecture de `trello-files` sur Symfony seulement).

| Famille | Parcours à écrire | Qui écrit | Ce que Manuel doit fournir |
|---|---|---|---|
| Attachment T3 | joindre un document bureautique, ouvrir l'aperçu PDF | pôle front (FrontPierre, FrontTesteur) | rien de plus : `converter` est dans la pile |
| Notification T2 | activer le navigateur, envoyer un test, désactiver, retirer un appareil | pôle front | clés VAPID jetables et service push simulé dans le job |
| Import T1 | vérifier les accès, importer un export, voir le tableau créé | pôle front | faux Trello sur le réseau de sortie, export synthétique |
| Import T2 | transférer les fichiers, reprendre un échec, abandonner | pôle front (bloqué par Q-T2-3 côté BackAli avant la bascule) | faux Trello servant des fichiers |

Le pôle back n'a aucun code à écrire pour ces parcours.
