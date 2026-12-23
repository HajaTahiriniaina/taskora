package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** SC-ATTACH-061 — inspection, pilote local (types bureautiques affinés, DV-7). */
class InspectStorageLocalIT extends InspectStorageContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @Test
  @DisplayName("SC-ATTACH-061 local : .docx, .xlsx, .odt et .doc ont leur type officiel")
  void officeTypes() throws IOException {
    byte[] ole =
        Arrays.copyOf(
            new byte[] {
              (byte) 0xD0,
              (byte) 0xCF,
              0x11,
              (byte) 0xE0,
              (byte) 0xA1,
              (byte) 0xB1,
              0x1A,
              (byte) 0xE1
            },
            2048);
    Map<String, byte[]> files = new LinkedHashMap<>();
    Map<String, String> expected = new LinkedHashMap<>();
    add(
        files,
        expected,
        "a.docx",
        corpus("document.docx"),
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    add(
        files,
        expected,
        "a.xlsx",
        corpus("classeur.xlsx"),
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    add(files, expected, "a.odt", corpus("texte.odt"), "application/vnd.oasis.opendocument.text");
    add(files, expected, "a.doc", ole, "application/msword");
    files.forEach(storage().store()::put);

    Resp r = inspect(List.copyOf(files.keySet()));

    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    JsonNode objects = r.json().get("objects");
    expected.forEach(
        (key, type) -> assertThat(objects.get(key).get("type").asString()).as(key).isEqualTo(type));
  }

  private static byte[] corpus(String name) throws IOException {
    return Files.readAllBytes(PhpOracle.corpus(name));
  }

  private static void add(
      Map<String, byte[]> files,
      Map<String, String> expected,
      String name,
      byte[] bytes,
      String type) {
    String key = T1Data.key(name);
    files.put(key, bytes);
    expected.put(key, type);
  }
}
