package com.taskora.attachment.adapter.in.web;

/**
 * Corps d'une redirection : gabarit de {@code RedirectResponse} de Symfony ({@code
 * redirect.html.tmpl}, copie exacte de {@code docs/contracts/fixtures/attachment-service/t1/}),
 * URL passée par {@code htmlspecialchars(…, ENT_QUOTES, 'UTF-8')} (A-ATT-13 point 5, oracle O17).
 * Squelette de T1.
 */
public final class RedirectBody {
  private RedirectBody() {}

  /**
   * Rend le corps HTML.
   *
   * @param url URL de {@code Location}
   * @return corps (octets UTF-8 identiques à ceux de Symfony)
   */
  public static String render(String url) {
    throw new UnsupportedOperationException("T1 : RedirectBody.render");
  }
}
