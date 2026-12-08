package com.taskora.attachment.adapter.out.storage;

import java.time.Duration;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Réglages de {@link S3ObjectStorage} (A-ATT-2 point 3, A-ATT-7). {@link #toString()} ne contient
 * aucune valeur (SC-ATTACH-028).
 *
 * @param bucket {@code AWS_S3_BUCKET}
 * @param region {@code AWS_S3_REGION}
 * @param accessKeyId {@code AWS_ACCESS_KEY_ID} (vide : chaîne d'identifiants par défaut)
 * @param secretAccessKey {@code AWS_SECRET_ACCESS_KEY} (vide : chaîne par défaut)
 * @param endpoint {@code AWS_S3_ENDPOINT} (vide : AWS ; sinon adressage par chemin)
 * @param prefix {@code AWS_S3_PREFIX} brut (normalisé par l'adaptateur)
 * @param publicUrl {@code AWS_S3_PUBLIC_URL} (vide : jamais de 301)
 * @param connectTimeout délai de connexion (5 s)
 * @param socketTimeout délai de lecture (60 s)
 * @param apiCallAttemptTimeout délai par tentative d'appel (300 s)
 */
public record S3StorageSettings(
    String bucket,
    String region,
    @Nullable String accessKeyId,
    @Nullable String secretAccessKey,
    @Nullable String endpoint,
    @Nullable String prefix,
    @Nullable String publicUrl,
    Duration connectTimeout,
    Duration socketTimeout,
    Duration apiCallAttemptTimeout) {

  /**
   * Réglages avec les délais d'A-ATT-2 (5 s, 60 s, 300 s).
   *
   * @param bucket bucket
   * @param region région
   * @param accessKeyId identifiant ou vide
   * @param secretAccessKey secret ou vide
   * @param endpoint point d'accès ou vide
   * @param prefix préfixe brut
   * @param publicUrl URL publique ou vide
   * @return réglages
   */
  public static S3StorageSettings of(
      String bucket,
      String region,
      @Nullable String accessKeyId,
      @Nullable String secretAccessKey,
      @Nullable String endpoint,
      @Nullable String prefix,
      @Nullable String publicUrl) {
    return new S3StorageSettings(
        bucket,
        region,
        accessKeyId,
        secretAccessKey,
        endpoint,
        prefix,
        publicUrl,
        Duration.ofSeconds(5),
        Duration.ofSeconds(60),
        Duration.ofSeconds(300));
  }

  @Override
  public String toString() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
