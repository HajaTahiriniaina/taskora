package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T2Storage;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-062 — libération, pilote S3 (émulateur). */
class ReleaseStorageS3IT extends ReleaseStorageContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }
}
