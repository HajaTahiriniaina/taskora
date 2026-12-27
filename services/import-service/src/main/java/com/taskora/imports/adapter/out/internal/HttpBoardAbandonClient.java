package com.taskora.imports.adapter.out.internal;

import com.taskora.imports.application.port.out.BoardAbandonPort;
import com.taskora.imports.domain.file.LeftFile;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/imports/trello/{boardId}/abandon} de board-service (I-ADR-16) : un seul
 * envoi à {@code Content-Length} exact (ni rejeu ni redirection), durée totale bornée, corps de la
 * réponse jamais lu.
 */
public class HttpBoardAbandonClient implements BoardAbandonPort {
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final int DONE = 204;
  // UTF-8 direct hors BMP : une page reste sous les 4 Mio de board-service.
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8).build();

  private final String baseUrl;
  private final String secret;

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne de board-service
   * @param secret secret import → board
   */
  public HttpBoardAbandonClient(String baseUrl, String secret) {
    this.baseUrl = baseUrl;
    this.secret = secret;
  }

  private record Item(long cardId, String name, String url) {}

  private record Command(List<Item> files) {}

  @Override
  public boolean add(long boardId, List<LeftFile> files, Duration timeout) {
    byte[] body =
        JSON.writeValueAsBytes(
            new Command(files.stream().map(f -> new Item(f.cardId(), f.name(), f.url())).toList()));
    // Fil virtuel : son interruption ferme la connexion, ce qui borne tout l'appel.
    FutureTask<Integer> call = new FutureTask<>(() -> post(boardId, body, timeout));
    Thread worker = Thread.ofVirtual().start(call);
    try {
      int status = call.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
      if (status != DONE) {
        throw new IllegalStateException(
            "Abandon refusé par board-service (statut " + status + ").");
      }
      return true;
    } catch (TimeoutException e) {
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } catch (ExecutionException e) {
      // Connexion refusée ou coupée : le message porte l'adresse, il n'est pas journalisé.
      throw new IllegalStateException("board-service injoignable.", e);
    } finally {
      stop(worker);
    }
  }

  private static void stop(Thread worker) {
    worker.interrupt();
    try {
      worker.join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private int post(long boardId, byte[] body, Duration timeout) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(timeout.compareTo(CONNECT_TIMEOUT) < 0 ? timeout : CONNECT_TIMEOUT);
    // L'échéance est tenue par l'appelant ; ce délai ne fait que libérer un fil oublié.
    factory.setReadTimeout(timeout.plusSeconds(1));
    return RestClient.builder()
        .requestFactory(factory)
        .baseUrl(baseUrl)
        .build()
        .post()
        .uri("/internal/imports/trello/{boardId}/abandon", boardId)
        .header("X-Internal-Secret", secret)
        // Aucune connexion réutilisée ; une réponse non lue est abandonnée avec elle.
        .header("Connection", "close")
        .contentType(MediaType.APPLICATION_JSON)
        .contentLength(body.length)
        .body(out -> out.write(body))
        .exchange((request, response) -> {
          int status = response.getStatusCode().value();
          // Fermé ici : Spring viderait sinon tout le corps.
          response.getBody().close();
          return status;
        });
  }
}
