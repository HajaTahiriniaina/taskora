package com.taskora.gateway.config;

import com.taskora.gateway.adapter.in.web.LoginLimitFilter;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.application.port.in.LoginLimitUseCase;
import com.taskora.gateway.application.service.LoginLimitService;
import com.taskora.gateway.domain.loginlimit.LoginLimiter;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Assemblage de la limite E9 (G-ADR-14). */
@Configuration
public class LoginLimitConfig {
  private static final int MAX_COUNTERS = 50_000;

  /** Les compteurs sont vidés dès que l'interrupteur repasse à {@code off}. */
  @Bean
  LoginLimitUseCase loginLimitUseCase(
      LoginLimitProperties properties, UpstreamsFileSource upstreams) {
    LoginLimiter limiter =
        new LoginLimiter(
            Clock.systemUTC(),
            new LoginLimiter.Settings(
                properties.maxFailures(),
                properties.maxFailuresPerIp(),
                properties.window(),
                MAX_COUNTERS));
    upstreams.onLoginLimitOff(limiter::clear);
    return new LoginLimitService(properties.enabled(), upstreams, limiter);
  }

  @Bean
  LoginLimitFilter loginLimitFilter(LoginLimitUseCase limit) {
    return new LoginLimitFilter(limit);
  }
}
