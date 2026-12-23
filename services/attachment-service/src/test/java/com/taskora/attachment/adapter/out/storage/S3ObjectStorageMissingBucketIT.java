package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.support.S3Mock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-061 — pilote S3 (s3mock) : un compartiment inexistant est une erreur, jamais « absent
 * ».
 */
class S3ObjectStorageMissingBucketIT {
  private static final String DIR = "2026/12/0123456789abcdef0123456789abcdef";
  private static final StorageKey KEY = StorageKey.of(DIR + "/absent.pdf");

  private static S3ObjectStorage storage(String bucket) {
    return new S3ObjectStorage(
        S3StorageSettings.of(
            bucket,
            S3Mock.REGION,
            S3Mock.TEST_KEY_ID,
            S3Mock.TEST_SECRET,
            S3Mock.endpoint(),
            "pref/",
            null),
        new IcuAsciiSlugger());
  }

  @Test
  @DisplayName("SC-ATTACH-061 S3 : compartiment inexistant → StorageUnavailableException")
  void missingBucket() {
    try (S3ObjectStorage storage = storage("compartiment-absent")) {
      assertThatThrownBy(() -> storage.info(KEY))
          .isInstanceOfSatisfying(
              StorageUnavailableException.class,
              e -> {
                assertThat(e.operation()).isEqualTo("info");
                assertThat(e.getMessage()).doesNotContain(DIR);
              });
    }
  }

  @Test
  @DisplayName("SC-ATTACH-061 S3 : compartiment sain, clé absente → vide (garde-fou)")
  void absentKeyInHealthyBucket() {
    S3Mock.bucket("compartiment-sain");
    try (S3ObjectStorage storage = storage("compartiment-sain")) {
      assertThat(storage.info(KEY)).isEmpty();
    }
  }
}
