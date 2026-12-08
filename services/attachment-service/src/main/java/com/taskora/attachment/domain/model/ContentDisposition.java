package com.taskora.attachment.domain.model;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** {@code HeaderUtils::makeDisposition} de Symfony 8.1, refus compris (A-ATT-4 point 4). */
public final class ContentDisposition {
  /** {@code /^[a-z0-9!#$%&'*.^_`|~-]+$/i} de {@code HeaderUtils::quote} ({@code $} sans D). */
  private static final Pattern TOKEN =
      Pattern.compile("^[a-z0-9!#$%&'*.^_`|~-]+$", Pattern.CASE_INSENSITIVE | Pattern.UNIX_LINES);

  /** {@code /^[\x20-\x7e]*$/D}. */
  private static final Pattern PRINTABLE_ASCII = Pattern.compile("[\\x20-\\x7E]*");

  private static final Pattern SLASHES = Pattern.compile("[/\\\\]");

  /** Octets laissés tels quels par {@code rawurlencode} (RFC 3986). */
  private static final String UNRESERVED =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~";

  private static final char[] HEX = "0123456789ABCDEF".toCharArray();

  private ContentDisposition() {}

  /**
   * Construit l'en-tête.
   *
   * @param disposition {@code inline} ou {@code attachment}
   * @param filename nom affiché
   * @param fallback nom de repli ASCII
   * @return valeur de l'en-tête
   * @throws IllegalArgumentException mêmes refus et mêmes messages que Symfony
   */
  public static String make(String disposition, String filename, String fallback) {
    if (!"attachment".equals(disposition) && !"inline".equals(disposition)) {
      throw new IllegalArgumentException(
          "The disposition must be either \"attachment\" or \"inline\".");
    }
    String repli = fallback.isEmpty() ? filename : fallback;
    if (!PRINTABLE_ASCII.matcher(repli).matches()) {
      throw new IllegalArgumentException(
          "The filename fallback must only contain ASCII characters.");
    }
    if (repli.contains("%")) {
      throw new IllegalArgumentException(
          "The filename fallback cannot contain the \"%\" character.");
    }
    if (SLASHES.matcher(filename + repli).find()) {
      throw new IllegalArgumentException(
          "The filename and the fallback cannot contain the \"/\" and \"\\\" characters.");
    }
    StringBuilder out = new StringBuilder(disposition).append("; filename=").append(quote(repli));
    if (!filename.equals(repli)) {
      out.append("; filename*=").append(quote("utf-8''" + rawUrlEncode(filename)));
    }
    return out.toString();
  }

  /** {@code HeaderUtils::quote} : jeton tel quel, sinon entre guillemets avec {@code \"}. */
  private static String quote(String s) {
    if (TOKEN.matcher(s).find()) {
      return s;
    }
    return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }

  /** {@code rawurlencode} (RFC 3986) sur les octets UTF-8. */
  private static String rawUrlEncode(String s) {
    StringBuilder out = new StringBuilder();
    for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
      int c = b & 0xFF;
      if (UNRESERVED.indexOf(c) >= 0) {
        out.append((char) c);
      } else {
        out.append('%').append(HEX[c >> 4]).append(HEX[c & 0xF]);
      }
    }
    return out.toString();
  }
}
