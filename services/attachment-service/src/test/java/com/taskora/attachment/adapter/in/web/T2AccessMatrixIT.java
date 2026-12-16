package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.domain.model.PhpJsonEncoder;
import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2Tmp;
import com.taskora.attachment.support.T2WebTestBase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-044 (critique : ordre des contrôles), SC-ATTACH-012 (critique : garde E3, 403) et
 * SC-ATTACH-017 (T2 : non-membre = inexistant, IDOR, corbeille) sur les 5 opérations de T2. Ordre :
 * méthode (405) → jeton (401) → identifiant (DV-12) → accès (404, corbeille) → garde (403) → corps.
 * Aucun appel au stockage, aucune écriture sur un refus.
 */
class T2AccessMatrixIT extends T2WebTestBase {
  private static final String TRASH =
      "{\"error\":\"Cet \\u00e9l\\u00e9ment est dans la corbeille.\"}";
  private static final int A_NORMAL = 9701;
  private static final int A_ARCHIVED = 9702;
  private static final int A_CARD_TRASH = 9703;
  private static final int A_LIST_TRASH = 9704;
  private static final int A_BOARD_TRASH = 9705;
  private static final int A_EVE = 9710;
  private static final AtomicInteger IDS = new AtomicInteger(9800);
  private static final byte[] BYTES = "octets".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "4");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
    int[][] map = {
      {A_NORMAL, 9501},
      {A_ARCHIVED, 9502},
      {A_CARD_TRASH, 9503},
      {A_LIST_TRASH, 9504},
      {A_BOARD_TRASH, 9505},
      {A_EVE, 9510}
    };
    for (int[] m : map) {
      fresh(m[0], m[1], T2Data.ALICE);
    }
  }

  private static int fresh(int id, int card, Integer uploader) {
    String key = T1Data.key("f" + id + ".pdf");
    T2Data.attachmentBy(id, card, "f" + id + ".pdf", key, uploader);
    T1Data.local().put(key, BYTES);
    return id;
  }

  private static int fresh(int card, Integer uploader) {
    return fresh(IDS.incrementAndGet(), card, uploader);
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private Resp call(String method, String path, Integer user) {
    return T2Http.body(
        port, method, path, user == null ? null : T2Data.token(user), null, new byte[0]);
  }

  /** Routes à identifiant : {méthode, chemin avec {@code %s}, corps JSON ou nul}. */
  private static final List<String[]> ID_ROUTES =
      List.of(
          new String[] {"GET", "/api/cards/%s/attachments"},
          new String[] {"POST", "/api/cards/%s/attachments"},
          new String[] {"PATCH", "/api/attachments/%s"},
          new String[] {"DELETE", "/api/attachments/%s"});

  private Resp callRoute(String[] route, Object id, Integer user) {
    String path = route[1].formatted(id);
    if ("PATCH".equals(route[0])) {
      return T2Http.patchJson(
          port, path, user == null ? null : T2Data.token(user), "{\"name\":\"zz\"}");
    }
    if ("POST".equals(route[0])) {
      return T2Http.multipart(
          port,
          path,
          user == null ? null : T2Data.token(user),
          List.of(Part.file("file", "x.pdf", "application/pdf", BYTES)));
    }
    return call(route[0], path, user);
  }

  private static Object idFor(String[] route, int card, int attachment) {
    return route[1].contains("/cards/") ? card : attachment;
  }

  static Stream<Arguments> unservedMethods() {
    List<Arguments> out = new java.util.ArrayList<>();
    for (String m : List.of("PUT", "PATCH", "DELETE", "OPTIONS")) {
      out.add(Arguments.of(m, "/api/cards/9501/attachments", "GET, POST"));
    }
    for (String m : List.of("GET", "HEAD", "PUT", "POST", "OPTIONS")) {
      out.add(Arguments.of(m, "/api/attachments/9701", "PATCH, DELETE"));
    }
    for (String m : List.of("GET", "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS")) {
      out.add(Arguments.of(m, "/api/uploads", "POST"));
    }
    for (String m : List.of("GET", "PUT")) {
      out.add(Arguments.of(m, "/api/attachments/abc", "PATCH, DELETE"));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("unservedMethods")
  @DisplayName(
      "SC-ATTACH-044 — méthode non servie : 405 JSON avant l'authentification (sans jeton), sans en-tête Allow,"
          + " corps « No route found … Method Not Allowed (Allow: …) »")
  void methodNotAllowedBeforeAuthentication(String method, String path, String allow) {
    for (String[] auth :
        new String[][] {{}, {"Authorization: Bearer " + T2Data.token(T2Data.ALICE)}}) {
      List<String> headers = new java.util.ArrayList<>(List.of("Content-Length: 0"));
      headers.addAll(List.of(auth));
      RawHttp.Response r = RawHttp.send(port, method, path, headers.toArray(String[]::new));
      assertThat(r.status()).as("%s %s", method, path).isEqualTo(405);
      assertThat(r.header("Allow")).isNull();
      assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
      assertThat(r.header("Content-Type")).isEqualTo("application/json");
      if ("HEAD".equals(method)) {
        assertThat(r.body()).isEmpty();
      } else {
        assertThat(r.text())
            .isEqualTo(
                PhpJsonEncoder.encode(
                    Map.of(
                        "error",
                        "No route found for \""
                            + method
                            + " http://"
                            + RawHttp.HOST
                            + path
                            + "\": Method Not Allowed (Allow: "
                            + allow
                            + ")")));
      }
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-044 — jeton avant identifiant : « abc » sans jeton, expiré, falsifié, d'une autre clé ou alg none"
          + " → 401 Lexik sur les 5 opérations ; avec un jeton valide → 404")
  void authenticationBeforeIdentifier() {
    String email = T1Data.email(T2Data.ALICE);
    String[][] bad = {
      {null, "JWT Token not found"},
      {Jwt.expired(email), "Expired JWT Token"},
      {Jwt.tampered(email), "Invalid JWT Token"},
      {Jwt.signedByOtherKey(email), "Invalid JWT Token"},
      {Jwt.algNone(email), "Invalid JWT Token"}
    };
    List<String[]> routes = new java.util.ArrayList<>(ID_ROUTES);
    routes.add(new String[] {"POST", "/api/uploads%s"});
    for (String[] route : routes) {
      String path = "/api/uploads%s".equals(route[1]) ? "/api/uploads" : route[1].formatted("abc");
      for (String[] b : bad) {
        Resp r =
            T2Http.body(
                port, route[0], path, b[0], "application/json", "{\"name\":\"x\"}".getBytes());
        assertThat(r.status()).as("%s %s", route[0], path).isEqualTo(401);
        assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(r.text()).isEqualTo("{\"code\":401,\"message\":\"" + b[1] + "\"}");
      }
    }
    for (String[] route : ID_ROUTES) {
      assertJsonError(callRoute(route, "abc", T2Data.ALICE), 404, NOT_FOUND);
    }
  }

  @ParameterizedTest(name = "identifiant {0}")
  @ValueSource(
      strings = {"abc", "1abc", "0", "-1", "01", "1.5", "+1", "99999999999", "2147483648", "%00"})
  @DisplayName(
      "SC-ATTACH-044 — DV-12 : identifiant hors [1-9][0-9]{0,9} ≤ 2147483647 : 404 « Ressource introuvable. » sur les"
          + " 4 routes à identifiant, aucune requête sur les tables de la tranche, aucun appel au stockage")
  void identifierOutsideRule(String id) {
    for (String[] route : ID_ROUTES) {
      T1Instrumentation.reset();
      Resp r = callRoute(route, id, T2Data.ALICE);
      assertJsonError(r, 404, NOT_FOUND);
      assertThat(T1Instrumentation.statements())
          .as("%s %s : requêtes", route[0], route[1])
          .noneMatch(s -> {
            String q = s.toLowerCase(java.util.Locale.ROOT);
            return q.contains("attachment") || q.contains("card") || q.contains("activity");
          });
      assertThat(T1Instrumentation.storageCalls()).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-044 — membres (owner, admin, member) : accès normal à la liste sur une carte normale et archivée ;"
          + " HEAD de la liste = GET sans corps")
  void membersListAndHead() {
    for (int user : new int[] {T2Data.ALICE, T2Data.BOB, T2Data.CARLA}) {
      for (int card : new int[] {T2Data.CARD, T2Data.CARD_ARCHIVED}) {
        Resp r = listAs(user, card);
        assertThat(r.status()).as("user %d carte %d", user, card).isEqualTo(200);
      }
    }
    Resp get = listAs(T2Data.ALICE, T2Data.CARD);
    Resp head = call("HEAD", attachmentsOf(T2Data.CARD), T2Data.ALICE);
    assertThat(head.status()).isEqualTo(200);
    assertThat(head.body()).isEmpty();
    assertThat(head.header("Content-Type")).isEqualTo(get.header("Content-Type"));
    assertThat(head.header("Cache-Control")).isEqualTo(get.header("Cache-Control"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-044 — corbeille après appartenance : membre → 404 « Cet élément est dans la corbeille. » (carte, liste,"
          + " tableau) sur les 4 routes ; non-membre → « Ressource introuvable. » ; aucun appel au stockage")
  void trashAfterMembership() {
    int[][] cases = {
      {T2Data.CARD_TRASHED, A_CARD_TRASH},
      {T2Data.CARD_LIST_TRASHED, A_LIST_TRASH},
      {T2Data.CARD_BOARD_TRASHED, A_BOARD_TRASH}
    };
    for (int[] c : cases) {
      for (String[] route : ID_ROUTES) {
        T1Instrumentation.reset();
        Resp member = callRoute(route, idFor(route, c[0], c[1]), T2Data.ALICE);
        assertJsonError(member, 404, TRASH);
        assertThat(T1Instrumentation.storageCalls()).isEmpty();
        Resp stranger = callRoute(route, idFor(route, c[0], c[1]), T2Data.EVE);
        assertJsonError(stranger, 404, NOT_FOUND);
      }
    }
    assertThat(T2Data.row(A_CARD_TRASH)).isNotNull();
    assertThat(T2Data.row(A_CARD_TRASH).get("name")).isEqualTo("f" + A_CARD_TRASH + ".pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-017 — non-membre et ressource inexistante : réponses identiques (statut, corps, en-têtes) et même"
          + " nombre de requêtes SQL sur les 4 routes à identifiant ; aucune écriture, aucun appel au stockage")
  void nonMemberEqualsNonexistent() {
    for (String[] route : ID_ROUTES) {
      T1Instrumentation.reset();
      Resp foreign = callRoute(route, idFor(route, T2Data.CARD, A_NORMAL), T2Data.EVE);
      int foreignSql = T1Instrumentation.sqlCount();
      assertThat(T1Instrumentation.storageCalls()).isEmpty();
      T1Instrumentation.reset();
      Resp missing = callRoute(route, idFor(route, 9799, 9799), T2Data.EVE);
      int missingSql = T1Instrumentation.sqlCount();
      assertJsonError(foreign, 404, NOT_FOUND);
      assertThat(foreign.status()).as(route[0] + " " + route[1]).isEqualTo(missing.status());
      assertThat(foreign.body()).isEqualTo(missing.body());
      assertThat(foreign.header("Content-Type")).isEqualTo(missing.header("Content-Type"));
      assertThat(foreign.header("Cache-Control")).isEqualTo(missing.header("Cache-Control"));
      assertThat(foreign.headers().keySet()).isEqualTo(missing.headers().keySet());
      assertThat(foreignSql).as("requêtes %s %s", route[0], route[1]).isEqualTo(missingSql);
    }
    assertThat(T2Data.row(A_NORMAL)).isNotNull();
    assertThat(T2Data.row(A_NORMAL).get("name")).isEqualTo("f" + A_NORMAL + ".pdf");
    assertThat(
            T2Data.activities(T2Data.CARD).stream()
                .filter(a -> "attachment_removed".equals(a.get("type"))))
        .isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-017 — IDOR entre tableaux dans les deux sens : Alice n'atteint ni la carte ni la pièce d'Eve, Eve"
          + " n'atteint ni celles d'Alice sur les 4 routes ; rien n'est modifié")
  void idorBothWays() {
    for (String[] route : ID_ROUTES) {
      assertJsonError(
          callRoute(route, idFor(route, T2Data.CARD_EVE, A_EVE), T2Data.ALICE), 404, NOT_FOUND);
      assertJsonError(
          callRoute(route, idFor(route, T2Data.CARD, A_NORMAL), T2Data.EVE), 404, NOT_FOUND);
    }
    assertThat(T2Data.row(A_EVE).get("name")).isEqualTo("f" + A_EVE + ".pdf");
    assertThat(T2Data.row(A_NORMAL).get("name")).isEqualTo("f" + A_NORMAL + ".pdf");
    assertThat(T2Data.rows(T2Data.CARD_EVE)).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-012 — Carla (membre ni auteur ni gestionnaire) : PATCH et DELETE → 403 au message de l'ordre de travail ;"
          + " le 403 précède la lecture du corps (JSON invalide → 403) ; ligne, objet, activité et outbox intacts")
  void guardForbidsOtherMembers() {
    int id = fresh(T2Data.CARD, T2Data.ALICE);
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    T1Instrumentation.reset();
    assertJsonError(patch(T2Data.CARLA, id, "{\"name\":\"pirate\"}"), 403, NOT_AUTHOR);
    assertJsonError(patch(T2Data.CARLA, id, "{ceci n'est pas du json"), 403, NOT_AUTHOR);
    assertJsonError(deleteAs(T2Data.CARLA, id), 403, NOT_AUTHOR);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(T2Data.row(id).get("name")).isEqualTo("f" + id + ".pdf");
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
    assertThat(storage().exists((String) T2Data.row(id).get("storage_key"))).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-012 — auteur (Carla sur sa pièce), owner (Alice) et admin (Bob) : PATCH → 200, DELETE → 204")
  void guardAllowsAuthorAndManagers() {
    int own = fresh(T2Data.CARD, T2Data.CARLA);
    assertThat(patch(T2Data.CARLA, own, "{\"name\":\"a\"}").status()).isEqualTo(200);
    assertThat(deleteAs(T2Data.CARLA, own).status()).isEqualTo(204);
    int byOwner = fresh(T2Data.CARD, T2Data.CARLA);
    assertThat(patch(T2Data.ALICE, byOwner, "{\"name\":\"b\"}").status()).isEqualTo(200);
    assertThat(deleteAs(T2Data.ALICE, byOwner).status()).isEqualTo(204);
    int byAdmin = fresh(T2Data.CARD, T2Data.ALICE);
    assertThat(patch(T2Data.BOB, byAdmin, "{\"name\":\"c\"}").status()).isEqualTo(200);
    assertThat(deleteAs(T2Data.BOB, byAdmin).status()).isEqualTo(204);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-012 — auteur supprimé (uploader_id nul) : gestionnaires seulement (Carla 403, Bob 200, Alice 204)")
  void orphanAttachmentManagersOnly() {
    int id = fresh(T2Data.CARD, null);
    assertJsonError(patch(T2Data.CARLA, id, "{\"name\":\"x\"}"), 403, NOT_AUTHOR);
    assertJsonError(deleteAs(T2Data.CARLA, id), 403, NOT_AUTHOR);
    assertThat(patch(T2Data.BOB, id, "{\"name\":\"x\"}").status()).isEqualTo(200);
    assertThat(deleteAs(T2Data.ALICE, id).status()).isEqualTo(204);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-012 — pièce d'un tableau dont l'appelant n'est pas membre : 404 « Ressource introuvable. » (U8-a), pas 403,"
          + " même avec un corps invalide")
  void nonMemberGets404NotForbidden() {
    int id = fresh(T2Data.CARD, T2Data.ALICE);
    assertJsonError(patch(T2Data.EVE, id, "{pas du json"), 404, NOT_FOUND);
    assertJsonError(deleteAs(T2Data.EVE, id), 404, NOT_FOUND);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-044 — le fichier envoyé n'est lu qu'après l'accès : un corps non multipart par un non-membre → 404,"
          + " par un membre → 400 ; ni objet ni fichier temporaire sur le refus")
  void bodyIsReadAfterAccess() {
    Set<String> keys = storage().keys();
    Set<String> tmp = T2Tmp.snapshot();
    T1Instrumentation.reset();
    Resp stranger =
        T2Http.body(
            port,
            "POST",
            attachmentsOf(T2Data.CARD),
            T2Data.token(T2Data.EVE),
            "text/plain",
            "x".getBytes());
    assertJsonError(stranger, 404, NOT_FOUND);
    Resp member =
        T2Http.body(
            port,
            "POST",
            attachmentsOf(T2Data.CARD),
            T2Data.token(T2Data.CARLA),
            "text/plain",
            "x".getBytes());
    assertJsonError(member, 400, MISSING_FILE);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T2Tmp.snapshot()).isEqualTo(tmp);
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-044 — fichier de 101 Mio envoyé par un non-membre : 404 (et non 400), le fichier n'est jamais lu ni stocké")
  void oversizedBodyByStrangerIsNotRead() throws java.io.IOException {
    java.nio.file.Path big = java.nio.file.Files.createTempFile("att-t2-refus-", ".bin");
    try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(big)) {
      byte[] chunk = T1Data.pattern(1 << 20);
      for (int i = 0; i < 101; i++) {
        out.write(chunk);
      }
    }
    try {
      Set<String> keys = storage().keys();
      Resp r =
          T2Http.multipart(
              port,
              attachmentsOf(T2Data.CARD),
              T2Data.token(T2Data.EVE),
              List.of(Part.fileFrom("file", "gros.bin", "application/octet-stream", big)));
      assertJsonError(r, 404, NOT_FOUND);
      assertThat(storage().keys()).isEqualTo(keys);
    } finally {
      java.nio.file.Files.deleteIfExists(big);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-044 — /api/uploads : jeton seul requis ; id « abc » sans objet ; aucun contrôle d'accès à un tableau")
  void uploadsNeedsOnlyAToken() {
    assertThat(postUpload(T2Data.EVE, "x.pdf", "application/pdf", BYTES).status()).isEqualTo(201);
  }
}
