package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.S3Mock;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;

/** SC-ATTACH-061 — inspection, pilote S3 (émulateur). */
class InspectStorageIT extends InspectStorageContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  @Test
  @DisplayName("SC-ATTACH-061 S3 : type et taille du stockage, sans troncature")
  void typeOfTheStorage() {
    String type = "application/x-sentinelle-" + "a".repeat(150);
    String key = T1Data.key("long.bin");
    try (S3Client s3 = S3Mock.client()) {
      s3.putObject(
          b -> b.bucket(T1Data.BUCKET).key(T1Data.PREFIX + key).contentType(type),
          RequestBody.fromString("abcd"));
    }
    Resp r = inspect(List.of(key));
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    JsonNode object = r.json().get("objects").get(key);
    assertThat(object.get("type").asString()).isEqualTo(type);
    assertThat(object.get("size").asLong()).isEqualTo(4);
  }
}
