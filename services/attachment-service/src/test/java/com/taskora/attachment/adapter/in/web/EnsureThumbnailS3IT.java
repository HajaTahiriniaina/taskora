package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4Data;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-064 — miniature, pilote S3 (émulateur). */
class EnsureThumbnailS3IT extends EnsureThumbnailContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  @Test
  @DisplayName("SC-ATTACH-064 S3 : objet image/webp avec le cache et le chiffrement de Symfony")
  void objectOptions() {
    T4Data.Pic pic = T4Data.png(storage().store());
    Resp r = ensure(pic.id());
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    T2Storage.S3Options options = storage().s3Options(r.json().get("thumbKey").asString());
    assertThat(options.contentType()).isEqualTo("image/webp");
    assertThat(options.cacheControl()).isEqualTo("public, max-age=31536000, immutable");
    assertThat(options.serverSideEncryption()).isEqualTo("AES256");
  }
}
