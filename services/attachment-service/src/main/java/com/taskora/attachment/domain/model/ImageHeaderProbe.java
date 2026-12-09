package com.taskora.attachment.domain.model;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code getimagesize} de PHP 8.4 ({@code ext/standard/image.c}) pour PNG, GIF, JPEG et WebP,
 * en-têtes seulement, sans décompression (A-ATT-3 point 2).
 *
 * <p>Comme {@code php_getimagetype} : 3 octets lus ({@code GIF}, puis JPEG {@code FF D8 FF}), puis
 * 8 (signature PNG complète), puis 12 ({@code RIFF....WEBP}). Les lecteurs d'en-tête reprennent la
 * lecture là où la détection s'est arrêtée ; une lecture incomplète donne « pas une image ».
 */
public final class ImageHeaderProbe {
  /** {@code IMAGETYPE_GIF}. */
  static final int GIF = 1;

  /** {@code IMAGETYPE_JPEG}. */
  static final int JPEG = 2;

  /** {@code IMAGETYPE_PNG}. */
  static final int PNG = 3;

  /** {@code IMAGETYPE_WEBP}. */
  static final int WEBP = 18;

  private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
  private static final byte[] GIF_SIGNATURE = {'G', 'I', 'F'};
  private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

  /** {@code RIFF} , taille, {@code WEBP} : 12 octets lus en ISO-8859-1. */
  private static final Pattern RIFF_WEBP = Pattern.compile("(?s)RIFF.{4}WEBP");

  /** Bloc {@code VP8?} complet : 18 octets lus en ISO-8859-1. */
  private static final Pattern VP8 = Pattern.compile("(?s)VP8.{15}");

  /** {@code SOF0} à {@code SOF15}, sauf {@code DHT} (C4), {@code JPG} (C8) et {@code DAC} (CC). */
  private static final Set<Integer> START_OF_FRAME =
      Set.of(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF);

  /** {@code SOS} ou {@code EOI} : fin de la recherche, sans dimensions. */
  private static final Set<Integer> STOP = Set.of(0xDA, 0xD9);

  private static final int M_EOI = 0xD9;
  private static final int EOF = -1;

  private ImageHeaderProbe() {}

  /**
   * Lit les dimensions dans l'en-tête.
   *
   * @param in flux positionné au début du fichier (non fermé)
   * @return dimensions, ou vide si {@code getimagesize} échouerait
   * @throws IOException lecture impossible
   */
  public static Optional<ImageDimensions> probe(InputStream in) throws IOException {
    byte[] head = in.readNBytes(3);
    if (head.length < 3) {
      return Optional.empty();
    }
    if (Arrays.equals(head, GIF_SIGNATURE)) {
      return gif(in);
    }
    if (Arrays.equals(head, JPEG_SIGNATURE)) {
      return jpeg(in);
    }
    // Flux trop court : ni la signature PNG ni RIFF....WEBP ne peuvent correspondre.
    byte[] eight = concat(head, in.readNBytes(5));
    if (Arrays.equals(eight, PNG_SIGNATURE)) {
      return png(in);
    }
    byte[] twelve = concat(eight, in.readNBytes(4));
    if (RIFF_WEBP.matcher(new String(twelve, StandardCharsets.ISO_8859_1)).matches()) {
      return webp(in);
    }
    return Optional.empty();
  }

  /** {@code php_handle_gif} : 3 octets de version sautés, puis largeur et hauteur (LE). */
  private static Optional<ImageDimensions> gif(InputStream in) throws IOException {
    in.readNBytes(3);
    byte[] dim = in.readNBytes(5);
    if (dim.length < 5) {
      return Optional.empty();
    }
    return Optional.of(new ImageDimensions(le16(dim, 0), le16(dim, 2), GIF));
  }

  /** {@code php_handle_png} : longueur et type du bloc sautés, puis largeur et hauteur (BE). */
  private static Optional<ImageDimensions> png(InputStream in) throws IOException {
    byte[] block = in.readNBytes(8 + 9);
    if (block.length < 8 + 9) {
      return Optional.empty();
    }
    return Optional.of(new ImageDimensions(be32(block, 8), be32(block, 12), PNG));
  }

  /** {@code php_handle_webp} : 18 octets ({@code VP8 }, {@code VP8L} ou {@code VP8X}). */
  private static Optional<ImageDimensions> webp(InputStream in) throws IOException {
    byte[] b = in.readNBytes(18);
    if (b.length < 18 || !VP8.matcher(new String(b, StandardCharsets.ISO_8859_1)).matches()) {
      return Optional.empty();
    }
    int width;
    int height;
    switch (b[3]) {
      case ' ' -> {
        width = u8(b, 14) + ((u8(b, 15) & 0x3F) << 8);
        height = u8(b, 16) + ((u8(b, 17) & 0x3F) << 8);
      }
      case 'L' -> {
        width = u8(b, 9) + ((u8(b, 10) & 0x3F) << 8) + 1;
        height = (u8(b, 10) >> 6) + (u8(b, 11) << 2) + ((u8(b, 12) & 0xF) << 10) + 1;
      }
      case 'X' -> {
        width = u8(b, 12) + (u8(b, 13) << 8) + (u8(b, 14) << 16) + 1;
        height = u8(b, 15) + (u8(b, 16) << 8) + (u8(b, 17) << 16) + 1;
      }
      default -> {
        return Optional.empty();
      }
    }
    return Optional.of(new ImageDimensions(width, height, WEBP));
  }

  /**
   * {@code php_handle_jpeg} sans {@code info} : marqueurs parcourus jusqu'au premier {@code SOFn}
   * (dimensions), {@code SOS} ou {@code EOI} (échec) ; les autres blocs sont sautés.
   */
  private static Optional<ImageDimensions> jpeg(InputStream in) throws IOException {
    boolean ffRead = true;
    while (true) {
      int marker = nextMarker(in, ffRead);
      ffRead = false;
      if (START_OF_FRAME.contains(marker)) {
        read2(in);
        in.read();
        int height = read2(in);
        int width = read2(in);
        return Optional.of(new ImageDimensions(width, height, JPEG));
      }
      if (STOP.contains(marker) || !skipVariable(in)) {
        return Optional.empty();
      }
    }
  }

  /** {@code php_next_marker} : bourrage {@code 0xFF} avalé ; fin du flux → {@code EOI}. */
  private static int nextMarker(InputStream in, boolean ffRead) throws IOException {
    if (!ffRead) {
      int c;
      do {
        c = in.read();
        if (c == EOF) {
          return M_EOI;
        }
      } while (c != 0xFF);
    }
    int marker;
    do {
      marker = in.read();
      if (marker == EOF) {
        return M_EOI;
      }
    } while (marker == 0xFF);
    return marker;
  }

  /** {@code php_skip_variable} : longueur sur 2 octets (incluse), au moins 2. */
  private static boolean skipVariable(InputStream in) throws IOException {
    int length = read2(in);
    if (length < 2) {
      return false;
    }
    try {
      in.skipNBytes(length - 2L);
    } catch (EOFException e) {
      // Fin du flux : le marqueur suivant vaudra EOI, comme après un php_stream_seek trop long.
    }
    return true;
  }

  /** {@code php_read2} : entier gros-boutiste sur 2 octets, 0 si le flux est trop court. */
  private static int read2(InputStream in) throws IOException {
    byte[] b = in.readNBytes(2);
    return b.length < 2 ? 0 : (u8(b, 0) << 8) | u8(b, 1);
  }

  private static byte[] concat(byte[] a, byte[] b) {
    byte[] out = Arrays.copyOf(a, a.length + b.length);
    System.arraycopy(b, 0, out, a.length, b.length);
    return out;
  }

  private static int u8(byte[] b, int i) {
    return b[i] & 0xFF;
  }

  private static int le16(byte[] b, int i) {
    return u8(b, i) | (u8(b, i + 1) << 8);
  }

  private static int be32(byte[] b, int i) {
    return (u8(b, i) << 24) | (u8(b, i + 1) << 16) | (u8(b, i + 2) << 8) | u8(b, i + 3);
  }
}
