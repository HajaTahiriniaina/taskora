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
    assertThat(oracle.resolve("GET", "/api/me")).isEqualTo("IDENTITY_UPSTREAM");
    assertThat(oracle.resolve("POST", "/api/auth/login")).isEqualTo("IDENTITY_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/me/x")).isEqualTo(NginxRoutingOracle.DEFAULT);
    assertThat(oracle.resolve("GET", "/api/boards")).isEqualTo("BOARD_T1_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/notifications")).isEqualTo("NOTIFICATION_T1_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/notificationsX")).isEqualTo(NginxRoutingOracle.DEFAULT);
    assertThat(oracle.resolve("GET", "/api/push/devices")).isEqualTo("NOTIFICATION_T2_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/boards/1/trello-files/x"))
        .isEqualTo(NginxRoutingOracle.DEFAULT);
    assertThat(oracle.resolve("GET", "/api/attachments/1/content"))
        .isEqualTo("ATTACHMENT_T1_UPSTREAM");
    assertThat(oracle.resolve("HEAD", "/api/attachments/1/content"))
        .isEqualTo("ATTACHMENT_T1_UPSTREAM");
    assertThat(oracle.resolve("POST", "/api/attachments/1/content"))
        .isEqualTo("ATTACHMENT_T1_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/attachments/1/preview"))
        .isEqualTo("ATTACHMENT_T3_UPSTREAM");
    assertThat(oracle.resolve("POST", "/api/uploads")).isEqualTo("ATTACHMENT_T2_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/trash/boards")).isEqualTo("BOARD_T1_UPSTREAM");
    assertThat(oracle.resolve("GET", "/api/trash/cards/3")).isEqualTo("BOARD_T5_UPSTREAM");
  }

  @Test
  @DisplayName("SC-GW-001 — le corpus généré couvre les 15 clés d'amont et l'amont par défaut")
  void corpusCoversEveryFamily() {
    Set<String> paths = oracle.corpus();
    Set<String> families = new java.util.TreeSet<>();
    for (String path : paths) {
      families.add(oracle.resolve("GET", path));
    }

    assertThat(paths.size()).isGreaterThan(100);
    assertThat(families)
        .containsExactlyInAnyOrder(
            "IDENTITY_UPSTREAM",
            "BOARD_T1_UPSTREAM",
            "BOARD_T2_UPSTREAM",
            "BOARD_T3_UPSTREAM",
            "BOARD_T4_UPSTREAM",
            "BOARD_T5_UPSTREAM",
            "ATTACHMENT_T1_UPSTREAM",
            "ATTACHMENT_T2_UPSTREAM",
            "ATTACHMENT_T3_UPSTREAM",
            "NOTIFICATION_T1_UPSTREAM",
            "NOTIFICATION_T2_UPSTREAM",
            "IMPORT_T1_UPSTREAM",
            "IMPORT_T2_UPSTREAM",
            NginxRoutingOracle.DEFAULT);
  }

  @Test
  @DisplayName(
      "SC-GW-018 — les routes d'import suivent leur tranche (T1 ou T2) et restent dans le corpus")
  void importRoutesFollowTheirTrancheAndStayInCorpus() {
    String[] t1 = {"/api/import/trello", "/api/import/trello/check"};
    String[] t2 = {
      "/api/boards/1/trello-files",
      "/api/boards/1/trello-files/transfer",
      "/api/boards/1/trello-files/retry"
    };
    for (String path : t1) {
      assertThat(oracle.resolve("POST", path)).as(path).isEqualTo("IMPORT_T1_UPSTREAM");
    }
    for (String path : t2) {
      assertThat(oracle.resolve("POST", path)).as(path).isEqualTo("IMPORT_T2_UPSTREAM");
    }
    assertThat(oracle.corpus()).contains(t1).contains(t2);
  }

  @Test
  @DisplayName(
      "SC-GW-001 — le développeur d'expressions produit les alternatives et les parties facultatives")
  void expandsAlternativesAndOptionalGroups() {
    assertThat(NginxRoutingOracle.expand("/api/(?:a|b)(/.*)?"))
        .contains("/api/a", "/api/b", "/api/a/", "/api/b/x/y");
  }

  /** Forme d'avant le retrait : « map » par méthode sur /content, reste de /api/ vers api:80. */
  private static final String BEFORE_R3 =
      """
      map $request_method $attachment_t1_content_upstream {
          default api:80;
          GET     $upstream_attachment_t1;
      }
      map $upstream_api_gateway $route_attachment_t1 {
          default $upstream_api_gateway;
          legacy  $attachment_t1_content_upstream;
      }
      map $upstream_api_gateway $route_default {
          default $upstream_api_gateway;
          legacy  api:80;
      }
      server {
          location ~ ^/api/attachments/[^/]+/content$ {
              set $attachment_upstream "http://$route_attachment_t1";
              proxy_pass $attachment_upstream;
          }
          location /api/ {
              set $default_upstream "http://$route_default";
              proxy_pass $default_upstream;
          }
      }
      """;

  /** Forme d'après : /content sur la variable de T1, nginx répond lui-même au reste en legacy. */
  private static final String AFTER_R3 =
      """
      map $upstream_api_gateway $route_attachment_t1 {
          default $upstream_api_gateway;
          legacy  $upstream_attachment_t1;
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

  @Test
  @DisplayName(
      "SC-RETRAIT-008, SC-RETRAIT-010 — l'oracle lit les formes d'avant et d'après : /content toutes méthodes vers T1, le reste sans famille")
  void readsBothFormsOfTheConfiguration() {
    for (String conf : new String[] {BEFORE_R3, AFTER_R3}) {
      NginxRoutingOracle parsed = NginxRoutingOracle.parse(conf);
      for (String method :
          new String[] {"GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"}) {
        assertThat(parsed.resolve(method, "/api/attachments/1/content"))
            .as(method)
            .isEqualTo("ATTACHMENT_T1_UPSTREAM");
      }
      assertThat(parsed.resolve("GET", "/api/inconnu")).isEqualTo(NginxRoutingOracle.DEFAULT);
      assertThat(parsed.resolve("GET", "/api/health")).isEqualTo(NginxRoutingOracle.DEFAULT);
      assertThat(parsed.resolve("GET", "/api/gone")).isEqualTo(NginxRoutingOracle.DEFAULT);
    }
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
