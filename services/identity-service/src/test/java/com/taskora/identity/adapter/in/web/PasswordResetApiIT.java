package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.Json;
import com.taskora.identity.support.LinkTokenForge;
import com.taskora.identity.support.OpenApiValidation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** SC-PROD-108 : POST /api/auth/password-reset. */
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetApiIT extends ApiTestBase {
  private static final String PATH = "/api/auth/password-reset";
  private static final String EMAIL = "camille@exemple.test";
  private static final String OLD = "ancienmdp1";
  private static final String NEW = "nouveaumdp1";
  private static final String REJECTED = "Ce lien n'est plus valable. Demandez-en un nouveau.";

  private String session;

  @DynamicPropertySource
  static void secret(DynamicPropertyRegistry r) {
    r.add("SIGNUP_INVITE_SECRET", () -> LinkTokenForge.SECRET);
  }

  @BeforeEach
  void account() throws Exception {
    session = registeredToken("Camille", EMAIL, OLD);
  }

  private static long inOneHour() {
    return CLOCK.instant().getEpochSecond() + 3600;
  }

  private static String link() {
    return LinkTokenForge.reset(LinkTokenForge.SECRET, storedHash(EMAIL), EMAIL, inOneHour());
  }

  private MvcResult reset(String token, String password) throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("token", token);
    body.put("password", password);
    return postJson(PATH, Json.write(body));
  }

  private void assertDone(MvcResult r) {
    assertThat(r.getResponse().getStatus()).as("statut ; corps = %s", body(r)).isEqualTo(204);
    assertThat(body(r)).isEmpty();
    OpenApiValidation.assertResponseConforms(r);
  }

  private int loginStatus(String password) throws Exception {
    return login(EMAIL, password).getResponse().getStatus();
  }

  @Test
  @DisplayName(
      "SC-PROD-108 204, ancien mot de passe refusé, nouveau accepté, projection à jour ; puis 400")
  void onceOnly(CapturedOutput output) throws Exception {
    String token = link();
    assertDone(reset(token, NEW));
    assertThat(loginStatus(OLD)).isEqualTo(401);
    assertThat(loginStatus(NEW)).isEqualTo(200);
    String hash = storedHash(EMAIL);
    assertThat(
            query("SELECT password FROM taskora.`user` WHERE email = ?", EMAIL)
                .getFirst()
                .get("password"))
        .isEqualTo(hash);

    assertError(reset(token, "encoreunautre1"), 400, REJECTED);
    assertThat(storedHash(EMAIL)).isEqualTo(hash);
    assertThat(output.getAll())
        .doesNotContain(token)
        .doesNotContain(LinkTokenForge.SECRET)
        .doesNotContain(hash)
        .doesNotContain(NEW);
  }

  @Test
  @DisplayName("SC-PROD-108 expiré à x, accepté une seconde avant")
  void expiry() throws Exception {
    long now = CLOCK.instant().getEpochSecond();
    String hash = storedHash(EMAIL);
    assertError(
        reset(LinkTokenForge.reset(LinkTokenForge.SECRET, hash, EMAIL, now), NEW), 400, REJECTED);
    assertThat(storedHash(EMAIL)).isEqualTo(hash);
    assertDone(reset(LinkTokenForge.reset(LinkTokenForge.SECRET, hash, EMAIL, now + 1), NEW));
  }

  @Test
  @DisplayName("SC-PROD-108 le lien meurt quand le mot de passe change par PATCH /api/me")
  void deadAfterProfileChange() throws Exception {
    String token = link();
    MvcResult patched =
        patchMe(session, "{\"currentPassword\":\"" + OLD + "\",\"newPassword\":\"autremdp12\"}");
    assertThat(patched.getResponse().getStatus()).isEqualTo(200);
    String hash = storedHash(EMAIL);
    assertError(reset(token, NEW), 400, REJECTED);
    assertThat(storedHash(EMAIL)).isEqualTo(hash);
    assertThat(loginStatus("autremdp12")).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-PROD-108 tous les refus de jeton : même 400 octet pour octet, rien ne change")
  void sameRejection() throws Exception {
    String hash = storedHash(EMAIL);
    String good = link();
    List<String> bodies = new ArrayList<>();
    List<String> tokens =
        List.of(
            "",
            "pas-un-jeton",
            good.substring(0, good.length() - 4) + (good.endsWith("AAAA") ? "BBBB" : "AAAA"),
            LinkTokenForge.signup(LinkTokenForge.SECRET, EMAIL, inOneHour()),
            LinkTokenForge.reset(LinkTokenForge.SECRET, hash, "inconnu@exemple.test", inOneHour()),
            LinkTokenForge.reset("un-autre-secret-de-test-0123456789ab", hash, EMAIL, inOneHour()),
            LinkTokenForge.reset(LinkTokenForge.SECRET, "$2y$04$autre", EMAIL, inOneHour()));
    for (String token : tokens) {
      MvcResult r = reset(token, NEW);
      assertError(r, 400, REJECTED);
      bodies.add(body(r));
    }
    MvcResult absent = postJson(PATH, "{\"password\":\"" + NEW + "\"}");
    assertError(absent, 400, REJECTED);
    bodies.add(body(absent));
    assertThat(bodies).containsOnly(bodies.getFirst());
    assertThat(storedHash(EMAIL)).isEqualTo(hash);
    assertThat(loginStatus(OLD)).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-PROD-108 mot de passe refusé : 400 de longueur, le lien reste utilisable")
  void passwordLength() throws Exception {
    String token = link();
    String shortMessage = "Le mot de passe doit contenir au moins 8 caractères.";
    assertError(reset(token, "court"), 400, shortMessage);
    assertError(reset("pas-un-jeton", "court"), 400, shortMessage);
    assertError(postJson(PATH, "{\"token\":\"" + token + "\"}"), 400, shortMessage);
    assertError(
        reset(token, "a".repeat(4097)), 400, "Le mot de passe ne doit pas dépasser 4096 octets.");
    assertDone(reset(token, NEW));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "{\"token\":42,\"password\":\"nouveaumdp1\"}|token",
        "{\"token\":null,\"password\":\"nouveaumdp1\"}|token",
        "{\"token\":[],\"password\":42}|token",
        "{\"token\":\"x\",\"password\":null}|password",
        "{\"token\":\"x\",\"password\":true}|password"
      })
  @DisplayName("SC-PROD-108 champ présent non chaîne (null compris) : 400 de type")
  void fieldTypes(String body, String field) throws Exception {
    assertError(postJson(PATH, body), 400, typeError(field));
  }

  @ParameterizedTest(name = "corps « {0} »")
  @ValueSource(strings = {"", "pas du json", "[]", "\"x\"", "42"})
  @DisplayName("SC-PROD-108 corps qui n'est pas un objet JSON : 400 JSON invalide.")
  void invalidJson(String body) throws Exception {
    assertError(postJson(PATH, body), 400, "JSON invalide.");
  }

  @Test
  @DisplayName("SC-PROD-108 corps de plus de 64 Kio : 413, rien ne change")
  void tooLarge() throws Exception {
    String hash = storedHash(EMAIL);
    MvcResult r = reset(link() + "a".repeat(70_000), NEW);
    assertThat(r.getResponse().getStatus()).isEqualTo(413);
    assertThat(storedHash(EMAIL)).isEqualTo(hash);
  }

  @Test
  @DisplayName("SC-PROD-108 deux demandes simultanées avec le même lien : un 204, un 400")
  void concurrent() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 5; round++) {
        String token = link();
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
          String password = "simultane-" + round + "-" + i;
          results.add(
              pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return reset(token, password).getResponse().getStatus();
              }));
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : results) {
          statuses.add(f.get(60, TimeUnit.SECONDS));
        }
        assertThat(statuses).as("tour %d", round).containsExactlyInAnyOrder(204, 400);
      }
    } finally {
      pool.shutdownNow();
    }
  }
}
