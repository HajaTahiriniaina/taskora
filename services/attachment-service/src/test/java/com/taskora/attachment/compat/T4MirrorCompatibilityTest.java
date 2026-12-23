package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.JSON;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static com.taskora.attachment.compat.AttachmentCompatStack.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.compat.T4Compat.Piece;
import com.taskora.attachment.compat.T4Compat.Stored;
import com.taskora.attachment.support.T2Images;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-ATTACH-069 (critique) — miroir de T4 : les trois endpoints du port de stockage, Symfony
 * ({@code api:80}) contre attachment-service ({@code attachment:8080}), corpus des SC-ATTACH-061,
 * 062 et 064. Statuts et corps JSON décodés identiques, hors miniature (clé et octets : présence et
 * dimensions comparées) et divergences <b>nommées</b> : DV-6, DV-7 (local), DV-12, DV-21 ; les
 * autres divergences admises de T4 (DV-28 à DV-31) portent sur la concurrence et les pannes, hors
 * de ce corpus. Aucune autre.
 */
@Tag("compat")
class T4MirrorCompatibilityTest {
  private static final List<String> OFFICIAL_EXTENSIONS = List.of("docx", "xlsx", "odt", "doc");
  private static final Map<String, String> OFFICIAL_TYPES =
      Map.of(
          "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
          "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
          "odt", "application/vnd.oasis.opendocument.text",
          "doc", "application/msword");
  private static final String MONTH = "2026/12/";

  private static Account alice;
  private static final Map<String, Stored> FILES = new LinkedHashMap<>();

  @BeforeAll
  static void seed() {
    alice = T4Compat.register("miroir");
    put("png", "t4-compat-image.png", T2Images.png(40, 30));
    put("pdf", "t4-compat-note.pdf", T3Compat.corpus("pdf-minimal.pdf"));
    put("docx", "t4-compat-lettre.docx", T3Compat.corpus("document.docx"));
    put("xlsx", "t4-compat-classeur.xlsx", T3Compat.corpus("classeur.xlsx"));
    put("odt", "t4-compat-texte.odt", T3Compat.corpus("texte.odt"));
    byte[] ole = new byte[1024];
    System.arraycopy(
        new byte[] {
          (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
        },
        0,
        ole,
        0,
        8);
    put("doc", "t4-compat-ancien.doc", ole);
    put("txt", "t4-compat-texte.txt", T3Compat.corpus("texte-utf8.txt"));
    put("csv", "t4-compat-donnees.csv", T3Compat.corpus("donnees.csv"));
    put("svg", "t4-compat-logo.svg", T3Compat.corpus("image.svg"));
  }

  private static void put(String label, String name, byte[] bytes) {
    FILES.put(label, T4Compat.upload(alice, name, bytes));
  }

  private static String hex() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  private static String absent() {
    return MONTH + hex() + "/t4-compat-absent.pdf";
  }

  // ---- inspect ------------------------------------------------------------------------------

  static Stream<String> inspections() {
    return Stream.of("présents", "absent et hors motif", "clé numérique", "50 clés", "255 points");
  }

  private static List<String> inspectionKeys(String label) {
    List<String> present = FILES.values().stream().map(Stored::key).toList();
    List<String> outside =
        List.of(
            "../x",
            "/etc/x",
            "legacy/x.png",
            MONTH + "0123456789ABCDEF0123456789ABCDEF/x.pdf",
            MONTH + hex() + ".exe");
    return switch (label) {
      case "présents" -> present;
      case "absent et hors motif" ->
          Stream.concat(Stream.of(absent(), MONTH + hex() + ".png"), outside.stream()).toList();
      case "clé numérique" -> List.of("0", "123");
      case "50 clés" ->
          Stream.concat(
                  Stream.concat(present.stream(), outside.stream()),
                  IntStream.range(0, 50 - present.size() - outside.size()).mapToObj(i -> absent()))
              .toList();
      default -> List.of("é".repeat(255));
    };
  }

  private static String extension(String key) {
    return T2Compat.extension("/" + key);
  }

  /**
   * DV-7, pilote local seulement : le type des fichiers non affichables n'est pas comparé (la
   * taille l'est).
   */
  private static JsonNode withoutDv7(JsonNode body, List<String> keys) {
    ObjectNode copy = (ObjectNode) body.deepCopy();
    if (!"local".equals(DRIVER)) {
      return copy;
    }
    for (String key : keys) {
      JsonNode entry = copy.get("objects").get(key);
      if (entry != null
          && entry.isObject()
          && !T2Compat.INLINE_EXTENSIONS.contains(extension(key))) {
        ((ObjectNode) entry).remove("type");
      }
    }
    return copy;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("inspections")
  @DisplayName("SC-ATTACH-069 SC-ATTACH-061 inspect : même statut et même corps (DV-7 en local)")
  void inspectMirror(String label) {
    List<String> keys = inspectionKeys(label);
    Response sf = T4Compat.inspect(SYMFONY, keys);
    Response at = T4Compat.inspect(ATTACHMENT, keys);
    assertThat(sf.statusCode()).as("%s Symfony : %s", label, sf.asString()).isEqualTo(200);
    assertThat(at.statusCode()).as("%s : %s", label, at.asString()).isEqualTo(sf.statusCode());
    assertThat(json(at).get("objects").isObject()).as("objects est un objet").isTrue();
    assertThat(json(at).get("objects").size()).isEqualTo(keys.size());
    assertThat(withoutDv7(json(at), keys)).isEqualTo(withoutDv7(json(sf), keys));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-061 types bureautiques : type officiel côté attachment-service en"
          + " local, type enregistré (identique à Symfony) en S3")
  void officialTypes() {
    List<String> keys = OFFICIAL_EXTENSIONS.stream().map(e -> FILES.get(e).key()).toList();
    JsonNode sf = json(T4Compat.inspect(SYMFONY, keys)).get("objects");
    JsonNode at = json(T4Compat.inspect(ATTACHMENT, keys)).get("objects");
    for (String extension : OFFICIAL_EXTENSIONS) {
      String key = FILES.get(extension).key();
      String expected =
          "local".equals(DRIVER)
              ? OFFICIAL_TYPES.get(extension)
              : sf.get(key).get("type").asString();
      assertThat(at.get(key).get("type").asString()).as(extension).isEqualTo(expected);
    }
  }

  static Stream<String> badInspections() {
    String fiftyOne = T4Compat.inspectBody(IntStream.range(0, 51).mapToObj(i -> "k" + i).toList());
    return Stream.of(
        "",
        "{}",
        "[]",
        "{\"keys\":null}",
        "{\"keys\":{}}",
        "{\"keys\":{\"0\":\"a\"}}",
        "{\"keys\":[]}",
        "{\"keys\":\"a\"}",
        fiftyOne,
        "{\"keys\":[\"a\",\"a\"]}",
        "{\"keys\":[\"" + "a".repeat(256) + "\"]}",
        "{\"keys\":[1]}",
        "{\"keys\":[\"\"]}",
        "{",
        "\"keys\"",
        "null",
        "{\"keys\":[\"a\"]}{}",
        "\uFEFF{\"keys\":[\"a\"]}",
        "{\"keys\":[\"a\"],\"autre\":1}");
  }

  @ParameterizedTest(name = "[{index}]")
  @MethodSource("badInspections")
  @DisplayName("SC-ATTACH-069 SC-ATTACH-061 inspect, corps limites et invalides : même réponse")
  void badInspectMirror(String body) {
    Response sf = T4Compat.post(SYMFONY, T4Compat.INSPECT, body);
    Response at = T4Compat.post(ATTACHMENT, T4Compat.INSPECT, body);
    assertSameAnswer(sf, at);
  }

  private static void assertSameAnswer(Response sf, Response at) {
    assertThat(at.statusCode())
        .as("statut (Symfony %s, attachment %s)", sf.asString(), at.asString())
        .isEqualTo(sf.statusCode());
    assertThat(json(at)).as("corps").isEqualTo(json(sf));
  }

  static Stream<String> internalPaths() {
    return Stream.of(T4Compat.INSPECT, T4Compat.RELEASE, T4Compat.thumbnailPath(999999999));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("internalPaths")
  @DisplayName("SC-ATTACH-069 sans secret ou secret faux : même 401, corps non lu")
  void refusalMirror(String path) {
    byte[] body = "{".getBytes(StandardCharsets.UTF_8);
    for (String secret : new String[] {null, "", "faux-secret-".repeat(4)}) {
      Response sf = T4Compat.post(SYMFONY, path, secret, body);
      Response at = T4Compat.post(ATTACHMENT, path, secret, body);
      assertThat(sf.statusCode()).isEqualTo(401);
      assertSameAnswer(sf, at);
    }
  }

  // ---- release ------------------------------------------------------------------------------

  private static List<String> objects(String side, int count) {
    return IntStream.range(0, count)
        .mapToObj(i ->
            T4Compat.upload(
                    alice, "t4-compat-" + side + i + ".pdf", T3Compat.corpus("pdf-minimal.pdf"))
                .key())
        .toList();
  }

  /** {@code total} clés conformes distinctes, dont {@code real} objets présents et un doublon. */
  private static List<String> releaseKeys(List<String> real, int total) {
    List<String> keys = new ArrayList<>(real);
    while (keys.size() < total) {
      keys.add(absent());
    }
    return keys;
  }

  @ParameterizedTest(name = "{0} clés")
  @MethodSource("releaseSizes")
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-062 release : mêmes compteurs, objets supprimés des deux côtés,"
          + " doublons comptés une fois, rejeu (autre casse) sans effet")
  void releaseMirror(int size) {
    int real = Math.min(size, 2);
    List<String> distinct = null;
    for (String base : T4Compat.upstreams()) {
      List<String> objects = objects("lot", real);
      distinct = releaseKeys(objects, size);
      List<String> sent = new ArrayList<>(distinct);
      if (size < 5000) {
        sent.add(objects.getFirst());
      }
      T4Compat.assertPresent(objects);
      String event = UUID.randomUUID().toString();
      T4Compat.assertCounts(base, T4Compat.release(base, event, sent), size, 0);
      T4Compat.assertGone(base, objects);
      List<String> other = objects("rejeu", 1);
      T4Compat.assertCounts(
          base + " rejeu",
          T4Compat.release(base, event.toUpperCase(java.util.Locale.ROOT), other),
          0,
          0);
      T4Compat.assertPresent(other);
    }
  }

  static Stream<Integer> releaseSizes() {
    return Stream.of(1, 1001, 5000);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-062 release de clés dangereuses (« ../x », « /etc/x ») : mêmes"
          + " compteurs des deux côtés")
  void releaseDangerousKeys() {
    for (String base : T4Compat.upstreams()) {
      List<String> objects = objects("danger", 1);
      List<String> keys = new ArrayList<>(objects);
      keys.addAll(List.of("../x", "/etc/x", "a/./b", "../x"));
      T4Compat.assertCounts(base, T4Compat.release(base, UUID.randomUUID().toString(), keys), 1, 3);
      T4Compat.assertGone(base, objects);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-062 DV-6 nommée : une clé hors motif non dangereuse est libérée par"
          + " Symfony, comptée « skipped » par attachment-service")
  void releaseOutOfPatternKey() {
    List<String> sf = objects("dv6s", 1);
    List<String> at = objects("dv6a", 1);
    List<String> extra = List.of("legacy/x.png", "../x");
    T4Compat.assertCounts(
        "Symfony",
        T4Compat.release(
            SYMFONY,
            UUID.randomUUID().toString(),
            Stream.concat(sf.stream(), extra.stream()).toList()),
        2,
        1);
    T4Compat.assertCounts(
        "attachment",
        T4Compat.release(
            ATTACHMENT,
            UUID.randomUUID().toString(),
            Stream.concat(at.stream(), extra.stream()).toList()),
        1,
        2);
    T4Compat.assertGone("Symfony", sf);
    T4Compat.assertGone("attachment", at);
  }

  static Stream<String> badReleases() {
    String id = "\"eventId\":\"6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706\"";
    String keys = "\"keys\":[\"2026/12/0123456789abcdef0123456789abcdef.png\"]";
    String tooMany =
        "{"
            + id
            + ",\"keys\":"
            + JSON.writeValueAsString(IntStream.range(0, 5001).mapToObj(i -> "k" + i).toList())
            + "}";
    return Stream.of(
        "",
        "{}",
        "[]",
        "{",
        "null",
        "{" + id + "," + keys + ",\"extra\":1}",
        "{" + keys + "}",
        "{" + id + "}",
        "{\"eventId\":null," + keys + "}",
        "{\"eventId\":1," + keys + "}",
        "{\"eventId\":\"pas-un-uuid\"," + keys + "}",
        "{\"eventId\":\"6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706\\n\"," + keys + "}",
        "{" + id + ",\"keys\":null}",
        "{" + id + ",\"keys\":{}}",
        "{" + id + ",\"keys\":[]}",
        "{" + id + ",\"keys\":[1]}",
        "{" + id + ",\"keys\":[\"\"]}",
        "{" + id + ",\"keys\":[\"" + "a".repeat(256) + "\"]}",
        tooMany);
  }

  @ParameterizedTest(name = "[{index}]")
  @MethodSource("badReleases")
  @DisplayName("SC-ATTACH-069 SC-ATTACH-062 release, corps invalides : même 400 et même message")
  void badReleaseMirror(String body) {
    Response sf = T4Compat.post(SYMFONY, T4Compat.RELEASE, body);
    Response at = T4Compat.post(ATTACHMENT, T4Compat.RELEASE, body);
    assertThat(sf.statusCode()).as("Symfony : %s", sf.asString()).isEqualTo(400);
    assertSameAnswer(sf, at);
  }

  // ---- thumbnail ----------------------------------------------------------------------------

  /** Résultat attendu d'attachment-service (SC-ATTACH-064). */
  enum Expected {
    GENERATED,
    NONE,
    AS_STORED
  }

  /** Cas de miniature : crée la ligne d'un côté sur sa carte. */
  record Thumb(String label, Expected expected, BiFunction<Account, Integer, Piece> fixture) {
    @Override
    public String toString() {
      return label;
    }
  }

  private static BiFunction<Account, Integer, Piece> comment(String name, byte[] bytes) {
    return (who, card) -> T4Compat.commentPiece(who, card, name, bytes);
  }

  private static BiFunction<Account, Integer, Piece> updated(
      String name, byte[] bytes, String assignment) {
    return (who, card) -> {
      Piece piece = T4Compat.commentPiece(who, card, name, bytes);
      T4Compat.sql(
          "UPDATE taskora.attachment SET "
              + assignment.replace("{id}", Long.toString(piece.id()))
              + " WHERE id = "
              + piece.id());
      return piece;
    };
  }

  static Stream<Thumb> thumbnails() {
    byte[] png = T2Images.png(1200, 900);
    byte[] pdf = T3Compat.corpus("pdf-minimal.pdf");
    return Stream.of(
        new Thumb("PNG de commentaire", Expected.GENERATED, comment("t4-compat-a.png", png)),
        new Thumb(
            "JPEG orienté",
            Expected.GENERATED,
            comment("t4-compat-b.jpg", T2Images.withOrientation(T2Images.jpeg(1600, 1200), 6))),
        new Thumb("GIF", Expected.GENERATED, comment("t4-compat-c.gif", T2Images.gif(1000, 800))),
        new Thumb(
            "petite image", Expected.NONE, comment("t4-compat-d.png", T2Images.flatPng(300, 200))),
        new Thumb("PDF", Expected.NONE, comment("t4-compat-e.pdf", pdf)),
        new Thumb(
            "PNG déclaré dont l'objet est un JPEG",
            Expected.NONE,
            (who, card) -> {
              Piece piece = T4Compat.commentPiece(who, card, "t4-compat-f.png", png);
              T4Compat.overwrite(piece.key(), T2Images.jpeg(1600, 1200), "image/png");
              return piece;
            }),
        new Thumb(
            "original absent",
            Expected.NONE,
            (who, card) -> {
              Piece piece = T4Compat.commentPiece(who, card, "t4-compat-g.png", png);
              T4Compat.delete(piece.key());
              return piece;
            }),
        new Thumb(
            "original hors motif",
            Expected.NONE,
            updated("t4-compat-h.png", png, "storage_key = 'legacy/t4-compat-{id}.png'")),
        new Thumb(
            "mime_type non image",
            Expected.NONE,
            updated("t4-compat-i.png", png, "mime_type = 'application/pdf'")),
        new Thumb(
            "thumb_key ''", Expected.GENERATED, updated("t4-compat-j.png", png, "thumb_key = ''")),
        new Thumb(
            "thumb_key '0'",
            Expected.GENERATED,
            updated("t4-compat-k.png", png, "thumb_key = '0'")),
        new Thumb(
            "thumb_key '0' sur un PDF",
            Expected.AS_STORED,
            updated("t4-compat-l.pdf", pdf, "thumb_key = '0'")),
        new Thumb(
            "thumb_key connue",
            Expected.AS_STORED,
            updated(
                "t4-compat-m.png",
                png,
                "thumb_key = '2026/12/0123456789abcdef0123456789abcdef/thumb.webp'")),
        new Thumb(
            "carte dans la corbeille",
            Expected.GENERATED,
            (who, card) -> {
              Piece piece = T4Compat.commentPiece(who, card, "t4-compat-n.png", png);
              Response r = as(SYMFONY, who).delete("/api/cards/" + card);
              assertThat(r.statusCode()).isEqualTo(204);
              return piece;
            }));
  }

  private static String storedThumbKey(long id) {
    return T4Compat.sql(
        "SELECT IFNULL(thumb_key, 'NULL') FROM taskora.attachment WHERE id = " + id);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("thumbnails")
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-064 thumbnail : même statut, même présence et mêmes dimensions de"
          + " miniature, même thumb_key en base hors clé générée ; second appel identique")
  void thumbnailMirror(Thumb thumb) throws IOException {
    Piece sfPiece = thumb.fixture().apply(alice, T4Compat.card(alice));
    Piece atPiece = thumb.fixture().apply(alice, T4Compat.card(alice));
    Response sf = T4Compat.thumbnail(SYMFONY, sfPiece.id());
    Response at = T4Compat.thumbnail(ATTACHMENT, atPiece.id());
    assertThat(sf.statusCode()).as("Symfony : %s", sf.asString()).isEqualTo(200);
    assertThat(at.statusCode()).as(at.asString()).isEqualTo(sf.statusCode());
    JsonNode a = json(sf);
    JsonNode b = json(at);
    assertThat(b.propertyNames()).containsExactlyElementsOf(a.propertyNames());
    assertThat(b.get("thumbKey").isNull())
        .as("thumbKey nulle (Symfony %s, attachment %s)", a, b)
        .isEqualTo(a.get("thumbKey").isNull());
    switch (thumb.expected()) {
      case GENERATED -> {
        String sfKey = a.get("thumbKey").asString();
        String atKey = b.get("thumbKey").asString();
        assertThat(sfKey).matches(T4Compat.THUMB_KEY);
        assertThat(atKey).matches(T4Compat.THUMB_KEY);
        assertThat(T2Compat.dimensions("/uploads/" + atKey))
            .isPresent()
            .isEqualTo(T2Compat.dimensions("/uploads/" + sfKey));
        assertThat(storedThumbKey(atPiece.id())).isEqualTo(atKey);
        assertThat(storedThumbKey(sfPiece.id())).isEqualTo(sfKey);
      }
      case NONE, AS_STORED -> {
        assertThat(b).isEqualTo(a);
        if (thumb.expected() == Expected.NONE) {
          assertThat(b.get("thumbKey").isNull()).isTrue();
        }
        assertThat(storedThumbKey(atPiece.id())).isEqualTo(storedThumbKey(sfPiece.id()));
      }
    }
    assertThat(json(T4Compat.thumbnail(SYMFONY, sfPiece.id()))).isEqualTo(a);
    assertThat(json(T4Compat.thumbnail(ATTACHMENT, atPiece.id()))).isEqualTo(b);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 miniature créée par un amont : rendue telle quelle par l'autre, dans les deux"
          + " sens")
  void thumbnailIsShared() {
    int card = T4Compat.card(alice);
    for (List<String> order : List.of(List.of(SYMFONY, ATTACHMENT), List.of(ATTACHMENT, SYMFONY))) {
      Piece piece = T4Compat.commentPiece(alice, card, "t4-compat-p.png", T2Images.png(1200, 900));
      Response first = T4Compat.thumbnail(order.getFirst(), piece.id());
      assertThat(json(first).get("thumbKey").asString()).matches(T4Compat.THUMB_KEY);
      assertSameAnswer(first, T4Compat.thumbnail(order.get(1), piece.id()));
    }
  }

  static Stream<String> unknownIds() {
    return Stream.of("999999999", "0", "2147483647", "2147483648");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unknownIds")
  @DisplayName("SC-ATTACH-069 SC-ATTACH-064 identifiant inconnu : même 404")
  void unknownIdMirror(String id) {
    Response sf = T4Compat.thumbnail(SYMFONY, id);
    Response at = T4Compat.thumbnail(ATTACHMENT, id);
    assertThat(sf.statusCode()).as(sf.asString()).isEqualTo(404);
    assertSameAnswer(sf, at);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-064 DV-12 nommée : identifiant non canonique → 404 « Ressource"
          + " introuvable. » côté attachment-service, sans miniature")
  void nonCanonicalId() {
    Piece piece =
        T4Compat.commentPiece(
            alice, T4Compat.card(alice), "t4-compat-q.png", T2Images.png(1200, 900));
    for (String id : List.of("0" + piece.id(), "abc", "-1")) {
      Response at = T4Compat.thumbnail(ATTACHMENT, id);
      assertThat(at.statusCode()).as(id).isEqualTo(404);
      assertThat(json(at))
          .as(id)
          .isEqualTo(JSON.readTree("{\"error\":\"Ressource introuvable.\"}"));
    }
    assertThat(storedThumbKey(piece.id())).isEqualTo("NULL");
  }
}
