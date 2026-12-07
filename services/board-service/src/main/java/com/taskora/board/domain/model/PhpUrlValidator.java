package com.taskora.board.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * {@code filter_var($v, FILTER_VALIDATE_URL)} de PHP 8.4 sans option (H4, B-ADR-15 point 8), porté
 * de {@code php_filter_validate_url} ({@code ext/filter/logical_filters.c}) et de {@code
 * php_url_parse_ex2} ({@code ext/standard/url.c}) :
 *
 * <ol>
 *   <li>{@code FILTER_SANITIZE_URL} ne doit rien retirer : lettres et chiffres ASCII, et {@code
 *       $-_.+!*'(),{}|\^~[]`<>#%";/?:@&=} seulement (blancs, contrôles et non-ASCII refusés) ;
 *   <li>{@code parse_url} doit réussir et donner un schéma ;
 *   <li>{@code http} ou {@code https} (casse ignorée) : hôte exigé, adresse IPv6 entre crochets ou
 *       nom d'hôte valide (étiquettes alphanumériques, tiret intérieur, 63 caractères par
 *       étiquette, 253 au total, point final ignoré) ;
 *   <li>hôte absent permis seulement pour {@code mailto}, {@code news}, {@code file} (casse exacte)
 *       ;
 *   <li>utilisateur et mot de passe éventuels : caractères non réservés, sous-délimiteurs, {@code
 *       :} ou {@code %} suivi d'un chiffre et d'un hexadécimal.
 * </ol>
 *
 * <p>Les autres schémas ne sont pas contrôlés au-delà (comme PHP : {@code javascript://hôte/…} est
 * acceptée, {@code javascript:alert(1)} refusée faute d'hôte). Fonction pure, sans cadriciel.
 */
public final class PhpUrlValidator {
  /** Caractères gardés par {@code FILTER_SANITIZE_URL}, en plus des lettres et chiffres ASCII. */
  private static final String SANITIZE_KEPT = "$-_.+!*'(),{}|\\^~[]`<>#%\";/?:@&=";

  /** Caractères permis dans {@code user} et {@code pass} ({@code is_userinfo_valid}). */
  private static final String USERINFO = "-._~!$&'()*+,;=:";

  private static final int MAX_DOMAIN = 253;
  private static final int MAX_LABEL = 63;
  private static final int MAX_PORT = 65535;
  private static final int MAX_PORT_DIGITS = 5;
  private static final int SCHEME_PORT_LIMIT = 7;
  private static final int IPV6_BLOCKS = 8;
  private static final int IPV6_BLOCK_DIGITS = 4;
  private static final int IPV4_PARTS = 4;
  private static final int IPV4_MAX = 255;
  private static final int IPV4_DIGITS = 3;

  private PhpUrlValidator() {}

  /** Parties utiles de {@code parse_url}. */
  private record Parsed(
      String scheme, @Nullable String host, @Nullable String user, @Nullable String pass) {}

  /**
   * Validation d'une URL.
   *
   * @param url chaîne reçue
   * @return vrai si {@code FILTER_VALIDATE_URL} de PHP l'accepte
   */
  public static boolean isValid(String url) {
    if (url.isEmpty()) {
      return false;
    }
    for (int i = 0; i < url.length(); i++) {
      char c = url.charAt(i);
      if (!isAlnum(c) && SANITIZE_KEPT.indexOf(c) < 0) {
        return false;
      }
    }
    Parsed parsed = parse(url);
    if (parsed == null) {
      return false;
    }
    String scheme = parsed.scheme();
    String host = parsed.host();
    if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
      if (host == null) {
        return false;
      }
      int l = host.length();
      if (host.charAt(0) == '['
          && host.charAt(l - 1) == ']'
          && l >= 2
          && validIpv6(host.substring(1, l - 1))) {
        return true;
      }
      if (!validDomain(host)) {
        return false;
      }
    }
    if (host == null
        && !"mailto".equals(scheme)
        && !"news".equals(scheme)
        && !"file".equals(scheme)) {
      return false;
    }
    String user = parsed.user();
    String pass = parsed.pass();
    return (user == null || validUserinfo(user)) && (pass == null || validUserinfo(pass));
  }

  /**
   * {@code php_url_parse_ex2}, réduit à ce que la validation lit : toute issue sans schéma (échec,
   * URL relative, chemin seul, {@code hôte:port}) donne {@code null}, comme le refus final de PHP.
   */
  private static @Nullable Parsed parse(String str) {
    int ue = str.length();
    int e = str.indexOf(':');
    if (e <= 0) {
      // Pas de « : », ou « : » en tête : jamais de schéma.
      return null;
    }
    for (int p = 0; p < e; p++) {
      char c = str.charAt(p);
      if (!isAlnum(c) && c != '+' && c != '.' && c != '-') {
        // Schéma invalide : port, URL relative ou chemin seul, toujours sans schéma.
        return null;
      }
    }
    String scheme = str.substring(0, e);
    if (e + 1 == ue) {
      return new Parsed(scheme, null, null, null);
    }
    if (str.charAt(e + 1) != '/') {
      int p = e + 1;
      while (p < ue && isDigit(str.charAt(p))) {
        p++;
      }
      if ((p == ue || str.charAt(p) == '/') && p - e < SCHEME_PORT_LIMIT) {
        // « a.com:80 » : lu comme hôte et port, sans schéma.
        return null;
      }
      return new Parsed(scheme, null, null, null);
    }
    if (e + 2 < ue && str.charAt(e + 2) == '/') {
      int s = e + 3;
      if ("file".equalsIgnoreCase(scheme) && e + 3 < ue && str.charAt(e + 3) == '/') {
        return new Parsed(scheme, null, null, null);
      }
      return parseHost(str, s, scheme);
    }
    return new Parsed(scheme, null, null, null);
  }

  /** Bloc {@code parse_host} de {@code php_url_parse_ex2}. */
  private static @Nullable Parsed parseHost(String str, int start, String scheme) {
    int ue = str.length();
    int s = start;
    int e = ue;
    for (int i = s; i < ue; i++) {
      char c = str.charAt(i);
      if (c == '/' || c == '?' || c == '#') {
        e = i;
        break;
      }
    }
    String user = null;
    String pass = null;
    int at = lastIndexOf(str, '@', s, e);
    if (at >= 0) {
      int colon = str.indexOf(':', s);
      if (colon >= 0 && colon < at) {
        user = str.substring(s, colon);
        pass = str.substring(colon + 1, at);
      } else {
        user = str.substring(s, at);
      }
      s = at + 1;
    }
    int p;
    if (s < ue && str.charAt(s) == '[' && e > 0 && str.charAt(e - 1) == ']') {
      p = -1;
    } else {
      p = lastIndexOf(str, ':', s, e);
    }
    int hostEnd = e;
    if (p >= 0) {
      int q = p + 1;
      if (e - q > MAX_PORT_DIGITS) {
        return null;
      }
      if (e - q > 0 && !validPort(str.substring(q, e))) {
        return null;
      }
      hostEnd = p;
    }
    if (hostEnd - s < 1) {
      return null;
    }
    return new Parsed(scheme, str.substring(s, hostEnd), user, pass);
  }

  /** {@code ZEND_STRTOL(port, &end, 10)} : au moins un chiffre lu, valeur dans [0, 65535]. */
  private static boolean validPort(String port) {
    int i = 0;
    int n = port.length();
    while (i < n && isSpace(port.charAt(i))) {
      i++;
    }
    boolean negative = false;
    if (i < n && (port.charAt(i) == '+' || port.charAt(i) == '-')) {
      negative = port.charAt(i) == '-';
      i++;
    }
    int digits = 0;
    long value = 0;
    while (i < n && isDigit(port.charAt(i))) {
      value = value * 10 + (port.charAt(i) - '0');
      digits++;
      i++;
    }
    if (digits == 0) {
      return false;
    }
    long signed = negative ? -value : value;
    return signed >= 0 && signed <= MAX_PORT;
  }

  /** {@code _php_filter_validate_domain} avec {@code FILTER_FLAG_HOSTNAME}. */
  private static boolean validDomain(String domain) {
    int l = domain.length();
    int e = l;
    if (l > 0 && domain.charAt(l - 1) == '.') {
      e = l - 1;
      l--;
    }
    if (l > MAX_DOMAIN) {
      return false;
    }
    char first = at(domain, 0);
    if (first == '.' || !isAlnum(first)) {
      return false;
    }
    int label = 1;
    for (int s = 0; s < e; s++) {
      char c = domain.charAt(s);
      if (c == '.') {
        char next = at(domain, s + 1);
        if (next == '.' || !isAlnum(at(domain, s - 1)) || !isAlnum(next)) {
          return false;
        }
        label = 1;
      } else {
        if (label > MAX_LABEL || ((c != '-' || at(domain, s + 1) == '\0') && !isAlnum(c))) {
          return false;
        }
        label++;
      }
    }
    return true;
  }

  /** {@code _php_filter_validate_ipv6} (adresse sans crochets). */
  private static boolean validIpv6(String str) {
    if (str.indexOf(':') < 0) {
      return false;
    }
    int end = str.length();
    int blocks = 0;
    int compressed = -1;
    int dot = str.indexOf('.');
    if (dot >= 0) {
      int ipv4 = dot;
      while (ipv4 > 0 && str.charAt(ipv4 - 1) != ':') {
        ipv4--;
      }
      if (!validIpv4(str.substring(ipv4))) {
        return false;
      }
      end = ipv4;
      if (end < 2) {
        return false;
      }
      if (str.charAt(ipv4 - 2) != ':') {
        end--;
      }
      blocks = 2;
    }
    int i = 0;
    while (i < end) {
      if (str.charAt(i) == ':') {
        if (++i >= end) {
          return false;
        }
        if (str.charAt(i) == ':') {
          if (compressed >= 0) {
            return false;
          }
          compressed = blocks++;
          if (++i == end) {
            return blocks <= IPV6_BLOCKS;
          }
        } else if (i - 1 == 0) {
          return false;
        }
      }
      int n = 0;
      while (i < end && isHex(str.charAt(i))) {
        n++;
        i++;
      }
      if (n < 1 || n > IPV6_BLOCK_DIGITS) {
        return false;
      }
      if (++blocks > IPV6_BLOCKS) {
        return false;
      }
    }
    return (compressed >= 0 && blocks <= IPV6_BLOCKS) || blocks == IPV6_BLOCKS;
  }

  /** {@code _php_filter_validate_ipv4} : quatre nombres décimaux de 0 à 255, sans zéro de tête. */
  private static boolean validIpv4(String str) {
    int end = str.length();
    int i = 0;
    int parts = 0;
    while (i < end) {
      char c = str.charAt(i);
      if (!isDigit(c)) {
        return false;
      }
      boolean leadingZero = c == '0';
      int digits = 1;
      int num = c - '0';
      i++;
      while (i < end && isDigit(str.charAt(i))) {
        num = num * 10 + (str.charAt(i) - '0');
        i++;
        if (num > IPV4_MAX || ++digits > IPV4_DIGITS) {
          return false;
        }
      }
      if (leadingZero && (num != 0 || digits > 1)) {
        return false;
      }
      parts++;
      if (parts == IPV4_PARTS) {
        return i == end;
      }
      if (i >= end || str.charAt(i++) != '.') {
        return false;
      }
    }
    return false;
  }

  /** {@code is_userinfo_valid}. */
  private static boolean validUserinfo(String s) {
    int n = s.length();
    int i = 0;
    while (i < n) {
      char c = s.charAt(i);
      if (isAlnum(c) || USERINFO.indexOf(c) >= 0) {
        i++;
      } else if (c == '%' && isDigit(at(s, i + 1)) && isHex(at(s, i + 2))) {
        i += 3;
      } else {
        return false;
      }
    }
    return true;
  }

  private static int lastIndexOf(String s, char c, int from, int to) {
    for (int i = to - 1; i >= from; i--) {
      if (s.charAt(i) == c) {
        return i;
      }
    }
    return -1;
  }

  /** Caractère à l'indice, ou NUL hors de la chaîne (fin de chaîne C). */
  private static char at(String s, int i) {
    return i >= 0 && i < s.length() ? s.charAt(i) : '\0';
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  private static boolean isAlnum(char c) {
    return isDigit(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  private static boolean isHex(char c) {
    return isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
  }

  private static boolean isSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f';
  }
}
