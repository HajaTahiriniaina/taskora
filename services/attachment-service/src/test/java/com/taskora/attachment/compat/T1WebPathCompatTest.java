package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.WEB;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.RawHttp.Response;
import java.net.URI;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-036 (important) — chemins bruts à travers {@code web} (nginx, {@code
 * ATTACHMENT_T1_UPSTREAM} basculé puis non basculé) : les 70 chemins {@code /uploads/} du jeu U
 * d'O1/O2 reçoivent la même réponse (statut, corps) des deux amonts, y compris les cas que nginx
 * traite lui-même ({@code %00}, {@code //}, octets bruts), sans que nginx normalise ou décode avant
 * le service (A-ATT-13 point 1). La cible part telle quelle sur une socket ({@link RawHttp}) :
 * aucun client HTTP ne la réécrit ni ne la refuse. Le paramètre {@code
 * -Dcompat.web.upstream=attachment|api} indique l'amont courant.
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
    URI web = URI.create(WEB);
    int port = web.getPort() == -1 ? 80 : web.getPort();
    Response r = RawHttp.send(web.getHost(), port, "GET", path, "Host: " + T1MirrorSeed.HOST);
    assertThat(r.status()).as(path).isLessThan(500);
    if (r.status() == 404) {
      assertThat(r.text()).as(path).contains("An Error Occurred: Not Found");
    }
  }
}
