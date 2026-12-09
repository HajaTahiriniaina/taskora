package com.taskora.attachment.adapter.in.web;

/**
 * Corps d'une redirection : gabarit de {@code RedirectResponse} de Symfony ({@code
 * redirect.html.tmpl}, copie exacte de {@code docs/contracts/fixtures/attachment-service/t1/}), URL
 * passée par {@code htmlspecialchars(…, ENT_QUOTES, 'UTF-8')} (A-ATT-13 point 5, oracle O17).
 */
public final class RedirectBody {
  private static final String TEMPLATE = HtmlTemplates.load("/web/redirect.html.tmpl");

  private RedirectBody() {}

  /**
   * Rend le corps HTML.
   *
   * @param url URL de {@code Location}
   * @return corps (octets UTF-8 identiques à ceux de Symfony)
   */
  public static String render(String url) {
    return TEMPLATE.replace("{url}", escape(url));
  }

  /** {@code htmlspecialchars} avec {@code ENT_QUOTES} : {@code & ' " < >}. */
  private static String escape(String text) {
    StringBuilder out = new StringBuilder(text.length() + 16);
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '&' -> out.append("&amp;");
        case '\'' -> out.append("&#039;");
        case '"' -> out.append("&quot;");
        case '<' -> out.append("&lt;");
        case '>' -> out.append("&gt;");
        default -> out.append(c);
      }
    }
    return out.toString();
  }
}
