package com.taskora.attachment.domain.model;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/** Lecture de l'orientation EXIF (balise 0x0112) d'un JPEG, sans bibliothèque. */
public final class ExifOrientation {
  private static final int NORMAL = 1;
  private static final int SOI = 0xD8;
  private static final int APP1 = 0xE1;
  private static final int SOS = 0xDA;
  private static final int EOI = 0xD9;
  private static final int TAG_ORIENTATION = 0x0112;
  private static final byte[] EXIF_HEADER = {'E', 'x', 'i', 'f', 0, 0};

  private ExifOrientation() {}

  /**
   * Lit l'orientation.
   *
   * @param jpeg flux d'un JPEG
   * @return valeur de la balise, 1 si elle est absente ou illisible
   * @throws IOException si la lecture échoue
   */
  public static int read(InputStream jpeg) throws IOException {
    try {
      if (next(jpeg) != 0xFF || next(jpeg) != SOI) {
        return NORMAL;
      }
      while (true) {
        if (next(jpeg) != 0xFF) {
          return NORMAL;
        }
        int marker = next(jpeg);
        while (marker == 0xFF) {
          marker = next(jpeg);
        }
        if (marker == SOS || marker == EOI) {
          return NORMAL;
        }
        int length = (next(jpeg) << 8) | next(jpeg);
        if (length < 2) {
          return NORMAL;
        }
        if (marker != APP1) {
          jpeg.skipNBytes(length - 2L);
          continue;
        }
        byte[] segment = jpeg.readNBytes(length - 2);
        if (segment.length < length - 2) {
          return NORMAL;
        }
        if (isExif(segment)) {
          return fromTiff(segment, EXIF_HEADER.length);
        }
      }
    } catch (EOFException e) {
      return NORMAL;
    }
  }

  private static int next(InputStream in) throws IOException {
    int b = in.read();
    if (b < 0) {
      throw new EOFException();
    }
    return b;
  }

  private static boolean isExif(byte[] segment) {
    if (segment.length < EXIF_HEADER.length) {
      return false;
    }
    for (int i = 0; i < EXIF_HEADER.length; i++) {
      if (segment[i] != EXIF_HEADER[i]) {
        return false;
      }
    }
    return true;
  }

  private static int fromTiff(byte[] b, int base) {
    if (b.length < base + 8) {
      return NORMAL;
    }
    boolean little = b[base] == 'I' && b[base + 1] == 'I';
    if (!little && !(b[base] == 'M' && b[base + 1] == 'M')) {
      return NORMAL;
    }
    if (u16(b, base + 2, little) != 42) {
      return NORMAL;
    }
    long ifd = base + u32(b, base + 4, little);
    if (ifd + 2 > b.length) {
      return NORMAL;
    }
    int entries = u16(b, (int) ifd, little);
    for (int i = 0; i < entries; i++) {
      long entry = ifd + 2 + 12L * i;
      if (entry + 12 > b.length) {
        return NORMAL;
      }
      if (u16(b, (int) entry, little) == TAG_ORIENTATION) {
        return u16(b, (int) entry + 8, little);
      }
    }
    return NORMAL;
  }

  private static int u16(byte[] b, int i, boolean little) {
    int first = b[i] & 0xFF;
    int second = b[i + 1] & 0xFF;
    return little ? first | (second << 8) : (first << 8) | second;
  }

  private static long u32(byte[] b, int i, boolean little) {
    long first = u16(b, i, little);
    long second = u16(b, i + 2, little);
    return little ? first | (second << 16) : (first << 16) | second;
  }
}
