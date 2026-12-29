# Répétition RB0 à RB9 de la bascule de la gateway (29/12/2026)

Workflow `rehearsal-gateway`, run 52453305248, pile jetable du runner : RB0 à RB9 et PANNES réussies. Lu par `go-gateway.sh` (porte 3). Remplace, pour les scripts actuels, la répétition du 28/12.

REPETITION_GATEWAY=REUSSIE
REPETITION_GATEWAY_COMMIT=bb47b1de5f0e2ec96fe4be2fe1f8a4a0749b819e

Code joué : identique à celui de la production (`16946a84b529a5e5fc88320e845e84dbbf310c60`) sur les chemins comparés par le go.

Mesures : requêtes en vol terminées en 4,7 s (commutation), 5,0 s (rechargement de `web`) et 6,1 s (arrêt de la gateway), pour 30 s au plus ; `board` recréé joint 6,3 s après sa recréation, dont 6,2 s de démarrage ; pic mémoire de la gateway 219 Mio en fin de RB7.
