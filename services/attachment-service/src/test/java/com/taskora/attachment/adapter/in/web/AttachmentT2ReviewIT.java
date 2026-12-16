package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2Tmp;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Cas de la revue T2 (m10) sur l'application réelle : corps urlencodé (B1), substitut UTF-16 isolé
 * (M1), bornes du multipart (M2), corps de renommage de plus de 8 Mio (DV-19) et clés hors motif à
 * la suppression (DV-20).
 */
@ExtendWith(OutputCaptureExtension.class)
class AttachmentT2ReviewIT extends T2WebTestBase {
  private static final String FORM = "application/x-www-form-urlencoded";
  private static final String TOKEN_NOT_FOUND = "JWT Token not found";
  private static final int MIB = 1024 * 1024;
  // Décroissant : les lignes créées par l'API prennent les identifiants au-dessus du maximum.
  private static final AtomicInteger IDS = new AtomicInteger(97_100);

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

  private int newAttachment() {
    int id = IDS.decrementAndGet();
    T2Data.attachmentBy(id, T2Data.CARD, "rapport.pdf", newKey(), T2Data.ALICE);
    return id;
  }

  private static String newKey() {
    return "2026/12/" + Sentinels.hex(16) + "/rapport.pdf";
  }

  private Resp patchForm(String token, int id, String body) {
    return T2Http.body(
        port, "PATCH", attachment(id), token, FORM, body.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Envoie les en-têtes seuls, avec {@code Expect: 100-continue}, et rend la première ligne de
   * statut : Tomcat n'émet {@code 100} qu'à la première lecture du corps.
   */
  private String firstStatusLine(String method, int id, String token) throws IOException {
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
      s.setSoTimeout(20_000);
      OutputStream out = s.getOutputStream();
      out.write(
          (method
                  + " "
                  + attachment(id)
                  + " HTTP/1.1\r\nHost: taskora.exemple.test\r\n"
                  + (token == null ? "" : "Authorization: Bearer " + token + "\r\n")
                  + "Content-Type: "
                  + FORM
                  + "\r\nContent-Length: 1000\r\nExpect: 100-continue\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.flush();
      InputStream in = s.getInputStream();
      StringBuilder line = new StringBuilder();
      int c;
      while ((c = in.read()) != -1 && c != '\r') {
        line.append((char) c);
      }
      return line.toString();
    }
  }

  // --- B1

  @ParameterizedTest
  @ValueSource(strings = {"a=%zz", "{\"name\":\"nouveau\"}", "a=1&b=2", ""})
  @DisplayName("SC-ATTACH-044 — PATCH urlencodé sans jeton : 401 Lexik, ligne inchangée (B1)")
  void urlencodedPatchWithoutToken(String body) {
    int id = newAttachment();
    Map<String, Object> before = T2Data.row(id);
    Resp r = patchForm(null, id, body);
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.json().get("message").asString()).isEqualTo(TOKEN_NOT_FOUND);
    assertThat(T2Data.row(id)).isEqualTo(before);
  }

  @ParameterizedTest
  @ValueSource(strings = {"a=%zz", "a=1&b=2", ""})
  @DisplayName("SC-ATTACH-044 — DELETE urlencodé sans jeton : 401 Lexik, ligne conservée (B1)")
  void urlencodedDeleteWithoutToken(String body) {
    int id = newAttachment();
    Resp r =
        T2Http.body(
            port, "DELETE", attachment(id), null, FORM, body.getBytes(StandardCharsets.UTF_8));
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.json().get("message").asString()).isEqualTo(TOKEN_NOT_FOUND);
    assertThat(T2Data.row(id)).isNotNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-044 — PATCH urlencodé avec jeton : le corps est lu comme JSON, 200 et ligne renommée (B1)")
  void urlencodedPatchWithTokenIsReadAsJson() {
    int id = newAttachment();
    Resp r = patchForm(T2Data.token(T2Data.ALICE), id, "{\"name\":\"nouveau\"}");
    assertThat(r.status()).as(r.text()).isEqualTo(200);
    assertThat(r.json().get("name").asString()).isEqualTo("nouveau.pdf");
    assertThat(T2Data.row(id).get("name")).isEqualTo("nouveau.pdf");
  }

  @ParameterizedTest
  @ValueSource(strings = {"a=%zz", "name=nouveau"})
  @DisplayName(
      "SC-ATTACH-044 — PATCH urlencodé avec jeton et corps non JSON : 400 « JSON invalide. », ligne inchangée (B1)")
  void urlencodedPatchWithTokenAndFormBody(String body) {
    int id = newAttachment();
    Map<String, Object> before = T2Data.row(id);
    assertJsonError(patchForm(T2Data.token(T2Data.ALICE), id, body), 400, INVALID_JSON);
    assertThat(T2Data.row(id)).isEqualTo(before);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PATCH", "DELETE"})
  @Timeout(60)
  @DisplayName(
      "SC-ATTACH-044 — corps urlencodé annoncé sans jeton : 401 sans 100 Continue, aucun octet de corps lu avant"
          + " l'authentification (B1)")
  void noBodyReadBeforeAuthentication(String method) throws IOException {
    assertThat(firstStatusLine(method, newAttachment(), null)).startsWith("HTTP/1.1 401");
  }

  @Test
  @Timeout(60)
  @DisplayName(
      "SC-ATTACH-044 — témoin : le même PATCH avec jeton reçoit 100 Continue, la sonde voit bien la lecture du corps")
  void bodyIsReadOnceAuthorized() throws IOException {
    assertThat(firstStatusLine("PATCH", newAttachment(), T2Data.token(T2Data.ALICE)))
        .startsWith("HTTP/1.1 100");
  }

  // --- M1

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"name\":\"a\\ud800b\"}",
        "{\"name\":\"a\\udc00b\"}",
        "{\"name\":\"a\\udc00\\ud800b\"}",
        "{\"name\":\"ok\",\"cl\\ud800\":1}",
        "{\"\\udc00\":1,\"name\":\"ok\"}",
        "{\"name\":\"ok\",\"autre\":[\"\\udfff\"]}",
        "{\"name\":\"a\\ud800b\",\"name\":\"ok\"}"
      })
  @DisplayName(
      "SC-ATTACH-047 — substitut UTF-16 isolé dans une valeur ou une clé : 400 « JSON invalide. », ligne et activité"
          + " inchangées (M1)")
  void loneSurrogateIsInvalidJson(String json) {
    int id = newAttachment();
    Map<String, Object> before = T2Data.row(id);
    long activities = T2Data.activityCount();
    assertJsonError(patch(T2Data.ALICE, id, json), 400, INVALID_JSON);
    assertThat(T2Data.row(id)).isEqualTo(before);
    assertThat(T2Data.activityCount()).isEqualTo(activities);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"name\":\"a\\ud83d\\ude00b\"}", "{\"name\":\"a\uD83D\uDE00b\"}"})
  @DisplayName("SC-ATTACH-047 — paire de substituts valide (emoji), échappée ou brute : 200 (M1)")
  void validSurrogatePair(String json) {
    int id = newAttachment();
    Resp r = patch(T2Data.ALICE, id, json);
    assertThat(r.status()).as(r.text()).isEqualTo(200);
    assertThat(r.json().get("name").asString()).isEqualTo("a\uD83D\uDE00b.pdf");
    assertThat(T2Data.row(id).get("name")).isEqualTo("a\uD83D\uDE00b.pdf");
  }

  // --- M2

  private static Part other(int i) {
    return Part.file("autre" + i, "autre" + i + ".txt", "text/plain", ascii("autre"));
  }

  private Resp postParts(List<Part> parts) {
    return T2Http.multipart(port, attachmentsOf(T2Data.CARD), T2Data.token(T2Data.ALICE), parts);
  }

  @Test
  @Timeout(180)
  @DisplayName(
      "SC-ATTACH-045 — 100 000 parties « file » : 400 « Fichier manquant… » en temps borné, ni ligne, ni objet, ni"
          + " fichier temporaire (M2)")
  void hundredThousandParts() {
    long rows = T2Data.attachmentCount();
    Set<String> keys = storage().keys();
    Set<String> tmp = T2Tmp.snapshot();
    List<Part> parts =
        Collections.nCopies(100_000, Part.file("file", "a.txt", "text/plain", ascii("a")));
    Instant start = Instant.now();
    Resp r = postParts(parts);
    assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(60));
    assertJsonError(r, 400, MISSING_FILE);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T2Tmp.snapshot()).isEqualTo(tmp);
  }

  @Test
  @DisplayName("SC-ATTACH-045 — « file » après 20 autres fichiers : ignoré, 400, aucune ligne (M2)")
  void fileAfterTwentyOtherFiles() {
    long rows = T2Data.attachmentCount();
    List<Part> parts = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      parts.add(other(i));
    }
    parts.add(Part.file("file", "tard.txt", "text/plain", ascii("texte")));
    assertJsonError(postParts(parts), 400, MISSING_FILE);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
  }

  @Test
  @DisplayName("SC-ATTACH-045 — témoin : « file » en vingtième fichier, après 19 autres : 201 (M2)")
  void fileAsTwentiethFile() {
    List<Part> parts = new ArrayList<>();
    for (int i = 0; i < 19; i++) {
      parts.add(other(i));
    }
    parts.add(Part.file("file", "vingtieme.txt", "text/plain", ascii("texte")));
    Resp r = postParts(parts);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    assertThat(r.json().get("name").asString()).isEqualTo("vingtieme.txt");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-045 — « file » puis 30 autres fichiers : 201 avec le premier fichier (M2)")
  void fileThenThirtyFiles() {
    List<Part> parts = new ArrayList<>();
    parts.add(Part.file("file", "premier.txt", "text/plain", ascii("premier")));
    for (int i = 0; i < 30; i++) {
      parts.add(other(i));
    }
    Resp r = postParts(parts);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    assertThat(r.json().get("name").asString()).isEqualTo("premier.txt");
    assertThat(storage().read(keyOf(r.json().get("url").asString()))).isEqualTo(ascii("premier"));
  }

  private Resp postWithPartHeaderOf(int padding) {
    String body =
        "--limite\r\nContent-Disposition: form-data; name=\"file\"; filename=\"h.txt\"\r\nX-Pad: "
            + "a".repeat(padding)
            + "\r\nContent-Type: text/plain\r\n\r\ntexte\r\n--limite--\r\n";
    return T2Http.body(
        port,
        "POST",
        attachmentsOf(T2Data.CARD),
        T2Data.token(T2Data.ALICE),
        "multipart/form-data; boundary=limite",
        body.getBytes(StandardCharsets.US_ASCII));
  }

  @Test
  @DisplayName("SC-ATTACH-045 — en-tête de partie de plus de 64 Kio : 400, aucune ligne (M2)")
  void oversizedPartHeader() {
    long rows = T2Data.attachmentCount();
    assertJsonError(postWithPartHeaderOf(65 * 1024), 400, MISSING_FILE);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
  }

  @Test
  @DisplayName("SC-ATTACH-045 — témoin : en-tête de partie de 32 Kio : 201 (M2)")
  void acceptedPartHeader() {
    assertThat(postWithPartHeaderOf(32 * 1024).status()).isEqualTo(201);
  }

  // --- DV-19

  private static String renameBodyOf(int size) {
    String json = "{\"name\":\"gros\"}";
    return json + " ".repeat(size - json.length());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — PATCH avec un JSON valide de 8 Mio + 1 octet : 400 « JSON invalide. », ligne et activité"
          + " inchangées (DV-19)")
  void renameBodyOverEightMebibytes() {
    int id = newAttachment();
    Map<String, Object> before = T2Data.row(id);
    long activities = T2Data.activityCount();
    assertJsonError(patch(T2Data.ALICE, id, renameBodyOf(8 * MIB + 1)), 400, INVALID_JSON);
    assertThat(T2Data.row(id)).isEqualTo(before);
    assertThat(T2Data.activityCount()).isEqualTo(activities);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — témoin : PATCH avec un JSON valide de 8 Mio exactement : 200 (DV-19)")
  void renameBodyOfEightMebibytes() {
    int id = newAttachment();
    Resp r = patch(T2Data.ALICE, id, renameBodyOf(8 * MIB));
    assertThat(r.status()).as(r.text()).isEqualTo(200);
    assertThat(T2Data.row(id).get("name")).isEqualTo("gros.pdf");
  }

  // --- DV-20

  private static Path createObject(String key) throws IOException {
    Path path = T2Storage.local().localPath(key).normalize();
    Files.createDirectories(path.getParent());
    return Files.write(path, ascii("objet"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — miniature « ../x » et aperçu hors motif en base : 204, ces objets restent au stockage, WARN"
          + " avec leur nombre seulement (DV-20)")
  void malformedKeysAreLeftInPlace(CapturedOutput output) throws IOException {
    String mark = Sentinels.hex(8);
    String thumbKey = "../x-" + mark;
    String previewKey = "hors-motif-" + mark + ".txt";
    String storageKey = newKey();
    Path outside = createObject(thumbKey);
    Path inside = createObject(previewKey);
    Path original = createObject(storageKey);
    try {
      int id = IDS.decrementAndGet();
      T2Data.attachmentBy(
          id, T2Data.CARD, "rapport.pdf", storageKey, T2Data.ALICE, thumbKey, previewKey);
      int offset = output.getAll().length();
      Resp r = deleteAs(T2Data.ALICE, id);
      assertThat(r.status()).isEqualTo(204);
      assertThat(T2Data.row(id)).isNull();
      assertThat(outside).exists();
      assertThat(inside).exists();
      assertThat(original).as("la clé conforme est supprimée").doesNotExist();

      String logs = output.getAll().substring(offset);
      List<String> warnings =
          logs.lines().filter(l -> l.contains("WARN") && l.contains("keyCount")).toList();
      assertThat(warnings).hasSize(1);
      Matcher count = Pattern.compile("keyCount=(\\d+)\\s*$").matcher(warnings.getFirst());
      assertThat(count.find()).as("le message finit par le nombre").isTrue();
      assertThat(count.group(1)).isEqualTo("2");
      assertThat(logs)
          .doesNotContain(mark)
          .doesNotContain("../x")
          .doesNotContain("hors-motif")
          .doesNotContain(storageKey);
    } finally {
      Files.deleteIfExists(outside);
      Files.deleteIfExists(inside);
    }
  }
}
