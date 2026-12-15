package com.taskora.board.compat;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * TK-1 (docs/ci/requests/backend.md) : enveloppe HTTP des erreurs, comparée à Symfony requête pour
 * requête : statut, corps octet pour octet, {@code Cache-Control} exact, {@code Content-Type}
 * (règle DV-14 : seuls les espaces autour de « ; » sont ignorés, casse exacte), {@code
 * WWW-Authenticate} et {@code Allow}. Complète BoardMirrorCompatibilityTest, qui ne compare que le
 * statut et le JSON décodé.
 *
 * <p>Les 401 sont comparés sans réserve. Les 405, 404 et 400 JSON présentent des écarts constatés
 * dont la décision (corriger ou consigner une divergence) est en attente : ils sont listés dans
 * {@link #PENDING_DECISION}, ne sont pas assertés et sont écrits dans la sortie du test. Statut et
 * {@code Content-Type} de ces cas restent assertés. Décidé : retirer l'entrée (écart corrigé) ou la
 * déplacer vers INTENTIONAL_DIVERGENCES de BoardMirrorCompatibilityTest (divergence consignée).
 */
@Tag("compat")
class ErrorEnvelopeMirrorCompatibilityTest {

  /** Dimension comparée d'une réponse. */
  enum Dimension {
    BODY,
    CACHE_CONTROL,
    ALLOW
  }

  /** Écarts constatés, décision en attente (TK-1) : cas → dimensions non assertées. */
  static final Map<String, Set<Dimension>> PENDING_DECISION =
      Map.of(
          "405 PUT /api/boards",
              EnumSet.of(Dimension.BODY, Dimension.CACHE_CONTROL, Dimension.ALLOW),
          "404 route inconnue", EnumSet.of(Dimension.BODY, Dimension.CACHE_CONTROL),
          "404 tableau inexistant", EnumSet.of(Dimension.CACHE_CONTROL),
          "400 message non ASCII", EnumSet.of(Dimension.BODY, Dimension.CACHE_CONTROL));

  /** Un cas : même requête envoyée des deux côtés. */
  record Case(String id, String method, String path, String body, String token) {}

  private static String expiredToken;

  @BeforeAll
  static void bothMustBeUp() {
    CompatStack.requireBothUp();
    // « Expired JWT Token » l'emporte sur la signature (précédence Lexik, SC-BOARD-020) : une clé
    // jetable suffit, la clé privée de la stack n'est jamais lue.
    expiredToken = forgeExpired("compat-expire@exemple.test");
  }

  static Stream<Arguments> cases() {
    Account alice = CompatStack.register("Alice Enveloppe");
    Account bob = CompatStack.register("Bob Enveloppe");
    Response created =
        CompatStack.send(
            CompatStack.SYMFONY, alice, "POST", "/api/boards", "{\"title\":\"Enveloppe\"}");
    assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    int board = CompatStack.json(created).get("id").asInt();
    Response added =
        CompatStack.send(
            CompatStack.SYMFONY,
            alice,
            "POST",
            "/api/boards/" + board + "/members",
            "{\"email\":\"" + bob.email() + "\"}");
    assertThat(added.statusCode()).as(added.asString()).isEqualTo(201);
    List<Case> cases =
        List.of(
            new Case("401 sans jeton", "GET", "/api/boards", null, null),
            new Case("401 jeton invalide", "GET", "/api/boards", null, "pas.un.jeton"),
            new Case("401 jeton expiré", "GET", "/api/boards", null, expiredToken),
            new Case("405 PUT /api/boards", "PUT", "/api/boards", "{}", alice.token()),
            new Case("404 route inconnue", "GET", "/api/inconnue-miroir", null, alice.token()),
            new Case(
                "404 tableau inexistant", "GET", "/api/boards/2147483646", null, alice.token()),
            new Case(
                "400 message non ASCII",
                "PATCH",
                "/api/boards/" + board + "/members/" + bob.id(),
                "{\"role\":\"owner\"}",
                alice.token()));
    return cases.stream().map(c -> Arguments.of(c.id(), c));
  }

  /** Réponse réduite à ce que TK-1 compare. */
  record Wire(
      int status,
      String contentType,
      String cacheControl,
      String authenticate,
      String allow,
      byte[] body) {
    static Wire of(Response r) {
      return new Wire(
          r.statusCode(),
          r.getHeader("Content-Type"),
          r.getHeader("Cache-Control"),
          r.getHeader("WWW-Authenticate"),
          r.getHeader("Allow"),
          r.asByteArray());
    }
  }

  private static Response play(String base, Case c) {
    var spec = given().baseUri(base).urlEncodingEnabled(false);
    if (c.token() != null) {
      spec = spec.header("Authorization", "Bearer " + c.token());
    }
    if (c.body() != null) {
      spec = spec.contentType("application/json").body(c.body());
    }
    return spec.request(c.method(), c.path());
  }

  /** DV-14 : seuls les espaces autour de « ; » sont ignorés. */
  static String withoutParameterSpaces(String contentType) {
    return contentType == null ? null : contentType.replaceAll("[ \t]*;[ \t]*", ";");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("TK-1 — enveloppe des erreurs identique à Symfony")
  void sameEnvelopeAsSymfony(String id, Case c) {
    Wire sf = Wire.of(play(CompatStack.SYMFONY, c));
    Wire java = Wire.of(play(CompatStack.BOARD, c));
    Set<Dimension> pending = PENDING_DECISION.getOrDefault(id, Set.of());

    assertThat(java.status()).as("%s : statut", id).isEqualTo(sf.status());
    assertThat(withoutParameterSpaces(java.contentType()))
        .as("%s : Content-Type", id)
        .isEqualTo(withoutParameterSpaces(sf.contentType()));
    assertThat(java.authenticate()).as("%s : WWW-Authenticate", id).isEqualTo(sf.authenticate());
    check(id, pending, Dimension.CACHE_CONTROL, java.cacheControl(), sf.cacheControl());
    check(id, pending, Dimension.ALLOW, java.allow(), sf.allow());
    if (!Arrays.equals(java.body(), sf.body())) {
      String javaBody = new String(java.body(), StandardCharsets.UTF_8);
      String sfBody = new String(sf.body(), StandardCharsets.UTF_8);
      check(id, pending, Dimension.BODY, javaBody, sfBody);
    }
  }

  private static void check(
      String id, Set<Dimension> pending, Dimension dimension, String java, String symfony) {
    if (java == null ? symfony == null : java.equals(symfony)) {
      return;
    }
    if (pending.contains(dimension)) {
      System.out.printf(
          "[TK-1 écart en attente de décision] %s %s : board=%s, Symfony=%s%n",
          id, dimension, java, symfony);
      return;
    }
    assertThat(java).as("%s : %s", id, dimension).isEqualTo(symfony);
  }

  /** Jeton au format Lexik, expiré depuis 10 s, signé par une clé jetable. */
  static String forgeExpired(String username) {
    try {
      KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
      gen.initialize(2048);
      KeyPair pair = gen.generateKeyPair();
      long now = Instant.now().getEpochSecond();
      Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
      String header =
          b64.encodeToString(
              "{\"typ\":\"JWT\",\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8));
      String claims =
          b64.encodeToString(
              ("{\"iat\":"
                      + (now - 604_810)
                      + ",\"exp\":"
                      + (now - 10)
                      + ",\"roles\":[\"ROLE_USER\"],\"username\":\""
                      + username
                      + "\"}")
                  .getBytes(StandardCharsets.UTF_8));
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(pair.getPrivate());
      signature.update((header + "." + claims).getBytes(StandardCharsets.US_ASCII));
      return header + "." + claims + "." + b64.encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
