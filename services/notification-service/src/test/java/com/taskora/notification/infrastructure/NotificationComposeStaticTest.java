package com.taskora.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * SC-NOTIF-019 — lecture statique de {@code docker-compose.yml} (livré par Manuel). L'inspection du
 * conteneur démarré et {@code docker compose config} restent faits par le job {@code
 * notification-compose-check}.
 */
class NotificationComposeStaticTest {
  private static Map<?, ?> service;

  @BeforeAll
  static void load() throws IOException {
    try (Reader r = Files.newBufferedReader(Path.of("..", "..", "docker-compose.yml"))) {
      Map<?, ?> doc = new Yaml().load(r);
      service = (Map<?, ?>) ((Map<?, ?>) doc.get("services")).get("notification");
    }
  }

  private static Map<?, ?> service() {
    assertThat(service).as("service « notification » de docker-compose.yml").isNotNull();
    return service;
  }

  private static List<String> list(String key) {
    Object v = service().get(key);
    if (v == null) {
      return List.of();
    }
    if (v instanceof List<?> l) {
      return l.stream().map(String::valueOf).toList();
    }
    return List.of(String.valueOf(v));
  }

  @Test
  @DisplayName("SC-NOTIF-019 profil notification, non root, lecture seule, tmpfs, limites")
  void hardening() {
    assertThat(list("profiles")).containsExactly("notification");
    assertThat(String.valueOf(service().get("user"))).isEqualTo("10004:10004");
    assertThat(service().get("read_only")).isEqualTo(true);
    assertThat(list("tmpfs")).anyMatch(t -> t.startsWith("/tmp"));
    assertThat(String.valueOf(service().get("mem_limit"))).isEqualToIgnoringCase("512m");
    assertThat(service().get("pids_limit")).isNotNull();
    assertThat(list("cap_drop")).containsExactly("ALL");
    assertThat(list("security_opt")).anyMatch(o -> o.startsWith("no-new-privileges"));
  }

  @Test
  @DisplayName("SC-NOTIF-019 réseau backend seul, aucun port publié, santé déclarée")
  void network() {
    assertThat(list("networks")).containsExactly("backend");
    assertThat(service().get("ports")).isNull();
    assertThat(String.valueOf(service().get("healthcheck"))).contains("8091");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-019 clé JWT publique seule, jamais env_file, aucun secret d'un autre service")
  void secrets() {
    assertThat(service().get("env_file")).isNull();
    assertThat(list("volumes"))
        .anyMatch(v -> v.startsWith("jwt_public:") && v.endsWith(":ro"))
        .noneMatch(v -> v.startsWith("jwt_keys"));
    String environment = String.valueOf(service().get("environment"));
    assertThat(environment)
        .contains("NOTIFICATION_DB_PASSWORD")
        .contains("INTERNAL_SECRET_BOARD_TO_NOTIFICATION")
        .doesNotContain("INTERNAL_API_SECRET")
        .doesNotContain("INTERNAL_SECRET_BOARD_TO_SYMFONY")
        .doesNotContain("INTERNAL_SECRET_IDENTITY_TO_BOARD")
        .doesNotContain("INTERNAL_SECRET_BOARD_TO_ATTACHMENT")
        .doesNotContain("JWT_PASSPHRASE")
        .doesNotContain("JWT_SECRET_KEY")
        .doesNotContain("AWS_SECRET_ACCESS_KEY");
  }
}
