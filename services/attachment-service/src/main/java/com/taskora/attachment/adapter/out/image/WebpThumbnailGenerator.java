package com.taskora.attachment.adapter.out.image;

import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Optional;
import java.util.concurrent.Semaphore;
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
  private static final int DECODE_TARGET = 1280;
  private static final float QUALITY = 0.8F;

  private final Semaphore decoders = new Semaphore(2, true);

  @Override
  public Optional<Path> generate(Path source, ThumbnailPlan plan) {
    try {
      decoders.acquire();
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
        reader.setInput(in, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        // Second rempart : les dimensions lues par le décodeur, et non celles de la sonde.
        if ((long) width * height > MAX_PIXELS) {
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
      g.drawImage(source, 0, 0, width, height, null);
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
      g.drawImage(image, transform, null);
    } finally {
      g.dispose();
    }
    return target;
  }

  private static Path encode(BufferedImage image) throws IOException {
    Iterator<ImageWriter> writers = ImageIO.getImageWritersByMIMEType("image/webp");
    if (!writers.hasNext()) {
      throw new IOException("no writer");
    }
    ImageWriter writer = writers.next();
    Path target = Files.createTempFile("taskora-thumb-", ".webp");
    boolean done = false;
    try (ImageOutputStream out = new FileImageOutputStream(target.toFile())) {
      ImageWriteParam param = writer.getDefaultWriteParam();
      param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      param.setCompressionType("Lossy");
      param.setCompressionQuality(QUALITY);
      writer.setOutput(out);
      writer.write(null, new IIOImage(image, null, null), param);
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
