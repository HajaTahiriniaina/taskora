package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServlet;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * SC-NOTIF-001 — 301 de la barre finale : verrouille l'échappement du corps (RedirectResponse de
 * Symfony, htmlspecialchars ENT_QUOTES) et l'URL brute de Location. Non-régression avant le
 * remplacement de la méthode maison d'échappement. Le chemin ne peut porter que des barres finales
 * (gabarit du filtre) : les caractères sensibles passent par la requête et l'en-tête Host.
 */
class NotificationRedirectEscapingTest {

  private static final String RAW_URL = "http://a&b\"c<d>e'f/api/notifications?q=\"<>'&r=1";

  private static final String EXPECTED_BODY =
      "<!DOCTYPE html>\n"
          + "<html>\n"
          + "    <head>\n"
          + "        <meta charset=\"UTF-8\" />\n"
          + "        <meta http-equiv=\"refresh\" content=\"0;url='"
          + "http://a&amp;b&quot;c&lt;d&gt;e&#039;f/api/notifications?q=&quot;&lt;&gt;&#039;&amp;r=1"
          + "'\" />\n"
          + "\n"
          + "        <title>Redirecting to "
          + "http://a&amp;b&quot;c&lt;d&gt;e&#039;f/api/notifications?q=&quot;&lt;&gt;&#039;&amp;r=1"
          + "</title>\n"
          + "    </head>\n"
          + "    <body>\n"
          + "        Redirecting to <a href=\""
          + "http://a&amp;b&quot;c&lt;d&gt;e&#039;f/api/notifications?q=&quot;&lt;&gt;&#039;&amp;r=1"
          + "\">"
          + "http://a&amp;b&quot;c&lt;d&gt;e&#039;f/api/notifications?q=&quot;&lt;&gt;&#039;&amp;r=1"
          + "</a>.\n"
          + "    </body>\n"
          + "</html>";

  private MockHttpServletResponse call(String method) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/notifications/");
    request.setRequestURI("/api/notifications/");
    request.setQueryString("q=\"<>'&r=1");
    request.addHeader("Host", "a&b\"c<d>e'f");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain =
        new MockFilterChain(new HttpServlet() {}, new TrailingSlashGateFilter());
    new NotificationRouteFilter().doFilter(request, response, chain);
    return response;
  }

  @Test
  @DisplayName("SC-NOTIF-001 301 de la barre finale : corps échappé, Location brute")
  void redirectEscapesBodyAndKeepsRawLocation() throws Exception {
    MockHttpServletResponse response = call("GET");
    byte[] expected = EXPECTED_BODY.getBytes(StandardCharsets.UTF_8);

    assertThat(response.getStatus()).isEqualTo(301);
    assertThat(response.getHeader("Location")).isEqualTo(RAW_URL);
    assertThat(response.getContentType()).isEqualTo("text/html; charset=utf-8");
    assertThat(response.getContentAsByteArray()).isEqualTo(expected);
    assertThat(response.getHeader("Content-Length")).isEqualTo(String.valueOf(expected.length));
    assertThat(response.getContentAsString()).doesNotContain("<d>").doesNotContain("\"<>");
  }

  @Test
  @DisplayName("SC-NOTIF-001 HEAD : mêmes en-têtes, corps vide")
  void headHasNoBody() throws Exception {
    MockHttpServletResponse response = call("HEAD");

    assertThat(response.getStatus()).isEqualTo(301);
    assertThat(response.getHeader("Location")).isEqualTo(RAW_URL);
    assertThat(response.getHeader("Content-Length"))
        .isEqualTo(String.valueOf(EXPECTED_BODY.getBytes(StandardCharsets.UTF_8).length));
    assertThat(response.getContentAsByteArray()).isEmpty();
  }
}
