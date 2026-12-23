package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T2Storage;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-064 — miniature, pilote local. */
class EnsureThumbnailIT extends EnsureThumbnailContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }
}
