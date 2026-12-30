package com.taskora.gateway.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Garde-fou du test de parité : l'oracle lit bien nginx.conf et n'est pas vide (un corpus vide
 * ferait passer SC-GW-001 sans rien prouver). Ne dépend d'aucun code de production.
 */
class NginxRoutingOracleTest {
  private final NginxRoutingOracle oracle = NginxRoutingOracle.load();

  @Test
  @DisplayName(
      "SC-GW-001 — l'oracle applique l'algorithme d'emplacements de nginx aux limites connues")
  void knownLimits() {
    assertThat(oracle.resolve("GET", "/api/me")).isEqualTo("IDENTITY");
    assertThat(oracle.resolve("POST", "/api/auth/login")).isEqualTo("IDENTITY");
    assertThat(oracle.resolve("GET", "/api/me/x")).isEqualTo(NginxRoutingOracle.DEFAULT);
    assertThat(oracle.resolve("GET", "/api/boards")).isEqualTo("BOARD");
    assertThat(oracle.resolve("GET", "/api/notifications")).isEqualTo("NOTIFICATION");
    assertThat(oracle.resolve("GET", "/api/notificationsX")).isEqualTo(NginxRoutingOracle.DEFAULT);
    assertThat(oracle.resolve("GET", "/api/push/devices")).isEqualTo("NOTIFICATION");
    assertThat(oracle.resolve("GET", "/api/boards/1/trello-files/x"))
        .isEqualTo(NginxRoutingOracle.DEFAULT);
    assertThat(oracle.resolve("GET", "/api/attachments/1/content")).isEqualTo("ATTACHMENT");
    assertThat(oracle.resolve("HEAD", "/api/attachments/1/content")).isEqualTo("ATTACHMENT");
    assertThat(oracle.resolve("POST", "/api/attachments/1/content")).isEqualTo("ATTACHMENT");
    assertThat(oracle.resolve("GET", "/api/attachments/1/preview")).isEqualTo("ATTACHMENT");
    assertThat(oracle.resolve("POST", "/api/uploads")).isEqualTo("ATTACHMENT");
    assertThat(oracle.resolve("GET", "/api/trash/boards")).isEqualTo("BOARD");
    assertThat(oracle.resolve("GET", "/api/trash/cards/3")).isEqualTo("BOARD");
  }

  @Test
  @DisplayName("SC-GW-001 — le corpus généré couvre les 5 services et l'amont par défaut")
  void corpusCoversEveryFamily() {
    Set<String> paths = oracle.corpus();
    Set<String> families = new java.util.TreeSet<>();
    for (String path : paths) {
      families.add(oracle.resolve("GET", path));
    }

    assertThat(paths.size()).isGreaterThan(100);
    assertThat(families)
        .containsExactlyInAnyOrder(
            "IDENTITY",
            "BOARD",
            "ATTACHMENT",
            "NOTIFICATION",
            "IMPORT",
            NginxRoutingOracle.DEFAULT);
  }

  @Test
  @DisplayName("SC-GW-018 — les routes d'import suivent import-service et restent dans le corpus")
  void importRoutesFollowImportAndStayInCorpus() {
    String[] imports = {
      "/api/import/trello",
      "/api/import/trello/check",
      "/api/boards/1/trello-files",
      "/api/boards/1/trello-files/transfer",
      "/api/boards/1/trello-files/retry"
    };
    for (String path : imports) {
      assertThat(oracle.resolve("POST", path)).as(path).isEqualTo("IMPORT");
    }
    assertThat(oracle.corpus()).contains(imports);
  }

  @Test
  @DisplayName(
      "SC-GW-001 — le développeur d'expressions produit les alternatives et les parties facultatives")
  void expandsAlternativesAndOptionalGroups() {
    assertThat(NginxRoutingOracle.expand("/api/(?:a|b)(/.*)?"))
        .contains("/api/a", "/api/b", "/api/a/", "/api/b/x/y");
  }

  private static final String ATTACHMENT_CONSTANT =
      """
      map "" $upstream_attachment { default "attachment:8080"; }
      """;

  /** /content par la « map » de commutation ; nginx répond lui-même au reste en legacy. */
  private static final String SWITCHABLE =
      ATTACHMENT_CONSTANT
          + """
          map $upstream_api_gateway $route_attachment_t1 {
              default $upstream_api_gateway;
              legacy  $upstream_attachment;
          }
          server {
              location ~ ^/api/attachments/[^/]+/content$ {
                  set $attachment_upstream "http://$route_attachment_t1";
                  proxy_pass $attachment_upstream;
              }
              location = /api/health {
                  default_type application/json;
                  if ($upstream_api_gateway = legacy) {
                      return 200 '{"status":"ok","app":"Taskora"}';
                  }
                  set $health_upstream "http://$upstream_api_gateway";
                  proxy_pass $health_upstream;
              }
              location = /api/gone {
                  return 404 '{"error":"Ressource introuvable."}';
              }
              location /api/ {
                  if ($upstream_api_gateway = legacy) {
                      return 404 '{"error":"Ressource introuvable."}';
                  }
                  set $default_upstream "http://$route_default";
                  proxy_pass $default_upstream;
              }
              location / {
                  return 404;
              }
          }
          """;

  /** La même, /content visant directement la variable du service. */
  private static final String DIRECT =
      SWITCHABLE.replace(
          "set $attachment_upstream \"http://$route_attachment_t1\";",
          "set $attachment_upstream \"http://$upstream_attachment\";");

  @Test
  @DisplayName(
      "SC-RETRAIT-008, SC-RETRAIT-010 — /content toutes méthodes vers attachment (map ou direct), le reste sans famille")
  void readsBothFormsOfTheConfiguration() {
    assertThat(DIRECT).isNotEqualTo(SWITCHABLE);
    for (String conf : new String[] {SWITCHABLE, DIRECT}) {
      NginxRoutingOracle parsed = NginxRoutingOracle.parse(conf);
      for (String method :
          new String[] {"GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"}) {
        assertThat(parsed.resolve(method, "/api/attachments/1/content"))
            .as(method)
            .isEqualTo("ATTACHMENT");
      }
      assertThat(parsed.resolve("GET", "/api/inconnu")).isEqualTo(NginxRoutingOracle.DEFAULT);
      assertThat(parsed.resolve("GET", "/api/health")).isEqualTo(NginxRoutingOracle.DEFAULT);
      assertThat(parsed.resolve("GET", "/api/gone")).isEqualTo(NginxRoutingOracle.DEFAULT);
    }
  }

  @Test
  @DisplayName(
      "SC-GW-001 — variable de service sans sa constante exacte, ou variable par tranche : échec")
  void serviceVariableNeedsItsConstant() {
    String location =
        "server { location /api/ { set $x \"http://$upstream_board\"; proxy_pass $x; } }";
    assertThat(
            NginxRoutingOracle.parse(
                    "map \"\" $upstream_board { default \"board:8080\"; }\n" + location)
                .resolve("GET", "/api/x"))
        .isEqualTo("BOARD");
    for (String definition :
        new String[] {
          "",
          "map \"\" $upstream_board { default \"attachment:8080\"; }\n",
          "map \"\" $upstream_board { default \"board:80\"; }\n",
          "map $host $upstream_board { default \"board:8080\"; }\n",
          "map \"\" $upstream_board { default \"board:8080\"; x \"attachment:8080\"; }\n"
        }) {
      org.assertj.core.api.Assertions.assertThatIllegalStateException()
          .as(definition)
          .isThrownBy(() -> NginxRoutingOracle.parse(definition + location))
          .withMessageContaining("upstream_board");
    }
    // Variable par tranche, y compris hors de l'écoute publique.
    String residual =
        "map \"\" $upstream_board { default \"board:8080\"; }\n"
            + location
            + "\nserver { location / { set $y \"http://$upstream_notification_t3\"; } }";
    org.assertj.core.api.Assertions.assertThatIllegalStateException()
        .isThrownBy(() -> NginxRoutingOracle.parse(residual))
        .withMessageContaining("upstream_notification_t3");
  }

  @Test
  @DisplayName(
      "SC-GW-001 — une variable d'amont inconnue fait toujours échouer l'oracle, hors /api/ aussi un return")
  void unknownUpstreamVariableStillFails() {
    String unknown =
        "server { location /api/ { set $x \"http://$upstream_inconnu\"; proxy_pass $x; } }";

    org.assertj.core.api.Assertions.assertThatIllegalStateException()
        .isThrownBy(() -> NginxRoutingOracle.parse(unknown))
        .withMessageContaining("upstream_inconnu");

    NginxRoutingOracle outside = NginxRoutingOracle.parse("server { location / { return 404; } }");
    org.assertj.core.api.Assertions.assertThatIllegalStateException()
        .isThrownBy(() -> outside.resolve("GET", "/autre"));
  }
}
