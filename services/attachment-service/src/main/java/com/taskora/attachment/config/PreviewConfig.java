package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.AttachmentPreviewController;
import com.taskora.attachment.adapter.out.gotenberg.GotenbergDocumentConverter;
import com.taskora.attachment.adapter.out.persistence.JdbcAttachmentPreviewQuery;
import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import com.taskora.attachment.application.port.in.GetAttachmentPreviewUseCase;
import com.taskora.attachment.application.port.out.AttachmentPreviewQueryPort;
import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.DocumentConverterPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.service.GetAttachmentPreviewService;
import com.taskora.attachment.application.tx.PreviewKeyTransactions;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Assemblage de l'aperçu PDF de T3 (A-ATT-23, A-ATT-24). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class PreviewConfig {
  private static final String PREFIX = "attachment.preview.";

  /**
   * Propriétés internes {@code attachment.preview.*}, avec les valeurs par défaut du contrat.
   *
   * @param environment environnement
   * @return propriétés
   */
  @Bean
  public PreviewProperties previewProperties(Environment environment) {
    Binder binder = Binder.get(environment);
    return new PreviewProperties(
        read(binder, "connect-timeout", Duration.class, Duration.ofSeconds(5)),
        read(binder, "timeout", Duration.class, Duration.ofSeconds(240)),
        read(binder, "max-pdf-bytes", Long.class, 104_857_600L),
        read(binder, "concurrency", Integer.class, 2),
        read(binder, "wait", Duration.class, Duration.ofSeconds(120)));
  }

  private static <T> T read(Binder binder, String name, Class<T> type, T defaultValue) {
    BindResult<T> bound = binder.bind(PREFIX + name, type);
    return bound.isBound() ? bound.get() : defaultValue;
  }

  /**
   * Convertisseur Gotenberg.
   *
   * @param properties configuration validée
   * @param preview délais et borne
   * @return adaptateur
   */
  @Bean
  public DocumentConverterPort documentConverter(
      AttachmentProperties properties, PreviewProperties preview) {
    return new GotenbergDocumentConverter(
        properties.gotenbergUrl(),
        preview.connectTimeout(),
        preview.timeout(),
        preview.maxPdfBytes());
  }

  /**
   * Lecture de la pièce jointe pour l'aperçu.
   *
   * @param jdbc accès JDBC
   * @return requête
   */
  @Bean
  public AttachmentPreviewQueryPort attachmentPreviewQuery(
      org.springframework.jdbc.core.simple.JdbcClient jdbc) {
    return new JdbcAttachmentPreviewQuery(jdbc);
  }

  /**
   * Cas d'utilisation de l'aperçu.
   *
   * @param query lecture de la pièce jointe
   * @param storage stockage
   * @param converter conversion
   * @param random aléa des clés
   * @param clock horloge historique
   * @param unitOfWork unité de travail
   * @param attachments écritures
   * @param preview places de conversion
   * @return cas d'utilisation
   */
  @Bean
  public GetAttachmentPreviewUseCase getAttachmentPreview(
      AttachmentPreviewQueryPort query,
      ObjectStoragePort storage,
      DocumentConverterPort converter,
      RandomHexPort random,
      LegacyClock clock,
      UnitOfWorkPort unitOfWork,
      AttachmentWritePort attachments,
      PreviewProperties preview) {
    return new GetAttachmentPreviewService(
        query,
        storage,
        converter,
        random,
        clock::month,
        new PreviewKeyTransactions(unitOfWork, attachments),
        preview.concurrency(),
        preview.slotWait());
  }

  /**
   * Contrôleur de l'aperçu.
   *
   * @param useCase aperçu
   * @return contrôleur
   */
  @Bean
  public AttachmentPreviewController attachmentPreviewController(
      GetAttachmentPreviewUseCase useCase) {
    return new AttachmentPreviewController(useCase);
  }
}
