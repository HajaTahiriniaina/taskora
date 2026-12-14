package com.taskora.notification.adapter.out.push;

import java.io.Serial;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.hc.client5.http.DnsResolver;

/** Ne rend que les adresses unicast publiques (N-ADR-5 point 3). */
public final class PublicAddressDnsResolver implements DnsResolver {
  private final DnsResolver system;

  /**
   * Crée le résolveur.
   *
   * @param system résolution réelle
   */
  public PublicAddressDnsResolver(DnsResolver system) {
    this.system = system;
  }

  /** Aucune adresse publique pour l'hôte. */
  public static final class BlockedAddressException extends UnknownHostException {
    @Serial private static final long serialVersionUID = 1L;

    /**
     * Crée l'exception.
     *
     * @param message message sans adresse
     */
    public BlockedAddressException(String message) {
      super(message);
    }
  }

  @Override
  public InetAddress[] resolve(String host) throws UnknownHostException {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public String resolveCanonicalHostname(String host) throws UnknownHostException {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
