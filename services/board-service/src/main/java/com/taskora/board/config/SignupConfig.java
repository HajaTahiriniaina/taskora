package com.taskora.board.config;

import com.taskora.board.adapter.out.security.HmacSignupTokenIssuer;
import com.taskora.board.application.port.out.SignupTokenPort;
import com.taskora.board.application.service.SignupTokenService;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Lien d'inscription des personnes invitées (P-ADR-2). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SignupProperties.class)
public class SignupConfig {

  @Bean
  public HmacSignupTokenIssuer signupTokenIssuer(
      SignupProperties signup,
      BoardProperties board,
      NotificationEndpointProperties notification,
      StorageEndpointProperties storage,
      ImportEndpointProperties importEndpoint) {
    return new HmacSignupTokenIssuer(signup.accepted(board, notification, storage, importEndpoint));
  }

  @Bean
  public SignupTokenService signupTokenService(
      SignupProperties signup, SignupTokenPort tokens, Clock clock) {
    String inviters = signup.inviters();
    return new SignupTokenService(
        inviters == null ? List.of() : List.of(inviters.split(",")), tokens, clock);
  }
}
