package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** SC-NOTIF-008 — le marqueur de routage n'est posé que s'il est activé. */
class RoutingMarkerFilterTest {

  @ParameterizedTest(name = "activé = {0}")
  @CsvSource({"true, notification", "false,"})
  @DisplayName("SC-NOTIF-008 X-Taskora-Backend: notification seulement avec le marqueur")
  void header(boolean enabled, String expected) throws ServletException, IOException {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new RoutingMarkerFilter(enabled)
        .doFilter(new MockHttpServletRequest("GET", "/api/notifications"), response, chain);
    assertThat(response.getHeader("X-Taskora-Backend")).isEqualTo(expected);
    assertThat(chain.getRequest()).as("chaîne poursuivie").isNotNull();
  }
}
