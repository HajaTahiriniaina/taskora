package com.taskora.imports.config;

import com.taskora.imports.adapter.in.web.ImportMultipartResolver;
import com.taskora.imports.adapter.in.web.RoutingMarkerFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.multipart.MultipartResolver;

/** Filtres de l'API (port 8080). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class WebConfig {

  /** Remplace le résolveur de Boot, qui lirait un multipart sur toute route (SC-IMPORT-041). */
  @Bean
  MultipartResolver multipartResolver() {
    return new ImportMultipartResolver();
  }

  /** Marqueur de routage, avant la sécurité : présent aussi sur un refus. */
  @Bean
  FilterRegistrationBean<RoutingMarkerFilter> routingMarkerFilter(ImportProperties properties) {
    FilterRegistrationBean<RoutingMarkerFilter> registration =
        new FilterRegistrationBean<>(new RoutingMarkerFilter(properties.routingMarker()));
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }
}
