package com.taskora.attachment.support;

import java.io.ByteArrayOutputStream;

/**
 * Écrivain JPEG de test : image {@code SOF0} unie, trois composantes 4:4:4, en un balayage
 * entrelacé ou en trois balayages d'une composante (DV-21). Chaque bloc vaut deux bits nuls
 * (différence DC nulle puis fin de bloc) : une image de 60 Mpx tient en moins d'un Mio, sans jamais
 * allouer ses pixels.
 */
public final class T2RawJpeg {
  private T2RawJpeg() {}

  /** Un seul {@code SOS} portant les trois composantes du {@code SOF}. */
  public static byte[] interleaved(int width, int height) {
    ByteArrayOutputStream out = head(width, height);
    scan(out, blocks(width, height), 1, 2, 3);
    return end(out);
  }

  /** Trois {@code SOS} d'une composante : le premier en porte moins que le {@code SOF}. */
  public static byte[] separateScans(int width, int height) {
    ByteArrayOutputStream out = head(width, height);
    for (int component = 1; component <= 3; component++) {
      scan(out, blocks(width, height), component);
    }
    return end(out);
  }

  private static long blocks(int width, int height) {
    return (long) ((width + 7) / 8) * ((height + 7) / 8);
  }

  private static ByteArrayOutputStream head(int width, int height) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    marker(out, 0xD8);
    segment(out, 0xE0, new byte[] {'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0});
    byte[] quantization = new byte[65];
    java.util.Arrays.fill(quantization, 1, 65, (byte) 1);
    segment(out, 0xDB, quantization);
    segment(
        out,
        0xC0,
        new byte[] {
          8,
          (byte) (height >> 8),
          (byte) height,
          (byte) (width >> 8),
          (byte) width,
          3,
          1,
          0x11,
          0,
          2,
          0x11,
          0,
          3,
          0x11,
          0
        });
    segment(out, 0xC4, huffman(0x00));
    segment(out, 0xC4, huffman(0x10));
    return out;
  }

  /** Table à un seul symbole (0), de code {@code 0} sur un bit. */
  private static byte[] huffman(int classAndId) {
    byte[] table = new byte[18];
    table[0] = (byte) classAndId;
    table[1] = 1;
    return table;
  }

  private static void scan(ByteArrayOutputStream out, long blocks, int... components) {
    byte[] header = new byte[4 + 2 * components.length];
    header[0] = (byte) components.length;
    for (int i = 0; i < components.length; i++) {
      header[1 + 2 * i] = (byte) components[i];
    }
    header[header.length - 2] = 63;
    segment(out, 0xDA, header);
    long bits = blocks * components.length * 2;
    byte[] zeros = new byte[(int) (bits / 8)];
    out.write(zeros, 0, zeros.length);
    int rest = (int) (bits % 8);
    if (rest > 0) {
      out.write(0xFF >> rest);
    }
  }

  private static byte[] end(ByteArrayOutputStream out) {
    marker(out, 0xD9);
    return out.toByteArray();
  }

  private static void marker(ByteArrayOutputStream out, int code) {
    out.write(0xFF);
    out.write(code);
  }

  private static void segment(ByteArrayOutputStream out, int code, byte[] payload) {
    marker(out, code);
    int length = payload.length + 2;
    out.write(length >> 8);
    out.write(length & 0xFF);
    out.write(payload, 0, payload.length);
  }
}
