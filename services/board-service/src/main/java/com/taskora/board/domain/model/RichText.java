package com.taskora.board.domain.model;

import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Texte riche des descriptions et commentaires (B-ADR-7, {@code RichText.php} de Symfony). Le
 * domaine n'importe jamais OWASP ni jsoup : le nettoyeur HTML est injecté.
 */
public final class RichText {
  /** {@code RichText::isHtml} : {@code \s} de PCRE hors mode {@code /u} (ASCII seulement). */
  private static final Pattern HTML_START =
      Pattern.compile(
          "^\\s*<(p|h[1-6]|ul|ol|blockquote|pre|div|hr|img|span|strong|em|a|br)[\\s>/]",
          Pattern.CASE_INSENSITIVE);

  /**
   * {@code /\sstyle="([^"]*)"/i} de Symfony, à une différence près : un guillemet suivi d'autre
   * chose qu'un blanc, {@code >} ou {@code /} ne ferme pas la valeur. Le HTML nettoyé n'a jamais de
   * guillemet brut dans une valeur (il est écrit {@code &quot;} ou {@code &#34;}) : les deux
   * expressions y sont équivalentes ; celle-ci reste correcte pour un HTML qui en aurait.
   */
  private static final Pattern STYLE_ATTRIBUTE =
      Pattern.compile("\\sstyle=\"((?:[^\"]++|\"(?![\\s>/]))*+)\"", Pattern.CASE_INSENSITIVE);

  private static final Pattern COLOR_DECLARATION =
      Pattern.compile(
          "^\\s*(color|background-color)\\s*:\\s*"
              + "(#[0-9a-f]{3,8}|rgba?\\([\\d\\s,.%]+\\)|var\\(--[a-z0-9-]+\\)|[a-z]+)\\s*\\z",
          Pattern.CASE_INSENSITIVE);

  private static final Pattern ALIGN_DECLARATION =
      Pattern.compile(
          "^\\s*(text-align)\\s*:\\s*(left|right|center|justify)\\s*\\z", Pattern.CASE_INSENSITIVE);

  private static final Pattern ENTITY =
      Pattern.compile("&(#[0-9]{1,8}|#[xX][0-9a-fA-F]{1,8}|quot|amp|lt|gt|nbsp);");

  /** Éléments que {@code strip_tags($html, '<img><hr><input>')} conserve. */
  private static final Set<String> KEPT_BY_STRIP_TAGS = Set.of("img", "hr", "input");

  private RichText() {}

  /**
   * {@code RichText::isHtml} : la valeur (déjà rognée) commence, après des espaces, par {@code <p},
   * {@code <h1} à {@code <h6}, {@code <ul}, {@code <ol}, {@code <blockquote}, {@code <pre}, {@code
   * <div}, {@code <hr}, {@code <img}, {@code <span}, {@code <strong}, {@code <em}, {@code <a} ou
   * {@code <br} suivi d'un blanc, de {@code >} ou de {@code /} (insensible à la casse).
   *
   * @param value texte
   * @return vrai si c'est du HTML de l'éditeur
   */
  public static boolean isHtml(String value) {
    return HTML_START.matcher(value).find();
  }

  /**
   * {@code RichText::clean} : {@code trim} de PHP ; vide → {@code null} ; texte qui n'est pas du
   * HTML → inchangé (Markdown hérité) ; sinon nettoyage par {@code sanitizer}, filtre des styles
   * ({@code color}, {@code background-color}, {@code text-align} seulement), puis {@code null} si
   * le HTML ne contient ni texte, ni {@code img}, {@code hr}, {@code input} ({@code strip_tags}).
   *
   * @param value texte reçu, ou {@code null}
   * @param sanitizer nettoyeur HTML (équivalent de {@code HtmlSanitizer::sanitize})
   * @return texte à stocker, ou {@code null}
   */
  public static @Nullable String clean(@Nullable String value, UnaryOperator<String> sanitizer) {
    String trimmed = PhpString.trim(value == null ? "" : value);
    if (trimmed.isEmpty()) {
      return null;
    }
    if (!isHtml(trimmed)) {
      return trimmed;
    }
    String html = sanitizeStyles(sanitizer.apply(trimmed));
    return PhpString.trim(stripTags(html)).isEmpty() ? null : html;
  }

  /**
   * {@code sanitizeStyles} : ne garde que {@code color}, {@code background-color} et {@code
   * text-align}, réécrits {@code nom: valeur} séparés par {@code "; "}.
   */
  private static String sanitizeStyles(String html) {
    Matcher matcher = STYLE_ATTRIBUTE.matcher(html);
    StringBuilder out = new StringBuilder(html.length());
    while (matcher.find()) {
      String kept = keptDeclarations(decodeEntities(group(matcher, 1)));
      matcher.appendReplacement(
          out, Matcher.quoteReplacement(kept.isEmpty() ? "" : " style=\"" + escape(kept) + "\""));
    }
    matcher.appendTail(out);
    return out.toString();
  }

  private static String keptDeclarations(String style) {
    StringBuilder kept = new StringBuilder();
    for (String declaration : style.split(";", -1)) {
      Matcher color = COLOR_DECLARATION.matcher(declaration);
      Matcher align = ALIGN_DECLARATION.matcher(declaration);
      Matcher match = color.find() ? color : align.find() ? align : null;
      if (match == null) {
        continue;
      }
      if (!kept.isEmpty()) {
        kept.append("; ");
      }
      kept.append(group(match, 1).toLowerCase(Locale.ROOT)).append(": ").append(group(match, 2));
    }
    return kept.toString();
  }

  /**
   * {@code html_entity_decode} (ENT_QUOTES, HTML 4.01) pour les seules entités qui peuvent produire
   * un caractère ASCII : références numériques, {@code &quot; &amp; &lt; &gt;} ; les autres entités
   * nommées donnent des caractères hors ASCII, que les expressions ci-dessus refusent aussi sous
   * leur forme non décodée.
   */
  private static String decodeEntities(String text) {
    Matcher matcher = ENTITY.matcher(text);
    StringBuilder out = new StringBuilder(text.length());
    while (matcher.find()) {
      String name = group(matcher, 1);
      String decoded =
          switch (name) {
            case "quot" -> "\"";
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "nbsp" -> "\u00A0";
            default -> numeric(name);
          };
      matcher.appendReplacement(out, Matcher.quoteReplacement(decoded));
    }
    matcher.appendTail(out);
    return out.toString();
  }

  /** Groupe capturé, vide s'il n'a pas participé à la correspondance. */
  private static String group(Matcher matcher, int index) {
    String value = matcher.group(index);
    return value == null ? "" : value;
  }

  private static String numeric(String reference) {
    boolean hex = reference.charAt(1) == 'x' || reference.charAt(1) == 'X';
    int codePoint = Integer.parseInt(reference.substring(hex ? 2 : 1), hex ? 16 : 10);
    boolean allowed =
        (codePoint >= 0x20 && codePoint <= 0x7E)
            || codePoint == 0x09
            || codePoint == 0x0A
            || codePoint == 0x0D
            || (codePoint >= 0xA0 && codePoint <= 0xD7FF)
            || (codePoint >= 0xE000 && codePoint <= 0x10FFFF);
    return allowed ? new String(Character.toChars(codePoint)) : "&" + reference + ";";
  }

  /** {@code htmlspecialchars} (ENT_QUOTES | ENT_HTML401). */
  private static String escape(String text) {
    StringBuilder out = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '&' -> out.append("&amp;");
        case '<' -> out.append("&lt;");
        case '>' -> out.append("&gt;");
        case '"' -> out.append("&quot;");
        case '\'' -> out.append("&#039;");
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  /**
   * {@code strip_tags($html, '<img><hr><input>')} sur un HTML déjà nettoyé : commentaires et
   * balises retirés, sauf {@code <img>}, {@code <hr>} et {@code <input>} ; les entités restent du
   * texte.
   */
  private static String stripTags(String html) {
    StringBuilder out = new StringBuilder(html.length());
    int length = html.length();
    int i = 0;
    while (i < length) {
      char c = html.charAt(i);
      if (c != '<') {
        out.append(c);
        i++;
        continue;
      }
      if (html.startsWith("<!--", i)) {
        int end = html.indexOf("-->", i + 4);
        if (end < 0) {
          break;
        }
        i = end + 3;
        continue;
      }
      int end = tagEnd(html, i + 1);
      if (end < 0) {
        break;
      }
      if (isKeptTag(html, i + 1, end)) {
        out.append(html, i, end + 1);
      }
      i = end + 1;
    }
    return out.toString();
  }

  /** Indice du {@code >} qui ferme la balise commencée avant {@code from}, ou -1. */
  private static int tagEnd(String html, int from) {
    char quote = 0;
    for (int i = from; i < html.length(); i++) {
      char c = html.charAt(i);
      if (quote != 0) {
        if (c == quote) {
          quote = 0;
        }
      } else if (c == '"' || c == '\'') {
        quote = c;
      } else if (c == '>') {
        return i;
      }
    }
    return -1;
  }

  private static boolean isKeptTag(String html, int from, int end) {
    int i = from;
    while (i < end && Character.isWhitespace(html.charAt(i))) {
      i++;
    }
    int nameStart = i;
    while (i < end
        && !Character.isWhitespace(html.charAt(i))
        && html.charAt(i) != '/'
        && html.charAt(i) != '>') {
      i++;
    }
    String name = html.substring(nameStart, i).toLowerCase(Locale.ROOT);
    return KEPT_BY_STRIP_TAGS.contains(name);
  }
}
