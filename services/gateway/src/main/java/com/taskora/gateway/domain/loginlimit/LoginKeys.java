package com.taskora.gateway.domain.loginlimit;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Clés des compteurs E9 (G-ADR-14 points 4 à 6). L'e-mail n'est gardé que haché ; les journaux ne
 * reçoivent qu'une empreinte courte et une adresse tronquée.
 */
public final class LoginKeys {
  /** Diacritiques et caractères que la collation ignore (contrôle, format). */
  private static final Pattern IGNORED = Pattern.compile("[\\p{M}\\p{Cc}\\p{Cf}]");

  private static final int FINGERPRINT_LENGTH = 12;
  private static final int IPV4_PREFIX = 3;
  private static final int IPV6_COUNTED_PREFIX = 8;
  private static final int IPV6_LOGGED_PREFIX = 6;

  private LoginKeys() {}

  /**
   * Clé d'un e-mail : approximation de la collation {@code utf8mb4_unicode_ci} (NFKD, sans
   * diacritiques, sans casse, sans espaces finaux), puis SHA-256.
   *
   * @param email e-mail tel que reçu
   * @return l'empreinte complète en hexadécimal
   */
  public static String emailKey(String email) {
    String decomposed = Normalizer.normalize(email, Normalizer.Form.NFKD);
    // Majuscules puis minuscules : « ß » et « ss » se rejoignent, comme en base.
    String folded =
        IGNORED
            .matcher(decomposed)
            .replaceAll("")
            .toUpperCase(Locale.ROOT)
            .toLowerCase(Locale.ROOT);
    String normalized = IGNORED.matcher(folded).replaceAll("");
    int end = normalized.length();
    while (end > 0 && normalized.charAt(end - 1) == ' ') {
      end--;
    }
    return sha256(normalized.substring(0, end));
  }

  /**
   * Empreinte d'un e-mail pour les journaux.
   *
   * @param email e-mail tel que reçu
   * @return les premiers caractères de sa clé
   */
  public static String emailFingerprint(String email) {
    return emailKey(email).substring(0, FINGERPRINT_LENGTH);
  }

  /**
   * Clé d'une adresse : IPv4 entière, IPv6 réduite à son /64.
   *
   * @param ip adresse du client
   * @return la clé du compteur
   */
  public static String ipKey(String ip) {
    try {
      InetAddress address = InetAddress.ofLiteral(ip);
      return address instanceof Inet6Address
          ? HexFormat.of().formatHex(Arrays.copyOf(address.getAddress(), IPV6_COUNTED_PREFIX))
          : address.getHostAddress();
    } catch (IllegalArgumentException e) {
      return sha256(ip);
    }
  }

  /**
   * Adresse tronquée pour les journaux : /24 en IPv4, /48 en IPv6.
   *
   * @param ip adresse du client
   * @return l'adresse tronquée, ou {@code ?} si ce n'est pas une adresse
   */
  public static String truncatedIp(String ip) {
    try {
      InetAddress address = InetAddress.ofLiteral(ip);
      byte[] bytes = address.getAddress();
      if (address instanceof Inet6Address) {
        String hex = HexFormat.of().formatHex(Arrays.copyOf(bytes, IPV6_LOGGED_PREFIX));
        return hex.substring(0, 4) + ":" + hex.substring(4, 8) + ":" + hex.substring(8) + "::/48";
      }
      StringBuilder prefix = new StringBuilder();
      for (int i = 0; i < IPV4_PREFIX; i++) {
        prefix.append(bytes[i] & 0xff).append('.');
      }
      return prefix.append("0/24").toString();
    } catch (IllegalArgumentException e) {
      return "?";
    }
  }

  private static String sha256(String text) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponible", e);
    }
  }
}
