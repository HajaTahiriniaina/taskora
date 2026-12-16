# Demande CI — attachment-service, tranche T3 (BackAli, 16/12/2026)

Destinataire : Manuel. Ordre de travail : [phase-4-attachment-workorder-t3.md](../../specs/phase-4-attachment-workorder-t3.md). Branche : `feat/attachment-t3`. Aucune modification de nginx ni de compose demandée (emplacement T3, `ATTACHMENT_T3_UPSTREAM`, réseau `converter` et `GOTENBERG_URL` déjà sur `main`).

## 1. Jobs existants
- `attachment-service`, `attachment-security`, `attachment-quality` : `./mvnw -B -ntp -pl attachment-service -am verify`, inchangé ; les classes `*IT` et `*Test` de T3 y tournent d'office.
- **Nouvelle image Testcontainers** : `GotenbergRealConversionIT` démarre `gotenberg/gotenberg:8@sha256:53073e798c8ef39ea2187e44cb67bab77894ea2509100b94c4fe3b461f7b2996` (même empreinte que `converter` de compose, environ 1,5 Gio). À ajouter au préchargement ou au cache d'images du runner si le job en a un ; espace disque du runner à vérifier. Aucune dépendance Maven ajoutée (client HTTP du JDK).

## 2. `attachment-compat` : passes T3 (nouveau)
Sur le modèle des passes T1/T2, pilote `local` **et** émulateur S3, `converter` démarré (profil par défaut) :
1. Passe « T3 commutée » : `taskora-upstream set ATTACHMENT_T3_UPSTREAM=attachment:8080` (T1 et T2 sur `attachment:8080` aussi), puis
   `T3_MIRROR: T3MirrorCompatibilityTest,T3RollbackInteropCompatTest`
   `T3_SWITCHED: AttachmentRoutingT3CompatTest`
2. Volet « Gotenberg arrêté » de `T3MirrorCompatibilityTest` : `docker compose stop converter` puis `start` (propriété `-Dcompat.converter.control=compose`, ou étape dédiée du workflow ; le test indique la forme attendue).
3. Passe « retour de T3 » : `ATTACHMENT_T3_UPSTREAM=api:80`, `AttachmentRoutingT3CompatTest` rejoué (sens Symfony).
4. Garde « tests T3 réellement exécutés » (nombre de tests > 0 par classe) ; contrôle de fuite étendu : aucun nom de fichier, aucune clé, aucune URL de Gotenberg dans les lignes `INFO` d'`attachment` après la passe 1.
5. Tant que ces passes n'existent pas, SC-ATTACH-058 et 059 restent `écrits` (pas `verts`).

## 3. Espace temporaire (information)
T3 ajoute au plus 2 × (100 Mio d'original + 100 Mio de PDF) dans `/tmp` (DV-26, DV-27). Le contrôle d'espace libre au démarrage (`N × 2 × 105 Mo`) n'est pas modifié : prévoir au moins 1,3 Gio libres sur `attachment_tmp` en exploitation.
