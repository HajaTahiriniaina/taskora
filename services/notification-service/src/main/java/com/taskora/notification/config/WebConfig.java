package com.taskora.notification.config;

import com.taskora.notification.adapter.in.web.RoutingMarkerFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Filtres de l'API (port 8080). */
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
      NotificationProperties properties) {
    FilterRegistrationBean<RoutingMarkerFilter> registration =
        new FilterRegistrationBean<>(new RoutingMarkerFilter(properties.routingMarker()));
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }
}
