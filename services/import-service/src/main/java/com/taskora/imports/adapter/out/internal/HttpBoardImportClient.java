package com.taskora.imports.adapter.out.internal;

import com.taskora.imports.application.port.out.BoardImportException;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.TrelloImportCommand;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serial;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/imports/trello} de board-service (I-ADR-3, D-IMP-3, I-ADR-11 points 2 et
 * 5).
 *
 * <p>La commande est comptée avant toute connexion, puis envoyée en flux avec un {@code
 * Content-Length} exact : le mode à longueur fixe de la JDK n'effectue aucun rejeu de lui-même. Une
 * réponse perdue donne un seul rejeu, avec la même clé d'idempotence.
 */
public class HttpBoardImportClient implements BoardImportPort {
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(110);
  private static final Duration RETRY_DELAY = Duration.ofSeconds(1);
  private static final long MAX_BYTES = 64L * 1024 * 1024;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final RestClient client;

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne de board-service
   * @param secret secret import → board
   */
  public HttpBoardImportClient(String baseUrl, String secret) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(CONNECT_TIMEOUT);
    factory.setReadTimeout(READ_TIMEOUT);
    this.client =
        RestClient.builder()
            .requestFactory(factory)
            .baseUrl(baseUrl)
            .defaultHeader("X-Internal-Secret", secret)
            .build();
  }

  @Override
  public Result apply(TrelloImportCommand command) {
    long length = length(command);
    String key = UUID.randomUUID().toString();
    AtomicBoolean sent = new AtomicBoolean();
    // Un 503 dit « rien d'écrit » ; les autres motifs de rejeu laissent le doute.
    boolean maybeApplied;
    int status = 0;
    try {
      return send(command, length, key, sent);
    } catch (ResourceAccessException lost) {
      maybeApplied = sent.get();
    } catch (BoardImportException e) {
      if (e.status() < 502 || e.status() > 504) {
        throw e;
      }
      maybeApplied = e.maybeApplied();
      status = e.status();
    }
    pause(maybeApplied ? 0 : status, maybeApplied);
    sent.set(false);
    try {
      return send(command, length, key, sent);
    } catch (ResourceAccessException lost) {
      maybeApplied |= sent.get();
      // Rejeu jamais parti : le refus du premier envoi reste la réponse.
      throw new BoardImportException(sent.get() || maybeApplied ? 0 : status, maybeApplied);
    } catch (BoardImportException e) {
      throw new BoardImportException(e.status(), maybeApplied || e.maybeApplied());
    }
  }

  /** {@code sent} passe à vrai quand la connexion est établie et que le corps part. */
  private Result send(TrelloImportCommand command, long length, String key, AtomicBoolean sent) {
    return client
        .post()
        .uri("/internal/imports/trello")
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON)
        .contentLength(length)
        .body(out -> {
          sent.set(true);
          JSON.writeValue(StreamUtils.nonClosing(out), command);
        })
        .exchange((request, response) -> {
          int status = response.getStatusCode().value();
          if (status != 200 && status != 201) {
            throw new BoardImportException(status);
          }
          byte[] body = response.getBody().readAllBytes();
          try {
            // Un « null » JSON est lisible mais ne porte aucun résultat.
            return Optional.ofNullable(JSON.readValue(body, Result.class))
                .orElseThrow(() -> new BoardImportException(0));
          } catch (JacksonException e) {
            // Corps tronqué : la réponse est perdue, le rejeu est sans effet de bord.
            throw new IOException("Réponse illisible de board-service.");
          }
        });
  }

  /** Taille de la commande sérialisée, refusée au-delà de 64 Mio. */
  private static long length(TrelloImportCommand command) {
    BoundedCounter counter = new BoundedCounter();
    try {
      JSON.writeValue(counter, command);
    } catch (JacksonException e) {
      if (counter.count > MAX_BYTES) {
        throw ImportValidationException.notAnExport();
      }
      throw e;
    }
    return counter.count;
  }

  private static void pause(int status, boolean maybeApplied) {
    try {
      Thread.sleep(RETRY_DELAY);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new BoardImportException(status, maybeApplied);
    }
  }

  /** Compte les octets sans les garder et s'arrête à la borne. */
  private static final class BoundedCounter extends OutputStream {
    private long count;

    @Override
    public void write(int b) throws IOException {
      add(1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      add(len);
    }

    private void add(int len) throws IOException {
      count += len;
      if (count > MAX_BYTES) {
        throw new TooLarge();
      }
    }
  }

  private static final class TooLarge extends IOException {
    @Serial private static final long serialVersionUID = 1L;
  }
}
