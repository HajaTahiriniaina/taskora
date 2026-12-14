package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T1Data;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-040 — flux de 100 Mio, pilote S3 (s3mock). */
@Tag("volume")
class S3StreamingIT extends StreamingContract {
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
}
