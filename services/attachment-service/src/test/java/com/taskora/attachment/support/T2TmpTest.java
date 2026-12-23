package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Filtre de l'instantané des fichiers temporaires (SC-ATTACH-052). */
class T2TmpTest {
  private static final String NATIVE_PREFIX =
      "webp-imageio-0.11.0-9d482680-5085-4a8b-a8fd-09137f571c86-libwebp-imageio";

  @ParameterizedTest
  @ValueSource(
      strings = {
        NATIVE_PREFIX + ".so",
        NATIVE_PREFIX + ".so.lck",
        NATIVE_PREFIX + ".dylib",
        NATIVE_PREFIX + ".dylib.lck"
      })
  @DisplayName("SC-ATTACH-052 — la bibliothèque native WebP et son verrou ne sont pas des traces")
  void nativeLibraryAndLockAreIgnored(String name) {
    assertThat(T2Tmp.isUploadTrace(name)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "thumb1234567890.webp",
        "upload1234567890.tmp",
        "upload1234567890.tmp.lck",
        "thumb1234567890.webp.lck",
        "webp-imageio-upload.lck",
        NATIVE_PREFIX + ".so.upload.lck"
      })
  @DisplayName("SC-ATTACH-052 — les fichiers d'envoi et les autres verrous restent détectés")
  void uploadTracesStayDetected(String name) {
    assertThat(T2Tmp.isUploadTrace(name)).isTrue();
  }
}
