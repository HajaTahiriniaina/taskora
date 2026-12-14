package com.taskora.notification.domain.model;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Port de {@code parse_url} de PHP 8.4 (N-ADR-5 point 1 a). */
public final class PhpParseUrl {

  private PhpParseUrl() {}

  /**
   * Composants rendus par {@code parse_url} ; nul : composant absent.
   *
   * @param scheme schéma
   * @param user utilisateur
   * @param pass mot de passe
   * @param host hôte
   * @param port port
   * @param path chemin
   * @param query requête
   * @param fragment fragment
   */
  public record Parts(
      @Nullable String scheme,
      @Nullable String user,
      @Nullable String pass,
      @Nullable String host,
      @Nullable Integer port,
      @Nullable String path,
      @Nullable String query,
      @Nullable String fragment) {}

  /**
   * Analyse une URL.
   *
   * @param url URL
   * @return composants, ou vide quand PHP rend {@code false}
   */
  public static Optional<Parts> parse(String url) {
    return new Parser(url).parse();
  }

  /**
   * Transcription de {@code php_url_parse_ex2} ({@code ext/standard/url.c}) : chaque méthode
   * correspond à une étiquette du code C. Un composant n'a que des délimiteurs ASCII ; les autres
   * octets sont recopiés tels quels.
   */
  private static final class Parser {
    private static final int MAX_PORT_LENGTH = 5;
    private static final int MAX_PORT = 65_535;

    private final String url;
    private final int end;
    private @Nullable String scheme;
    private @Nullable String user;
    private @Nullable String pass;
    private @Nullable String host;
    private @Nullable Integer port;
    private @Nullable String path;
    private @Nullable String query;
    private @Nullable String fragment;

    Parser(String url) {
      this.url = url;
      this.end = url.length();
    }

    Optional<Parts> parse() {
      int colon = url.indexOf(':');
      if (colon > 0) {
        return afterColon(colon);
      }
      if (colon == 0) {
        return parsePort(0, colon);
      }
      return doubleSlash(0) ? parseHost(2) : parsePath(0);
    }

    private Optional<Parts> afterColon(int colon) {
      if (!validScheme(colon)) {
        if (colon + 1 < end && colon < firstOf(0, "?#")) {
          return parsePort(0, colon);
        }
        return doubleSlash(0) ? parseHost(2) : parsePath(0);
      }
      if (colon + 1 == end) {
        scheme = clean(0, colon);
        return result();
      }
      if (url.charAt(colon + 1) != '/') {
        return withoutSlash(colon);
      }
      String name = clean(0, colon);
      scheme = name;
      if (!charIs(colon + 2, '/')) {
        return parsePath(colon + 1);
      }
      if ("file".equalsIgnoreCase(name) && charIs(colon + 3, '/')) {
        return parsePath(charIs(colon + 5, ':') ? colon + 4 : colon + 3);
      }
      return parseHost(colon + 3);
    }

    /** {@code mailto:x}, {@code zlib:x}, mais aussi {@code a.com:80}. */
    private Optional<Parts> withoutSlash(int colon) {
      int p = colon + 1;
      while (p < end && isDigit(url.charAt(p))) {
        p++;
      }
      if ((p == end || url.charAt(p) == '/') && p - colon < 7) {
        return parsePort(0, colon);
      }
      scheme = clean(0, colon);
      return parsePath(colon + 1);
    }

    private Optional<Parts> parsePort(int start, int colon) {
      int p = colon + 1;
      int pp = p;
      while (pp < end && pp - p <= MAX_PORT_LENGTH && isDigit(url.charAt(pp))) {
        pp++;
      }
      int length = pp - p;
      if (length > 0 && length <= MAX_PORT_LENGTH && (pp == end || url.charAt(pp) == '/')) {
        if (!readPort(p, pp)) {
          return Optional.empty();
        }
      } else if (length == 0 && pp == end) {
        return Optional.empty();
      } else if (!doubleSlash(start)) {
        return parsePath(start);
      }
      return parseHost(doubleSlash(start) ? start + 2 : start);
    }

    private Optional<Parts> parseHost(int from) {
      int s = from;
      int e = firstOf(s, "/?#");
      int at = lastIn('@', s, e);
      if (at >= 0) {
        readUserInfo(s, at);
        s = at + 1;
      }
      // Littéral IPv6 : pas de recherche de port.
      boolean bracketed = charIs(s, '[') && url.charAt(e - 1) == ']';
      int colon = bracketed ? -1 : lastIn(':', s, e);
      if (colon >= 0 && (port == null || port == 0)) {
        int length = url.substring(colon + 1, e).getBytes(StandardCharsets.UTF_8).length;
        if (length > MAX_PORT_LENGTH || (length > 0 && !readPort(colon + 1, e))) {
          return Optional.empty();
        }
      }
      int hostEnd = colon >= 0 ? colon : e;
      if (hostEnd <= s) {
        return Optional.empty();
      }
      host = clean(s, hostEnd);
      return e == end ? result() : parsePath(e);
    }

    private void readUserInfo(int s, int at) {
      int colon = url.indexOf(':', s);
      if (colon >= 0 && colon < at) {
        user = clean(s, colon);
        pass = clean(colon + 1, at);
      } else {
        user = clean(s, at);
      }
    }

    private Optional<Parts> parsePath(int s) {
      int e = end;
      int hash = url.indexOf('#', s);
      if (hash >= 0) {
        fragment = clean(hash + 1, e);
        e = hash;
      }
      int mark = url.indexOf('?', s);
      if (mark >= 0 && mark < e) {
        query = clean(mark + 1, e);
        e = mark;
      }
      if (s < e || s == end) {
        path = clean(s, e);
      }
      return result();
    }

    private Optional<Parts> result() {
      return Optional.of(new Parts(scheme, user, pass, host, port, path, query, fragment));
    }

    /** {@code strtol} en base 10 : blancs, signe, chiffres, le reste ignoré. */
    private boolean readPort(int from, int to) {
      int i = from;
      while (i < to && (url.charAt(i) == ' ' || (url.charAt(i) >= '\t' && url.charAt(i) <= '\r'))) {
        i++;
      }
      boolean negative = i < to && url.charAt(i) == '-';
      if (negative || (i < to && url.charAt(i) == '+')) {
        i++;
      }
      int digits = i;
      int value = 0;
      while (i < to && isDigit(url.charAt(i))) {
        value = value * 10 + (url.charAt(i) - '0');
        i++;
      }
      if (i == digits || value > MAX_PORT || (negative && value != 0)) {
        return false;
      }
      port = value;
      return true;
    }

    private boolean validScheme(int colon) {
      for (int i = 0; i < colon; i++) {
        char c = url.charAt(i);
        boolean alpha = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        if (!alpha && !isDigit(c) && c != '+' && c != '.' && c != '-') {
          return false;
        }
      }
      return true;
    }

    private static boolean isDigit(char c) {
      return c >= '0' && c <= '9';
    }

    private boolean charIs(int index, char c) {
      return index < end && url.charAt(index) == c;
    }

    private boolean doubleSlash(int from) {
      return charIs(from, '/') && charIs(from + 1, '/');
    }

    private int firstOf(int from, String delimiters) {
      int i = from;
      while (i < end && delimiters.indexOf(url.charAt(i)) < 0) {
        i++;
      }
      return i;
    }

    private int lastIn(char c, int from, int to) {
      for (int i = to - 1; i >= from; i--) {
        if (url.charAt(i) == c) {
          return i;
        }
      }
      return -1;
    }

    /** Sous-chaîne, caractères de contrôle remplacés par {@code _}. */
    private String clean(int from, int to) {
      StringBuilder out = new StringBuilder(to - from);
      for (int i = from; i < to; i++) {
        char c = url.charAt(i);
        out.append(c < 0x20 || c == 0x7F ? '_' : c);
      }
      return out.toString();
    }
  }
}
