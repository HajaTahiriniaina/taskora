package com.taskora.board.domain.model;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * {@code Uploads::keyFromUrl} : chemin de l'URL ({@code parse_url(…, PHP_URL_PATH)}, tout hôte,
 * requête et fragment ignorés, caractères de contrôle remplacés par {@code _}) conforme à {@code
 * #^/uploads/(KEY_PATTERN)$#} ({@code $} de PCRE sans {@code D}).
 */
public final class UploadKey {
  /** {@code Uploads::KEY_PATTERN}. */
  public static final String KEY_PATTERN =
      "\\d{4}/\\d{2}/[a-f0-9]{32}(?:\\.(?:png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})";

  /** {@code $} de PCRE sans {@code D} : fin, ou devant un saut de ligne final. */
  private static final Pattern UPLOAD_PATH =
      Pattern.compile("^/uploads/(" + KEY_PATTERN + ")\n?\\z");

  /** Clé entière, dont l'identifiant d'objet est le groupe 1. */
  private static final Pattern WHOLE_KEY =
      Pattern.compile("(?=" + KEY_PATTERN + "\\z)\\d{4}/\\d{2}/([a-f0-9]{32}).*", Pattern.DOTALL);

  private static final int MAX_PORT = 65535;
  private static final int MAX_PORT_DIGITS = 5;
  private static final int SCHEME_PORT_LIMIT = 7;
  private static final char CONTROL_LIMIT = 0x20;
  private static final char DELETE = 0x7F;

  private UploadKey() {}

  /**
   * Clé de stockage d'une URL.
   *
   * @param url URL brute
   * @return clé, ou vide si l'URL ne désigne pas un téléversement
   */
  public static Optional<String> fromUrl(String url) {
    String path = path(url);
    if (path == null) {
      return Optional.empty();
    }
    Matcher m = UPLOAD_PATH.matcher(path);
    if (!m.find()) {
      return Optional.empty();
    }
    String key = m.group(1);
    return key == null || key.isEmpty() ? Optional.empty() : Optional.of(key);
  }

  /**
   * Identifiant d'objet d'une clé : ses 32 chiffres hexadécimaux, tirés au hasard au téléversement,
   * donc propres à un seul fichier.
   *
   * @param key clé de stockage
   * @return identifiant, ou vide si la clé ne suit pas {@link #KEY_PATTERN}
   */
  public static Optional<String> objectId(String key) {
    Matcher m = WHOLE_KEY.matcher(key);
    return m.matches() ? Optional.ofNullable(m.group(1)) : Optional.empty();
  }

  /**
   * {@code parse_url($url, PHP_URL_PATH)} ({@code php_url_parse_ex2} de PHP 8.4) : {@code null} si
   * l'analyse échoue ou si l'URL n'a pas de chemin.
   */
  static @Nullable String path(String str) {
    int ue = str.length();
    int s = 0;
    int e = str.indexOf(':');
    if (e > 0) {
      int bad = -1;
      for (int p = 0; p < e; p++) {
        char c = str.charAt(p);
        if (!isAlnum(c) && c != '+' && c != '.' && c != '-') {
          bad = p;
          break;
        }
      }
      if (bad >= 0) {
        int question = str.indexOf('?');
        if (e + 1 < ue && question >= 0 && e < question) {
          return parsePort(str, s, e);
        }
        if (isRelativeScheme(str, s)) {
          return parseHost(str, s + 2, false);
        }
        return justPath(str, s);
      }
      if (e + 1 == ue) {
        return null;
      }
      if (str.charAt(e + 1) != '/') {
        int p = e + 1;
        while (p < ue && isDigit(str.charAt(p))) {
          p++;
        }
        if ((p == ue || str.charAt(p) == '/') && p - e < SCHEME_PORT_LIMIT) {
          return parsePort(str, s, e);
        }
        return justPath(str, e + 1);
      }
      if (e + 2 < ue && str.charAt(e + 2) == '/') {
        s = e + 3;
        if ("file".equalsIgnoreCase(str.substring(0, e))
            && e + 3 < ue
            && str.charAt(e + 3) == '/') {
          if (e + 5 < ue && str.charAt(e + 5) == ':') {
            s = e + 4;
          }
          return justPath(str, s);
        }
        return parseHost(str, s, false);
      }
      return justPath(str, e + 1);
    }
    if (e == 0) {
      return parsePort(str, s, e);
    }
    if (isRelativeScheme(str, s)) {
      return parseHost(str, s + 2, false);
    }
    return justPath(str, s);
  }

  /** Bloc {@code parse_port} : {@code hôte:port} sans schéma. */
  private static @Nullable String parsePort(String str, int start, int colon) {
    int ue = str.length();
    int s = start;
    int p = colon + 1;
    int pp = p;
    while (pp < ue && pp - p < MAX_PORT_DIGITS + 1 && isDigit(str.charAt(pp))) {
      pp++;
    }
    if (pp - p > 0 && pp - p <= MAX_PORT_DIGITS && (pp == ue || str.charAt(pp) == '/')) {
      long port = Long.parseLong(str.substring(p, pp));
      if (port > MAX_PORT) {
        return null;
      }
      if (isRelativeScheme(str, s)) {
        s += 2;
      }
      // PHP relit le port dans l'hôte si celui-ci vaut 0 (« if (!ret->port) »).
      return parseHost(str, s, port != 0);
    }
    if (p == pp && pp == ue) {
      return null;
    }
    if (isRelativeScheme(str, s)) {
      return parseHost(str, s + 2, false);
    }
    return justPath(str, s);
  }

  /** Bloc {@code parse_host} : utilisateur, hôte et port ignorés, mais contrôlés comme PHP. */
  private static @Nullable String parseHost(String str, int start, boolean hasPort) {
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
    int at = lastIndexOf(str, '@', s, e);
    if (at >= 0) {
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
      if (!hasPort) {
        int q = p + 1;
        if (e - q > MAX_PORT_DIGITS) {
          return null;
        }
        if (e - q > 0 && !validPort(str.substring(q, e))) {
          return null;
        }
      }
      hostEnd = p;
    }
    if (hostEnd - s < 1) {
      return null;
    }
    if (e == ue) {
      return null;
    }
    return justPath(str, e);
  }

  /** Bloc {@code just_path} : fragment et requête retirés ; chemin vide si {@code s == ue}. */
  private static @Nullable String justPath(String str, int s) {
    int ue = str.length();
    int e = ue;
    int hash = str.indexOf('#', s);
    if (hash >= 0) {
      e = hash;
    }
    int question = indexOf(str, '?', s, e);
    if (question >= 0) {
      e = question;
    }
    if (s < e || s == ue) {
      return replaceControlChars(str.substring(s, e));
    }
    return null;
  }

  private static boolean isRelativeScheme(String str, int s) {
    return s + 1 < str.length() && str.charAt(s) == '/' && str.charAt(s + 1) == '/';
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
    long signed = negative ? -value : value;
    return digits > 0 && signed >= 0 && signed <= MAX_PORT;
  }

  /** {@code php_replace_controlchars} : {@code iscntrl} → {@code _}. */
  private static String replaceControlChars(String s) {
    StringBuilder out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      out.append(c < CONTROL_LIMIT || c == DELETE ? '_' : c);
    }
    return out.toString();
  }

  private static int lastIndexOf(String s, char c, int from, int to) {
    for (int i = to - 1; i >= from; i--) {
      if (s.charAt(i) == c) {
        return i;
      }
    }
    return -1;
  }

  private static int indexOf(String s, char c, int from, int to) {
    for (int i = from; i < to; i++) {
      if (s.charAt(i) == c) {
        return i;
      }
    }
    return -1;
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  private static boolean isAlnum(char c) {
    return isDigit(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  private static boolean isSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f';
  }
}
