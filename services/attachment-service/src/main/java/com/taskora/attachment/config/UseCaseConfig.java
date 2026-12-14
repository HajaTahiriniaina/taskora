package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.ContentResponder;
import com.taskora.attachment.adapter.in.web.UploadResponder;
import com.taskora.attachment.adapter.out.persistence.JdbcAttachmentAccessQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcDownloadNameQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcUserDirectory;
import com.taskora.attachment.adapter.out.security.NimbusTokenVerifier;
import com.taskora.attachment.adapter.out.security.PublicKeyLoader;
import com.taskora.attachment.application.port.in.DeliverUploadUseCase;
import com.taskora.attachment.application.port.in.ReadAttachmentContentUseCase;
import com.taskora.attachment.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.attachment.application.port.out.AttachmentAccessQueryPort;
import com.taskora.attachment.application.port.out.DownloadNameQueryPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.TokenVerifierPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.service.AuthenticatedUserResolver;
import com.taskora.attachment.application.service.DeliverUploadService;
import com.taskora.attachment.application.service.ReadAttachmentContentService;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assemblage des cas d'utilisation de T1 et de leurs adaptateurs sortants (A-ATT-13, A-ATT-14). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class UseCaseConfig {

  /**
   * Nom de téléchargement.
   *
   * @param jdbc accès JDBC
   * @return requête
   */
  @Bean
  public DownloadNameQueryPort downloadNameQuery(JdbcClient jdbc) {
    return new JdbcDownloadNameQuery(jdbc);
  }

  /**
   * Requête d'accès.
   *
   * @param jdbc accès JDBC
   * @return requête
   */
  @Bean
  public AttachmentAccessQueryPort attachmentAccessQuery(JdbcClient jdbc) {
    return new JdbcAttachmentAccessQuery(jdbc);
  }

  /**
   * Annuaire des comptes.
   *
   * @param jdbc accès JDBC
   * @return annuaire
   */
  @Bean
  public UserDirectoryPort userDirectory(JdbcClient jdbc) {
    return new JdbcUserDirectory(jdbc);
  }

  /**
   * Vérificateur de jetons ; la clé publique n'est lue qu'au premier jeton présenté.
   *
   * @param properties configuration validée
   * @return vérificateur
   */
  @Bean
  public TokenVerifierPort tokenVerifier(AttachmentProperties properties) {
    return new NimbusTokenVerifier(
        () -> PublicKeyLoader.load(properties.jwtPublicKeyPath()), Clock.systemUTC());
  }

  /**
   * Diffusion de {@code /uploads}.
   *
   * @param names nom de téléchargement
   * @param storage stockage
   * @return cas d'utilisation
   */
  @Bean
  public DeliverUploadUseCase deliverUpload(
      DownloadNameQueryPort names, ObjectStoragePort storage) {
    return new DeliverUploadService(names, storage);
  }

  /**
   * Lecture du contenu d'une pièce jointe.
   *
   * @param access requête d'accès
   * @param storage stockage
   * @return cas d'utilisation
   */
  @Bean
  public ReadAttachmentContentUseCase readAttachmentContent(
      AttachmentAccessQueryPort access, ObjectStoragePort storage) {
    return new ReadAttachmentContentService(access, storage);
  }

  /**
   * Résolution de l'appelant.
   *
   * @param tokens vérificateur de jetons
   * @param users annuaire
   * @return cas d'utilisation
   */
  @Bean
  public ResolveAuthenticatedUserUseCase resolveAuthenticatedUser(
      TokenVerifierPort tokens, UserDirectoryPort users) {
    return new AuthenticatedUserResolver(tokens, users);
  }

  /**
   * Réponse de {@code /uploads}.
   *
   * @return traducteur HTTP
   */
  @Bean
  public UploadResponder uploadResponder() {
    return new UploadResponder();
  }

  /**
   * Réponse de {@code /content}.
   *
   * @return traducteur HTTP
   */
  @Bean
  public ContentResponder contentResponder() {
    return new ContentResponder();
  }
}
