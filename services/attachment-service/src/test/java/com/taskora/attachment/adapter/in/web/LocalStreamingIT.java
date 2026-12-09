package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T1Data;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-040 — flux de 100 Mio, pilote local. */
@Tag("volume")
class LocalStreamingIT extends StreamingContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
  }

  @Override
  protected T1Data.Store store() {
    return T1Data.local();
  }
}
