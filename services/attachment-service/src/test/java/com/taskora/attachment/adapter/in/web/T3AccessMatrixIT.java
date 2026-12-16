package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Converter;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3WebTestBase;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

/**
 * SC-ATTACH-053 (ordre des contrôles, matrice d'accès) et SC-ATTACH-017 (volet T3) : méthode (405)
 * → jeton (401) → identifiant (DV-12) → accès (404, corbeille). Aucun appel au stockage ni à
 * Gotenberg, aucune écriture sur un refus.
 */
@Import(T3Converter.class)
class T3AccessMatrixIT extends T3WebTestBase {
  private static final byte[] BYTES = T3Data.corpus("document.docx");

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

  private Doc fresh(int card) {
    return T3Data.doc(storage().store(), card, "d.docx", "d.docx", null, BYTES);
  }

  private static void assertNoEffect(Doc doc) {
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(T3Data.previewKey(doc.id())).isNull();
  }

  /**
   * Méthodes que le contrat ne sert pas sur ce chemin ({@code HEAD} est servie avec {@code GET}).
   */
  @SuppressWarnings("unchecked")
  static Stream<String> unservedMethods() throws IOException {
    Path contract = Path.of("..", "..", "docs", "contracts", "openapi", "attachment-service.yaml");
    try (Reader r = Files.newBufferedReader(contract)) {
      Map<String, Object> doc = new Yaml().load(r);
      Map<String, Object> item =
          (Map<String, Object>)
              ((Map<String, Object>) doc.get("paths")).get("/api/attachments/{id}/preview");
      assertThat(item).containsKey("get");
      return Stream.of("POST", "PUT", "PATCH", "DELETE", "OPTIONS")
          .filter(m -> !item.containsKey(m.toLowerCase(Locale.ROOT)));
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unservedMethods")
  @DisplayName(
      "SC-ATTACH-053 méthode non servie : 405 avant l'authentification et avant l'identifiant, corps exact, sans Allow")
  void methodBeforeEverything(String method) {
    Doc doc = fresh(T2Data.CARD);
    for (Object id : List.of(doc.id(), "abc", 999999)) {
      for (String auth :
          new String[] {
            null,
            "Authorization: Bearer " + T2Data.token(T2Data.ALICE),
            "Authorization: Bearer " + Jwt.expired(T1Data.email(T2Data.ALICE))
          }) {
        String path = T3Data.path(id);
        RawHttp.Response r =
            auth == null
                ? RawHttp.send(port, method, path, "Content-Length: 0")
                : RawHttp.send(port, method, path, "Content-Length: 0", auth);
        assertThat(r.status()).as("%s %s", method, path).isEqualTo(405);
        assertThat(r.header("Allow")).isNull();
        assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
        assertThat(r.header("Content-Type")).isEqualTo("application/json");
        assertThat(r.text())
            .isEqualTo(
                "{\"error\":\"No route found for \\u0022"
                    + method
                    + " http:\\/\\/"
                    + RawHttp.HOST
                    + path.replace("/", "\\/")
                    + "\\u0022: Method Not Allowed (Allow: GET)\"}");
      }
    }
    assertNoEffect(doc);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"GET", "HEAD"})
  @DisplayName(
      "SC-ATTACH-053 jeton avant identifiant et accès : absent, expiré, falsifié, autre clé, alg none -> 401 Lexik")
  void tokenBeforeIdentifier(String method) {
    Doc doc = fresh(T2Data.CARD);
    String email = T1Data.email(T2Data.ALICE);
    String[][] bad = {
      {null, "JWT Token not found"},
      {Jwt.expired(email), "Expired JWT Token"},
      {Jwt.tampered(email), "Invalid JWT Token"},
      {Jwt.signedByOtherKey(email), "Invalid JWT Token"},
      {Jwt.algNone(email), "Invalid JWT Token"}
    };
    T1Instrumentation.reset();
    for (Object id : List.of(doc.id(), "abc", 999999)) {
      for (String[] b : bad) {
        Resp r = T2Http.body(port, method, T3Data.path(id), b[0], null, new byte[0]);
        assertThat(r.status()).as("%s %s %s", method, id, b[1]).isEqualTo(401);
        assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
        if ("GET".equals(method)) {
          assertThat(r.text()).isEqualTo("{\"code\":401,\"message\":\"" + b[1] + "\"}");
        } else {
          assertThat(r.body()).isEmpty();
        }
      }
    }
    assertNoEffect(doc);
  }

  @ParameterizedTest(name = "identifiant {0}")
  @ValueSource(strings = {"abc", "1abc", "0", "-1", "01", "99999999999", "2147483648"})
  @DisplayName(
      "SC-ATTACH-053 identifiant hors DV-12 : 404 « Ressource introuvable. » en GET et HEAD, aucune requête SQL sur les pièces jointes")
  void identifierOutsideRule(String id) {
    for (String method : List.of("GET", "HEAD")) {
      T1Instrumentation.reset();
      Resp r = call(method, T2Data.ALICE, id);
      assertThat(r.status()).isEqualTo(404);
      assertThat(r.header("Content-Type")).isEqualTo("application/json");
      assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
      assertThat(r.text()).isEqualTo("GET".equals(method) ? T3Data.NOT_FOUND : "");
      assertThat(T1Instrumentation.statements())
          .noneMatch(s -> {
            String q = s.toLowerCase(Locale.ROOT);
            return q.contains("attachment") || q.contains("card");
          });
      assertThat(T1Instrumentation.storageCalls()).isEmpty();
      assertThat(T3Converter.calls()).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-053 owner, admin et member : 200 sur une carte normale et sur une carte archivée")
  void membersOnNormalAndArchivedCards() {
    for (int user : new int[] {T2Data.ALICE, T2Data.BOB, T2Data.CARLA}) {
      for (int card : new int[] {T2Data.CARD, T2Data.CARD_ARCHIVED}) {
        Doc doc = fresh(card);
        assertConverted(preview(user, doc.id()), doc);
      }
    }
  }

  @Test
  @DisplayName("SC-ATTACH-053 jeton émis par identity : accès comme avec un jeton Symfony")
  void identityToken() {
    Doc doc = fresh(T2Data.CARD);
    Resp r =
        T2Http.body(
            port,
            "GET",
            doc.preview(),
            Jwt.identity(T1Data.email(T2Data.ALICE), T2Data.ALICE),
            null,
            new byte[0]);
    assertConverted(r, doc);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-053 corbeille (carte, liste, tableau) : message de corbeille pour un membre, « Ressource introuvable. » pour un non-membre, aucun effet")
  void trashAfterMembership() {
    for (int card :
        new int[] {T2Data.CARD_TRASHED, T2Data.CARD_LIST_TRASHED, T2Data.CARD_BOARD_TRASHED}) {
      Doc doc = fresh(card);
      T1Instrumentation.reset();
      assertJsonError(preview(T2Data.ALICE, doc.id()), 404, T3Data.TRASH);
      Resp head = call("HEAD", T2Data.ALICE, doc.id());
      assertThat(head.status()).isEqualTo(404);
      assertThat(head.body()).isEmpty();
      assertJsonError(preview(T2Data.EVE, doc.id()), 404, T3Data.NOT_FOUND);
      assertNoEffect(doc);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-053 corbeille avec preview_key connue : l'accès précède la réponse connue")
  void trashBeforeKnownKey() {
    String known = T1Data.key("apercu.pdf");
    Doc doc = T3Data.row(T2Data.CARD_TRASHED, "c.docx", T1Data.key("c.docx"), known);
    assertJsonError(preview(T2Data.ALICE, doc.id()), 404, T3Data.TRASH);
  }

  @Test
  @DisplayName("SC-ATTACH-053 type non pris en charge sur une pièce d'autrui : 404 avant le 422")
  void accessBeforeUnsupportedType() {
    Doc doc = T3Data.doc(storage().store(), T2Data.CARD, "a.zip", "a.zip", null, BYTES);
    assertJsonError(preview(T2Data.ALICE, doc.id()), 422, T3Data.UNSUPPORTED);
    T1Instrumentation.reset();
    assertJsonError(preview(T2Data.EVE, doc.id()), 404, T3Data.NOT_FOUND);
    assertNoEffect(doc);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-053 HEAD = GET sans corps, conversion comprise : même statut, mêmes en-têtes")
  void headConverts() {
    Doc doc = fresh(T2Data.CARD);
    Resp head = call("HEAD", T2Data.ALICE, doc.id());
    assertThat(head.status()).isEqualTo(200);
    assertThat(head.body()).isEmpty();
    assertThat(T3Converter.calls()).hasSize(1);
    assertThat(T3Data.previewKey(doc.id())).matches(T3Data.KEY_REGEX);
    Resp get = preview(T2Data.ALICE, doc.id());
    assertConverted(get, doc);
    assertThat(head.header("Content-Type")).isEqualTo(get.header("Content-Type"));
    assertThat(head.header("Cache-Control")).isEqualTo(get.header("Cache-Control"));
    assertThat(T3Converter.calls()).hasSize(1);
  }

  @Test
  @DisplayName("SC-ATTACH-053 HEAD d'un type non pris en charge : 422 sans corps")
  void headUnsupported() {
    Doc doc = T3Data.doc(storage().store(), T2Data.CARD, "a.pdf", "a.pdf", null, BYTES);
    Resp head = call("HEAD", T2Data.ALICE, doc.id());
    assertThat(head.status()).isEqualTo(422);
    assertThat(head.body()).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"GET", "HEAD"})
  @DisplayName(
      "SC-ATTACH-017 non-membre et identifiant inexistant : même statut, corps, en-têtes et nombre de requêtes SQL, aucun appel")
  void nonMemberEqualsNonexistent(String method) {
    Doc doc = fresh(T2Data.CARD);
    T1Instrumentation.reset();
    Resp foreign = call(method, T2Data.EVE, doc.id());
    int foreignSql = T1Instrumentation.sqlCount();
    assertNoEffect(doc);
    T1Instrumentation.reset();
    Resp missing = call(method, T2Data.EVE, 987654);
    int missingSql = T1Instrumentation.sqlCount();
    assertThat(foreign.status()).isEqualTo(404).isEqualTo(missing.status());
    assertThat(foreign.text()).isEqualTo("GET".equals(method) ? T3Data.NOT_FOUND : "");
    assertThat(foreign.body()).isEqualTo(missing.body());
    assertThat(foreign.header("Content-Type")).isEqualTo(missing.header("Content-Type"));
    assertThat(foreign.header("Cache-Control")).isEqualTo(missing.header("Cache-Control"));
    assertThat(foreign.headers().keySet()).isEqualTo(missing.headers().keySet());
    assertThat(foreignSql).isEqualTo(missingSql);
    // Le refus vient bien de l'accès : la même pièce est servie à un membre.
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-017 IDOR entre tableaux dans les deux sens, y compris quand preview_key est déjà posée : 404, aucune URL divulguée")
  void idorBothWays() {
    String aliceKey = T1Data.key("apercu.pdf");
    String eveKey = T1Data.key("apercu.pdf");
    Doc alice = T3Data.row(T2Data.CARD, "alice.docx", T1Data.key("alice.docx"), aliceKey);
    Doc eve = T3Data.row(T2Data.CARD_EVE, "eve.docx", T1Data.key("eve.docx"), eveKey);
    T1Instrumentation.reset();
    assertJsonError(preview(T2Data.EVE, alice.id()), 404, T3Data.NOT_FOUND);
    assertJsonError(preview(T2Data.ALICE, eve.id()), 404, T3Data.NOT_FOUND);
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(preview(T2Data.ALICE, alice.id()).text()).isEqualTo(T3Data.body(aliceKey));
    assertThat(preview(T2Data.EVE, eve.id()).text()).isEqualTo(T3Data.body(eveKey));
  }
}
