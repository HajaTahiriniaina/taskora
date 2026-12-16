package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T2Storage;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@link AttachmentPreviewContract} avec l'émulateur S3. */
class AttachmentPreviewS3IT extends AttachmentPreviewContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }
}
