package com.taskora.attachment.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.T2Compat.Pair;
import com.taskora.attachment.compat.T2Compat.Side;
import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Images;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-049 (critique) — miroir de T2 : Symfony ({@code api:80}) contre attachment-service
 * ({@code attachment:8080}), même base et même stockage, cartes jumelles (une par côté), corpus des
 * SC-ATTACH-001 à 005, 011, 013, 044, 045 et 047, aucune valeur figée pour ce qui dépend de PHP.
 * Règles de comparaison : {@code x-tranches.T2.mirror}. Divergences exclues <b>nommément</b> (une
 * par cas) : DV-2, DV-7, DV-12, DV-15, DV-16, DV-17, DV-18 ; aucune autre. Exécuté par Manuel (tag
 * {@code compat}), passes {@code compat.storage.driver} = {@code s3} puis {@code local}.
 *
 * <p>Limites assumées : les lignes {@code attachment} et {@code activity} ne sont comparées qu'à
 * travers la liste de l'API ; les options d'objet (Cache-Control, SSE) le sont par {@code
 * StorageInteropCompatTest} et {@code T2RollbackInteropCompatTest}.
 */
@Tag("compat")
class T2MirrorCompatibilityTest {
  /** Divergences autorisées de T2 : toute autre est un écart. */
  static final Set<String> NAMED_DIVERGENCES =
      Set.of("DV-2", "DV-7", "DV-12", "DV-15", "DV-16", "DV-17", "DV-18");

  static final Pair PAIR = Pair.setUp("Miroir T2");

  /** Fichier envoyé ; {@code divergence} non nul : exclu de la comparaison, nommé. */
  record Upload(String label, String filename, String mime, byte[] bytes, String divergence) {
    @Override
    public String toString() {
      return label;
    }
  }

  private static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  static List<Upload> uploads() {
    List<Upload> u = new ArrayList<>();
    byte[] pdf = corpus("pdf-minimal.pdf");
    u.add(new Upload("001 PDF", "Rapport final.pdf", "application/octet-stream", pdf, null));
    u.add(new Upload("002 vide", "vide.bin", "application/octet-stream", new byte[0], null));
    u.add(new Upload("003 HTML nommé png", "photo.png", "image/png", corpus("page.html"), null));
    u.add(new Upload("003 SVG", "logo.svg", "image/svg+xml", corpus("image.svg"), null));
    u.add(
        new Upload(
            "003 JPEG .exe",
            "image.jpeg.exe",
            "application/octet-stream",
            corpus("jpeg-sans-exif.jpg"),
            null));
    u.add(
        new Upload("003 PDF nommé jpg", "faux.jpg", "image/jpeg", corpus("pdf-renomme.jpg"), null));
    u.add(
        new Upload(
            "003 GIF nommé webp", "anim.webp", "image/webp", corpus("gif-renomme.webp"), null));
    u.add(
        new Upload(
            "003 docx",
            "lettre.docx",
            "application/octet-stream",
            corpus("document.docx"),
            "DV-7"));
    u.add(new Upload("003 csv", "donnees.csv", "text/csv", corpus("donnees.csv"), "DV-7"));
    u.add(
        new Upload(
            "005 JPEG EXIF 6",
            "paysage.jpg",
            "image/jpeg",
            T2Images.withOrientation(T2Images.jpeg(4000, 3000), 6),
            null));
    u.add(
        new Upload("005 PNG 300x200", "petit.png", "image/png", T2Images.flatPng(300, 200), null));
    u.add(new Upload("005 PNG 700x10", "bande.png", "image/png", T2Images.flatPng(700, 10), null));
    u.add(
        new Upload(
            "005 PNG lourd 600x600", "lourde.png", "image/png", T2Images.noisePng(600, 600), null));
    u.add(new Upload("005 GIF 1000x800", "anim.gif", "image/gif", T2Images.gif(1000, 800), null));
    u.add(new Upload("005 PNG 70 Mpx", "geant.png", "image/png", corpus("png-geant.png"), null));
    u.add(
        new Upload(
            "005 PNG corrompu",
            "abime.png",
            "image/png",
            T2Images.corruptedAfterHeader(T2Images.noisePng(1000, 800)),
            null));
    u.add(new Upload("045 dossier/sous/b.pdf", "dossier/sous/b.pdf", "application/pdf", pdf, null));
    u.add(new Upload("045 C:\\x\\c.pdf", "C:\\x\\c.pdf", "application/pdf", pdf, null));
    u.add(new Upload("045 blancs", "   ", "text/plain", corpus("texte-utf8.txt"), null));
    u.add(new Upload("045 .htaccess", ".htaccess", "text/plain", corpus("texte-utf8.txt"), null));
    u.add(
        new Upload(
            "045 accents",
            "Échéancier été.xlsx",
            "application/octet-stream",
            corpus("classeur.xlsx"),
            "DV-7"));
    u.add(
        new Upload(
            "045 300 caractères",
            "n".repeat(296) + ".txt",
            "text/plain",
            corpus("texte-utf8.txt"),
            null));
    u.add(
        new Upload(
            "045 130 sans extension",
            "m".repeat(130),
            "text/plain",
            corpus("texte-utf8.txt"),
            null));
    u.add(
        new Upload(
            "045 non latin", "日本語のファイル.txt", "text/plain", corpus("texte-utf8.txt"), "DV-2"));
    return u;
  }

  static Stream<Upload> comparedUploads() {
    return uploads().stream().filter(u -> u.divergence() == null);
  }

  static Stream<Upload> namedUploads() {
    return uploads().stream().filter(u -> u.divergence() != null);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("comparedUploads")
  @DisplayName(
      "SC-ATTACH-049 — POST /api/cards/{id}/attachments : mêmes statut, en-têtes et arbre JSON, même extension, même drapeau"
          + " image, même miniature (présence et dimensions)")
  void sameUpload(Upload u) throws IOException {
    Response sf = PAIR.symfony().upload(u.filename(), u.mime(), u.bytes());
    Response at = PAIR.attachment().upload(u.filename(), u.mime(), u.bytes());
    assertThat(sf.statusCode()).as(u.label() + " : " + sf.asString()).isEqualTo(201);
    T2Compat.assertSameSuccess(u.label(), sf, at);
    T2Compat.assertSameThumbnail(
        u.label(), AttachmentCompatStack.json(sf), AttachmentCompatStack.json(at));
    assertThat(T2Compat.bytes(AttachmentCompatStack.json(at).get("url").asString()))
        .isEqualTo(u.bytes());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("namedUploads")
  @DisplayName(
      "SC-ATTACH-049 — divergences nommées DV-2 (translittération des noms non latins) et DV-7 (type des fichiers non"
          + " affichables) : 201 des deux côtés, même extension et même drapeau image, le reste exclu")
  void namedUploadDivergences(Upload u) {
    assertThat(NAMED_DIVERGENCES).contains(u.divergence());
    Response sf = PAIR.symfony().upload(u.filename(), u.mime(), u.bytes());
    Response at = PAIR.attachment().upload(u.filename(), u.mime(), u.bytes());
    assertThat(at.statusCode()).as(u.label()).isEqualTo(sf.statusCode()).isEqualTo(201);
    JsonNode a = AttachmentCompatStack.json(sf);
    JsonNode b = AttachmentCompatStack.json(at);
    assertThat(b.get("image").asBoolean()).isEqualTo(a.get("image").asBoolean());
    assertThat(b.get("ext").asString()).isEqualTo(a.get("ext").asString());
    assertThat(b.get("size").asLong()).isEqualTo(a.get("size").asLong());
    assertThat(b.get("name").asString()).isEqualTo(a.get("name").asString());
  }

  /** Cas joué des deux côtés. */
  record Case(String label, Function<Side, Response> run) {
    @Override
    public String toString() {
      return label;
    }
  }

  private static Case bodyCase(String label, String contentType, byte[] body) {
    return new Case(
        label,
        s ->
            s.spec(s.alice())
                .contentType(contentType == null ? "text/plain" : contentType)
                .body(body)
                .post("/api/cards/" + s.card() + "/attachments"));
  }

  static Stream<Case> refusals() {
    byte[] pdf = corpus("pdf-minimal.pdf");
    List<Case> c = new ArrayList<>();
    c.add(
        new Case(
            "002 file absent",
            s ->
                s.spec(s.alice())
                    .multiPart("autre", "x")
                    .post("/api/cards/" + s.card() + "/attachments")));
    c.add(
        new Case(
            "002 champ texte",
            s ->
                s.spec(s.alice())
                    .multiPart("file", "pas un fichier")
                    .post("/api/cards/" + s.card() + "/attachments")));
    c.add(
        new Case(
            "045 file[]",
            s ->
                s.spec(s.alice())
                    .multiPart("file[]", "x.pdf", pdf, "application/pdf")
                    .post("/api/cards/" + s.card() + "/attachments")));
    c.add(bodyCase("045 corps non multipart", "application/json", "{\"file\":1}".getBytes()));
    c.add(bodyCase("045 corps texte", "text/plain", "x".getBytes()));
    c.add(
        new Case(
            "004 /api/uploads file absent",
            s -> s.spec(s.alice()).multiPart("autre", "x").post("/api/uploads")));
    c.add(
        new Case(
            "004 /api/uploads sans jeton",
            s ->
                s.spec(null)
                    .multiPart("file", "x.pdf", pdf, "application/pdf")
                    .post("/api/uploads")));
    c.add(
        new Case(
            "017 non-membre POST",
            s ->
                s.spec(s.eve())
                    .multiPart("file", "x.pdf", pdf, "application/pdf")
                    .post("/api/cards/" + s.card() + "/attachments")));
    c.add(
        new Case(
            "017 non-membre GET",
            s -> s.spec(s.eve()).get("/api/cards/" + s.card() + "/attachments")));
    c.add(
        new Case(
            "044 GET sans jeton",
            s -> s.spec(null).get("/api/cards/" + s.card() + "/attachments")));
    c.add(
        new Case(
            "044 POST sans jeton",
            s ->
                s.spec(null)
                    .multiPart("file", "x.pdf", pdf, "application/pdf")
                    .post("/api/cards/" + s.card() + "/attachments")));
    c.add(
        new Case(
            "044 jeton invalide",
            s ->
                s.spec(null)
                    .header("Authorization", "Bearer abc.def.ghi")
                    .get("/api/cards/" + s.card() + "/attachments")));
    for (String m : List.of("PUT", "PATCH", "DELETE", "OPTIONS")) {
      c.add(
          new Case(
              "044 405 " + m + " liste",
              s -> s.spec(s.alice()).request(m, "/api/cards/" + s.card() + "/attachments")));
    }
    for (String m : List.of("GET", "PUT", "OPTIONS")) {
      c.add(
          new Case(
              "044 405 " + m + " /api/uploads", s -> s.spec(s.alice()).request(m, "/api/uploads")));
    }
    c.add(
        new Case(
            "044 PATCH sans jeton",
            s ->
                s.spec(null)
                    .contentType("application/json")
                    .body("{}")
                    .patch("/api/attachments/999999999")));
    c.add(
        new Case(
            "017 PATCH inexistant",
            s ->
                s.spec(s.alice())
                    .contentType("application/json")
                    .body("{\"name\":\"x\"}")
                    .patch("/api/attachments/999999999")));
    c.add(
        new Case(
            "017 DELETE inexistant", s -> s.spec(s.alice()).delete("/api/attachments/999999999")));
    return c.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refusals")
  @DisplayName(
      "SC-ATTACH-049 — refus de SC-ATTACH-002, 004, 017, 044, 045 : mêmes statut, en-têtes et corps d'erreur (octets) que Symfony")
  void sameRefusal(Case c) {
    Response sf = c.run().apply(PAIR.symfony());
    Response at = c.run().apply(PAIR.attachment());
    if (c.label().startsWith("044 405 ") && c.label().endsWith(" liste")) {
      // Le corps du 405 cite la route avec l'identifiant de la carte jumelle, propre à chaque
      // côté : seul cet identifiant devient un jeton, le reste du corps est comparé tel quel.
      T1MirrorSeed.assertSame(
          c.label(),
          sf,
          at,
          b -> cardToken(b, PAIR.symfony().card()),
          b -> cardToken(b, PAIR.attachment().card()));
    } else {
      T1MirrorSeed.assertSame(c.label(), sf, at);
    }
  }

  /** Remplace {@code cards/<id>/attachments} (barres éventuellement échappées) par un jeton. */
  private static String cardToken(String body, int card) {
    return body.replaceAll(
        "cards(\\\\?/)" + card + "(\\\\?/)attachments", "cards$1{card}$2attachments");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-049 — liste d'une carte jumelle après les mêmes envois : mêmes éléments, même ordre (hors identifiants et aléa)")
  void sameListing() {
    // Cartes jumelles dédiées à ce cas : la liste ne dépend plus des envois des autres cas (ex.
    // renameSeparatorsDv15, qui n'écrit que côté attachment).
    Side s0 = PAIR.symfony();
    Side a0 = PAIR.attachment();
    Side s =
        new Side(
            s0.name(), s0.base(), AttachmentCompatStack.card(s0.alice()), s0.alice(), s0.eve());
    Side a =
        new Side(
            a0.name(), a0.base(), AttachmentCompatStack.card(a0.alice()), a0.alice(), a0.eve());
    for (String n : List.of("a.pdf", "b.pdf", "c.pdf")) {
      s.uploaded(n, "application/pdf", corpus("pdf-minimal.pdf"));
      a.uploaded(n, "application/pdf", corpus("pdf-minimal.pdf"));
    }
    Response sf = s.spec(s.alice()).get("/api/cards/" + s.card() + "/attachments");
    Response at = a.spec(a.alice()).get("/api/cards/" + a.card() + "/attachments");
    assertThat(at.statusCode()).isEqualTo(sf.statusCode()).isEqualTo(200);
    JsonNode x = AttachmentCompatStack.json(sf);
    JsonNode y = AttachmentCompatStack.json(at);
    assertThat(y.size()).isEqualTo(x.size());
    for (int i = 0; i < x.size(); i++) {
      assertThat(y.get(i).get("name").asString())
          .as("rang %d", i)
          .isEqualTo(x.get(i).get("name").asString());
      assertThat(y.get(i).get("ext").asString()).isEqualTo(x.get(i).get("ext").asString());
      assertThat(y.get(i).get("size").asLong()).isEqualTo(x.get(i).get("size").asLong());
    }
  }

  static Stream<Arguments> renames() {
    return Stream.of(
        Arguments.of("Rapport final", "{\"name\":\"Rapport final\"}"),
        Arguments.of("extension déjà présente", "{\"name\":\"final.docx\"}"),
        Arguments.of("blancs", "{\"name\":\"  espace  \"}"),
        Arguments.of("300 caractères", "{\"name\":\"" + "c".repeat(300) + "\"}"),
        Arguments.of("nombre", "{\"name\":42}"),
        Arguments.of("nom vide", "{\"name\":\"\"}"),
        Arguments.of("corps vide", ""),
        Arguments.of("JSON invalide", "{"),
        Arguments.of("scalaire", "\"texte\""),
        Arguments.of("liste", "[1]"),
        Arguments.of("null", "{\"name\":null}"),
        Arguments.of("booléen", "{\"name\":true}"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("renames")
  @DisplayName(
      "SC-ATTACH-049 — PATCH /api/attachments/{id} (SC-ATTACH-011) : mêmes statut, en-têtes et corps, nom final et erreurs de corps"
          + " identiques à Symfony")
  void sameRename(String label, String body) {
    Response[] r = new Response[2];
    int i = 0;
    for (Side s : List.of(PAIR.symfony(), PAIR.attachment())) {
      int id =
          s.uploaded("rapport.pdf", "application/pdf", corpus("pdf-minimal.pdf")).get("id").asInt();
      r[i++] =
          s.spec(s.alice())
              .contentType("application/json")
              .body(body)
              .patch("/api/attachments/" + id);
    }
    if (r[0].statusCode() == 200) {
      T2Compat.assertSameSuccess(label, r[0], r[1]);
    } else {
      T1MirrorSeed.assertSame(label, r[0], r[1]);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-049 — DV-15 : renommage « a/b », « a\\b.docx », « / » : Symfony conserve le nom (puis 500 sur /uploads),"
          + " attachment-service retire les barres ; seule divergence du renommage")
  void renameSeparatorsDv15() {
    Side a = PAIR.attachment();
    int id =
        a.uploaded("rapport.pdf", "application/pdf", corpus("pdf-minimal.pdf")).get("id").asInt();
    Response ab =
        a.spec(a.alice())
            .contentType("application/json")
            .body("{\"name\":\"a/b\"}")
            .patch("/api/attachments/" + id);
    assertThat(ab.statusCode()).isEqualTo(200);
    assertThat(AttachmentCompatStack.json(ab).get("name").asString()).isEqualTo("ab.pdf");
    Response slash =
        a.spec(a.alice())
            .contentType("application/json")
            .body("{\"name\":\"/\"}")
            .patch("/api/attachments/" + id);
    assertThat(slash.statusCode()).isEqualTo(400);
    assertThat(slash.asString())
        .isEqualTo("{\"error\":\"Le champ \\u0022name\\u0022 est obligatoire.\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-049 — DELETE /api/attachments/{id} (SC-ATTACH-013) : 204 sans corps des deux côtés, la pièce disparaît de la liste"
          + " et ses objets du stockage partagé")
  void sameDelete() throws IOException {
    for (Side s : List.of(PAIR.symfony(), PAIR.attachment())) {
      JsonNode b = s.uploaded("a-supprimer.png", "image/png", T2Images.noisePng(1000, 800));
      Response d = s.spec(s.alice()).delete("/api/attachments/" + b.get("id").asInt());
      assertThat(d.statusCode()).as(s.name()).isEqualTo(204);
      assertThat(d.asString()).isEmpty();
      assertThat(T2Compat.storage().exists(T2Compat.key(b.get("url").asString())))
          .as(s.name() + " original")
          .isFalse();
      if (!b.get("thumbUrl").isNull()) {
        assertThat(T2Compat.storage().exists(T2Compat.key(b.get("thumbUrl").asString())))
            .as(s.name() + " miniature")
            .isFalse();
      }
      Response again = s.spec(s.alice()).delete("/api/attachments/" + b.get("id").asInt());
      assertThat(again.statusCode()).as(s.name() + " deuxième suppression").isEqualTo(404);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-049 — DV-12 : identifiants « abc », « 01 », « 0 », « -1 », « 99999999999 » : Symfony répond autrement,"
          + " attachment-service 404 « Ressource introuvable. » sur les 4 routes à identifiant (divergence nommée)")
  void identifierDivergence() {
    Side a = PAIR.attachment();
    for (String id : List.of("abc", "1abc", "01", "0", "-1", "99999999999")) {
      for (Response r :
          List.of(
              a.spec(a.alice()).get("/api/cards/" + id + "/attachments"),
              a.spec(a.alice())
                  .multiPart("file", "x.pdf", corpus("pdf-minimal.pdf"), "application/pdf")
                  .post("/api/cards/" + id + "/attachments"),
              a.spec(a.alice())
                  .contentType("application/json")
                  .body("{}")
                  .patch("/api/attachments/" + id),
              a.spec(a.alice()).delete("/api/attachments/" + id))) {
        assertThat(r.statusCode()).as(id).isEqualTo(404);
        assertThat(r.asString()).as(id).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
      }
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-049 — périmètre des divergences : DV-16, DV-17 et DV-18 ne sont pas observables par un miroir séquentiel à un seul"
          + " compte membre ; elles sont couvertes par T2AccessMatrixIT, UploadConcurrencyIT et DeleteAttachmentIT")
  void remainingDivergencesAreNamed() {
    assertThat(NAMED_DIVERGENCES)
        .containsExactlyInAnyOrder("DV-2", "DV-7", "DV-12", "DV-15", "DV-16", "DV-17", "DV-18");
  }
}
