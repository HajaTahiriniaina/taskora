package com.taskora.imports.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Configuration validée (I-ADR-6), refusée avant toute connexion. */
@Configuration(proxyBeanMethods = false)
public class PropertiesConfig {

  @Bean
  ImportProperties importProperties(Environment environment) {
    return ConfigurationGuard.validate(environment::getProperty);
  }
}
