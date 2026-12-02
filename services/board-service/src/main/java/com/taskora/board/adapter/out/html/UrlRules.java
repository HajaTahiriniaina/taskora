package com.taskora.board.adapter.out.html;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Filtre et normalise les URL des liens et des médias comme {@code UrlSanitizer} de Symfony ({@code
 * league/uri}) : schéma refusé ou URL illisible → attribut retiré ; schéma en minuscules ; espaces
 * encodés ({@code %20}) ; URL relatives permises (liens et médias). Les écarts à Symfony sont ceux
 * du corpus partagé : tout caractère de contrôle, tout hôte illisible, toute URL relative dont le
 * premier segment contient {@code :} sont refusés.
 */
final class UrlRules {
  /** Schémas des liens ({@code allowed_link_schemes}). */
  static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto");

  /** Schémas des médias ({@code allowed_media_schemes}). */
  static final Set<String> MEDIA_SCHEMES = Set.of("http", "https");

  private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*):");
  private static final Pattern USER_INFO = Pattern.compile("[A-Za-z0-9._~%!$&'()*+,;=:-]*");
  private static final Pattern REG_NAME = Pattern.compile("[A-Za-z0-9._~%!$&'()*+,;=-]+");
  private static final Pattern IP_LITERAL = Pattern.compile("\\[[0-9A-Fa-f:.vV]+]");
  private static final Pattern PORT = Pattern.compile("[0-9]*");

  private UrlRules() {}

  /**
   * Normalise une URL.
   *
   * @param value valeur décodée de l'attribut
   * @param schemes schémas permis
   * @return URL à écrire, ou {@code null} pour retirer l'attribut
   */
  static @Nullable String normalize(String value, Set<String> schemes) {
    // Comme `!$uri` de PHP : la chaîne vide et "0" ne sont pas des URL.
    if (value.isEmpty() || "0".equals(value) || hasControlCharacter(value)) {
      return null;
    }
    Matcher scheme = SCHEME.matcher(value);
    if (scheme.find()) {
      String name = value.substring(0, scheme.end() - 1).toLowerCase(Locale.ROOT);
      if (!schemes.contains(name)) {
        return null;
      }
      String rest = value.substring(scheme.end());
      boolean web = "http".equals(name) || "https".equals(name);
      if (rest.startsWith("//")) {
        if (!validAuthority(rest, web)) {
          return null;
        }
      } else if (web && rest.isEmpty()) {
        return null;
      }
      return name + ":" + encodeSpaces(rest);
    }
    if (value.startsWith("//")) {
      return validAuthority(value, true) ? encodeSpaces(value) : null;
    }
    if (!value.startsWith("/") && firstSegmentHasColon(value)) {
      return null;
    }
    return encodeSpaces(value);
  }

  private static boolean hasControlCharacter(String value) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < 0x20 || c == 0x7F) {
        return true;
      }
    }
    return false;
  }

  /** Premier segment d'un chemin relatif (jusqu'à {@code /}, {@code ?} ou {@code #}). */
  private static boolean firstSegmentHasColon(String value) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '/' || c == '?' || c == '#') {
        return false;
      }
      if (c == ':') {
        return true;
      }
    }
    return false;
  }

  /**
   * {@code //[userinfo@]hôte[:port]} : l'hôte est obligatoire pour {@code http} et {@code https}.
   */
  private static boolean validAuthority(String reference, boolean hostRequired) {
    int end = reference.length();
    for (int i = 2; i < reference.length(); i++) {
      char c = reference.charAt(i);
      if (c == '/' || c == '?' || c == '#') {
        end = i;
        break;
      }
    }
    String authority = reference.substring(2, end);
    int at = authority.lastIndexOf('@');
    if (at >= 0) {
      if (!USER_INFO.matcher(authority.substring(0, at)).matches()) {
        return false;
      }
      authority = authority.substring(at + 1);
    }
    String host = authority;
    String port = "";
    if (authority.startsWith("[")) {
      int close = authority.indexOf(']');
      if (close < 0) {
        return false;
      }
      host = authority.substring(0, close + 1);
      String tail = authority.substring(close + 1);
      if (!tail.isEmpty()) {
        if (tail.charAt(0) != ':') {
          return false;
        }
        port = tail.substring(1);
      }
      if (!IP_LITERAL.matcher(host).matches()) {
        return false;
      }
    } else {
      int colon = authority.lastIndexOf(':');
      if (colon >= 0) {
        host = authority.substring(0, colon);
        port = authority.substring(colon + 1);
      }
      if (host.isEmpty() ? hostRequired : !REG_NAME.matcher(host).matches()) {
        return false;
      }
    }
    return PORT.matcher(port).matches();
  }

  private static String encodeSpaces(String value) {
    return value.indexOf(' ') < 0 ? value : value.replace(" ", "%20");
  }
}
