package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.ContentResponder;
import com.taskora.attachment.adapter.in.web.UploadResponder;
import com.taskora.attachment.adapter.out.image.WebpThumbnailGenerator;
import com.taskora.attachment.adapter.out.persistence.JdbcActivityWriter;
import com.taskora.attachment.adapter.out.persistence.JdbcAttachmentAccessQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcAttachmentListQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcAttachmentWrite;
import com.taskora.attachment.adapter.out.persistence.JdbcCardManageQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcDownloadNameQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcOutbox;
import com.taskora.attachment.adapter.out.persistence.JdbcUserDirectory;
import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import com.taskora.attachment.adapter.out.security.NimbusTokenVerifier;
import com.taskora.attachment.adapter.out.security.PublicKeyLoader;
import com.taskora.attachment.application.port.in.DeleteAttachmentUseCase;
import com.taskora.attachment.application.port.in.DeliverUploadUseCase;
import com.taskora.attachment.application.port.in.ListCardAttachmentsUseCase;
import com.taskora.attachment.application.port.in.ReadAttachmentContentUseCase;
import com.taskora.attachment.application.port.in.RenameAttachmentUseCase;
import com.taskora.attachment.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.attachment.application.port.in.UploadCardAttachmentUseCase;
import com.taskora.attachment.application.port.in.UploadRichTextFileUseCase;
import com.taskora.attachment.application.port.out.ActivityWriterPort;
import com.taskora.attachment.application.port.out.AttachmentAccessQueryPort;
import com.taskora.attachment.application.port.out.AttachmentListQueryPort;
import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.CardManageQueryPort;
import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.DownloadNameQueryPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.OutboxPort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.application.port.out.TokenVerifierPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.service.AuthenticatedUserResolver;
import com.taskora.attachment.application.service.DeleteAttachmentService;
import com.taskora.attachment.application.service.DeliverUploadService;
import com.taskora.attachment.application.service.FileIngestion;
import com.taskora.attachment.application.service.ListCardAttachmentsService;
import com.taskora.attachment.application.service.ReadAttachmentContentService;
import com.taskora.attachment.application.service.RenameAttachmentService;
import com.taskora.attachment.application.service.UploadCardAttachmentService;
import com.taskora.attachment.application.service.UploadRichTextFileService;
import com.taskora.attachment.application.tx.WriteTransactions;
import com.taskora.attachment.domain.model.Slugger;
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
   * Requêtes d'accès de T2.
   *
   * @param jdbc accès JDBC
   * @return requêtes
   */
  @Bean
  public CardManageQueryPort cardManageQuery(JdbcClient jdbc) {
    return new JdbcCardManageQuery(jdbc);
  }

  /**
   * Liste des pièces jointes d'une carte.
   *
   * @param jdbc accès JDBC
   * @return requête
   */
  @Bean
  public AttachmentListQueryPort attachmentListQuery(JdbcClient jdbc) {
    return new JdbcAttachmentListQuery(jdbc);
  }

  /**
   * Écritures des pièces jointes.
   *
   * @param jdbc accès JDBC
   * @return adaptateur
   */
  @Bean
  public AttachmentWritePort attachmentWrite(JdbcClient jdbc) {
    return new JdbcAttachmentWrite(jdbc);
  }

  /**
   * Historique.
   *
   * @param jdbc accès JDBC
   * @return adaptateur
   */
  @Bean
  public ActivityWriterPort activityWriter(JdbcClient jdbc) {
    return new JdbcActivityWriter(jdbc);
  }

  /**
   * Outbox.
   *
   * @param jdbc accès JDBC
   * @return adaptateur
   */
  @Bean
  public OutboxPort outbox(JdbcClient jdbc) {
    return new JdbcOutbox(jdbc, Clock.systemUTC());
  }

  /**
   * Miniatures.
   *
   * @return générateur WebP
   */
  @Bean
  public ThumbnailGeneratorPort thumbnailGenerator() {
    return new WebpThumbnailGenerator();
  }

  /**
   * Partie commune des téléversements.
   *
   * @param detector détection du type
   * @param storage stockage
   * @param thumbnails miniatures
   * @param random aléa des clés
   * @param slugger translittération
   * @param clock horloge historique
   * @return ingestion
   */
  @Bean
  public FileIngestion fileIngestion(
      ContentTypeDetectorPort detector,
      ObjectStoragePort storage,
      ThumbnailGeneratorPort thumbnails,
      RandomHexPort random,
      Slugger slugger,
      LegacyClock clock) {
    return new FileIngestion(detector, storage, thumbnails, random, slugger, clock::month);
  }

  /**
   * Liste d'une carte.
   *
   * @param access requêtes d'accès
   * @param list requête de liste
   * @param properties configuration validée
   * @return cas d'utilisation
   */
  @Bean
  public ListCardAttachmentsUseCase listCardAttachments(
      CardManageQueryPort access, AttachmentListQueryPort list, AttachmentProperties properties) {
    return new ListCardAttachmentsService(access, list, properties.legacyZone());
  }

  /**
   * Ajout d'une pièce jointe.
   *
   * @param access requêtes d'accès
   * @param ingestion détection, objet et miniature
   * @param users annuaire
   * @param attachments écritures
   * @param activities historique
   * @param outbox événements
   * @param unitOfWork unité de travail
   * @param clock horloge historique
   * @param properties configuration validée
   * @return cas d'utilisation
   */
  @Bean
  public UploadCardAttachmentUseCase uploadCardAttachment(
      CardManageQueryPort access,
      FileIngestion ingestion,
      UserDirectoryPort users,
      AttachmentWritePort attachments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      LegacyClock clock,
      AttachmentProperties properties) {
    return new UploadCardAttachmentService(
        access,
        ingestion,
        users,
        attachments,
        activities,
        outbox,
        new WriteTransactions(unitOfWork),
        clock::nowWall,
        properties.legacyZone());
  }

  /**
   * Renommage.
   *
   * @param access requêtes d'accès
   * @param attachments écritures
   * @param unitOfWork unité de travail
   * @param properties configuration validée
   * @return cas d'utilisation
   */
  @Bean
  public RenameAttachmentUseCase renameAttachment(
      CardManageQueryPort access,
      AttachmentWritePort attachments,
      UnitOfWorkPort unitOfWork,
      AttachmentProperties properties) {
    return new RenameAttachmentService(
        access, attachments, new WriteTransactions(unitOfWork), properties.legacyZone());
  }

  /**
   * Suppression.
   *
   * @param access requêtes d'accès
   * @param storage stockage
   * @param attachments écritures
   * @param activities historique
   * @param outbox événements
   * @param unitOfWork unité de travail
   * @param clock horloge historique
   * @return cas d'utilisation
   */
  @Bean
  public DeleteAttachmentUseCase deleteAttachment(
      CardManageQueryPort access,
      ObjectStoragePort storage,
      AttachmentWritePort attachments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      LegacyClock clock) {
    return new DeleteAttachmentService(
        access,
        storage,
        attachments,
        activities,
        outbox,
        new WriteTransactions(unitOfWork),
        clock::nowWall);
  }

  /**
   * Fichier du texte riche.
   *
   * @param ingestion détection et objet
   * @return cas d'utilisation
   */
  @Bean
  public UploadRichTextFileUseCase uploadRichTextFile(FileIngestion ingestion) {
    return new UploadRichTextFileService(ingestion);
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
