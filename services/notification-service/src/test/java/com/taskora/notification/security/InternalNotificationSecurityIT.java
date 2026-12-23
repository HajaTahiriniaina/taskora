package com.taskora.notification.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.SqlInstrumentation;
import com.taskora.notification.support.T3TestBase;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-032 (critique) — secret, puis chemin, puis corps ; SC-NOTIF-017 pour l'endpoint. */
@ExtendWith(OutputCaptureExtension.class)
class InternalNotificationSecurityIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of("logging.level.com.taskora", () -> "DEBUG"));
  }

  private void assertNoWrite() {
    assertThat(notifications()).isEmpty();
    assertThat(receipts()).isEmpty();
    assertThat(deliveries()).isEmpty();
  }

  static Stream<Arguments> refused() {
    List<Arguments> cases = new ArrayList<>();
    for (String path :
        List.of(
            "/internal/notifications",
            "/internal/%6Eotifications",
            "/internal/notifications/",
            "/internal/inconnu")) {
      for (String credential : List.of("aucun", "vide", "faux", "autre appelant", "JWT seul")) {
        cases.add(Arguments.of("POST", path, credential));
      }
    }
    cases.add(Arguments.of("GET", "/internal/notifications", "aucun"));
    cases.add(Arguments.of("DELETE", "/internal/notifications", "faux"));
    return cases.stream();
  }

  @ParameterizedTest(name = "{0} {1} : {2}")
  @MethodSource("refused")
  @DisplayName(
      "SC-NOTIF-032 sans le bon secret : 401 « Accès interne refusé. », sans requête SQL ni écriture")
  void deniedWithoutSecret(String method, String path, String credential) {
    RequestSpecification spec = http();
    spec =
        switch (credential) {
          case "vide" -> spec.header(SECRET_HEADER, "");
          case "faux" -> spec.header(SECRET_HEADER, Sentinels.INTERNAL_SECRET + "x");
          case "autre appelant" ->
              spec.header(SECRET_HEADER, "autre-appelant-" + Sentinels.hex(24));
          case "JWT seul" -> spec.header("Authorization", "Bearer " + NotifData.token(BOB));
          default -> spec;
        };
    if (!"GET".equals(method)) {
      spec =
          spec.contentType("application/json")
              .body(json(requested(BOB)).getBytes(StandardCharsets.UTF_8));
    }
    SqlInstrumentation.reset();

    Response r = spec.request(method, path);

    assertThat(r.statusCode()).as(r.asString()).isEqualTo(401);
    assertThat(r.asString()).isEqualTo(DENIED);
    assertThat(SqlInstrumentation.statements()).isEmpty();
    assertNoWrite();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-032 le secret est contrôlé avant la lecture du corps (corps illisible → 401)")
  void secretBeforeBody() {
    Response r = postInternal("faux", "{pas du JSON".getBytes(StandardCharsets.UTF_8));
    assertThat(r.statusCode()).isEqualTo(401);
    assertThat(r.asString()).isEqualTo(DENIED);
  }

  static Stream<Arguments> notAnObject() {
    return Stream.of(
        Arguments.of("corps vide", new byte[0]),
        Arguments.of("liste", "[]".getBytes(StandardCharsets.UTF_8)),
        Arguments.of("null", "null".getBytes(StandardCharsets.UTF_8)),
        Arguments.of("chaîne", "\"x\"".getBytes(StandardCharsets.UTF_8)),
        Arguments.of("tronqué", "{".getBytes(StandardCharsets.UTF_8)),
        Arguments.of(
            "UTF-8 invalide", new byte[] {'{', '"', 'a', '"', ':', '"', (byte) 0xC3, '"', '}'}),
        Arguments.of(
            "surrogat isolé", "{\"message\":\"\\ud800\"}".getBytes(StandardCharsets.UTF_8)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("notAnObject")
  @DisplayName(
      "SC-NOTIF-032 avec le secret, corps non objet : 400 « JSON invalide. », aucune écriture")
  void invalidJson(String name, byte[] body) {
    Response r = postInternal(Sentinels.INTERNAL_SECRET, body);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
    assertThat(r.asString()).isEqualTo("{\"error\":\"JSON invalide.\"}");
    assertNoWrite();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-026 sonde {} et messages de validation de Symfony, EN9 : 400 aux octets exacts")
  void validationMessages() {
    Response probe = create("{}");
    assertThat(probe.statusCode()).as(probe.asString()).isEqualTo(400);
    assertThat(JSON.readTree(probe.asString()))
        .isEqualTo(JSON.valueToTree(Map.of("error", "Le champ \"eventId\" est obligatoire.")));

    Map<String, Object> body = requested(BOB);
    body.put("eventId", body.get("eventId") + "\n");
    Response en9 = create(json(body));
    assertThat(en9.statusCode()).as(en9.asString()).isEqualTo(400);
    assertThat(JSON.readTree(en9.asString()))
        .isEqualTo(JSON.valueToTree(Map.of("error", "Le champ \"eventId\" est invalide.")));
    assertNoWrite();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-032 avec le secret : autre chemin ou méthode → 404 ; /api/** refuse le secret interne")
  void unknownPathAndApi() {
    assertThat(create("{}").statusCode()).as("précondition : la route est servie").isEqualTo(400);
    for (String[] call :
        new String[][] {
          {"POST", "/internal/inconnu"},
          {"POST", "/internal/notifications/1"},
          {"GET", "/internal/notifications"},
          {"DELETE", "/internal/notifications"}
        }) {
      Response r =
          http().header(SECRET_HEADER, Sentinels.INTERNAL_SECRET).request(call[0], call[1]);
      assertThat(r.statusCode()).as("%s %s : %s", call[0], call[1], r.asString()).isEqualTo(404);
    }
    Response api =
        http().header(SECRET_HEADER, Sentinels.INTERNAL_SECRET).get("/api/notifications");
    assertThat(api.statusCode()).isEqualTo(401);
    assertNoWrite();
  }

  @Test
  @DisplayName("SC-NOTIF-017 ni le secret ni le message dans les journaux, succès et refus")
  void noLeakInLogs(CapturedOutput output) {
    Map<String, Object> body = requested(BOB);
    body.put("message", Sentinels.MESSAGE);
    assertCreated(create(json(body)), 1);
    postInternal("faux-" + Sentinels.INTERNAL_SECRET, json(body).getBytes(StandardCharsets.UTF_8));
    create("{\"message\":\"" + Sentinels.MESSAGE + "\"");
    assertThat(output.getAll())
        .doesNotContain(Sentinels.INTERNAL_SECRET)
        .doesNotContain(Sentinels.MESSAGE);
  }
}
