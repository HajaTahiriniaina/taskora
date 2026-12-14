package com.taskora.notification.adapter.out.push;

import java.io.Serial;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import org.apache.hc.client5.http.DnsResolver;

/** Ne rend que les adresses unicast publiques (N-ADR-5 point 3). */
public final class PublicAddressDnsResolver implements DnsResolver {
  /** {@code 64:ff9b::/96}. */
  private static final byte[] NAT64_PREFIX = {
    0, 0x64, (byte) 0xff, (byte) 0x9b, 0, 0, 0, 0, 0, 0, 0, 0
  };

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
    InetAddress[] addresses = system.resolve(host);
    if (addresses == null) {
      // Une adresse non résolue serait résolue plus tard, sans filtre.
      throw new UnknownHostException("Résolution sans adresse.");
    }
    InetAddress[] allowed =
        Arrays.stream(addresses)
            .filter(PublicAddressDnsResolver::isPublic)
            .toArray(InetAddress[]::new);
    if (allowed.length == 0) {
      throw new BlockedAddressException("Aucune adresse publique pour l'hôte.");
    }
    return allowed;
  }

  @Override
  public String resolveCanonicalHostname(String host) throws UnknownHostException {
    return system.resolveCanonicalHostname(host);
  }

  private static boolean isPublic(InetAddress address) {
    byte[] b = address.getAddress();
    return b.length == 4 ? isPublicIpv4(b, 0) : isPublicIpv6(b);
  }

  private static boolean isPublicIpv4(byte[] b, int from) {
    int first = b[from] & 0xff;
    int second = b[from + 1] & 0xff;
    int third = b[from + 2] & 0xff;
    // 0/8, 10/8, 127/8, 224/4 et 240/4 (dont la diffusion), puis les plages par préfixe.
    if (first == 0 || first == 10 || first == 127 || first >= 224) {
      return false;
    }
    return switch (first) {
      case 100 -> second < 64 || second > 127;
      case 169 -> second != 254;
      case 172 -> second < 16 || second > 31;
      case 192 -> second != 168 && !(second == 0 && (third == 0 || third == 2));
      case 198 -> second != 18 && second != 19 && !(second == 51 && third == 100);
      case 203 -> !(second == 0 && third == 113);
      default -> true;
    };
  }

  /**
   * Unicast global seulement ({@code 2000::/3}), hors plages réservées ; les adresses qui
   * transportent une adresse IPv4 (NAT64, 6to4) sont jugées sur celle-ci.
   */
  private static boolean isPublicIpv6(byte[] b) {
    if (Arrays.equals(b, 0, 12, NAT64_PREFIX, 0, 12)) {
      return isPublicIpv4(b, 12);
    }
    if ((b[0] & 0xe0) != 0x20) {
      // ::, ::1, IPv4 représentées, fc00::/7, fe80::/10, ff00::/8…
      return false;
    }
    int first = (b[0] & 0xff) << 8 | (b[1] & 0xff);
    int second = (b[2] & 0xff) << 8 | (b[3] & 0xff);
    if (first == 0x2002) {
      return isPublicIpv4(b, 2);
    }
    // 2001::/23 (affectations IETF) et 2001:db8::/32 (documentation).
    return !(first == 0x2001 && (second < 0x0200 || second == 0x0db8));
  }
}
