package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-049 (I-ADR-12) — emplacement de l'import sur l'écoute 8088 de {@code
 * frontend/nginx.conf}. Rouge jusqu'au lot INF, comme {@code NginxClaimListenerStaticTest}.
 */
class NginxImportListenerStaticTest {
  private static final String HEADER = "location = /internal/imports/trello {";

  private static String location() throws IOException {
    String conf =
        Files.readString(Path.of("../../frontend/nginx.conf")).replaceAll("(?m)#[^\n]*$", "");
    Matcher server = Pattern.compile("(?m)^\\s*listen\\s+8088;").matcher(conf);
    assertThat(server.find()).as("écoute 8088").isTrue();
    int start = conf.indexOf(HEADER, server.end());
    int nextServer = conf.indexOf("\nserver {", server.end());
    assertThat(start).as("« %s » dans l'écoute 8088", HEADER).isNotNegative();
    assertThat(nextServer < 0 || start < nextServer).as("dans le bloc 8088").isTrue();
    int depth = 0;
    for (int i = conf.indexOf('{', start); i < conf.length(); i++) {
      if (conf.charAt(i) == '{') {
        depth++;
      } else if (conf.charAt(i) == '}' && --depth == 0) {
        return conf.substring(start, i + 1).replaceAll("[ \t]+", " ");
      }
    }
    throw new IllegalStateException("accolade fermante absente");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-049 — POST seul, URI fixe vers board:8080 par variable, 64 Mio, envoi sans tampon, délais d'I-ADR-12")
  void importLocation() throws IOException {
    String location = location();
    assertThat(location)
        .containsPattern("if \\(\\$request_method != POST\\)\\s*\\{\\s*return 404")
        .containsPattern("set (\\$\\w+) \"?http://board:8080\"?;")
        .containsPattern("proxy_pass \\$\\w+/internal/imports/trello;")
        .contains("client_max_body_size 64m;")
        .contains("client_body_timeout 60s;")
        .contains("proxy_request_buffering off;")
        .contains("proxy_connect_timeout 2s;")
        .contains("proxy_send_timeout 120s;")
        .contains("proxy_read_timeout 120s;")
        .doesNotContain("X-Internal-Secret")
        .doesNotContain("$upstream_");
    assertThat(location.split("proxy_pass ", -1)).as("un seul proxy_pass").hasSize(2);
  }
}
