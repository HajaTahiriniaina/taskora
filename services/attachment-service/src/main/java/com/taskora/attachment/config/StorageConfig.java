package com.taskora.attachment.config;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.random.SecureRandomHex;
import com.taskora.attachment.adapter.out.storage.LocalObjectStorage;
import com.taskora.attachment.adapter.out.storage.S3ObjectStorage;
import com.taskora.attachment.adapter.out.storage.S3StorageSettings;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.domain.model.Slugger;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Assemblage du stockage, de la détection, de la translittération et de l'aléa (A-ATT-2, 3, 4). */
@Configuration(proxyBeanMethods = false)
public class StorageConfig {

  /**
   * Stockage selon le pilote.
   *
   * @param properties configuration validée
   * @param detector détection du type
   * @param slugger translittération
   * @return stockage
   */
  @Bean
  public ObjectStoragePort objectStorage(
      AttachmentProperties properties, ContentTypeDetectorPort detector, Slugger slugger) {
    if (properties.storageDriver() == AttachmentProperties.StorageDriver.S3) {
      return new S3ObjectStorage(
          S3StorageSettings.of(
              orEmpty(properties.s3Bucket()),
              orEmpty(properties.s3Region()),
              properties.s3AccessKeyId(),
              properties.s3SecretAccessKey(),
              text(properties.s3Endpoint()),
              properties.s3Prefix(),
              text(properties.s3PublicUrl())),
          slugger,
          Clock.systemUTC());
    }
    return new LocalObjectStorage(properties.localDir(), detector, slugger);
  }

  private static String orEmpty(@Nullable String value) {
    return value == null ? "" : value;
  }

  private static @Nullable String text(@Nullable URI uri) {
    return uri == null ? null : uri.toString();
  }

  /**
   * Détection du type.
   *
   * @return détecteur Tika
   */
  @Bean
  public ContentTypeDetectorPort contentTypeDetector() {
    return new TikaContentTypeDetector();
  }

  /**
   * Translittération.
   *
   * @return slugger ICU4J
   */
  @Bean
  public Slugger slugger() {
    return new IcuAsciiSlugger();
  }

  /**
   * Aléa des clés.
   *
   * @return générateur
   */
  @Bean
  public RandomHexPort randomHex() {
    return new SecureRandomHex(new SecureRandom());
  }
}
