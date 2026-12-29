package com.taskora.identity.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.taskora.identity.IdentityServiceApplication;
import com.taskora.identity.application.port.in.ImportLegacyUsersUseCase;
import com.taskora.identity.support.MariaDbContainerSupport;
import com.taskora.identity.support.MutableClock;
import com.taskora.identity.support.TestClockConfig;
import com.taskora.identity.support.TestKeys;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-RETRAIT-015 — comptes, empreintes et jeton <b>écrits par Symfony</b> (figés dans
 * contract-golden/symfony-identity.json), relus par identity-service seul. La clé publique est
 * celle de la pile d'enregistrement ; sa clé privée n'existe plus.
 */
@SpringBootTest(
    classes = IdentityServiceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
@TestPropertySource(
    properties = {
      "identity.password.bcrypt-cost=4",
      "identity.symfony.internal-url=http://127.0.0.1:9"
    })
class SymfonyDataContractIT {
  private static final MutableClock CLOCK = TestClockConfig.CLOCK;
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final JsonNode GOLDEN = golden();

  @Autowired ImportLegacyUsersUseCase importer;
  @Autowired MockMvc mvc;

  @AfterAll
  static void closeRootPool() {
    MariaDbContainerSupport.closeRootPool();
  }

  private MvcResult login(String email, String password) throws Exception {
    return mvc.perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsBytes(Map.of("email", email, "password", password))))
        .andReturn();
  }

  private MvcResult me(String token) throws Exception {
    return mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andReturn();
  }

  private static JsonNode json(MvcResult result) {
    return JSON.readTree(result.getResponse().getContentAsByteArray());
  }

  private static JsonNode golden() {
    try (InputStream in =
        SymfonyDataContractIT.class.getResourceAsStream("/contract-golden/symfony-identity.json")) {
      assertThat(in).as("contract-golden/symfony-identity.json enregistré").isNotNull();
      return JSON.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void symfonyPublicKey(DynamicPropertyRegistry registry) throws IOException {
    Path pem = Files.createTempFile("symfony-public-", ".pem");
    pem.toFile().deleteOnExit();
    Files.writeString(pem, GOLDEN.get("publicKey").asString());
    TestKeys keys = TestKeys.shared();
    MariaDbContainerSupport.register(registry);
    registry.add("identity.jwt.private-key-path", () -> keys.privatePem().toString());
    registry.add("identity.jwt.public-key-path", pem::toString);
    registry.add("identity.jwt.passphrase", keys::passphrase);
    registry.add("identity.jwt.ttl", () -> "604800");
    registry.add("identity.outbox.relay.enabled", () -> "false");
    registry.add("identity.symfony.internal-secret", () -> "test-internal-secret-0123456789abcdef");
  }

  @BeforeEach
  void importSymfonyRows() throws Exception {
    MariaDbContainerSupport.reset();
    try (Connection c = MariaDbContainerSupport.rootConnection();
        PreparedStatement p =
            c.prepareStatement(
                "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles,"
                    + " created_at) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
      for (JsonNode u : GOLDEN.get("users")) {
        JsonNode row = u.get("row");
        p.setInt(1, row.get("id").asInt());
        int i = 2;
        for (String column :
            List.of("email", "name", "password", "avatar_color", "roles", "created_at")) {
          p.setString(i++, row.get(column).asString());
        }
        p.executeUpdate();
      }
    }
    importer.importAll();
  }

  private static String token(JsonNode user) {
    List<String> segments = new ArrayList<>();
    user.get("token").forEach(s -> segments.add(s.asString()));
    return segments.stream().collect(Collectors.joining("."));
  }

  private static long claim(JsonNode user, String name) {
    return JSON.readTree(Base64.getUrlDecoder().decode(user.get("token").get(1).asString()))
        .get(name)
        .asLong();
  }

  /** Toutes les différences sont signalées, pas seulement la première. */
  private static void assertReply(String label, MvcResult actual, JsonNode expected) {
    var all = new SoftAssertions();
    all.assertThat(actual.getResponse().getStatus())
        .as("%s : statut", label)
        .isEqualTo(expected.get("status").asInt());
    expected
        .get("headers")
        .properties()
        .forEach(h ->
            all.assertThat(actual.getResponse().getHeader(h.getKey()))
                .as("%s : %s", label, h.getKey())
                .isEqualTo(h.getValue().asString()));
    all.assertThat(json(actual)).as("%s : corps", label).isEqualTo(expected.get("body"));
    all.assertAll();
  }

  @Test
  @DisplayName(
      "SC-IDENT-023 — empreintes écrites par Symfony (ASCII, Unicode, 100 octets) : connexion 200"
          + " sur identity, même profil ; mauvais mot de passe : même réponse que Symfony")
  void passwordsHashedBySymfonyLogIn() throws Exception {
    assertThat(GOLDEN.get("users")).hasSize(3);
    for (JsonNode u : GOLDEN.get("users")) {
      String email = u.get("row").get("email").asString();
      MvcResult r = login(email, u.get("plainPassword").asString());
      assertThat(r.getResponse().getStatus()).as(email).isEqualTo(200);
      assertThat(json(r).get("user")).as(email).isEqualTo(u.get("loginUser"));
    }
    String first = GOLDEN.get("users").get(0).get("row").get("email").asString();
    assertReply("mauvais mot de passe", login(first, "faux-mot-2"), GOLDEN.get("wrongPassword"));
  }

  @Test
  @DisplayName(
      "SC-IDENT-010 — jeton émis par Symfony : GET /api/me sur identity rend la réponse de Symfony,"
          + " puis 401 à l'expiration")
  void symfonyTokenIsAccepted() throws Exception {
    for (JsonNode u : GOLDEN.get("users")) {
      CLOCK.set(Instant.ofEpochSecond(claim(u, "iat") + 60));
      assertReply("GET /api/me", me(token(u)), u.get("me"));
      CLOCK.set(Instant.ofEpochSecond(claim(u, "exp")));
      assertThat(me(token(u)).getResponse().getStatus()).as("expiré").isEqualTo(401);
    }
  }
}
