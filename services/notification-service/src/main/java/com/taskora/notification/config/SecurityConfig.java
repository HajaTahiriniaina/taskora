package com.taskora.notification.config;

import com.taskora.notification.adapter.in.web.TrailingSlashGateFilter;
import com.taskora.notification.adapter.in.web.security.InternalSecretFilter;
import com.taskora.notification.adapter.in.web.security.LexikAuthenticationEntryPoint;
import com.taskora.notification.adapter.in.web.security.LexikCompatibleJwtFilter;
import com.taskora.notification.adapter.in.web.security.LexikTokenExtractor;
import com.taskora.notification.application.port.in.ResolveAuthenticatedUserUseCase;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Deux chaînes sans état, choisies sur le chemin routé. {@code /internal/**} (T3, N-ADR-13 point 1)
 * : secret de board seul, jamais de JWT. Le reste : {@code /api/notifications}, {@code /api/push}
 * et leurs sous-chemins exigent un JWT au format Lexik (y compris les chemins à barre finale,
 * redirigés seulement après ce contrôle) ; la santé ({@code /actuator/health}, port de gestion) et
 * la page d'erreur sont permises ; tout le reste est refusé et répond 404, comme une route
 * inexistante.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class SecurityConfig {

  /**
   * Chaîne interne.
   *
   * @param http configuration
   * @param properties configuration validée
   * @return chaîne
   * @throws Exception erreur de configuration
   */
  @Bean
  @Order(1)
  public SecurityFilterChain internalSecurityFilterChain(
      HttpSecurity http, NotificationProperties properties) throws Exception {
    // Filtre instancié ici (pas un bean) : Boot ne doit pas l'enregistrer une seconde fois.
    InternalSecretFilter secret = new InternalSecretFilter(properties.internalSecret());
    return http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/internal/**"))
        .csrf(AbstractHttpConfigurer::disable)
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
   * Chaîne publique.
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
    PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
    RequestMatcher notifications =
        new OrRequestMatcher(
            paths.matcher("/api/notifications"),
            paths.matcher("/api/notifications/**"),
            paths.matcher("/api/push"),
            paths.matcher("/api/push/**"));
    LexikAuthenticationEntryPoint lexik = new LexikAuthenticationEntryPoint();
    // Filtre instancié ici (pas un bean) : Boot ne doit pas l'enregistrer une seconde fois.
    LexikCompatibleJwtFilter jwtFilter =
        new LexikCompatibleJwtFilter(resolver, new LexikTokenExtractor(), lexik);
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(auth ->
            auth.requestMatchers("/error", "/actuator/health", "/actuator/health/**")
                .permitAll()
                .requestMatchers(notifications)
                .authenticated()
                .anyRequest()
                .denyAll())
        .exceptionHandling(e ->
            e.authenticationEntryPoint(
                    (request, response, ex) -> {
                      if (notifications.matches(request)) {
                        lexik.commence(request, response, ex);
                      } else {
                        response.sendError(HttpServletResponse.SC_NOT_FOUND);
                      }
                    })
                .accessDeniedHandler((request, response, ex) ->
                    response.sendError(HttpServletResponse.SC_NOT_FOUND)))
        .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
        // Après la règle d'autorisation : le 301 de barre finale exige un jeton valide.
        .addFilterAfter(new TrailingSlashGateFilter(), AuthorizationFilter.class)
        .build();
  }
}
