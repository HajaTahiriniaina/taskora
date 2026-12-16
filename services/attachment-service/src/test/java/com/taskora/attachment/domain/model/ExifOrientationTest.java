package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Images;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-005 — orientation EXIF (balise 0x0112) lue par un analyseur pur des segments APP1/TIFF
 * (A-ATT-21) : valeur de la balise, 1 si elle est absente ou illisible, sans lire le reste du
 * fichier.
 */
class ExifOrientationTest {
  private static int read(byte[] bytes) throws IOException {
    return ExifOrientation.read(new ByteArrayInputStream(bytes));
  }

  @ParameterizedTest(name = "orientation {0}")
  @ValueSource(ints = {1, 3, 6, 8})
  @DisplayName("SC-ATTACH-005 — orientation d'un APP1 Exif big-endian : valeur de la balise")
  void bigEndian(int orientation) throws IOException {
    assertThat(read(T2Images.withOrientation(T2Images.jpeg(32, 24), orientation)))
        .isEqualTo(orientation);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — JPEG du corpus (APP1 little-endian orientation 6, puis APP1 de 60 Kio avant SOF0) : 6")
  void littleEndianCorpus() throws IOException {
    assertThat(read(Files.readAllBytes(PhpOracle.corpus("jpeg-exif.jpg")))).isEqualTo(6);
  }

  @Test
  @DisplayName("SC-ATTACH-005 — JPEG sans Exif, PNG et flux vide ou tronqué : 1")
  void absentOrUnreadable() throws IOException {
    assertThat(read(Files.readAllBytes(PhpOracle.corpus("jpeg-sans-exif.jpg")))).isEqualTo(1);
    assertThat(read(T2Images.png(8, 8))).isEqualTo(1);
    assertThat(read(new byte[0])).isEqualTo(1);
    assertThat(read(new byte[] {(byte) 0xFF, (byte) 0xD8})).isEqualTo(1);
    byte[] exif = T2Images.withOrientation(T2Images.jpeg(32, 24), 6);
    assertThat(read(java.util.Arrays.copyOf(exif, 14))).isEqualTo(1);
  }
}
