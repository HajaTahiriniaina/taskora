package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T2Storage;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@link PreviewStorageFailureContract}, pilote local. */
class PreviewStorageFailureIT extends PreviewStorageFailureContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }
}
