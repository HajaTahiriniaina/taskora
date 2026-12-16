package com.taskora.attachment.adapter.out.gotenberg;

import com.taskora.attachment.application.port.out.ConversionFailedException;
import com.taskora.attachment.application.port.out.DocumentConverterPort;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adaptateur Gotenberg (A-ATT-24) sur le client HTTP du JDK. Le délai de requête de {@code
 * java.net.http} s'arrête à la réception des en-têtes : une échéance unique couvre ici l'envoi, les
 * en-têtes et la lecture complète du corps. L'original est envoyé depuis son fichier et le PDF
 * écrit en flux, borné.
 */
public class GotenbergDocumentConverter implements DocumentConverterPort {
  private static final Logger LOG = LoggerFactory.getLogger(GotenbergDocumentConverter.class);
  private static final String PATH = "/forms/libreoffice/convert";
  private static final int BUFFER = 64 * 1024;

  private final URI endpoint;
  private final Duration connectTimeout;
  private final Duration timeout;
  private final long maxPdfBytes;

  /**
   * Crée l'adaptateur.
   *
   * @param baseUrl {@code GOTENBERG_URL}
   * @param connectTimeout délai de connexion
   * @param timeout délai de la réponse complète
   * @param maxPdfBytes taille maximale du PDF rendu, en octets (incluse)
   */
  public GotenbergDocumentConverter(
      URI baseUrl, Duration connectTimeout, Duration timeout, long maxPdfBytes) {
    String base = baseUrl.toString();
    int end = base.length();
    while (end > 0 && base.charAt(end - 1) == '/') {
      end--;
    }
    this.endpoint = URI.create(base.substring(0, end) + PATH);
    this.connectTimeout = connectTimeout;
    this.timeout = timeout;
    this.maxPdfBytes = maxPdfBytes;
  }

  @Override
  public void convert(Path source, String extension, Path target) {
    long start = System.nanoTime();
    // Un client par conversion : aucune connexion gardée ne survit à un redémarrage de Gotenberg.
    HttpClient client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(connectTimeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    try {
      exchange(client, source, extension, target, start + timeout.toNanos());
    } catch (ConversionFailedException e) {
      LOG.warn(
          "operation=convert outcome={} durationMs={}",
          String.valueOf(e.getMessage()),
          TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
      throw e;
    } finally {
      client.shutdownNow();
    }
  }

  private void exchange(
      HttpClient client, Path source, String extension, Path target, long deadline) {
    HttpResponse<InputStream> response = awaitHeaders(client, request(source, extension), deadline);
    AtomicBoolean finished = new AtomicBoolean();
    AtomicBoolean expired = new AtomicBoolean();
    InputStream body = response.body();
    // À l'échéance, fermer le flux débloque la lecture en cours.
    CompletableFuture<Boolean> watchdog = new CompletableFuture<>();
    watchdog
        .completeOnTimeout(true, Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
        .thenAcceptAsync(due -> {
          if (due && !finished.get()) {
            expired.set(true);
            closeQuietly(body);
          }
        });
    try (body) {
      int status = response.statusCode();
      if (status < 200 || status > 299) {
        throw new ConversionFailedException("status-" + status, null);
      }
      if (response.headers().firstValueAsLong("Content-Length").orElse(0L) > maxPdfBytes) {
        throw new ConversionFailedException("too-large", null);
      }
      copyBounded(body, target);
      // Une fermeture par le chien de garde peut ressembler à une fin de flux.
      if (expired.get()) {
        throw new ConversionFailedException("timeout", null);
      }
    } catch (IOException e) {
      throw new ConversionFailedException(
          expired.get() ? "timeout" : e.getClass().getSimpleName(), e);
    } finally {
      finished.set(true);
      watchdog.complete(false);
    }
  }

  private HttpRequest request(Path source, String extension) {
    String boundary = "taskora-" + UUID.randomUUID();
    byte[] head =
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"document."
                + extension
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII);
    byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
    try {
      return HttpRequest.newBuilder(endpoint)
          .timeout(timeout)
          .header("Content-Type", "multipart/form-data; boundary=" + boundary)
          .POST(
              BodyPublishers.concat(
                  BodyPublishers.ofByteArray(head),
                  BodyPublishers.ofFile(source),
                  BodyPublishers.ofByteArray(tail)))
          .build();
    } catch (IOException e) {
      throw new ConversionFailedException(e.getClass().getSimpleName(), e);
    }
  }

  private static HttpResponse<InputStream> awaitHeaders(
      HttpClient client, HttpRequest request, long deadline) {
    CompletableFuture<HttpResponse<InputStream>> pending =
        client.sendAsync(request, BodyHandlers.ofInputStream());
    try {
      return pending.get(Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      pending.cancel(true);
      throw new ConversionFailedException("timeout", e);
    } catch (InterruptedException e) {
      pending.cancel(true);
      Thread.currentThread().interrupt();
      throw new ConversionFailedException("interrupted", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      throw new ConversionFailedException(
          (cause == null ? e : cause).getClass().getSimpleName(), cause);
    }
  }

  private void copyBounded(InputStream body, Path target) throws IOException {
    byte[] buffer = new byte[BUFFER];
    long total = 0;
    try (OutputStream out = Files.newOutputStream(target)) {
      for (int read = body.read(buffer); read >= 0; read = body.read(buffer)) {
        total += read;
        if (total > maxPdfBytes) {
          throw new ConversionFailedException("too-large", null);
        }
        out.write(buffer, 0, read);
      }
    }
  }

  private static void closeQuietly(@Nullable InputStream in) {
    if (in == null) {
      return;
    }
    try {
      in.close();
    } catch (IOException e) {
      // La lecture en cours échoue de toute façon.
    }
  }
}
