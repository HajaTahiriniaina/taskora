package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.TrelloImportController;
import com.taskora.attachment.adapter.in.web.security.InternalSecretFilter;
import com.taskora.attachment.adapter.out.persistence.JdbcImportCard;
import com.taskora.attachment.adapter.out.persistence.JdbcImportReceipt;
import com.taskora.attachment.application.port.in.ImportTrelloFileUseCase;
import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.ImportCardPort;
import com.taskora.attachment.application.port.out.ImportReceiptPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.service.FileIngestion;
import com.taskora.attachment.application.service.ImportTrelloFileService;
import com.taskora.attachment.application.tx.ImportFileTransactions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/** Copie des fichiers Trello (import T2) : cas d'utilisation et chaîne de sécurité propre. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class ImportConfig {

  @Bean
  ImportReceiptPort importReceipt(JdbcClient jdbc) {
    return new JdbcImportReceipt(jdbc);
  }

  @Bean
  ImportCardPort importCard(JdbcClient jdbc) {
    return new JdbcImportCard(jdbc);
  }

  @Bean
  ImportTrelloFileUseCase importTrelloFile(
      ImportReceiptPort receipts,
      ImportCardPort cards,
      UserDirectoryPort users,
      FileIngestion ingestion,
      ObjectStoragePort storage,
      AttachmentWritePort attachments,
      UnitOfWorkPort unitOfWork) {
    return new ImportTrelloFileService(
        receipts,
        cards,
        users,
        ingestion,
        storage,
        new ImportFileTransactions(unitOfWork, receipts, attachments, cards));
  }

  @Bean
  TrelloImportController trelloImportController(ImportTrelloFileUseCase imports) {
    return new TrelloImportController(imports);
  }

  /**
   * Chaîne placée avant celle de {@code /internal/**} : autre appelant, autre secret. Sans état,
   * sans cookie : même justification de CSRF désactivé que {@link SecurityConfig}.
   */
  // java:S4502 écartée pour cette seule méthode : appel entre services, identifié par l'en-tête
  // X-Internal-Secret qu'aucun navigateur n'ajoute seul ; ni session ni cookie.
  @SuppressWarnings("java:S4502")
  @Bean
  @Order(0)
  SecurityFilterChain importSecurity(
      HttpSecurity http, Environment environment, AttachmentProperties properties)
      throws Exception {
    // Filtre instancié ici (pas un bean) : Boot ne doit pas l'enregistrer une seconde fois.
    InternalSecretFilter secret =
        new InternalSecretFilter(
            ImportEndpointProperties.of(
                    environment.getProperty("INTERNAL_SECRET_IMPORT_TO_ATTACHMENT"),
                    properties.boardToAttachmentSecret())
                .secret());
    return http.securityMatcher(
            PathPatternRequestMatcher.withDefaults().matcher("/internal/imports/**"))
        .csrf(AbstractHttpConfigurer::disable)
        .headers(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .anonymous(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(InternalSecretFilter.ROLE))
        .exceptionHandling(e ->
            e.authenticationEntryPoint((request, response, ex) -> secret.writeDenied(response))
                .accessDeniedHandler((request, response, ex) -> secret.writeDenied(response)))
        .addFilterBefore(secret, UsernamePasswordAuthenticationFilter.class)
        .build();
  }
}
