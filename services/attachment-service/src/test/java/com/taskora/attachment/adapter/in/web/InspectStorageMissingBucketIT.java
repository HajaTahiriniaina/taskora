package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4WebTestBase;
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

/** SC-ATTACH-061 — inspection d'un compartiment S3 inexistant. */
@ExtendWith(OutputCaptureExtension.class)
class InspectStorageMissingBucketIT extends T4WebTestBase {
  private static final String BUCKET = "compartiment-absent";

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(s3Driver(false));
    o.put("AWS_S3_BUCKET", () -> BUCKET);
    configure(r, o);
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 compartiment inexistant → 500, jamais null ; aucune clé dans les journaux")
  void missingBucket(CapturedOutput output) {
    String key = T1Data.key("secret-compartiment.pdf");
    Resp r = inspect(List.of(key));
    assertJsonError(r, 500, INTERNAL);
    assertThat(output.getAll())
        .doesNotContain(key)
        .doesNotContain("secret-compartiment")
        .doesNotContain(key.substring(8, 40));
  }
}
