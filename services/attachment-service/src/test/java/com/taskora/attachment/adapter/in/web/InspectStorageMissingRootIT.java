package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-061 — inspection alors que la racine locale a disparu (volume retiré). */
@ExtendWith(OutputCaptureExtension.class)
class InspectStorageMissingRootIT extends T4WebTestBase {
  private static final Path ROOT = createRoot();

  private static Path createRoot() {
    try {
      return Files.createTempDirectory("racine-inspect-");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("ATTACHMENT_LOCAL_DIR", ROOT::toString);
    configure(r, o);
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 racine saine : clé absente → null ; racine disparue → 500 ; ni clé ni chemin"
          + " dans les journaux")
  void rootDisappears(CapturedOutput output) throws IOException {
    String key = T1Data.key("secret-racine.pdf");
    Resp healthy = inspect(List.of(key));
    assertThat(healthy.status()).as("corps %s", healthy.text()).isEqualTo(200);
    assertThat(healthy.json().get("objects").get(key).isNull()).isTrue();

    Files.delete(ROOT);
    try {
      assertJsonError(inspect(List.of(key)), 500, INTERNAL);
    } finally {
      Files.createDirectories(ROOT);
    }
    assertThat(output.getAll())
        .doesNotContain(key)
        .doesNotContain("secret-racine")
        .doesNotContain(ROOT.getFileName().toString() + "/");
  }
}
