package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.UploadAttachmentController;
import java.io.File;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Configuration validée (A-ATT-7) : lue par les noms d'A-ATT-7 dans l'{@link Environment}, refusée
 * par {@link ConfigurationGuard} avant toute connexion (la {@code DataSource} et le stockage en
 * dépendent).
 */
@Configuration(proxyBeanMethods = false)
public class PropertiesConfig {

  /**
   * Configuration validée.
   *
   * @param environment variables d'environnement, propriétés système ou de test
   * @return configuration
   */
  @Bean
  public AttachmentProperties attachmentProperties(Environment environment) {
    // Avant la garde d'espace libre : des orphelins ne doivent pas bloquer le démarrage.
    UploadAttachmentController.purgeOrphanTemporaryFiles();
    long usable = new File(System.getProperty("java.io.tmpdir")).getUsableSpace();
    return ConfigurationGuard.validate(environment::getProperty, usable);
  }
}
