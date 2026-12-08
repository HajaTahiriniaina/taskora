package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * SC-ATTACH-018 — marqueur de routage : {@code X-Taskora-Backend: attachment} sur toute réponse du
 * port 8080 si {@code ATTACHMENT_ROUTING_MARKER=on}, jamais sinon. C'est grâce à lui que le test de
 * routage ({@code AttachmentRoutingCompatTest}) prouve qu'aucune route n'est servie en T0.
 */
class RoutingMarkerFilterTest {

  @Test
  @DisplayName(
      "SC-ATTACH-018 — marqueur actif : en-tête X-Taskora-Backend: attachment, chaîne appelée")
  void markerOn() throws Exception {
    MockHttpServletRequest request =
        new MockHttpServletRequest("GET", "/api/attachments/1/content");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new RoutingMarkerFilter(true).doFilter(request, response, chain);
    assertThat(response.getHeader(RoutingMarkerFilter.HEADER)).isEqualTo("attachment");
    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — marqueur actif : présent aussi sur une erreur (404) écrite après la chaîne")
  void markerOnError() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/uploads/");
    MockHttpServletResponse response = new MockHttpServletResponse();
    new RoutingMarkerFilter(true)
        .doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(404));
    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(response.getHeader("X-Taskora-Backend")).isEqualTo("attachment");
  }

  @Test
  @DisplayName("SC-ATTACH-018 — marqueur inactif (défaut off) : aucun en-tête, chaîne appelée")
  void markerOff() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("HEAD", "/uploads/x");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new RoutingMarkerFilter(false).doFilter(request, response, chain);
    assertThat(response.getHeader(RoutingMarkerFilter.HEADER)).isNull();
    assertThat(chain.getRequest()).isSameAs(request);
  }
}
