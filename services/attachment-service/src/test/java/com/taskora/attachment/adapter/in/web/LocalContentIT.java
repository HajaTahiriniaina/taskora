package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T1Data;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-009, 017, 039 — {@code /content} avec le pilote local (contrat de {@link
 * ContentContract}).
 */
class LocalContentIT extends ContentContract {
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
