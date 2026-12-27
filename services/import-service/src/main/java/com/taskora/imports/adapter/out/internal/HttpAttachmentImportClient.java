package com.taskora.imports.adapter.out.internal;

import com.taskora.imports.application.port.out.AttachmentImportPort;
import com.taskora.imports.domain.file.AttachmentResult;
import com.taskora.imports.domain.file.QueuedFile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/imports/files} d'attachment-service (I-ADR-15) : corps multipart envoyé en
 * flux depuis le fichier, avec un {@code Content-Length} exact (le mode à longueur fixe de la JDK
 * ne rejoue ni ne suit de redirection), réponse lue jusqu'à 64 Kio au plus.
 */
public class HttpAttachmentImportClient implements AttachmentImportPort {
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final int MAX_RESPONSE = 64 * 1024;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final String baseUrl;
  private final String secret;

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret import → attachment
   */
  public HttpAttachmentImportClient(String baseUrl, String secret) {
    this.baseUrl = baseUrl;
    this.secret = secret;
  }

  @Override
  public AttachmentResult send(QueuedFile file, Path content, Duration timeout) {
    // Fil virtuel : son interruption ferme la connexion, ce qui borne aussi l'envoi du corps.
    FutureTask<AttachmentResult> call = new FutureTask<>(() -> post(file, content, timeout));
    Thread worker = Thread.ofVirtual().start(call);
    try {
      return call.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      return new AttachmentResult.Unavailable();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return new AttachmentResult.Unavailable();
    } catch (ExecutionException e) {
      throw new IllegalStateException("Envoi à attachment-service en échec.", e);
    } finally {
      stop(worker);
    }
  }

  /** Le fil est arrêté avant que le fichier soit supprimé et la place rendue. */
  private static void stop(Thread worker) {
    worker.interrupt();
    try {
      worker.join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private AttachmentResult post(QueuedFile file, Path content, Duration timeout)
      throws IOException {
    String boundary = "taskora-" + UUID.randomUUID();
    byte[] head = head(boundary, file);
    byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
    long length = head.length + Files.size(content) + tail.length;
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(CONNECT_TIMEOUT);
    factory.setReadTimeout(timeout);
    try {
      return RestClient.builder()
          .requestFactory(factory)
          .baseUrl(baseUrl)
          .build()
          .post()
          .uri("/internal/imports/files")
          .header("X-Internal-Secret", secret)
          .header("Idempotency-Key", "trello-file-" + file.id())
          .header("X-Import-Target", file.boardId() + "/" + file.cardId() + "/" + file.trelloId())
          // Aucune connexion réutilisée, donc aucun corps envoyé sur une connexion périmée.
          .header("Connection", "close")
          .contentType(MediaType.parseMediaType("multipart/form-data; boundary=" + boundary))
          .contentLength(length)
          .body(out -> {
            out.write(head);
            Files.copy(content, out);
            out.write(tail);
          })
          .exchange((request, response) -> read(response));
    } catch (RestClientException e) {
      // Connexion refusée, coupure, délai : le message porte l'adresse, il n'est pas gardé.
      return new AttachmentResult.Unavailable();
    }
  }

  /**
   * Le flux est fermé ici, avant la fermeture de la réponse : Spring viderait sinon tout le corps.
   */
  private static AttachmentResult read(ClientHttpResponse response) throws IOException {
    int status = response.getStatusCode().value();
    try (InputStream body = response.getBody()) {
      return switch (status) {
        case 200, 201 -> copied(body, response.getHeaders().getContentLength());
        // 404 : écoute interne non déployée ; le contrat n'en connaît pas, la file reste intacte.
        case 401, 404 -> new AttachmentResult.SecretRefused();
        // 502 et 504 : la passerelle interne ne joint pas attachment-service.
        case 502, 503, 504 -> new AttachmentResult.Unavailable();
        default -> new AttachmentResult.Rejected();
      };
    }
  }

  private static AttachmentResult copied(InputStream body, long announced) throws IOException {
    byte[] bytes = body.readNBytes(MAX_RESPONSE + 1);
    if (bytes.length > MAX_RESPONSE) {
      return new AttachmentResult.Rejected();
    }
    if (bytes.length < announced) {
      return new AttachmentResult.Unavailable();
    }
    try {
      JsonNode id = JSON.readTree(bytes).get("attachmentId");
      return id != null && id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0
          ? new AttachmentResult.Copied(id.asLong())
          : new AttachmentResult.Rejected();
    } catch (JacksonException e) {
      return new AttachmentResult.Rejected();
    }
  }

  /** Champs, puis en-têtes de la partie {@code file}, dernière du formulaire. */
  private static byte[] head(String boundary, QueuedFile file) {
    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("boardId", String.valueOf(file.boardId()));
    fields.put("cardId", String.valueOf(file.cardId()));
    fields.put("trelloId", file.trelloId());
    fields.put("name", file.name());
    fields.put("date", file.date());
    fields.put("cover", String.valueOf(file.cover()));
    Long uploader = file.uploaderId();
    if (uploader != null) {
      fields.put("uploaderId", String.valueOf(uploader));
    }
    StringBuilder head = new StringBuilder();
    fields.forEach((name, value) ->
        head.append("--")
            .append(boundary)
            .append("\r\nContent-Disposition: form-data; name=\"")
            .append(name)
            .append("\"\r\n\r\n")
            .append(value)
            .append("\r\n"));
    head.append("--")
        .append(boundary)
        .append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"file\"\r\n")
        .append("Content-Type: application/octet-stream\r\n\r\n");
    return head.toString().getBytes(StandardCharsets.UTF_8);
  }
}
