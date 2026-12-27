package com.taskora.board.config;

import com.taskora.board.adapter.in.web.ErrorMessages;
import com.taskora.board.adapter.in.web.security.ImportSecretFilter;
import com.taskora.board.adapter.out.persistence.JdbcTrelloImportWrites;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.TrelloImportWritePort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.AbandonTrelloFilesService;
import com.taskora.board.application.service.ApplyTrelloImportService;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/** Import Trello (T1 d'import) : écritures, cas d'utilisation et chaîne de sécurité propre. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImportEndpointProperties.class)
public class ImportConfig {

  @Bean
  public JdbcTrelloImportWrites trelloImportWrites(
      JdbcClient jdbc, JdbcTemplate template, LegacyClock clock) {
    return new JdbcTrelloImportWrites(jdbc, template, clock);
  }

  @Bean
  public ApplyTrelloImportService applyTrelloImportService(
      UnitOfWorkPort unitOfWork, TrelloImportWritePort writes, OutboxPort outbox, Clock clock) {
    return new ApplyTrelloImportService(unitOfWork, writes, outbox, clock);
  }

  @Bean
  public AbandonTrelloFilesService abandonTrelloFilesService(
      UnitOfWorkPort unitOfWork, TrelloImportWritePort writes) {
    return new AbandonTrelloFilesService(unitOfWork, writes);
  }

  /**
   * Chaîne placée avant celle de {@code /internal/**} : autre appelant, autre secret, autre rôle.
   * Sans état, sans cookie : même justification de CSRF désactivé que {@link SecurityConfig}.
   */
  // java:S4502 écartée pour cette seule méthode (motif d'I-ADR-9 point 5) : appel entre services,
  // identifié par l'en-tête X-Internal-Secret qu'aucun navigateur n'ajoute seul ; ni session ni
  // cookie.
  @SuppressWarnings("java:S4502")
  @Bean
  @Order(0)
  @ConditionalOnWebApplication
  public SecurityFilterChain importSecurity(
      HttpSecurity http,
      ImportEndpointProperties properties,
      BoardProperties board,
      NotificationEndpointProperties notification)
      throws Exception {
    // Filtre instancié ici (pas un bean) : Boot ne doit pas l'enregistrer une seconde fois.
    ImportSecretFilter filter =
        new ImportSecretFilter(
            properties.accepted(board, notification), ErrorMessages.INTERNAL_DENIED);
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/internal/imports/**"))
        .anonymous(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(ImportSecretFilter.ROLE))
        .exceptionHandling(e ->
            e.authenticationEntryPoint((request, response, ex) -> filter.writeDenied(response))
                .accessDeniedHandler((request, response, ex) -> filter.writeDenied(response)))
        .addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class)
        .build();
  }
}
