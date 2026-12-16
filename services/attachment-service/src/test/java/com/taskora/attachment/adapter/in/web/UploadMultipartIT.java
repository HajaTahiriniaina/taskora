package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-045 (critique) — corps multipart et nom envoyé, sur les deux routes de téléversement
 * ({@code POST /api/cards/{id}/attachments} et {@code POST /api/uploads}) : nom réduit comme {@code
 * php_ap_basename} puis {@code StorageKeyFactory}, {@code file[]} refusé, deux parties {@code file}
 * (la dernière, à confirmer par le miroir), corps non multipart ou absent refusé.
 */
class UploadMultipartIT extends T2WebTestBase {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new java.util.LinkedHashMap<>(localDriver());
    o.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "4");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private String route(String which) {
    return "card".equals(which) ? attachmentsOf(T2Data.CARD) : "/api/uploads";
  }

  private Resp send(String which, List<Part> parts) {
    return T2Http.multipart(port, route(which), T2Data.token(T2Data.ALICE), parts);
  }

  private JsonNode stored(
      String which, String sent, String corpusFile, String mime, String reduced) {
    Resp r = send(which, List.of(Part.file("file", sent, mime, corpus(corpusFile))));
    assertThat(r.status()).as("%s : %s", sent, r.text()).isEqualTo(201);
    JsonNode b = r.json();
    assertStoredAs(b, reduced);
    assertThat(storage().exists(keyOf(b.get("url").asString()))).isTrue();
    return b;
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName(
      "SC-ATTACH-045 — nom client réduit après le dernier « / » ou « \\ » : dossier/sous/b.pdf → b.pdf,"
          + " C:\\x\\c.pdf → c.pdf")
  void directoriesAreDropped(String which) {
    JsonNode a = stored(which, "dossier/sous/b.pdf", "pdf-minimal.pdf", "application/pdf", "b.pdf");
    assertThat(a.get("name").asString()).isEqualTo("b.pdf");
    assertThat(a.get("url").asString()).endsWith("/b.pdf");
    JsonNode b = stored(which, "C:\\x\\c.pdf", "pdf-minimal.pdf", "application/pdf", "c.pdf");
    assertThat(b.get("name").asString()).isEqualTo("c.pdf");
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName("SC-ATTACH-045 — NUL dans le nom envoyé : retiré (nul\\u0000.txt → nul.txt)")
  void nulIsRemoved(String which) {
    assertThat(
            stored(which, "nul\u0000.txt", "texte-utf8.txt", "text/plain", "nul\u0000.txt")
                .get("name")
                .asString())
        .isEqualTo("nul.txt");
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName("SC-ATTACH-045 — blancs seuls → « fichier », .htaccess conservé")
  void blankAndDotFiles(String which) {
    assertThat(stored(which, "   ", "texte-utf8.txt", "text/plain", "   ").get("name").asString())
        .isEqualTo("fichier");
    assertThat(
            stored(which, ".htaccess", "texte-utf8.txt", "text/plain", ".htaccess")
                .get("name")
                .asString())
        .isEqualTo(".htaccess");
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName(
      "SC-ATTACH-045 — « Échéancier été.xlsx » : nom conservé, clé translittérée, type tableur")
  void accentedName(String which) {
    JsonNode b =
        stored(
            which,
            "Échéancier été.xlsx",
            "classeur.xlsx",
            "application/octet-stream",
            "Échéancier été.xlsx");
    assertThat(b.get("name").asString()).isEqualTo("Échéancier été.xlsx");
    assertThat(b.get("mime").asString())
        .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName(
      "SC-ATTACH-045 — nom de 300 caractères : tronqué à 255 points de code, clé dans le motif ;"
          + " 130 caractères sans extension : base de clé limitée à 100")
  void longNames(String which) {
    String long300 = "n".repeat(296) + ".txt";
    JsonNode a = stored(which, long300, "texte-utf8.txt", "text/plain", long300);
    assertThat(a.get("name").asString().codePointCount(0, a.get("name").asString().length()))
        .isEqualTo(255);
    String long130 = "m".repeat(130);
    JsonNode b = stored(which, long130, "texte-utf8.txt", "text/plain", long130);
    assertThat(b.get("name").asString()).isEqualTo(long130);
    String key = keyOf(b.get("url").asString());
    assertThat(key.substring(key.lastIndexOf('/') + 1)).hasSizeLessThanOrEqualTo(100 + 11);
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName(
      "SC-ATTACH-045 — champ « file[] » : 400 « Fichier manquant ou trop volumineux (100 Mo max). »")
  void arrayFieldRefused(String which) {
    Set<String> keys = storage().keys();
    Resp r =
        send(
            which,
            List.of(Part.file("file[]", "x.pdf", "application/pdf", corpus("pdf-minimal.pdf"))));
    assertJsonError(r, 400, MISSING_FILE);
    assertThat(storage().keys()).isEqualTo(keys);
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName(
      "SC-ATTACH-045 — deux parties « file » : la dernière est retenue (à confirmer par le miroir)")
  void lastPartWins(String which) {
    Resp r =
        send(
            which,
            List.of(
                Part.file("file", "premier.pdf", "application/pdf", corpus("pdf-minimal.pdf")),
                Part.file("file", "dernier.txt", "text/plain", corpus("texte-utf8.txt"))));
    assertThat(r.status()).isEqualTo(201);
    assertThat(r.json().get("name").asString()).isEqualTo("dernier.txt");
  }

  @ParameterizedTest(name = "route {0}")
  @ValueSource(strings = {"card", "upload"})
  @DisplayName(
      "SC-ATTACH-045 — Content-Type non multipart ou corps absent : 400 « Fichier manquant ou trop"
          + " volumineux (100 Mo max). »")
  void notMultipart(String which) {
    String token = T2Data.token(T2Data.ALICE);
    assertJsonError(
        T2Http.body(
            port, "POST", route(which), token, "application/json", "{\"file\":\"x\"}".getBytes()),
        400,
        MISSING_FILE);
    assertJsonError(
        T2Http.body(port, "POST", route(which), token, "text/plain", "x".getBytes()),
        400,
        MISSING_FILE);
    assertJsonError(
        T2Http.body(port, "POST", route(which), token, null, new byte[0]), 400, MISSING_FILE);
  }
}
