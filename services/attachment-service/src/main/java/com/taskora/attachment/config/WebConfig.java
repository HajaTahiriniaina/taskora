package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.ApiErrorAdvice;
import com.taskora.attachment.adapter.in.web.AttachmentContentController;
import com.taskora.attachment.adapter.in.web.ContentMethodGateFilter;
import com.taskora.attachment.adapter.in.web.ContentResponder;
import com.taskora.attachment.adapter.in.web.ErrorBoundaryFilter;
import com.taskora.attachment.adapter.in.web.ErrorEndpointController;
import com.taskora.attachment.adapter.in.web.ListAttachmentsController;
import com.taskora.attachment.adapter.in.web.RenameDeleteAttachmentController;
import com.taskora.attachment.adapter.in.web.RoutingMarkerFilter;
import com.taskora.attachment.adapter.in.web.T2MethodGateFilter;
import com.taskora.attachment.adapter.in.web.UploadAttachmentController;
import com.taskora.attachment.adapter.in.web.UploadConcurrencyFilter;
import com.taskora.attachment.adapter.in.web.UploadDeliveryController;
import com.taskora.attachment.adapter.in.web.UploadErrorAdvice;
import com.taskora.attachment.adapter.in.web.UploadMethodGateFilter;
import com.taskora.attachment.adapter.in.web.UploadResponder;
import com.taskora.attachment.application.port.in.DeleteAttachmentUseCase;
import com.taskora.attachment.application.port.in.DeliverUploadUseCase;
import com.taskora.attachment.application.port.in.ListCardAttachmentsUseCase;
import com.taskora.attachment.application.port.in.ReadAttachmentContentUseCase;
import com.taskora.attachment.application.port.in.RenameAttachmentUseCase;
import com.taskora.attachment.application.port.in.UploadCardAttachmentUseCase;
import com.taskora.attachment.application.port.in.UploadRichTextFileUseCase;
import jakarta.servlet.Filter;
import java.time.Duration;
import org.apache.catalina.Lifecycle;
import org.apache.coyote.ProtocolHandler;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Filtres de l'API (port 8080) et réglages du connecteur Tomcat. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class WebConfig {

  /**
   * Marqueur de routage, en tête de chaîne (avant la sécurité : présent aussi sur un 404).
   *
   * @param properties configuration validée
   * @return enregistrement du filtre
   */
  @Bean
  public FilterRegistrationBean<RoutingMarkerFilter> routingMarkerFilter(
      AttachmentProperties properties) {
    return ordered(new RoutingMarkerFilter(properties.routingMarker()), Ordered.HIGHEST_PRECEDENCE);
  }

  /**
   * Rempart des exceptions : juste après le marqueur, avant toute autre logique.
   *
   * @return enregistrement du filtre
   */
  @Bean
  public FilterRegistrationBean<ErrorBoundaryFilter> errorBoundaryFilter() {
    return ordered(new ErrorBoundaryFilter(), Ordered.HIGHEST_PRECEDENCE + 1);
  }

  /**
   * Méthodes de {@code /uploads} : 404 HTML hors {@code GET} et {@code HEAD}.
   *
   * @return enregistrement du filtre
   */
  @Bean
  public FilterRegistrationBean<UploadMethodGateFilter> uploadMethodGateFilter() {
    return ordered(new UploadMethodGateFilter(), Ordered.HIGHEST_PRECEDENCE + 2);
  }

  /**
   * Méthodes de {@code /content} : 405 JSON avant l'authentification.
   *
   * @return enregistrement du filtre
   */
  @Bean
  public FilterRegistrationBean<ContentMethodGateFilter> contentMethodGateFilter() {
    return ordered(new ContentMethodGateFilter(), Ordered.HIGHEST_PRECEDENCE + 3);
  }

  /**
   * Méthodes des chemins de T2 : 405 JSON avant l'authentification.
   *
   * @return enregistrement du filtre
   */
  @Bean
  public FilterRegistrationBean<T2MethodGateFilter> t2MethodGateFilter() {
    return ordered(new T2MethodGateFilter(), Ordered.HIGHEST_PRECEDENCE + 4);
  }

  /**
   * Limiteur de téléversements simultanés, après la chaîne de sécurité.
   *
   * @param properties configuration validée
   * @return enregistrement du filtre
   */
  @Bean
  public FilterRegistrationBean<UploadConcurrencyFilter> uploadConcurrencyFilter(
      AttachmentProperties properties) {
    return ordered(
        new UploadConcurrencyFilter(properties.uploadConcurrency(), Duration.ofSeconds(120)), 0);
  }

  /**
   * Liste des pièces jointes.
   *
   * @param useCase liste
   * @return contrôleur
   */
  @Bean
  public ListAttachmentsController listAttachmentsController(ListCardAttachmentsUseCase useCase) {
    return new ListAttachmentsController(useCase);
  }

  /**
   * Téléversements.
   *
   * @param cardUpload ajout d'une pièce jointe
   * @param richTextUpload fichier du texte riche
   * @return contrôleur
   */
  @Bean
  public UploadAttachmentController uploadAttachmentController(
      UploadCardAttachmentUseCase cardUpload, UploadRichTextFileUseCase richTextUpload) {
    return new UploadAttachmentController(cardUpload, richTextUpload);
  }

  /**
   * Renommage et suppression.
   *
   * @param rename renommage
   * @param delete suppression
   * @return contrôleur
   */
  @Bean
  public RenameDeleteAttachmentController renameDeleteAttachmentController(
      RenameAttachmentUseCase rename, DeleteAttachmentUseCase delete) {
    return new RenameDeleteAttachmentController(rename, delete);
  }

  /**
   * Supprime au démarrage les fichiers temporaires laissés par un arrêt brutal.
   *
   * @return tâche de démarrage
   */
  @Bean
  public ApplicationRunner temporaryFilePurge() {
    return _ -> UploadAttachmentController.purgeOrphanTemporaryFiles();
  }

  private static <T extends Filter> FilterRegistrationBean<T> ordered(T filter, int order) {
    FilterRegistrationBean<T> registration = new FilterRegistrationBean<>(filter);
    registration.setOrder(order);
    return registration;
  }

  /**
   * Connecteur Tomcat : {@code TRACE} transmis à l'application (refusé par la barrière de {@code
   * /uploads}, jamais par un 405 du conteneur) et {@code %2F} transmis tel quel, pour que la clé se
   * décode comme {@code rawurldecode}.
   *
   * @return personnalisation du connecteur
   */
  @Bean
  public TomcatConnectorCustomizer attachmentConnectorCustomizer(AttachmentProperties properties) {
    return connector -> {
      connector.setAllowTrace(true);
      // Délai d'inactivité pendant la lecture d'un corps, distinct de celui des en-têtes.
      connector.setProperty("disableUploadTimeout", "false");
      connector.setProperty("connectionUploadTimeout", "300000");
      // « 100 Continue » seulement quand l'application lit le corps : après la prise d'une place
      // de téléversement et après le contrôle d'accès (A-ATT-20).
      connector.setProperty("continueResponseTiming", "onRead");
      connector.setEncodedSolidusHandling("passthrough");
      // Caractères que nginx laisse passer : le motif de clé et le pare-feu décident, pas un 400.
      connector.setProperty("relaxedPathChars", "\"<>[\\]^`{|}");
      connector.setProperty("relaxedQueryChars", "\"<>[\\]^`{|}");
      connector.addLifecycleListener(event -> {
        if (Lifecycle.AFTER_INIT_EVENT.equals(event.getType())) {
          ProtocolHandler protocol = connector.getProtocolHandler();
          protocol.setAdapter(
              new RejectedTargetAdapter(protocol.getAdapter(), properties.routingMarker()));
        }
      });
    };
  }

  /**
   * Contrôleur de {@code /uploads} (le balayage de Boot ne couvre que le package config).
   *
   * @param useCase diffusion
   * @return contrôleur
   */
  @Bean
  public UploadDeliveryController uploadDeliveryController(
      DeliverUploadUseCase useCase, UploadResponder responder) {
    return new UploadDeliveryController(useCase, responder);
  }

  /**
   * Contrôleur de {@code /api/attachments/{id}/content}.
   *
   * @param useCase lecture du contenu
   * @param responder écriture de la réponse
   * @return contrôleur
   */
  @Bean
  public AttachmentContentController attachmentContentController(
      ReadAttachmentContentUseCase useCase, ContentResponder responder) {
    return new AttachmentContentController(useCase, responder);
  }

  /**
   * Page d'erreur de conteneur.
   *
   * @return contrôleur
   */
  @Bean
  public ErrorEndpointController errorEndpointController() {
    return new ErrorEndpointController();
  }

  /**
   * Erreurs de {@code /api}.
   *
   * @return conseil
   */
  @Bean
  public ApiErrorAdvice apiErrorAdvice() {
    return new ApiErrorAdvice();
  }

  /**
   * Erreurs de {@code /uploads}.
   *
   * @return conseil
   */
  @Bean
  public UploadErrorAdvice uploadErrorAdvice() {
    return new UploadErrorAdvice();
  }
}
