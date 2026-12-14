package com.taskora.attachment.domain.model;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Partie chemin de {@code parse_url($url, PHP_URL_PATH) ?: ''} (PHP 8.4, {@code php_url_parse_ex2}
 * de {@code ext/standard/url.c}) : schéma, autorité et port reconnus comme PHP, puis chemin
 * jusqu'au premier {@code ?} ou {@code #}, caractères de contrôle remplacés par {@code _} ({@code
 * php_replace_controlchars_ex}). Une URL que PHP refuse donne une chaîne vide.
 */
final class PhpUrlPath {
  /** Schéma valide (lettres, chiffres, {@code +}, {@code .}, {@code -}) avant le premier « : ». */
  private static final Pattern VALID_SCHEME = Pattern.compile("(?s)[A-Za-z0-9+.-]+:.*");

  /**
   * Sans schéma valide, PHP essaie un port quand le premier « : » est en tête, ou n'est ni final ni
   * précédé d'un « ? ».
   */
  private static final Pattern PORT_CANDIDATE = Pattern.compile("(?s)[^:?]*:.+|:");

  /** {@code parse_port} : 1 à 5 chiffres suivis de {@code /} ou de la fin. */
  private static final Pattern PORT_THEN_PATH = Pattern.compile("\\d{1,5}(?=/|\\z)");

  /** Port de 0 à 65535, sur 5 chiffres au plus (vide accepté, comme PHP). */
  private static final String PORT_RANGE =
      "(?:0\\d{4}|[1-5]\\d{4}|6[0-4]\\d{3}|65[0-4]\\d{2}|655[0-2]\\d|6553[0-5]|\\d{0,4})";

  private static final Pattern PORT = Pattern.compile(PORT_RANGE);

  private static final Pattern PATH = Pattern.compile("[^?#]*");
  private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1F\\x7F]");

  private PhpUrlPath() {}

  /**
   * {@code rawurldecode} : chaque {@code %xx} devient l'octet correspondant (UTF-8), {@code +}
   * reste {@code +}, un {@code %} mal formé reste tel quel (A-ATT-13 point 1).
   *
   * @param raw chemin brut
   * @return chemin décodé
   */
  static String rawUrlDecode(String raw) {
    if (raw.indexOf('%') < 0) {
      return raw;
    }
    ByteArrayOutputStream bytes = new ByteArrayOutputStream(raw.length());
    int i = 0;
    while (i < raw.length()) {
      int high = raw.charAt(i) == '%' && i + 2 < raw.length() ? hexDigit(raw.charAt(i + 1)) : -1;
      int low = high < 0 ? -1 : hexDigit(raw.charAt(i + 2));
      if (low >= 0) {
        bytes.write(high * 16 + low);
        i += 3;
      } else {
        int codePoint = raw.codePointAt(i);
        byte[] literal = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
        bytes.write(literal, 0, literal.length);
        i += Character.charCount(codePoint);
      }
    }
    return bytes.toString(StandardCharsets.UTF_8);
  }

  /** Valeur d'un chiffre hexadécimal ASCII, ou -1. */
  private static int hexDigit(char c) {
    if (c >= '0' && c <= '9') {
      return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
      return c - 'a' + 10;
    }
    return c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
  }

  /**
   * Chemin de l'URL, ou chaîne vide (absent ou URL refusée).
   *
   * @param url URL
   * @return chemin
   */
  static String of(String url) {
    int start = pathStart(url);
    if (start < 0) {
      return "";
    }
    Matcher path = PATH.matcher(url).region(start, url.length());
    path.lookingAt();
    return CONTROL.matcher(path.group()).replaceAll("_");
  }

  /** Début du chemin, ou -1 si PHP refuse l'URL. */
  private static int pathStart(String s) {
    int colon = s.indexOf(':');
    if (VALID_SCHEME.matcher(s).matches()) {
      return afterScheme(s, colon);
    }
    return PORT_CANDIDATE.matcher(s).matches() ? portOrPath(s, colon) : withoutScheme(s);
  }

  /** Après {@code scheme:} : {@code //autorité}, port, ou chemin (vide si rien ne suit). */
  private static int afterScheme(String s, int colon) {
    if (s.startsWith("//", colon + 1)) {
      return afterHost(s, colon + 3);
    }
    if (PORT_THEN_PATH.matcher(s).region(colon + 1, s.length()).lookingAt()) {
      return portOrPath(s, colon);
    }
    return colon + 1;
  }

  /** {@code parse_port} : port après « : », puis hôte depuis le début (ou après {@code //}). */
  private static int portOrPath(String s, int colon) {
    Matcher port = PORT_THEN_PATH.matcher(s).region(colon + 1, s.length());
    if (port.lookingAt()) {
      return PORT.matcher(port.group()).matches() ? afterHost(s, slashes(s)) : -1;
    }
    return colon + 1 == s.length() ? -1 : withoutScheme(s);
  }

  private static int withoutScheme(String s) {
    return s.startsWith("//") ? afterHost(s, 2) : 0;
  }

  private static int slashes(String s) {
    return s.startsWith("//") ? 2 : 0;
  }

  /**
   * Fin de l'autorité (début du chemin), ou -1 si l'autorité est refusée ou sans chemin. {@code
   * parse_host} : autorité jusqu'au premier {@code /}, {@code ?} ou {@code #} (qui doit exister),
   * informations d'utilisateur jusqu'au dernier {@code @}, puis {@code [...]}, {@code hôte:port}
   * (port de 0 à 65535, vide accepté) ou hôte sans {@code :}. Parcours linéaire, sans retour
   * arrière.
   */
  private static int afterHost(String s, int start) {
    int end = start;
    while (end < s.length() && "/?#".indexOf(s.charAt(end)) < 0) {
      end++;
    }
    if (end == s.length()) {
      return -1;
    }
    int at = s.lastIndexOf('@', end - 1);
    int hostStart = at < start ? start : at + 1;
    return validHost(s, hostStart, end) ? end : -1;
  }

  private static boolean validHost(String s, int from, int end) {
    int length = end - from;
    if (length == 0) {
      return false;
    }
    if (length >= 2 && s.charAt(from) == '[' && s.charAt(end - 1) == ']') {
      return true;
    }
    int colon = s.lastIndexOf(':', end - 1);
    if (colon < from) {
      return true;
    }
    // Le port ne contient pas de « : » : seul le dernier compte, avec au moins un caractère avant.
    return colon > from && PORT.matcher(s).region(colon + 1, end).matches();
  }
}
