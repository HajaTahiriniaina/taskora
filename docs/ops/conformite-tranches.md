# Conformité des tranches basculées

Lu par `go-gateway.sh` (porte 2) pour les tranches dont le script ne pose pas de marque. Attachment T1 à T4 n'est pas ici : ses marques `atN-conforme.txt` font foi.

Une ligne s'ajoute **après** l'essai réel et le contrôle vert de la tranche, jamais avant. Forme : `CONFORME <tranche> <référence>` ; pour les tranches dont la bascule enregistre son instant (notification, import) : `CONFORME <tranche> T0=<instant du fichier T0> <référence>`. Une nouvelle bascule change T0 : la ligne est à refaire.

`import-T2` n'est exigée que si elle est routée vers import-service : l'agent DevOps l'ajoute alors par PR dès que son contrôle d'essai est `CONFORME`, avec le T0 transmis par l'utilisateur ([commandes-gateway.md](commandes-gateway.md) §2).

CONFORME identity reviews/2026-12-07-bascule-identity-t1.md
CONFORME board-T1 reviews/2026-12-07-bascule-identity-t1.md, tranches suivantes basculées ensuite
CONFORME board-T2 ops/reprise-2026-12-23.md
CONFORME board-T3 ops/reprise-2026-12-23.md
CONFORME board-T4 ops/reprise-2026-12-23.md
CONFORME board-T5 specs/decisions.md, D-SURV-ESSAI
CONFORME notification-T1 T0=2026-12-24T09:40:57Z ops/reprise-2026-12-23.md
CONFORME notification-T2 T0=2026-12-27T12:46:50Z ops/reprise-2026-12-23.md
CONFORME notification-T3 T0=2026-12-28T17:47:35Z specs/decisions.md, D-NT3-CONFORME
CONFORME import-T1 T0=2026-12-29T05:49:39Z specs/decisions.md, D-I1-CONFORME
CONFORME import-T2 T0=2026-12-29T10:58:04Z specs/decisions.md, D-I2-CONFORME
