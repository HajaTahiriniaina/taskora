package com.taskora.attachment.config;

import java.net.URI;
import java.nio.file.Path;
import java.time.ZoneId;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Configuration validée d'attachment-service (A-ATT-7), produite par {@link ConfigurationGuard}.
 * {@link #toString()} ne contient <b>aucune</b> valeur (SC-ATTACH-028).
 *
 * @param dbUrl {@code ATTACHMENT_DB_URL}
 * @param dbUser {@code ATTACHMENT_DB_USER}
 * @param dbPassword {@code ATTACHMENT_DB_PASSWORD}
 * @param legacyZone {@code LEGACY_ZONE}
 * @param storageDriver pilote retenu
 * @param s3Bucket {@code AWS_S3_BUCKET}
 * @param s3Region {@code AWS_S3_REGION}
 * @param s3AccessKeyId {@code AWS_ACCESS_KEY_ID}
 * @param s3SecretAccessKey {@code AWS_SECRET_ACCESS_KEY}
 * @param s3Endpoint {@code AWS_S3_ENDPOINT}
 * @param s3Prefix {@code AWS_S3_PREFIX} normalisé ({@code trim('/')} puis {@code /} final)
 * @param s3PublicUrl {@code AWS_S3_PUBLIC_URL}
 * @param localDir {@code ATTACHMENT_LOCAL_DIR}
 * @param gotenbergUrl {@code GOTENBERG_URL}
 * @param boardToAttachmentSecret {@code INTERNAL_SECRET_BOARD_TO_ATTACHMENT}
 * @param jwtPublicKeyPath {@code JWT_PUBLIC_KEY_PATH}
 * @param routingMarker {@code ATTACHMENT_ROUTING_MARKER=on}
 * @param uploadConcurrency {@code ATTACHMENT_UPLOAD_CONCURRENCY}
 */
public record AttachmentProperties(
    String dbUrl,
    String dbUser,
    String dbPassword,
    ZoneId legacyZone,
    StorageDriver storageDriver,
    @Nullable String s3Bucket,
    @Nullable String s3Region,
    @Nullable String s3AccessKeyId,
    @Nullable String s3SecretAccessKey,
    @Nullable URI s3Endpoint,
    String s3Prefix,
    @Nullable URI s3PublicUrl,
    Path localDir,
    URI gotenbergUrl,
    String boardToAttachmentSecret,
    Path jwtPublicKeyPath,
    boolean routingMarker,
    int uploadConcurrency) {

  /** Pilote de stockage ({@code StorageFactory} : {@code s3}, sinon local). */
  public enum StorageDriver {
    /** S3 ou compatible. */
    S3,
    /** Dossier local. */
    LOCAL
  }

  @Override
  public String toString() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
