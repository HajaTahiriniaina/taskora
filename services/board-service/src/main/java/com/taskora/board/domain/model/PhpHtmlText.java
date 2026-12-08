package com.taskora.board.domain.model;

import java.util.HashMap;
import java.util.Map;

/**
 * {@code strip_tags} et {@code html_entity_decode} de PHP 8.4 (drapeaux par défaut {@code
 * ENT_QUOTES | ENT_SUBSTITUTE | ENT_HTML401} : table HTML 4.01, {@code &apos;} non décodé, entité
 * numérique refusée par {@code unicode_cp_is_allowed} laissée telle quelle). Fonctions pures,
 * prouvées par l'oracle {@code php-oracle/t4-comments.json}.
 *
 * <p>Les caractères spéciaux des deux automates de PHP sont tous ASCII : un parcours par unité
 * UTF-16 équivaut au parcours par octet UTF-8 de PHP (aucun octet d'un caractère multioctet, ni
 * aucune unité d'une paire de substitution, n'est ASCII).
 */
public final class PhpHtmlText {
  /** Plus grand point de code d'une entité numérique ({@code process_numeric_entity}). */
  private static final int MAX_CODE_POINT = 0x10FFFF;

  /** Premier point de code de la table Latin-1 de HTML 4.01 ({@code &nbsp;}). */
  private static final int LATIN1_START = 0xA0;

  /** Entités Latin-1 de HTML 4.01, de U+00A0 à U+00FF, dans l'ordre. */
  private static final String[] LATIN1 = {
    "nbsp", "iexcl", "cent", "pound", "curren", "yen", "brvbar", "sect", "uml", "copy", "ordf",
    "laquo", "not", "shy", "reg", "macr", "deg", "plusmn", "sup2", "sup3", "acute", "micro", "para",
    "middot", "cedil", "sup1", "ordm", "raquo", "frac14", "frac12", "frac34", "iquest", "Agrave",
    "Aacute", "Acirc", "Atilde", "Auml", "Aring", "AElig", "Ccedil", "Egrave", "Eacute", "Ecirc",
    "Euml", "Igrave", "Iacute", "Icirc", "Iuml", "ETH", "Ntilde", "Ograve", "Oacute", "Ocirc",
    "Otilde", "Ouml", "times", "Oslash", "Ugrave", "Uacute", "Ucirc", "Uuml", "Yacute", "THORN",
    "szlig", "agrave", "aacute", "acirc", "atilde", "auml", "aring", "aelig", "ccedil", "egrave",
    "eacute", "ecirc", "euml", "igrave", "iacute", "icirc", "iuml", "eth", "ntilde", "ograve",
    "oacute", "ocirc", "otilde", "ouml", "divide", "oslash", "ugrave", "uacute", "ucirc", "uuml",
    "yacute", "thorn", "yuml"
  };

  /** Autres entités de HTML 4.01 (symboles, grec, spéciaux) : nom, point de code. */
  private static final Object[] OTHERS = {
    "quot",
    34,
    "amp",
    38,
    "lt",
    60,
    "gt",
    62,
    "OElig",
    338,
    "oelig",
    339,
    "Scaron",
    352,
    "scaron",
    353,
    "Yuml",
    376,
    "fnof",
    402,
    "circ",
    710,
    "tilde",
    732,
    "Alpha",
    913,
    "Beta",
    914,
    "Gamma",
    915,
    "Delta",
    916,
    "Epsilon",
    917,
    "Zeta",
    918,
    "Eta",
    919,
    "Theta",
    920,
    "Iota",
    921,
    "Kappa",
    922,
    "Lambda",
    923,
    "Mu",
    924,
    "Nu",
    925,
    "Xi",
    926,
    "Omicron",
    927,
    "Pi",
    928,
    "Rho",
    929,
    "Sigma",
    931,
    "Tau",
    932,
    "Upsilon",
    933,
    "Phi",
    934,
    "Chi",
    935,
    "Psi",
    936,
    "Omega",
    937,
    "alpha",
    945,
    "beta",
    946,
    "gamma",
    947,
    "delta",
    948,
    "epsilon",
    949,
    "zeta",
    950,
    "eta",
    951,
    "theta",
    952,
    "iota",
    953,
    "kappa",
    954,
    "lambda",
    955,
    "mu",
    956,
    "nu",
    957,
    "xi",
    958,
    "omicron",
    959,
    "pi",
    960,
    "rho",
    961,
    "sigmaf",
    962,
    "sigma",
    963,
    "tau",
    964,
    "upsilon",
    965,
    "phi",
    966,
    "chi",
    967,
    "psi",
    968,
    "omega",
    969,
    "thetasym",
    977,
    "upsih",
    978,
    "piv",
    982,
    "ensp",
    8194,
    "emsp",
    8195,
    "thinsp",
    8201,
    "zwnj",
    8204,
    "zwj",
    8205,
    "lrm",
    8206,
    "rlm",
    8207,
    "ndash",
    8211,
    "mdash",
    8212,
    "lsquo",
    8216,
    "rsquo",
    8217,
    "sbquo",
    8218,
    "ldquo",
    8220,
    "rdquo",
    8221,
    "bdquo",
    8222,
    "dagger",
    8224,
    "Dagger",
    8225,
    "bull",
    8226,
    "hellip",
    8230,
    "permil",
    8240,
    "prime",
    8242,
    "Prime",
    8243,
    "lsaquo",
    8249,
    "rsaquo",
    8250,
    "oline",
    8254,
    "frasl",
    8260,
    "euro",
    8364,
    "image",
    8465,
    "weierp",
    8472,
    "real",
    8476,
    "trade",
    8482,
    "alefsym",
    8501,
    "larr",
    8592,
    "uarr",
    8593,
    "rarr",
    8594,
    "darr",
    8595,
    "harr",
    8596,
    "crarr",
    8629,
    "lArr",
    8656,
    "uArr",
    8657,
    "rArr",
    8658,
    "dArr",
    8659,
    "hArr",
    8660,
    "forall",
    8704,
    "part",
    8706,
    "exist",
    8707,
    "empty",
    8709,
    "nabla",
    8711,
    "isin",
    8712,
    "notin",
    8713,
    "ni",
    8715,
    "prod",
    8719,
    "sum",
    8721,
    "minus",
    8722,
    "lowast",
    8727,
    "radic",
    8730,
    "prop",
    8733,
    "infin",
    8734,
    "ang",
    8736,
    "and",
    8743,
    "or",
    8744,
    "cap",
    8745,
    "cup",
    8746,
    "int",
    8747,
    "there4",
    8756,
    "sim",
    8764,
    "cong",
    8773,
    "asymp",
    8776,
    "ne",
    8800,
    "equiv",
    8801,
    "le",
    8804,
    "ge",
    8805,
    "sub",
    8834,
    "sup",
    8835,
    "nsub",
    8836,
    "sube",
    8838,
    "supe",
    8839,
    "oplus",
    8853,
    "otimes",
    8855,
    "perp",
    8869,
    "sdot",
    8901,
    "lceil",
    8968,
    "rceil",
    8969,
    "lfloor",
    8970,
    "rfloor",
    8971,
    "lang",
    9001,
    "rang",
    9002,
    "loz",
    9674,
    "spades",
    9824,
    "clubs",
    9827,
    "hearts",
    9829,
    "diams",
    9830
  };

  private static final Map<String, Integer> ENTITIES = entities();

  private PhpHtmlText() {}

  private static Map<String, Integer> entities() {
    Map<String, Integer> map = new HashMap<>();
    for (int i = 0; i < LATIN1.length; i++) {
      map.put(LATIN1[i], LATIN1_START + i);
    }
    for (int i = 0; i < OTHERS.length; i += 2) {
      map.put((String) OTHERS[i], (Integer) OTHERS[i + 1]);
    }
    return Map.copyOf(map);
  }

  // ------------------------------------------------------------------ strip_tags

  /** État de {@code php_strip_tags_ex} (sans balise permise). */
  private static final class TagStripper {
    private static final int TEXT = 0;
    private static final int TAG = 1;
    private static final int PHP = 2;
    private static final int BANG = 3;
    private static final int COMMENT = 4;

    private final String input;
    private final StringBuilder out;
    private int state = TEXT;
    private char inQuote;
    private char lastChar;
    private int depth;
    private int brackets;
    private boolean xml;

    TagStripper(String input) {
      this.input = input;
      this.out = new StringBuilder(input.length());
    }

    String run() {
      for (int p = 0; p < input.length(); p++) {
        char c = input.charAt(p);
        switch (state) {
          case TEXT -> text(c, p);
          case TAG -> tag(c, p);
          case PHP -> php(c, p);
          case BANG -> bang(c, p);
          default -> comment(c, p);
        }
      }
      return out.toString();
    }

    /** Caractère à l'indice, ou NUL hors de la chaîne (fin de chaîne C). */
    private char at(int i) {
      return i >= 0 && i < input.length() ? input.charAt(i) : '\0';
    }

    private void text(char c, int p) {
      switch (c) {
        case '\0' -> {
          // Octet nul retiré.
        }
        case '<' -> {
          if (inQuote != 0) {
            return;
          }
          if (isSpace(at(p + 1))) {
            out.append(c);
            return;
          }
          lastChar = '<';
          state = TAG;
        }
        case '>' -> {
          if (depth > 0) {
            depth--;
            return;
          }
          if (inQuote != 0) {
            return;
          }
          out.append(c);
        }
        default -> out.append(c);
      }
    }

    private void tag(char c, int p) {
      switch (c) {
        case '<' -> {
          if (inQuote == 0 && !isSpace(at(p + 1))) {
            depth++;
          }
        }
        case '>' -> {
          if (depth > 0) {
            depth--;
            return;
          }
          if (inQuote != 0) {
            return;
          }
          lastChar = '>';
          if (xml && at(p - 1) == '-') {
            return;
          }
          inQuote = 0;
          xml = false;
          state = TEXT;
        }
        case '"', '\'' -> toggleQuote(c);
        case '!' -> {
          if (at(p - 1) == '<') {
            state = BANG;
            lastChar = c;
          }
        }
        case '?' -> {
          if (at(p - 1) == '<') {
            brackets = 0;
            state = PHP;
          }
        }
        default -> {
          // Contenu de balise ignoré.
        }
      }
    }

    private void php(char c, int p) {
      switch (c) {
        case '(' -> {
          if (lastChar != '"' && lastChar != '\'') {
            lastChar = '(';
            brackets++;
          }
        }
        case ')' -> {
          if (lastChar != '"' && lastChar != '\'') {
            lastChar = ')';
            brackets--;
          }
        }
        case '>' -> {
          if (depth > 0) {
            depth--;
            return;
          }
          if (inQuote != 0) {
            return;
          }
          if (brackets == 0 && lastChar != '"' && at(p - 1) == '?') {
            inQuote = 0;
            state = TEXT;
          }
        }
        case '"', '\'' -> {
          // Comme le C : un guillemet précédé de « \ » ne touche ni lc ni in_q.
          if (at(p - 1) != '\\') {
            if (lastChar == c) {
              lastChar = '\0';
            } else if (lastChar != '\\') {
              lastChar = c;
            }
            toggleQuote(c);
          }
        }
        case 'l', 'L' -> {
          if (p > 4
              && (at(p - 1) == 'm' || at(p - 1) == 'M')
              && (at(p - 2) == 'x' || at(p - 2) == 'X')
              && at(p - 3) == '?'
              && at(p - 4) == '<') {
            state = TAG;
            xml = true;
          }
        }
        default -> {
          // Code ignoré.
        }
      }
    }

    private void bang(char c, int p) {
      switch (c) {
        case '>' -> {
          if (depth > 0) {
            depth--;
            return;
          }
          if (inQuote != 0) {
            return;
          }
          inQuote = 0;
          state = TEXT;
        }
        case '"', '\'' -> {
          if (p != 0 && at(p - 1) != '\\') {
            toggleQuote(c);
          }
        }
        case '-' -> {
          if (at(p - 1) == '-' && at(p - 2) == '!') {
            state = COMMENT;
          }
        }
        case 'E', 'e' -> {
          if (p > 6 && "doctyp".equals(lowerBefore(p, 6))) {
            state = TAG;
          }
        }
        default -> {
          // Déclaration ignorée.
        }
      }
    }

    private void comment(char c, int p) {
      if (c == '>' && inQuote == 0 && at(p - 1) == '-' && at(p - 2) == '-') {
        inQuote = 0;
        state = TEXT;
      }
    }

    /** Ouvre ou ferme une chaîne entre guillemets ({@code in_q}). */
    private void toggleQuote(char c) {
      if (inQuote == 0) {
        inQuote = c;
      } else if (inQuote == c) {
        inQuote = 0;
      }
    }

    /** Les {@code n} caractères qui précèdent {@code p}, minuscules ASCII. */
    private String lowerBefore(int p, int n) {
      StringBuilder b = new StringBuilder(n);
      for (int i = p - n; i < p; i++) {
        char c = input.charAt(i);
        b.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
      }
      return b.toString();
    }
  }

  /**
   * {@code strip_tags($s)} sans balise permise.
   *
   * @param s texte
   * @return texte sans balise, commentaire ni instruction
   */
  public static String stripTags(String s) {
    return new TagStripper(s).run();
  }

  // ------------------------------------------------------------------ html_entity_decode

  /**
   * {@code html_entity_decode($s)} avec les drapeaux par défaut de PHP 8.4, en UTF-8.
   *
   * @param s texte
   * @return texte décodé
   */
  public static String htmlEntityDecode(String s) {
    int amp = s.indexOf('&');
    if (amp < 0) {
      return s;
    }
    StringBuilder out = new StringBuilder(s.length());
    out.append(s, 0, amp);
    int p = amp;
    int length = s.length();
    while (p < length) {
      char c = s.charAt(p);
      if (c != '&' || p + 3 >= length) {
        out.append(c);
        p++;
        continue;
      }
      int end = entityEnd(s, p);
      int codePoint = end < 0 ? -1 : decode(s, p + 1, end);
      if (codePoint < 0) {
        out.append(c);
        p++;
      } else {
        out.appendCodePoint(codePoint);
        p = end + 1;
      }
    }
    return out.toString();
  }

  /** Indice du {@code ;} qui termine une entité candidate commencée en {@code amp}, ou -1. */
  private static int entityEnd(String s, int amp) {
    int i = amp + 1;
    if (i < s.length() && s.charAt(i) == '#') {
      i++;
      if (i < s.length() && (s.charAt(i) == 'x' || s.charAt(i) == 'X')) {
        i++;
      }
    }
    while (i < s.length() && isAlnum(s.charAt(i))) {
      i++;
    }
    return i < s.length() && s.charAt(i) == ';' ? i : -1;
  }

  /** Point de code de l'entité {@code s[start, end)} (sans {@code &} ni {@code ;}), ou -1. */
  private static int decode(String s, int start, int end) {
    if (start >= end) {
      return -1;
    }
    if (s.charAt(start) != '#') {
      Integer named = ENTITIES.get(s.substring(start, end));
      return named == null ? -1 : named;
    }
    long code = numeric(s, start + 1, end);
    return code >= 0 && allowed(code) ? (int) code : -1;
  }

  /**
   * {@code process_numeric_entity} : chiffres décimaux, ou hexadécimaux après {@code x}/{@code X}
   * ({@code strtol}, qui admet aussi un préfixe {@code 0x} en base 16), suivis du seul {@code ;}.
   *
   * @return valeur, ou -1 (refus ou au-delà de U+10FFFF)
   */
  private static long numeric(String s, int start, int end) {
    int i = start;
    boolean hex = i < end && (s.charAt(i) == 'x' || s.charAt(i) == 'X');
    if (hex) {
      i++;
    }
    if (i >= end || digit(s.charAt(i), hex) < 0) {
      return -1;
    }
    if (hex
        && s.charAt(i) == '0'
        && i + 2 < end
        && (s.charAt(i + 1) == 'x' || s.charAt(i + 1) == 'X')
        && digit(s.charAt(i + 2), true) >= 0) {
      i += 2;
    }
    long value = 0;
    while (i < end) {
      int d = digit(s.charAt(i), hex);
      if (d < 0) {
        return -1;
      }
      value = value * (hex ? 16 : 10) + d;
      if (value > MAX_CODE_POINT) {
        return -1;
      }
      i++;
    }
    return value;
  }

  private static int digit(char c, boolean hex) {
    if (c >= '0' && c <= '9') {
      return c - '0';
    }
    if (hex && c >= 'a' && c <= 'f') {
      return c - 'a' + 10;
    }
    if (hex && c >= 'A' && c <= 'F') {
      return c - 'A' + 10;
    }
    return -1;
  }

  /**
   * {@code unicode_cp_is_allowed} pour {@code ENT_HTML401} : contrôles C0 (sauf tabulation, saut de
   * ligne, retour chariot), DEL, C1 et substituts refusés ; non-caractères permis (mesuré : {@code
   * &#xFFFE;} décodé).
   */
  private static boolean allowed(long cp) {
    return (cp >= 0x20 && cp <= 0x7E)
        || cp == 0x0A
        || cp == 0x09
        || cp == 0x0D
        || (cp >= 0xA0 && cp <= 0xD7FF)
        || (cp >= 0xE000 && cp <= MAX_CODE_POINT);
  }

  private static boolean isAlnum(char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  /** {@code isspace} de la locale C. */
  private static boolean isSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
  }
}
