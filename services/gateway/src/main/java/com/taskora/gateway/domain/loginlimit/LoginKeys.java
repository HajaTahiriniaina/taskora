package com.taskora.gateway.domain.loginlimit;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Clés des compteurs E9 (G-ADR-14 points 4 à 6). L'e-mail n'est gardé que haché ; les journaux ne
 * reçoivent qu'une empreinte courte et une adresse tronquée.
 */
public final class LoginKeys {
  /** Clé commune : ne peut être confondue avec une empreinte, toujours hexadécimale. */
  private static final String COMMON_KEY = "commun";

  private static final char FIRST_PRINTABLE = ' ';
  private static final char LAST_PRINTABLE = '~';
  private static final int FINGERPRINT_LENGTH = 12;
  private static final int IPV4_PREFIX = 3;
  private static final int IPV6_COUNTED_PREFIX = 8;
  private static final int IPV6_LOGGED_PREFIX = 6;

  private LoginKeys() {}

  /**
   * Clé d'un e-mail. La collation {@code utf8mb4_unicode_ci} n'est pas reproduite : tout e-mail
   * contenant un caractère hors ASCII imprimable (U+0020 à U+007E) partage une seule clé, comme un
   * e-mail illisible. Sinon la clé est l'empreinte SHA-256 de l'e-mail sans casse ni espaces
   * finaux, les seules égalités que la base fait entre chaînes d'ASCII imprimable.
   *
   * @param email e-mail tel que reçu, ou null s'il est illisible
   * @return l'empreinte complète en hexadécimal, ou la clé commune
   */
  public static String emailKey(@Nullable String email) {
    if (email == null
        || !email.chars().allMatch(c -> c >= FIRST_PRINTABLE && c <= LAST_PRINTABLE)) {
      return COMMON_KEY;
    }
    int end = email.length();
    while (end > 0 && email.charAt(end - 1) == ' ') {
      end--;
    }
    return sha256(email.substring(0, end).toLowerCase(Locale.ROOT));
  }

  /**
   * Indique si une clé est celle que partagent les e-mails illisibles ou hors ASCII imprimable.
   *
   * @param emailKey clé rendue par {@link #emailKey(String)}
   * @return vrai pour la clé commune
   */
  public static boolean isCommonKey(String emailKey) {
    return COMMON_KEY.equals(emailKey);
  }

  /**
   * Empreinte d'un e-mail pour les journaux.
   *
   * @param email e-mail tel que reçu, ou null s'il est illisible
   * @return les premiers caractères de sa clé, ou le nom de la clé commune
   */
  public static String emailFingerprint(@Nullable String email) {
    String key = emailKey(email);
    return isCommonKey(key) ? key : key.substring(0, FINGERPRINT_LENGTH);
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
