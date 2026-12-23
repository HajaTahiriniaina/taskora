package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Http;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-060 — sécurité et ordre des contrôles des endpoints internes. */
class InternalStorageSecurityIT extends T4WebTestBase {
  private static final String BODY =
      "{\"eventId\":\"6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706\",\"keys\":[\"2026/12/"
          + "0123456789abcdef0123456789abcdef.png\"]}";

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static List<String> targets() {
    return List.of(
        INSPECT,
        RELEASE,
        thumbnailPath(9701),
        "/internal",
        "/internal/",
        "/internal/inconnu",
        "/internal/storage/inconnu",
        INSPECT + "/",
        "/internal/stor%61ge/inspect",
        "/%69nternal/storage/release",
        "/internal/storage%2Finspect");
  }

  /** En-têtes sans le bon secret. */
  private static List<String[]> wrongCredentials() {
    String jwt = "Bearer " + T2Data.token(T2Data.ALICE);
    return List.of(
        new String[] {},
        new String[] {"X-Internal-Secret", ""},
        new String[] {"X-Internal-Secret", "faux"},
        new String[] {"X-Internal-Secret", "secret-d-un-autre-appelant-" + Sentinels.hex(16)},
        new String[] {"X-Internal-Secret", SECRET + "x"},
        new String[] {"X-Internal-Secret", SECRET.substring(0, SECRET.length() - 1)},
        new String[] {"Authorization", jwt},
        new String[] {"Authorization", "Bearer " + SECRET});
  }

  @Test
  @DisplayName(
      "SC-ATTACH-060 sans le bon secret : 401 « Accès interne refusé. » sur tout /internal/**, chemins encodés compris, ni SQL ni stockage")
  void deniedEverywhereWithoutTheSecret() {
    List<String> failures = new ArrayList<>();
    for (String target : targets()) {
      for (String[] credentials : wrongCredentials()) {
        T1Instrumentation.reset();
        T4Storage.reset();
        Resp r =
            T4Http.send(port, "POST", target, BODY.getBytes(StandardCharsets.UTF_8), credentials);
        if (r.status() != 401 || !DENIED.equals(r.text())) {
          failures.add(target + " " + String.join("=", credentials) + " -> " + r.status());
        }
        assertThat(T1Instrumentation.statements()).as("SQL %s", target).isEmpty();
        assertThat(T4Storage.calls()).as("stockage %s", target).isEmpty();
      }
    }
    assertThat(failures).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-060 sans secret, toute méthode répond 401 (jamais 404 ni 405 qui renseigneraient)")
  void deniedForEveryMethod() {
    for (String method : List.of("GET", "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS")) {
      Resp r = T4Http.send(port, method, INSPECT, new byte[0]);
      assertThat(r.status()).as(method).isEqualTo(401);
      if (!"HEAD".equals(method)) {
        assertThat(r.text()).as(method).isEqualTo(DENIED);
      }
    }
  }

  @Test
  @DisplayName("SC-ATTACH-060 le 401 est rendu avant toute lecture du corps")
  void deniedBeforeTheBodyIsRead() {
    for (String target : List.of(INSPECT, RELEASE, thumbnailPath(1))) {
      assertThat(T4Http.statusWithoutBody(port, target)).as(target).isEqualTo(401);
      assertThat(T4Http.statusWithoutBody(port, target, "X-Internal-Secret: faux"))
          .as(target)
          .isEqualTo(401);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-060 cibles refusées par le pare-feu : jamais de succès, aucun effet, avec ou sans secret")
  void rejectedTargetsHaveNoEffect() {
    for (String target :
        List.of(
            "//internal/storage/release",
            "/internal/storage/release;x=1",
            "/api/..;/internal/storage/release")) {
      T1Instrumentation.reset();
      RawHttp.Response r = RawHttp.send(port, "POST", target, "Content-Length: 0");
      assertThat(r.status()).as(target).isIn(400, 401, 404);
      assertThat(T4Storage.calls()).as(target).isEmpty();
      assertThat(T1Instrumentation.statements()).as(target).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-060 avec le secret : chemin inconnu ou autre méthode → 404 « Ressource introuvable. », sans effet")
  void unknownRouteOrMethodWithTheSecret() {
    List<String> failures = new ArrayList<>();
    List<String[]> requests = new ArrayList<>();
    for (String target :
        List.of(
            "/internal",
            "/internal/inconnu",
            "/internal/storage",
            "/internal/storage/inconnu",
            INSPECT + "/",
            "/internal/storage%2Finspect",
            "/internal/attachments/1",
            "/internal/notifications",
            "/internal/invitations/claim")) {
      requests.add(new String[] {"POST", target});
    }
    for (String target : List.of(INSPECT, RELEASE, thumbnailPath(1))) {
      for (String method : List.of("GET", "PUT", "PATCH", "DELETE", "OPTIONS")) {
        requests.add(new String[] {method, target});
      }
    }
    for (String[] q : requests) {
      T4Storage.reset();
      Resp r =
          T4Http.send(
              port, q[0], q[1], BODY.getBytes(StandardCharsets.UTF_8), "X-Internal-Secret", SECRET);
      if (r.status() != 404 || !NOT_FOUND.equals(r.text())) {
        failures.add(q[0] + " " + q[1] + " -> " + r.status() + " " + r.text());
      }
      assertThat(T4Storage.calls()).isEmpty();
    }
    assertThat(failures).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-060 avec le secret, jamais de JWT : un en-tête Authorization invalide n'empêche rien")
  void jwtIsIgnoredOnInternalPaths() {
    Resp r =
        T4Http.send(
            port,
            "POST",
            INSPECT,
            "{\"keys\":[\"../x\"]}".getBytes(StandardCharsets.UTF_8),
            "X-Internal-Secret",
            SECRET,
            "Authorization",
            "Bearer pas-un-jeton",
            "Content-Type",
            "application/json");
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.json().get("objects").get("../x").isNull()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-060 /api/** avec le seul secret interne reste en 401 Lexik et /uploads/** reste public")
  void apiAndUploadsUnchanged() {
    String key = T1Data.key("public.txt");
    T1Data.local().put(key, "abc".getBytes(StandardCharsets.US_ASCII));
    T4Data.Pic pic = T4Data.row(T2Data.CARD, key, "text/plain", null);
    for (String target : List.of("/api/attachments/" + pic.id() + "/content", "/api/uploads")) {
      String method = target.endsWith("uploads") ? "POST" : "GET";
      Resp r = T4Http.send(port, method, target, new byte[0], "X-Internal-Secret", SECRET);
      assertThat(r.status()).as(target).isEqualTo(401);
      assertThat(r.text()).contains("\"code\":401").doesNotContain("interne");
      assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
    }
    assertThat(get(upload(key)).status()).isEqualTo(200);
    assertThat(get(upload(key), "X-Internal-Secret: faux").status()).isEqualTo(200);
    String expired = "Authorization: Bearer " + Jwt.expired(T1Data.email(T2Data.ALICE));
    assertThat(get(upload(key), expired).status()).isEqualTo(200);
  }
}
