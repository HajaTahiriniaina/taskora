package com.taskora.gateway.application.service;

import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import com.taskora.gateway.application.port.out.UpstreamsFileState;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.ServiceAddresses;

/** Résout l'amont d'une famille : adresse fixe du service, disponibilité du fichier d'amonts. */
public final class UpstreamResolver implements ResolveUpstreamUseCase {
  private final ServiceAddresses addresses;
  private final UpstreamsFileState upstreamsFile;

  /**
   * Crée le service.
   *
   * @param addresses adresses des services
   * @param upstreamsFile état du fichier d'amonts
   */
  public UpstreamResolver(ServiceAddresses addresses, UpstreamsFileState upstreamsFile) {
    this.addresses = addresses;
    this.upstreamsFile = upstreamsFile;
  }

  @Override
  public boolean ready() {
    return upstreamsFile.loaded();
  }

  @Override
  public ResolvedUpstream resolve(Family family) {
    String hostPort = addresses.hostPort(family);
    boolean usable = hostPort != null && ServiceAddresses.hasUsablePort(hostPort);
    return new ResolvedUpstream(family, usable ? hostPort : null);
  }
}
