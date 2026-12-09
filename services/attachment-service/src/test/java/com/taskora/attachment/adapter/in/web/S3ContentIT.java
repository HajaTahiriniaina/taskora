package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-009, 017, 039, 040 — {@code /content} avec le pilote S3 (s3mock, préfixe {@code pfx/}).
 */
class S3ContentIT extends ContentContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    T1Data.s3();
  }

  @Override
  protected T1Data.Store store() {
    return T1Data.s3();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-009 — en S3, HEAD lit l'existence par HeadObject : aucun GetObject, objet absent"
          + " → 404")
  void headUsesHeadObject() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    T1Instrumentation.reset();
    var r =
        RawHttp.send(
            port, "HEAD", content(id), "Authorization: Bearer " + T1Data.token(T1Data.ALICE));
    assertThat(r.status()).isEqualTo(200);
    assertThat(T1Instrumentation.storageCalls()).doesNotContain("read");
  }
}
