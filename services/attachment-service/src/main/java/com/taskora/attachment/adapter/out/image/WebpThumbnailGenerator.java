package com.taskora.attachment.adapter.out.image;

import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.domain.model.TemporaryFileLayout;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Iterator;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.FileImageInputStream;
import javax.imageio.stream.FileImageOutputStream;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Miniature WebP (A-ATT-21) : décodage ImageIO sous-échantillonné, réduction, orientation, encodage
 * avec perte par libwebp ({@code webp-imageio}). Au plus deux décodages simultanés ; tout échec
 * donne « pas de miniature ».
 */
public final class WebpThumbnailGenerator implements ThumbnailGeneratorPort {
  private static final Logger LOG = LoggerFactory.getLogger(WebpThumbnailGenerator.class);
  private static final long MAX_PIXELS = 60_000_000L;
  // webp-imageio ignore le sous-échantillonnage : il lit tout le fichier en mémoire et décode
  // l'image entière (int[] sur le tas, tampons natifs de libwebp). Le WebP a donc son propre
  // budget, contrôlé avant le décodage : 4096 × 3072 pixels et 32 Mio de fichier. Même limite de
  // pixels pour un JPEG progressif (DV-21) : libjpeg garde les coefficients de toute l'image.
  private static final long MAX_FULL_DECODE_PIXELS = 12_582_912L;
  // Le sous-échantillonnage ne borne pas les tampons de ligne (PNG : à la largeur source entière) :
  // chaque côté est limité avant le décodage (DV-21), à la limite de JPEG et de GIF.
  private static final int MAX_SIDE = 65_535;
  private static final long MAX_WEBP_BYTES = 32L * 1024 * 1024;
  private static final Duration DECODER_WAIT = Duration.ofSeconds(30);
  private static final ImageObserver NO_OBSERVER = (_, _, _, _, _, _) -> false;
  private static final int DECODE_TARGET = 1280;
  private static final float QUALITY = 0.8F;

  private final Semaphore decoders = new Semaphore(2, true);

  @Override
  public Optional<Path> generate(Path source, ThumbnailPlan plan) {
    return generate(source, plan, DECODER_WAIT);
  }

  @Override
  public Optional<Path> generate(Path source, ThumbnailPlan plan, Duration attenteMax) {
    try {
      if (!decoders.tryAcquire(attenteMax.toNanos(), TimeUnit.NANOSECONDS)) {
        LOG.warn("thumbnail not generated, decoders busy");
        return Optional.empty();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
    try {
      BufferedImage decoded = decode(source);
      boolean quarterTurn = plan.orientation() == 6 || plan.orientation() == 8;
      BufferedImage scaled =
          scale(
              decoded,
              quarterTurn ? plan.height() : plan.width(),
              quarterTurn ? plan.width() : plan.height());
      return Optional.of(encode(orient(scaled, plan)));
    } catch (IOException | RuntimeException | LinkageError e) {
      LOG.warn("thumbnail not generated class={}", e.getClass().getName());
      return Optional.empty();
    } finally {
      decoders.release();
    }
  }

  private static BufferedImage decode(Path source) throws IOException {
    // Flux de fichier direct : ImageIO.createImageInputStream créerait un cache temporaire.
    try (ImageInputStream in = new FileImageInputStream(source.toFile())) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) {
        throw new IOException("no reader");
      }
      ImageReader reader = readers.next();
      try {
        boolean webp = "webp".equalsIgnoreCase(reader.getFormatName());
        // Avant getWidth : le lecteur WebP charge le fichier entier dès la lecture de l'en-tête.
        if (webp && Files.size(source) > MAX_WEBP_BYTES) {
          throw new IOException("webp file too large");
        }
        reader.setInput(in, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        if (Math.max(width, height) > MAX_SIDE) {
          throw new IOException("side too long");
        }
        // Second rempart : les dimensions lues par le décodeur, et non celles de la sonde.
        long pixels = (long) width * height;
        if (pixels > MAX_PIXELS
            || (pixels > MAX_FULL_DECODE_PIXELS && (webp || !subsampledSafely(reader, source)))) {
          throw new IOException("too many pixels");
        }
        int step = Math.max(1, Math.max(width, height) / DECODE_TARGET);
        ImageReadParam param = reader.getDefaultReadParam();
        param.setSourceSubsampling(step, step, 0, 0);
        return reader.read(0, param);
      } finally {
        reader.dispose();
      }
    }
  }

  /** Faux pour un JPEG qui n'est pas séquentiel entrelacé, ou de type non reconnu. */
  private static boolean subsampledSafely(ImageReader reader, Path source) throws IOException {
    return !"JPEG".equalsIgnoreCase(reader.getFormatName()) || sequentialJpeg(source);
  }

  /**
   * Lit les marqueurs comme libjpeg jusqu'au premier {@code SOS}, sans rien décoder : vrai pour un
   * unique {@code SOF0} ou {@code SOF1} suivi d'un balayage portant toutes ses composantes. Avec
   * des balayages séparés, libjpeg garde les coefficients de toute l'image (DV-21). Tout doute vaut
   * « non séquentiel ».
   */
  private static boolean sequentialJpeg(Path source) throws IOException {
    try (InputStream in = new BufferedInputStream(Files.newInputStream(source))) {
      if (in.read() != 0xFF || in.read() != 0xD8) {
        return false;
      }
      int frameComponents = 0;
      while (true) {
        int marker = nextMarker(in);
        if (marker < 0 || marker == 0xD9 || isOtherStartOfFrame(marker)) {
          return false;
        }
        if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
          continue;
        }
        int high = in.read();
        int low = in.read();
        int length = (high << 8) | low;
        if (high < 0 || low < 0 || length < 2) {
          return false;
        }
        byte[] payload = in.readNBytes(length - 2);
        if (payload.length != length - 2) {
          return false;
        }
        if (marker == 0xC0 || marker == 0xC1) {
          int components = payload.length > 5 ? payload[5] & 0xFF : 0;
          if (frameComponents != 0 || components == 0 || payload.length != 6 + 3 * components) {
            return false;
          }
          frameComponents = components;
        } else if (marker == 0xDA) {
          int components = payload.length > 0 ? payload[0] & 0xFF : 0;
          return frameComponents != 0
              && components == frameComponents
              && payload.length == 4 + 2 * components;
        }
      }
    }
  }

  private static boolean isOtherStartOfFrame(int marker) {
    return marker >= 0xC2 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
  }

  /** Marqueur suivant : octets hors marqueur, bourrage {@code FF} et {@code FF 00} sautés. */
  private static int nextMarker(InputStream in) throws IOException {
    int c = in.read();
    while (true) {
      while (c != 0xFF) {
        if (c < 0) {
          return -1;
        }
        c = in.read();
      }
      do {
        c = in.read();
      } while (c == 0xFF);
      if (c != 0) {
        return c;
      }
    }
  }

  private static BufferedImage scale(BufferedImage source, int width, int height) {
    BufferedImage current = source;
    int type =
        source.getColorModel().hasAlpha()
            ? BufferedImage.TYPE_INT_ARGB
            : BufferedImage.TYPE_INT_RGB;
    // Réduction par moitiés tant que l'écart est grand, puis une dernière passe bicubique.
    while (current.getWidth() / 2 >= width && current.getHeight() / 2 >= height) {
      current =
          draw(
              current,
              current.getWidth() / 2,
              current.getHeight() / 2,
              type,
              RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }
    return draw(current, width, height, type, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
  }

  private static BufferedImage draw(
      BufferedImage source, int width, int height, int type, Object interpolation) {
    BufferedImage target = new BufferedImage(width, height, type);
    Graphics2D g = target.createGraphics();
    try {
      g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
      g.drawImage(source, 0, 0, width, height, NO_OBSERVER);
    } finally {
      g.dispose();
    }
    return target;
  }

  private static BufferedImage orient(BufferedImage image, ThumbnailPlan plan) {
    int w = image.getWidth();
    int h = image.getHeight();
    AffineTransform transform =
        switch (plan.orientation()) {
          case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
          case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
          case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
          default -> null;
        };
    if (transform == null) {
      return image;
    }
    BufferedImage target = new BufferedImage(plan.width(), plan.height(), image.getType());
    Graphics2D g = target.createGraphics();
    try {
      g.drawImage(image, transform, NO_OBSERVER);
    } finally {
      g.dispose();
    }
    return target;
  }

  // ImageIO documente null pour « sans métadonnées » et « sans vignette » ; le JDK annoté du
  // Checker Framework ne le déclare pas.
  @SuppressWarnings("nullness:argument")
  private static void write(ImageWriter writer, BufferedImage image, ImageWriteParam param)
      throws IOException {
    writer.write(null, new IIOImage(image, null, null), param);
  }

  /** Même dossier que les envois : propre au service, en {@code 0700}, fichier en {@code 0600}. */
  private static Path createTemporary() throws IOException {
    Path directory =
        Files.createDirectories(
            Path.of(System.getProperty("java.io.tmpdir"), TemporaryFileLayout.DIRECTORY),
            PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString(TemporaryFileLayout.DIRECTORY_PERMISSIONS)));
    return Files.createTempFile(
        directory,
        TemporaryFileLayout.THUMBNAIL_PREFIX,
        ".webp",
        PosixFilePermissions.asFileAttribute(
            PosixFilePermissions.fromString(TemporaryFileLayout.FILE_PERMISSIONS)));
  }

  private static Path encode(BufferedImage image) throws IOException {
    Iterator<ImageWriter> writers = ImageIO.getImageWritersByMIMEType("image/webp");
    if (!writers.hasNext()) {
      throw new IOException("no writer");
    }
    ImageWriter writer = writers.next();
    Path target = createTemporary();
    boolean done = false;
    try (ImageOutputStream out = new FileImageOutputStream(target.toFile())) {
      ImageWriteParam param = writer.getDefaultWriteParam();
      param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      param.setCompressionType("Lossy");
      param.setCompressionQuality(QUALITY);
      writer.setOutput(out);
      write(writer, image, param);
      done = true;
      return target;
    } finally {
      writer.dispose();
      if (!done) {
        Files.deleteIfExists(target);
      }
    }
  }
}
