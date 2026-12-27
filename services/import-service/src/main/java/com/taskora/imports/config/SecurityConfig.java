package com.taskora.imports.config;

import com.taskora.imports.adapter.in.web.ImportSlotFilter;
import com.taskora.imports.adapter.in.web.security.LexikAuthenticationEntryPoint;
import com.taskora.imports.adapter.in.web.security.LexikCompatibleJwtFilter;
import com.taskora.imports.adapter.in.web.security.LexikTokenExtractor;
import com.taskora.imports.application.port.in.ResolveAuthenticatedUserUseCase;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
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
 * Sécurité de T1 et T2 (I-ADR-9), sans état : les deux routes d'import et les quatre routes {@code
 * trello-files} exigent un jeton porteur au format Lexik ; la santé et la page d'erreur sont
 * permises ; tout le reste répond 404 en JSON.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class SecurityConfig {

  // java:S4502 écartée pour cette seule méthode, motif d'I-ADR-9 point 5 (ci-dessous).
  @SuppressWarnings("java:S4502")
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http, ResolveAuthenticatedUserUseCase resolver) throws Exception {
    PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
    RequestMatcher imports =
        new OrRequestMatcher(
            paths.matcher("/api/import/trello"),
            paths.matcher("/api/import/trello/check"),
            paths.matcher(HttpMethod.GET, "/api/boards/{id:\\d+}/trello-files"),
            paths.matcher(HttpMethod.DELETE, "/api/boards/{id:\\d+}/trello-files"),
            paths.matcher(HttpMethod.POST, "/api/boards/{id:\\d+}/trello-files/transfer"),
            paths.matcher(HttpMethod.POST, "/api/boards/{id:\\d+}/trello-files/retry"));
    LexikAuthenticationEntryPoint lexik = new LexikAuthenticationEntryPoint();
    // Filtres instanciés ici (pas des beans) : Boot ne doit pas les enregistrer une seconde fois.
    LexikCompatibleJwtFilter jwtFilter =
        new LexikCompatibleJwtFilter(imports, resolver, new LexikTokenExtractor(), lexik);
    // CSRF désactivé (I-ADR-9 point 5) : l'identité ne vient que de l'en-tête Authorization, qu'un
    // navigateur n'ajoute jamais seul ; aucune session, aucun cookie émis ni lu.
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(auth ->
            auth.requestMatchers("/error", "/actuator/health", "/actuator/health/**")
                .permitAll()
                .requestMatchers(imports)
                .authenticated()
                .anyRequest()
                .denyAll())
        .exceptionHandling(e ->
            e.authenticationEntryPoint(
                    (request, response, ex) -> {
                      if (imports.matches(request)) {
                        lexik.commence(request, response, ex);
                      } else {
                        notFound(response);
                      }
                    })
                .accessDeniedHandler((request, response, ex) -> notFound(response)))
        .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
        // Après la règle d'autorisation : la place d'import n'est prise qu'avec un jeton valide.
        .addFilterAfter(new ImportSlotFilter(), AuthorizationFilter.class)
        .build();
  }

  private static void notFound(HttpServletResponse response) throws IOException {
    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getOutputStream().write("{\"error\":\"Not Found\"}".getBytes(StandardCharsets.UTF_8));
  }
}
