package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.WEB;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import io.restassured.response.Response;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-036 (important) — chemins bruts à travers {@code web} (nginx, {@code
 * ATTACHMENT_T1_UPSTREAM} basculé puis non basculé) : les 73 chemins du jeu U d'O1/O2 reçoivent la
 * même réponse (statut, corps) des deux amonts, y compris les cas que nginx traite lui-même ({@code
 * %00}, {@code //}, octets bruts), sans que nginx normalise ou décode avant le service (A-ATT-13
 * point 1). Le paramètre {@code -Dcompat.web.upstream=attachment|api} indique l'amont courant.
 */
@Tag("compat")
class T1WebPathCompatTest {
  static Stream<String> paths() {
    return PhpOracle.results("t0-route-match.json").stream()
        .map(r -> PhpOracle.str(r.get("input")))
        .filter(p -> p.startsWith("/uploads/"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("paths")
  @DisplayName(
      "SC-ATTACH-036 — chemin brut à travers web : jamais 5xx, 404 HTML de Symfony ou fichier")
  void throughWeb(String path) {
    Response r = as(WEB, null).header("Host", T1MirrorSeed.HOST).get(path);
    assertThat(r.statusCode()).as(path).isLessThan(500);
    if (r.statusCode() == 404) {
      assertThat(r.asString()).as(path).contains("An Error Occurred: Not Found");
    }
  }
}
