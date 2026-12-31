package com.taskora.identity.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.Json;
import com.taskora.identity.support.LinkTokenForge;
import com.taskora.identity.support.OpenApiValidation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** SC-PROD-101, 102, 103 : inscription en mode invitation. */
@ExtendWith(OutputCaptureExtension.class)
class RegistrationInviteApiIT extends ApiTestBase {
  private static final String CLAIM_PATH = "/internal/invitations/claim";
  private static final String REQUIRED =
      "L'inscription se fait sur invitation. Demandez un nouveau lien à la personne qui vous a"
          + " invité.";
  private static final String EMAIL = "camille@exemple.test";
  static final WireMockServer BOARD = new WireMockServer(wireMockConfig().dynamicPort());

  static {
    BOARD.start();
  }

  @DynamicPropertySource
  static void invitationMode(DynamicPropertyRegistry r) {
    r.add("TASKORA_REGISTRATION", () -> "invitation");
    r.add("SIGNUP_INVITE_SECRET", () -> LinkTokenForge.SECRET);
    r.add("INVITATION_CLAIM_URL", BOARD::baseUrl);
  }

  @AfterAll
  static void stop() {
    BOARD.stop();
  }

  @BeforeEach
  void boardAnswers() {
    BOARD.resetAll();
    BOARD.stubFor(
        post(urlEqualTo(CLAIM_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"claimed\":1,\"boardIds\":[101]}")));
  }

  private static long soon() {
    return CLOCK.instant().getEpochSecond() + 3600;
  }

  private static String invite(String email) {
    return LinkTokenForge.signup(LinkTokenForge.SECRET, email, soon());
  }

  private static String body(String name, String email, String password, String rawInviteToken) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("name", name);
    fields.put("email", email);
    fields.put("password", password);
    String json = Json.write(fields);
    return rawInviteToken == null
        ? json
        : json.substring(0, json.length() - 1) + ",\"inviteToken\":" + rawInviteToken + "}";
  }

  private MvcResult registerWith(String email, String token) throws Exception {
    return postJson("/api/auth/register", body("Camille", email, "motdepasse", Json.write(token)));
  }

  private static void assertNothingCreated() {
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isZero();
    assertThat(count("SELECT COUNT(*) FROM taskora.`user`")).isZero();
    assertThat(count("SELECT COUNT(*) FROM identity.outbox_message")).isZero();
  }

  static Stream<Arguments> refusedTokens() {
    return Stream.of(
            "absent",
            "null",
            "nombre",
            "booléen",
            "tableau",
            "objet",
            "vide",
            "illisible",
            "falsifié",
            "autre secret",
            "expiré",
            "d'un autre usage",
            "pour un autre e-mail")
        .map(Arguments::of);
  }

  private static String rawToken(String kind) {
    return switch (kind) {
      case "absent" -> null;
      case "null", "nombre", "booléen", "tableau", "objet" -> nonStringJson(kind);
      case "vide" -> "\"\"";
      case "illisible" -> "\"pas-un-jeton\"";
      case "falsifié" -> {
        String good = invite(EMAIL);
        String other = invite("autre@exemple.test");
        yield Json.write(
            good.substring(0, good.indexOf('.')) + other.substring(other.indexOf('.')));
      }
      case "autre secret" ->
          Json.write(LinkTokenForge.signup("un-autre-secret-de-test-0123456789ab", EMAIL, soon()));
      case "expiré" ->
          Json.write(
              LinkTokenForge.signup(
                  LinkTokenForge.SECRET, EMAIL, CLOCK.instant().getEpochSecond()));
      case "d'un autre usage" ->
          Json.write(
              LinkTokenForge.reset(LinkTokenForge.SECRET, "$2y$04$hachageFactice", EMAIL, soon()));
      case "pour un autre e-mail" -> Json.write(invite("autre@exemple.test"));
      default -> throw new IllegalArgumentException(kind);
    };
  }

  @ParameterizedTest(name = "jeton {0}")
  @MethodSource("refusedTokens")
  @DisplayName("SC-PROD-101 sans jeton valable : 403, même corps, aucun compte")
  void refused(String kind, CapturedOutput output) throws Exception {
    String token = rawToken(kind);
    MvcResult r = postJson("/api/auth/register", body("Camille", EMAIL, "motdepasse", token));
    assertError(r, 403, REQUIRED);
    assertNothingCreated();
    assertThat(output.getAll()).doesNotContain(LinkTokenForge.SECRET).doesNotContain("eyJ2Ijox");
  }

  @Test
  @DisplayName("SC-PROD-101 jeton encore valable une seconde avant l'expiration")
  void lastSecond() throws Exception {
    String token =
        LinkTokenForge.signup(LinkTokenForge.SECRET, EMAIL, CLOCK.instant().getEpochSecond() + 1);
    assertThat(registerWith(EMAIL, token).getResponse().getStatus()).isEqualTo(201);
  }

  @Test
  @DisplayName("SC-PROD-101 un nom, un e-mail ou un mot de passe invalide garde son 400 sans jeton")
  void formErrorsFirst() throws Exception {
    assertError(
        postJson("/api/auth/register", body(" ", EMAIL, "motdepasse", null)),
        400,
        "Le champ \"name\" est obligatoire.");
    assertError(
        postJson("/api/auth/register", body("Camille", "pas-un-email", "motdepasse", null)),
        400,
        "Adresse e-mail invalide.");
    assertError(
        postJson("/api/auth/register", body("Camille", EMAIL, "court", null)),
        400,
        "Le mot de passe doit contenir au moins 8 caractères.");
    assertError(
        postJson("/api/auth/register", body("Camille", EMAIL, "a".repeat(4097), null)),
        400,
        "Le mot de passe ne doit pas dépasser 4096 octets.");
    assertError(postJson("/api/auth/register", "{\"name\":42}"), 400, typeError("name"));
    assertNothingCreated();
  }

  @Test
  @DisplayName(
      "SC-PROD-102 jeton valable, e-mail en autre casse avec espaces : 201, claims livrés ; puis 409")
  void invitedThenConflict() throws Exception {
    String token = invite(EMAIL);
    MvcResult created = registerWith("  Camille@EXEMPLE.Test ", token);
    assertThat(created.getResponse().getStatus()).isEqualTo(201);
    OpenApiValidation.assertResponseConforms(created);
    assertThat(json(created).get("user").get("email").asString()).isEqualTo(EMAIL);

    List<LoggedRequest> calls = BOARD.findAll(postRequestedFor(urlEqualTo(CLAIM_PATH)));
    assertThat(calls).hasSize(1);
    JsonNode claim = JSON.readTree(calls.getFirst().getBodyAsString());
    assertThat(claim.get("email").asString()).isEqualTo(EMAIL);
    assertThat(claim.get("userId").asInt()).isEqualTo(json(created).get("user").get("id").asInt());
    List<Map<String, Object>> claims =
        query(
            "SELECT status FROM identity.outbox_message WHERE destination = 'symfony-invitations'"
                + " ORDER BY id");
    assertThat(claims).extracting(c -> c.get("status")).containsExactly("DELIVERED", "PENDING");

    assertError(
        registerWith(EMAIL, token), 409, "Un compte existe déjà avec cette adresse e-mail.");
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-PROD-103 sans jeton, e-mail inscrit et e-mail inconnu : statut, corps, en-têtes identiques")
  void noEnumeration() throws Exception {
    assertThat(registerWith(EMAIL, invite(EMAIL)).getResponse().getStatus()).isEqualTo(201);
    for (String token : new String[] {null, "\"pas-un-jeton\""}) {
      MvcResult known = postJson("/api/auth/register", body("Camille", EMAIL, "motdepasse", token));
      MvcResult unknown =
          postJson(
              "/api/auth/register", body("Camille", "personne@exemple.test", "motdepasse", token));
      assertError(known, 403, REQUIRED);
      assertThat(unknown.getResponse().getStatus()).isEqualTo(known.getResponse().getStatus());
      assertThat(ApiTestBase.body(unknown)).isEqualTo(ApiTestBase.body(known));
      assertThat(headers(unknown)).isEqualTo(headers(known));
    }
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isEqualTo(1);
  }

  private static Map<String, List<String>> headers(MvcResult r) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (String name : new ArrayList<>(r.getResponse().getHeaderNames())) {
      out.put(name, r.getResponse().getHeaders(name));
    }
    return out;
  }

  @Test
  @DisplayName("SC-PROD-101 GET /api/auth/config annonce le mode invitation, sans authentification")
  void config() throws Exception {
    MvcResult r = mvc.perform(get("/api/auth/config")).andReturn();
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    assertThat(json(r)).isEqualTo(JSON.readTree("{\"registration\":\"invitation\"}"));
    OpenApiValidation.assertResponseConforms(r);
  }
}
