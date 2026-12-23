package com.taskora.gateway.application.service;

import com.taskora.gateway.application.port.in.LoginLimitUseCase;
import com.taskora.gateway.application.port.out.LoginLimitSwitchPort;
import com.taskora.gateway.domain.loginlimit.LoginLimiter;
import com.taskora.gateway.domain.loginlimit.LoginLimiter.Decision;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Limite active seulement avec l'autorisation de la configuration ET l'interrupteur à chaud. */
public final class LoginLimitService implements LoginLimitUseCase {
  private final boolean authorized;
  private final LoginLimitSwitchPort hotSwitch;
  private final LoginLimiter limiter;

  /**
   * Crée le service.
   *
   * @param authorized autorisation de la configuration
   * @param hotSwitch interrupteur à chaud
   * @param limiter compteurs
   */
  public LoginLimitService(
      boolean authorized, LoginLimitSwitchPort hotSwitch, LoginLimiter limiter) {
    this.authorized = authorized;
    this.hotSwitch = hotSwitch;
    this.limiter = limiter;
  }

  @Override
  public boolean active() {
    return authorized && hotSwitch.isOn();
  }

  @Override
  public Decision tryAcquire(@Nullable String email, String ip) {
    return limiter.tryAcquire(email, ip);
  }
}
