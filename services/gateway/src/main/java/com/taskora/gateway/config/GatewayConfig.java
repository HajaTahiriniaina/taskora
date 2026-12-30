package com.taskora.gateway.config;

import com.taskora.gateway.adapter.in.web.CorsPolicy;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import com.taskora.gateway.application.port.out.UpstreamsFileState;
import com.taskora.gateway.application.service.UpstreamResolver;
import com.taskora.gateway.domain.routing.ServiceAddresses;
import com.taskora.security.jwt.LexikJwtValidator;
import com.taskora.security.jwt.PublicKeyLoader;
import java.nio.file.Path;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.GatewayFilterSpec;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Assemblage de la gateway : clé publique (obligatoire), adresses des services, fichier d'amonts
 * relu à chaud, route unique.
 */
@Configuration
@EnableConfigurationProperties({
  CorsProperties.class,
  LoginLimitProperties.class,
  ServicesProperties.class
})
public class GatewayConfig {

  /**
   * Clé publique JWT ; un fichier absent, vide ou illisible interrompt le démarrage (G-ADR-9).
   *
   * @param path chemin du PEM ({@code JWT_PUBLIC_KEY_PATH})
   * @return la clé publique RSA
   */
  @Bean
  RSAPublicKey jwtPublicKey(@Value("${gateway.jwt.public-key-path}") String path) {
    return PublicKeyLoader.fromPem(Path.of(path));
  }

  @Bean
  LexikJwtValidator lexikJwtValidator(RSAPublicKey jwtPublicKey) {
    return new LexikJwtValidator(jwtPublicKey, Clock.systemUTC());
  }

  @Bean
  CorsPolicy corsPolicy(CorsProperties properties) {
    return new CorsPolicy(properties.allowedOrigins());
  }

  @Bean(destroyMethod = "close")
  UpstreamsFileSource upstreamsFileSource(
      @Value("${gateway.upstreams.file}") String file,
      @Value("${gateway.upstreams.poll}") Duration poll) {
    return UpstreamsFileSource.watch(Path.of(file), poll);
  }

  /**
   * Une requête, une exécution (G-ADR-13) : Reactor Netty rejoue par défaut une requête après une
   * coupure, sans distinguer les écritures. La résolution DNS est bornée à 10 s, comme nginx.
   */
  @Bean
  HttpClientCustomizer singleExecutionHttpClient() {
    return client ->
        client.disableRetry(true).resolver(spec -> spec.cacheMaxTimeToLive(Duration.ofSeconds(10)));
  }

  @Bean
  ResolveUpstreamUseCase resolveUpstreamUseCase(
      ServicesProperties properties, UpstreamsFileState upstreamsFile) {
    return new UpstreamResolver(ServiceAddresses.of(properties.services()), upstreamsFile);
  }

  /**
   * Route unique : tout {@code /api/} ; l'amont est calculé par requête (UpstreamRoutingFilter),
   * l'URI déclarée ici n'est jamais jointe. Le {@code Host} d'origine est conservé. Les routes sans
   * service n'y arrivent pas (UnroutedPathFilter).
   */
  @Bean
  RouteLocator apiRoute(RouteLocatorBuilder builder) {
    return builder
        .routes()
        .route(
            "api",
            r ->
                r.predicate(
                        exchange -> exchange.getRequest().getURI().getRawPath().startsWith("/api/"))
                    .filters(GatewayFilterSpec::preserveHostHeader)
                    .uri("http://upstream.invalid"))
        .build();
  }
}
