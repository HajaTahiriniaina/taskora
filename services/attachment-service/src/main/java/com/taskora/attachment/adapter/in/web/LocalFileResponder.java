package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.domain.model.SymfonyCacheControl;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Diffusion d'un fichier local avec la sémantique de {@code BinaryFileResponse::prepare()} de
 * Symfony (A-ATT-13 point 6, oracle O18) : {@code Range} seulement en {@code GET}, {@code If-Range}
 * absent ou égal à {@code Last-Modified}, une seule plage, ni {@code ETag} ni 304.
 */
final class LocalFileResponder {
  private static final Logger LOG = LoggerFactory.getLogger(LocalFileResponder.class);
  private static final Pattern RANGE =
      Pattern.compile("^bytes=(\\d*)-(\\d*)$", Pattern.CASE_INSENSITIVE);
  private static final DateTimeFormatter HTTP_DATE =
      DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.ROOT)
          .withZone(ZoneOffset.UTC);
  private static final int BUFFER = 64 * 1024;

  /** Octets à envoyer : {@code length} = -1 pour aucun corps. */
  private record Slice(int status, long offset, long length, @Nullable String contentRange) {}

  /**
   * Envoie le fichier.
   *
   * @param request requête
   * @param response réponse
   * @param file fichier réel
   * @param contentType type forcé
   * @param disposition {@code Content-Disposition}
   * @param cacheControl {@code Cache-Control} brut du stockage
   * @throws IOException lecture du fichier impossible avant l'envoi
   */
  void send(
      HttpServletRequest request,
      HttpServletResponse response,
      Path file,
      String contentType,
      String disposition,
      String cacheControl)
      throws IOException {
    long size =
        Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).size();
    String lastModified = HTTP_DATE.format(Instant.ofEpochSecond(modifiedSeconds(file)));
    boolean head = "HEAD".equals(request.getMethod());
    Slice slice = head ? new Slice(200, 0, size, null) : slice(request, size, lastModified);

    response.setStatus(slice.status());
    response.setHeader("Accept-Ranges", "bytes");
    response.setHeader("Cache-Control", SymfonyCacheControl.render(cacheControl));
    response.setHeader("Content-Disposition", disposition);
    response.setContentType(contentType);
    response.setHeader("Last-Modified", lastModified);
    response.setHeader("X-Content-Type-Options", "nosniff");
    if (slice.contentRange() != null) {
      response.setHeader("Content-Range", slice.contentRange());
    }
    response.setContentLengthLong(slice.status() == 416 ? 0 : slice.length());
    if (head || slice.status() == 416) {
      response.flushBuffer();
      return;
    }
    copy(file, response, slice);
  }

  private static long modifiedSeconds(Path file) throws IOException {
    return Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().getEpochSecond();
  }

  private static Slice slice(HttpServletRequest request, long size, String lastModified) {
    Slice full = new Slice(200, 0, size, null);
    String ifRange = request.getHeader("If-Range");
    if (ifRange != null && !ifRange.equals(lastModified)) {
      return full;
    }
    String range = request.getHeader("Range");
    if (range == null) {
      return full;
    }
    Matcher m = RANGE.matcher(range);
    if (!m.matches()) {
      return full;
    }
    String first = Objects.requireNonNullElse(m.group(1), "");
    String last = Objects.requireNonNullElse(m.group(2), "");
    if (first.isEmpty() && last.isEmpty()) {
      return full;
    }
    long start;
    long end;
    if (first.isEmpty()) {
      start = Math.max(0, size - number(last));
      end = size - 1;
    } else {
      start = number(first);
      end = last.isEmpty() ? size - 1 : number(last);
    }
    if (start > end) {
      return full;
    }
    end = Math.min(end, size - 1);
    if (start > end) {
      return new Slice(416, 0, 0, "bytes */" + size);
    }
    return new Slice(206, start, end - start + 1, "bytes " + start + "-" + end + "/" + size);
  }

  /** Entier décimal, borné pour ne jamais déborder. */
  private static long number(String digits) {
    return digits.length() > 18 ? Long.MAX_VALUE : Long.parseLong(digits);
  }

  private static void copy(Path file, HttpServletResponse response, Slice slice)
      throws IOException {
    ServletOutputStream out = response.getOutputStream();
    try (FileChannel channel =
        FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
      ByteBuffer buffer = ByteBuffer.allocate((int) Math.min(BUFFER, Math.max(1, slice.length())));
      long position = slice.offset();
      long remaining = slice.length();
      while (remaining > 0) {
        buffer.clear();
        buffer.limit((int) Math.min(buffer.capacity(), remaining));
        int read = channel.read(buffer, position);
        if (read < 0) {
          break;
        }
        out.write(buffer.array(), 0, read);
        position += read;
        remaining -= read;
      }
      out.flush();
    } catch (IOException e) {
      // Coupure du client ou fichier tronqué en cours d'envoi : la réponse est déjà engagée.
      LOG.debug("local file send interrupted: {}", e.getClass().getSimpleName());
    }
  }
}
