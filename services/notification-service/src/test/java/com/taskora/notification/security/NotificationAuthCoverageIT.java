package com.taskora.notification.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationWebTestBase;
import com.taskora.notification.support.SqlInstrumentation;
import io.restassured.response.Response;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Compléments de {@link NotificationAuthIT} (N-ADR-11 point 5) : branches de résolution de
 * l'appelant sans {@code username}, alignées sur board-service ({@code JwtSecurityIT}, {@code
 * JwtResolutionTest}).
 */
class NotificationAuthCoverageIT extends NotificationWebTestBase {
  private static final String LIST = "/api/notifications";

  @BeforeEach
  void world() {
    NotifData.world();
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    NotifData.simple(NotifData.BASE + 2, NotifData.CARLA, false, "2026-12-01 10:00:00");
    NotifData.simple(NotifData.BASE + 3, NotifData.CARLA, false, "2026-12-01 10:01:00");
  }

  /**
   * Jeton RS256 signé par la paire de {@link Jwt}, avec exactement les revendications données en
   * plus de {@code iat}, {@code exp} et {@code roles} : {@link Jwt} pose toujours la clé {@code
   * username} et ne peut pas être modifié, d'où l'accès réflexif à son signataire.
   */
  private static String signed(Map<String, Object> identity) throws ReflectiveOperationException {
    Field pairField = Jwt.class.getDeclaredField("PAIR");
    pairField.setAccessible(true);
    KeyPair pair = (KeyPair) pairField.get(null);
    Method sign = Jwt.class.getDeclaredMethod("sign", Map.class, Map.class, PrivateKey.class);
    sign.setAccessible(true);
    Map<String, Object> header = new LinkedHashMap<>();
    header.put("typ", "JWT");
    header.put("alg", "RS256");
    Map<String, Object> claims = new LinkedHashMap<>();
    long now = Instant.now().getEpochSecond();
    claims.put("iat", now);
    claims.put("exp", now + Jwt.TTL);
    claims.put("roles", List.of("ROLE_USER"));
    claims.putAll(identity);
    return (String) sign.invoke(null, header, claims, pair.getPrivate());
  }

  private Response list(String token) {
    return http().header("Authorization", "Bearer " + token).get(LIST);
  }

  @Test
  @DisplayName("SC-NOTIF-022 uid seul (sans username) : 200, notifications du compte désigné")
  void uidOnly() throws ReflectiveOperationException {
    JsonNode bob = jsonOk(list(signed(Map.of("uid", NotifData.BOB))));
    assertThat(bob.get("unread").asInt()).isEqualTo(1);
    assertThat(bob.get("items").size()).isEqualTo(1);
    assertThat(bob.get("items").get(0).get("id").asInt()).isEqualTo(NotifData.BASE + 1);
    JsonNode carla = jsonOk(list(signed(Map.of("uid", NotifData.CARLA))));
    assertThat(carla.get("unread").asInt()).isEqualTo(2);
    assertThat(carla.get("items").size()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 jeton signé valide sans uid ni username : 401 Lexik « Unable to find key"
          + " \"username\" in the token payload. », sans aucune requête SQL")
  void neitherUidNorUsername() throws ReflectiveOperationException {
    String token = signed(Map.of());
    SqlInstrumentation.reset();
    Response r = list(token);
    assertThat(SqlInstrumentation.statements()).isEmpty();
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(401);
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("code", 401);
    expected.put("message", "Unable to find key \"username\" in the token payload.");
    assertThat(json(r)).isEqualTo(JSON.valueToTree(expected));
    assertThat(r.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.getHeader("X-Taskora-Backend")).isEqualTo("notification");
  }
}
