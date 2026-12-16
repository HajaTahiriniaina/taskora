package com.taskora.attachment.support;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.ImageIO;

/** Images synthétiques des tests de T2 (PNG, JPEG, orientation EXIF, corruption). */
public final class T2Images {
  private T2Images() {}

  private static BufferedImage canvas(int w, int h, int type, long seed) {
    BufferedImage img = new BufferedImage(w, h, type);
    Graphics2D g = img.createGraphics();
    Random r = new Random(seed);
    for (int y = 0; y < h; y += 16) {
      for (int x = 0; x < w; x += 16) {
        g.setColor(new Color(r.nextInt(256), r.nextInt(256), r.nextInt(256)));
        g.fillRect(x, y, 16, 16);
      }
    }
    g.dispose();
    return img;
  }

  private static byte[] write(BufferedImage img, String format) {
    try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      if (!ImageIO.write(img, format, out)) {
        throw new IllegalStateException("format " + format);
      }
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** PNG {@code w × h} (damier aléatoire de graine fixe). */
  public static byte[] png(int w, int h) {
    return write(canvas(w, h, BufferedImage.TYPE_INT_RGB, 7), "png");
  }

  /** PNG de bruit (pixel par pixel) : incompressible, plusieurs centaines de Kio dès 600 × 600. */
  public static byte[] noisePng(int w, int h) {
    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Random r = new Random(5);
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        img.setRGB(x, y, r.nextInt(1 << 24));
      }
    }
    return write(img, "png");
  }

  /** PNG uni (très compressé, souvent {@code < 200 000} octets). */
  public static byte[] flatPng(int w, int h) {
    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    g.setColor(Color.BLUE);
    g.fillRect(0, 0, w, h);
    g.dispose();
    return write(img, "png");
  }

  /** JPEG {@code w × h}. */
  public static byte[] jpeg(int w, int h) {
    return write(canvas(w, h, BufferedImage.TYPE_INT_RGB, 11), "jpg");
  }

  /** GIF {@code w × h}. */
  public static byte[] gif(int w, int h) {
    return write(canvas(w, h, BufferedImage.TYPE_INT_RGB, 13), "gif");
  }

  /** Dimensions lues par ImageIO (contrôle des octets rendus). */
  public static int[] size(byte[] image) {
    try {
      BufferedImage img = ImageIO.read(new ByteArrayInputStream(image));
      return img == null ? null : new int[] {img.getWidth(), img.getHeight()};
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Insère un segment APP1 Exif (orientation) juste après SOI d'un JPEG. */
  public static byte[] withOrientation(byte[] jpeg, int orientation) {
    byte[] tiff = {
      'M',
      'M',
      0,
      0x2A,
      0,
      0,
      0,
      8, // en-tête TIFF big-endian, IFD0 à l'octet 8
      0,
      1, // une entrée
      0x01,
      0x12,
      0,
      3,
      0,
      0,
      0,
      1,
      0,
      (byte) orientation,
      0,
      0, // orientation, SHORT
      0,
      0,
      0,
      0 // pas d'IFD suivant
    };
    byte[] exif = "Exif\0\0".getBytes(StandardCharsets.ISO_8859_1);
    int length = 2 + exif.length + tiff.length;
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(jpeg, 0, 2);
    out.write(0xFF);
    out.write(0xE1);
    out.write(length >> 8);
    out.write(length & 0xFF);
    out.write(exif, 0, exif.length);
    out.write(tiff, 0, tiff.length);
    out.write(jpeg, 2, jpeg.length - 2);
    return out.toByteArray();
  }

  /** Image valide dont les données sont détruites après l'en-tête (début conservé). */
  public static byte[] corruptedAfterHeader(byte[] valid) {
    byte[] copy = Arrays.copyOf(valid, valid.length);
    for (int i = 64; i < copy.length - 16; i++) {
      copy[i] = (byte) (0xA5 ^ i);
    }
    return copy;
  }

  /** {@code RIFF....WEBPVP8} : en-tête d'un WebP avec perte (A-ATT-21). */
  public static boolean looksLikeWebp(byte[] data) {
    if (data.length < 16) {
      return false;
    }
    String head = new String(data, 0, 16, StandardCharsets.ISO_8859_1);
    return head.startsWith("RIFF") && head.startsWith("WEBP", 8) && head.startsWith("VP8", 12);
  }
}
