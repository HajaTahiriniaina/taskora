package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.domain.model.PhpJsonEncoder;
import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-004 — {@code POST /api/uploads} (texte riche) : 201 {@code {url,name,mime,size,image}}
 * aux octets de {@code json_encode(…, 15)}, aucun contrôle de tableau (E6), 401 Lexik sans jeton,
 * aucune ligne {@code attachment}, aucune activité, aucune miniature.
 */
class UploadRichTextFileIT extends T2WebTestBase {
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

  private static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-004 — 201 : {url,name,mime,size,image} dans cet ordre, octets de json_encode (options 15),"
          + " objet écrit, aucune ligne attachment, aucune activité")
  void nominal() {
    long rows = T2Data.attachmentCount();
    long acts = T2Data.activityCount();
    Set<String> before = storage().keys();
    byte[] pdf = corpus("pdf-minimal.pdf");
    Resp r = postUpload(T2Data.ALICE, "Échéancier été/2.pdf", "application/pdf", pdf);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    String url = r.json().get("url").asString();
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("url", url);
    expected.put("name", "2.pdf");
    expected.put("mime", "application/pdf");
    expected.put("size", (long) pdf.length);
    expected.put("image", false);
    assertThat(r.text()).isEqualTo(PhpJsonEncoder.encode(expected));
    String key = assertStoredAs(r.json(), "2.pdf");
    assertThat(storage().read(key)).isEqualTo(pdf);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(storage().keys()).hasSize(before.size() + 1).contains(key);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-004 — image valide (PNG) : image true ; image de 1000 × 800 : aucune miniature écrite (un"
          + " seul objet)")
  void imageWithoutThumbnail() {
    Set<String> before = storage().keys();
    byte[] png = T2Images.png(1000, 800);
    Resp r = postUpload(T2Data.ALICE, "grande.png", "image/png", png);
    assertThat(r.status()).isEqualTo(201);
    assertThat(r.json().get("image").asBoolean()).isTrue();
    assertThat(r.json().get("mime").asString()).isEqualTo("image/png");
    assertThat(r.json().has("thumbUrl")).isFalse();
    Set<String> after = storage().keys();
    assertThat(after).hasSize(before.size() + 1).containsAll(before);
    Set<String> added = new java.util.HashSet<>(after);
    added.removeAll(before);
    assertThat(added).containsExactly(keyOf(r.json().get("url").asString()));
    assertThat(added).noneMatch(k -> k.endsWith("thumb.webp"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-004 — aucun contrôle de tableau (E6) : Eve, étrangère à tout tableau, reçoit 201")
  void noBoardCheck() {
    Resp r = postUpload(T2Data.EVE, "eve.pdf", "application/pdf", corpus("pdf-minimal.pdf"));
    assertThat(r.status()).isEqualTo(201);
  }

  @Test
  @DisplayName("SC-ATTACH-004 — sans jeton : 401 Lexik « JWT Token not found », rien d'écrit")
  void noToken() {
    Set<String> before = storage().keys();
    T1Instrumentation.reset();
    Resp r =
        T2Http.multipart(
            port,
            "/api/uploads",
            null,
            List.of(Part.file("file", "x.pdf", "application/pdf", corpus("pdf-minimal.pdf"))));
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.text()).isEqualTo("{\"code\":401,\"message\":\"JWT Token not found\"}");
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(storage().keys()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-004 — jeton expiré ou falsifié : 401 Lexik, rien d'écrit, le corps n'est pas lu")
  void badTokens() {
    String email = com.taskora.attachment.support.T1Data.email(T2Data.ALICE);
    Set<String> before = storage().keys();
    for (String[] c :
        new String[][] {
          {com.taskora.attachment.support.Jwt.expired(email), "Expired JWT Token"},
          {com.taskora.attachment.support.Jwt.tampered(email), "Invalid JWT Token"}
        }) {
      Resp r =
          T2Http.multipart(
              port,
              "/api/uploads",
              c[0],
              List.of(Part.file("file", "x.pdf", "application/pdf", corpus("pdf-minimal.pdf"))));
      assertThat(r.status()).isEqualTo(401);
      assertThat(r.text()).isEqualTo("{\"code\":401,\"message\":\"" + c[1] + "\"}");
    }
    assertThat(storage().keys()).isEqualTo(before);
  }
}
