package com.taskora.gateway.application.service;

import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import com.taskora.gateway.application.port.out.UpstreamSettingsSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.UpstreamSettings;

/** Résout l'amont d'une famille à partir des réglages en vigueur. */
public final class UpstreamResolver implements ResolveUpstreamUseCase {
  private final UpstreamSettingsSource settings;

  /**
   * Crée le service.
   *
   * @param settings source des amonts
   */
  public UpstreamResolver(UpstreamSettingsSource settings) {
    this.settings = settings;
  }

  @Override
  public boolean ready() {
    return settings.loaded();
  }

  @Override
  public ResolvedUpstream resolve(Family family) {
    String hostPort = settings.current().hostPort(family);
    boolean usable = hostPort != null && UpstreamSettings.hasUsablePort(hostPort);
    return new ResolvedUpstream(family, usable ? hostPort : null);
  }
}
