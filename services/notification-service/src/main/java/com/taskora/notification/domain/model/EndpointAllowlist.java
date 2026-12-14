package com.taskora.notification.domain.model;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Liste blanche anti-SSRF des services push (N-ADR-5). Aucune configuration. */
public final class EndpointAllowlist {

  private static final int MAX_BYTES = 2000;

  /** {@code PushSender::ALLOWED_HOSTS}, ancré par {@code matches()} (EN6). */
  private static final Pattern ALLOWED_HOSTS =
      Pattern.compile(
          "fcm\\.googleapis\\.com|android\\.googleapis\\.com"
              + "|updates\\.push\\.services\\.mozilla\\.com|push\\.services\\.mozilla\\.com"
              + "|[a-z0-9.-]*\\.push\\.apple\\.com|[a-z0-9-]+\\.notify\\.windows\\.com");

  /** {@code pchar} et {@code /} de la RFC 3986, en ASCII. */
  private static final String PATH_CHAR = "[A-Za-z0-9._~!$&'()*+,;=:@/-]++|%[0-9A-Fa-f]{2}";

  private static final String QUERY_CHAR = PATH_CHAR + "|\\?";

  /**
   * URI {@code https} de la RFC 3986 dont l'autorité est un nom seul : ni information
   * d'utilisateur, ni port, ni IPv6 (N-DV-1, N-DV-2).
   */
  private static final Pattern STRICT_URI =
      Pattern.compile(
          "https://[A-Za-z0-9.-]++(?:/(?:"
              + PATH_CHAR
              + ")*+)?(?:\\?(?:"
              + QUERY_CHAR
              + ")*+)?(?:#(?:"
              + QUERY_CHAR
              + ")*+)?");

  private EndpointAllowlist() {}

  /**
   * Endpoint autorisé : règle de {@code PushSender::isAllowedEndpoint}, borne de 2 000 octets et
   * exigences plus strictes de N-ADR-5.
   *
   * @param endpoint endpoint
   * @return vrai si autorisé
   */
  public static boolean isAllowed(String endpoint) {
    if (endpoint.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES
        || !STRICT_URI.matcher(endpoint).matches()) {
      return false;
    }
    PhpParseUrl.Parts parts = PhpParseUrl.parse(endpoint).orElse(null);
    if (parts == null) {
      return false;
    }
    String host = parts.host();
    return host != null
        && acceptedBySymfony(parts, host)
        // Aucun écart entre l'analyseur qui valide et celui qui envoie (N-DV-3).
        && host.equalsIgnoreCase(uriHost(endpoint));
  }

  /** Règle de {@code PushSender::isAllowedEndpoint}, {@code empty()} compris. */
  private static boolean acceptedBySymfony(PhpParseUrl.Parts parts, String host) {
    Integer port = parts.port();
    String user = parts.user();
    return "https".equals(parts.scheme())
        && (port == null || port == 0)
        && (user == null || user.isEmpty() || "0".equals(user))
        && ALLOWED_HOSTS.matcher(host.toLowerCase(Locale.ROOT)).matches();
  }

  private static @Nullable String uriHost(String endpoint) {
    try {
      return new URI(endpoint).getHost();
    } catch (URISyntaxException e) {
      return null;
    }
  }
}
