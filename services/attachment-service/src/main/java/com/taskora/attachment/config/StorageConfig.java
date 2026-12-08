package com.taskora.attachment.config;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.domain.model.Slugger;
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
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Détection du type.
   *
   * @return détecteur Tika
   */
  @Bean
  public ContentTypeDetectorPort contentTypeDetector() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Translittération.
   *
   * @return slugger ICU4J
   */
  @Bean
  public Slugger slugger() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Aléa des clés.
   *
   * @return générateur
   */
  @Bean
  public RandomHexPort randomHex() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
