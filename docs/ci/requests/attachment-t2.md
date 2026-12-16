# Demande CI — attachment-service, tranche T2 (BackAli, 16/12/2026)

Destinataire : Manuel. Ordre de travail : [phase-4-attachment-workorder-t2.md](../../specs/phase-4-attachment-workorder-t2.md). Branche : `feat/attachment-t2`. Aucune modification de nginx ni de compose demandée (emplacement T2 et `ATTACHMENT_T2_UPSTREAM` déjà sur `main`).

## 1. Jobs existants (aucun changement attendu)
- `attachment-service`, `attachment-security`, `attachment-quality` : `./mvnw -B -ntp -pl attachment-service -am verify` ; les nouvelles classes `*IT` et `*Test` de T2 y tournent d'office (Testcontainers MariaDB, `adobe/s3mock`). Les tests `@Tag("volume")` (100 Mio) suivent la règle actuelle du job.
- Dépendance ajoutée : `com.github.usefulness:webp-imageio:0.11.0` (bibliothèque native libwebp embarquée, Linux x86_64 glibc) : rien à installer sur le runner ni dans l'image.

## 2. `attachment-compat` : passes T2 (nouveau)
Sur le modèle des passes T1 (`.github/workflows/attachment-compat.yml`, variables `T1_MIRROR`, `T1_SWITCHED`), pilote `local` **et** émulateur S3 :
1. Passe « tout sur Symfony » : inchangée.
2. Passe « T2 commutée » : `taskora-upstream set ATTACHMENT_T2_UPSTREAM=attachment:8080` (T1 sur `attachment:8080` aussi), puis
   `T2_MIRROR: T2MirrorCompatibilityTest,T2RollbackInteropCompatTest`
   `T2_SWITCHED: AttachmentRoutingT2CompatTest`
3. Passe « retour de T2 » : `ATTACHMENT_T2_UPSTREAM=api:80`, `AttachmentRoutingT2CompatTest` rejoué (sens Symfony).
4. Garde « tests T2 réellement exécutés » (nombre de tests > 0 par classe, comme T1) ; contrôle de fuite étendu : aucun nom de fichier, aucune clé, aucune URL signée dans les lignes `INFO` d'`attachment` après la passe 2.
5. Tant que ces passes n'existent pas, SC-ATTACH-049 à 051 restent `écrit` (pas `vert`) dans la matrice.

## 3. Mesure mémoire (information)
SC-ATTACH-052 : BackAli mesure le pic RSS (4 envois de 100 Mio + 2 miniatures de 60 Mpx) sur une pile jetable `-p taskora-att-t2-mem`, sous le verrou. Si le pic + 30 % dépasse `mem_limit: 1g`, BackAli vous adresse une demande séparée.
