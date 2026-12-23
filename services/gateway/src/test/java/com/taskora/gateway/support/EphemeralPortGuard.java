package com.taskora.gateway.support;

import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Déclaré dans {@code META-INF/spring.factories} (tests seulement) : refuse, avant l'ouverture du
 * serveur, tout démarrage d'une application dont {@code server.port} n'est pas 0. Sans ce refus, un
 * port passé par {@code SpringApplicationBuilder.properties} est écrasé par application.yml et la
 * gateway démarre sur 8080.
 */
public final class EphemeralPortGuard
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    if (context instanceof WebServerApplicationContext) {
      String port = context.getEnvironment().getProperty("server.port");
      if (!"0".equals(port)) {
        throw new IllegalStateException(
            "démarrage refusé en test : server.port="
                + port
                + " ; passer « --server.port=0 » en argument ou webEnvironment=RANDOM_PORT");
      }
    }
  }
}
