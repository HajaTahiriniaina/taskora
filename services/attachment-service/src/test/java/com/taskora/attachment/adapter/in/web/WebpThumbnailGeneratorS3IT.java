package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.support.T2Storage;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-005 — miniatures, émulateur S3 (options de la miniature : image/webp, immuable,
 * AES256).
 */
class WebpThumbnailGeneratorS3IT extends WebpThumbnailGeneratorContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }
}
