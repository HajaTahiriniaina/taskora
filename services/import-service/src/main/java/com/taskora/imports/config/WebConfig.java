package com.taskora.imports.config;

import com.taskora.imports.adapter.in.web.RoutingMarkerFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Filtres de l'API (port 8080). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class WebConfig {

  /** Marqueur de routage, avant la sécurité : présent aussi sur un refus. */
  @Bean
  FilterRegistrationBean<RoutingMarkerFilter> routingMarkerFilter(ImportProperties properties) {
    FilterRegistrationBean<RoutingMarkerFilter> registration =
        new FilterRegistrationBean<>(new RoutingMarkerFilter(properties.routingMarker()));
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }
}
