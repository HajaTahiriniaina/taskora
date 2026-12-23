package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.ZoneRequestRejectedHandler;
import com.taskora.attachment.adapter.in.web.security.InternalSecretFilter;
import com.taskora.attachment.adapter.in.web.security.LexikAuthenticationEntryPoint;
import com.taskora.attachment.adapter.in.web.security.LexikCompatibleJwtFilter;
import com.taskora.attachment.adapter.in.web.security.LexikTokenExtractor;
import com.taskora.attachment.application.port.in.ResolveAuthenticatedUserUseCase;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Deux chaînes : {@code /internal/**} (secret de board seul, T4) puis le reste. Sans état, sans
 * en-tête ajouté par Spring Security (les réponses ne portent que leurs en-têtes de contrat).
 * {@code /uploads/**} est public ; {@code /api/**} exige un JWT au format Lexik ; la santé et la
 * page d'erreur sont permises ; tout le reste répond 404.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class SecurityConfig {

  /**
   * Chaîne interne, choisie sur le chemin routé : secret seul, jamais de JWT.
   *
   * @param http configuration
   * @param properties configuration du service
   * @return chaîne
   * @throws Exception erreur de configuration
   */
  @Bean
  @Order(1)
  public SecurityFilterChain internalSecurityFilterChain(
      HttpSecurity http, AttachmentProperties properties) throws Exception {
    // Filtre instancié ici (pas un bean) : Boot ne doit pas l'enregistrer une seconde fois.
    InternalSecretFilter secret = new InternalSecretFilter(properties.boardToAttachmentSecret());
    return http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/internal/**"))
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

  /**
   * Chaîne de filtres.
   *
   * @param http configuration
   * @param resolver résolution de l'appelant
   * @return chaîne
   * @throws Exception erreur de configuration
   */
  @Bean
  @Order(2)
  public SecurityFilterChain securityFilterChain(
      HttpSecurity http, ResolveAuthenticatedUserUseCase resolver) throws Exception {
    RequestMatcher api = PathPatternRequestMatcher.withDefaults().matcher("/api/**");
    LexikAuthenticationEntryPoint lexik = new LexikAuthenticationEntryPoint();
    // Filtre instancié ici (pas un bean) : Boot ne doit pas l'enregistrer une seconde fois.
    LexikCompatibleJwtFilter jwtFilter =
        new LexikCompatibleJwtFilter(resolver, new LexikTokenExtractor(), lexik);
    // CSRF désactivé à bon escient : jeton Bearer en en-tête, aucune session, aucun cookie.
    return http.csrf(AbstractHttpConfigurer::disable)
        .headers(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(auth ->
            auth.requestMatchers("/uploads/**", "/error", "/actuator/health", "/actuator/health/**")
                .permitAll()
                .requestMatchers("/api/**")
                .authenticated()
                .anyRequest()
                .denyAll())
        .exceptionHandling(e ->
            e.authenticationEntryPoint(
                    (request, response, ex) -> {
                      if (api.matches(request)) {
                        lexik.commence(request, response, ex);
                      } else {
                        response.sendError(HttpServletResponse.SC_NOT_FOUND);
                      }
                    })
                .accessDeniedHandler((request, response, ex) ->
                    response.sendError(HttpServletResponse.SC_NOT_FOUND)))
        .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
        .build();
  }

  /**
   * Pare-feu : {@code %2F}, {@code %2E} et {@code //} passent (la clé de {@code /uploads} se décode
   * comme {@code rawurldecode}, le motif strict décide) ; le reste du pare-feu strict est conservé.
   *
   * @return pare-feu
   */
  @Bean
  public StrictHttpFirewall httpFirewall() {
    StrictHttpFirewall firewall = new StrictHttpFirewall();
    firewall.setAllowUrlEncodedSlash(true);
    firewall.setAllowUrlEncodedPeriod(true);
    // Avec %2F transmis tel quel, le chemin décodé contient un « % » littéral.
    firewall.setAllowUrlEncodedPercent(true);
    firewall.setAllowUrlEncodedDoubleSlash(true);
    return firewall;
  }

  /**
   * Requête refusée par le pare-feu : réponse d'une route inexistante de la zone.
   *
   * @return gestionnaire
   */
  @Bean
  public RequestRejectedHandler requestRejectedHandler() {
    return new ZoneRequestRejectedHandler();
  }
}
