# Répétition RB0 à RB9 de la bascule de la gateway (28/12/2026)

Workflow `rehearsal-gateway`, run 52256323011, pile jetable du runner : RB0 à RB9 et PANNES réussies, 0 échec. Lu par `go-gateway.sh` (porte 3).

REPETITION_GATEWAY=REUSSIE
REPETITION_GATEWAY_COMMIT=081627c8daa07d373bd424f35625f1609b28e276

Mesures : requêtes en vol terminées en 4,3 s (commutation), 4,7 s (rechargement de `web`) et 5,9 s (arrêt de la gateway), pour 30 s au plus ; `board` recréé joint 3,8 s après sa recréation, dont 3,7 s de démarrage ; aucun POST exécuté deux fois ; pic mémoire de la gateway 203 Mio en fin de RB7.
