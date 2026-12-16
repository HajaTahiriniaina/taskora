package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T2Storage;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-013 — émulateur S3. */
class DeleteAttachmentS3IT extends DeleteAttachmentContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }
}
