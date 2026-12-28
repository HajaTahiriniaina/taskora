package com.taskora.identity.adapter.out.legacy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.MariaDbContainerSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * A9, révision du 27/12/2026 : l'inscription n'écrase jamais une ligne de taskora.user. Un compte
 * créé par Symfony pendant un retour arrière occupe le prochain identifiant d'identity.
 */
class LegacyIdTakenRegistrationIT extends ApiTestBase {
  private static final String UNAVAILABLE =
      "Inscription momentanément impossible, réessayez dans quelques instants.";
  private static final String SYMFONY_HASH = "$2y$04$abcdefghijklmnopqrstuv";
  static final WireMockServer SYMFONY = new WireMockServer(wireMockConfig().dynamicPort());

  static {
    SYMFONY.start();
  }

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

  @DynamicPropertySource
  static void symfony(DynamicPropertyRegistry r) {
    r.add("identity.symfony.internal-url", SYMFONY::baseUrl);
  }

  @AfterAll
  static void stop() {
    SYMFONY.stop();
  }

  @BeforeEach
  void listen() {
    SYMFONY.resetAll();
    SYMFONY.stubFor(
        post(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"claimed\":0,\"boardIds\":[]}")));
    logs.start();
    root().addAppender(logs);
  }

  @AfterEach
  void unlisten() {
    root().detachAppender(logs);
    logs.stop();
  }

  private static Logger root() {
    return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
  }

  private static void symfonyAccount(int id, String email) {
    MariaDbContainerSupport.rootExecute(
        List.of(
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at) "
                + "VALUES ("
                + id
                + ", '"
                + email
                + "', 'Créé par Symfony', '"
                + SYMFONY_HASH
                + "', '#6366f1', '[\"ROLE_SYMFONY\"]', '2026-01-01 00:00:00')"));
  }

  private static Map<String, Object> legacyById(int id) {
    return query("SELECT * FROM taskora.`user` WHERE id = ?", id).getFirst();
  }

  /** Inscrit un premier compte et renvoie son identifiant : le suivant sera cet id + 1. */
  private int witnessAccount() throws Exception {
    MvcResult r = register("Témoin", "temoin@exemple.fr", "motdepasse");
    assertThat(r.getResponse().getStatus()).isEqualTo(201);
    SYMFONY.resetRequests();
    logs.list.clear();
    return json(r).get("user").get("id").asInt();
  }

  private void assertRefusedAndNothingWritten(String email, int takenId) throws Exception {
    final Map<String, Object> before = legacyById(takenId);
    final long accounts = count("SELECT COUNT(*) FROM identity.user_account");
    final long legacyRows = count("SELECT COUNT(*) FROM taskora.`user`");
    final long messages = count("SELECT COUNT(*) FROM identity.outbox_message");

    MvcResult r = register("Camille", email, "motdepasse-secret");

    assertError(r, 503, UNAVAILABLE);
    assertThat(legacyById(takenId)).as("ligne Symfony inchangée").isEqualTo(before);
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isEqualTo(accounts);
    assertThat(count("SELECT COUNT(*) FROM taskora.`user`")).isEqualTo(legacyRows);
    assertThat(count("SELECT COUNT(*) FROM identity.outbox_message")).isEqualTo(messages);
    assertThat(SYMFONY.findAll(anyRequestedFor(anyUrl()))).as("aucune livraison").isEmpty();
    assertErrorLogged(takenId, email);
  }

  private void assertErrorLogged(int id, String email) {
    assertThat(logs.list)
        .filteredOn(e -> e.getLevel() == Level.ERROR)
        .extracting(ILoggingEvent::getFormattedMessage)
        .as("un ERROR cite l'identifiant")
        .anyMatch(m -> m.matches("(?s).*\\b" + id + "\\b.*"));
    assertThat(logs.list)
        .extracting(e ->
            e.getFormattedMessage()
                + (e.getThrowableProxy() == null
                    ? ""
                    : ThrowableProxyUtil.asString(e.getThrowableProxy())))
        .as("ni e-mail ni hash dans les journaux")
        .noneMatch(m -> m.toLowerCase(java.util.Locale.ROOT).contains(email) || m.contains("$2y$"));
  }

  @Test
  @DisplayName(
      "SC-IDENT-001 A9 — id déjà pris dans taskora.user : 503, ligne Symfony intacte, rien d'écrit, puis 201 avec l'id suivant")
  void idTakenByAnotherAccount() throws Exception {
    int taken = witnessAccount() + 1;
    symfonyAccount(taken, "retour@exemple.test");

    assertRefusedAndNothingWritten("camille@exemple.fr", taken);

    Map<String, Object> before = legacyById(taken);
    MvcResult retry = register("Camille", "camille@exemple.fr", "motdepasse-secret");
    assertThat(retry.getResponse().getStatus()).as(body(retry)).isEqualTo(201);
    assertThat(json(retry).get("user").get("id").asInt()).isEqualTo(taken + 1);
    assertThat(legacyById(taken + 1).get("email")).isEqualTo("camille@exemple.fr");
    assertThat(legacyById(taken)).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-IDENT-001 A9 — id pris ET même e-mail sur cette ligne : 503, rien d'écrasé ni d'écrit")
  void idTakenBySameEmail() throws Exception {
    int taken = witnessAccount() + 1;
    symfonyAccount(taken, "camille@exemple.fr");

    assertRefusedAndNothingWritten("camille@exemple.fr", taken);
  }

  @Test
  @DisplayName(
      "SC-IDENT-002 A9 — e-mail contenant PRIMARY, pris sous un autre id : 409 (la cause se lit en base)")
  void emailContainingPrimary() throws Exception {
    witnessAccount();
    symfonyAccount(900_000, "primary@exemple.fr");
    Map<String, Object> before = legacyById(900_000);

    assertError(
        register("Camille", "PRIMARY@exemple.fr", "motdepasse"),
        409,
        "Un compte existe déjà avec cette adresse e-mail.");

    assertThat(legacyById(900_000)).isEqualTo(before);
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isEqualTo(1);
    assertThat(SYMFONY.findAll(anyRequestedFor(anyUrl()))).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-IDENT-015 A9 — profil : ligne taskora.user absente, PATCH /api/me la réinsère avec le même id")
  void profileUpdateReinsertsMissingRow() throws Exception {
    String token = registeredToken("Camille", "camille@exemple.fr", "motdepasse");
    Map<String, Object> before =
        query("SELECT * FROM taskora.`user` WHERE email = 'camille@exemple.fr'").getFirst();
    MariaDbContainerSupport.rootExecute(
        List.of("DELETE FROM taskora.`user` WHERE email = 'camille@exemple.fr'"));

    assertThat(patchMe(token, "{\"name\":\"Camille M.\"}").getResponse().getStatus())
        .isEqualTo(200);

    Map<String, Object> after = legacyById(((Number) before.get("id")).intValue());
    assertThat(after.get("name")).isEqualTo("Camille M.");
    assertThat(after.get("email")).isEqualTo(before.get("email"));
    assertThat(after.get("password")).isEqualTo(before.get("password"));
    assertThat(after.get("created_at")).isEqualTo(before.get("created_at"));
  }
}
