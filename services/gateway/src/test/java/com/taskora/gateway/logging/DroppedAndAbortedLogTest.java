package com.taskora.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.adapter.in.web.UpstreamErrorHandler;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import io.netty.channel.Channel;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.AbstractServerHttpResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Operators;
import reactor.netty.Connection;
import reactor.netty.channel.AbortedException;
import reactor.netty.http.server.HttpServerResponse;
import reactor.util.context.Context;

/**
 * SC-GW-011, SC-GW-024 (revue, mineurs) — le filtre des coupures ordinaires ne fait pas taire une
 * erreur inconnue abandonnée par Reactor ; l'abandon du client est nommé comme tel et n'accuse pas
 * l'amont.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DroppedAndAbortedLogTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @Autowired UpstreamErrorHandler errors;

  @Test
  @DisplayName(
      "SC-GW-011 — erreur inconnue abandonnée par Reactor (onErrorDropped) : journalisée avec sa pile")
  void unknownDroppedErrorKeepsItsStack() {
    try (LogCapture logs = new LogCapture()) {
      Operators.onErrorDropped(new IllegalStateException("panne abandonnée"), Context.empty());

      assertThat(logs.events())
          .anyMatch(e ->
              e.getLevel() == Level.ERROR
                  && e.getThrowableProxy() != null
                  && IllegalStateException.class
                      .getName()
                      .equals(e.getThrowableProxy().getClassName())
                  && "panne abandonnée".equals(e.getThrowableProxy().getMessage()));
    }
  }

  /**
   * L'abandon vu par le gestionnaire d'erreurs : la coupure arrive alors que la connexion du client
   * est fermée. Un socket de test ne la provoque pas à coup sûr (le plus souvent Reactor annule
   * l'échange sans erreur) : la réponse native est simulée, l'appel passe par le contrat public
   * {@code WebExceptionHandler}.
   */
  private List<ILoggingEvent> handle(Throwable error, boolean clientConnected) {
    Channel channel = mock(Channel.class);
    when(channel.isActive()).thenReturn(clientConnected);
    Connection connection = mock(Connection.class);
    when(connection.channel()).thenReturn(channel);
    HttpServerResponse server = mock(HttpServerResponse.class);
    when(server.withConnection(any()))
        .thenAnswer(call -> {
          call.<Consumer<Connection>>getArgument(0).accept(connection);
          return server;
        });
    AbstractServerHttpResponse response = mock(AbstractServerHttpResponse.class);
    when(response.getNativeResponse()).thenReturn(server);
    when(response.getHeaders()).thenReturn(new HttpHeaders());
    when(response.bufferFactory()).thenReturn(DefaultDataBufferFactory.sharedInstance);
    when(response.writeWith(any())).thenReturn(Mono.empty());
    ServerWebExchange exchange = mock(ServerWebExchange.class);
    when(exchange.getResponse()).thenReturn(response);

    try (LogCapture logs = new LogCapture()) {
      errors.handle(exchange, error).block(Duration.ofSeconds(5));
      return logs.events().stream()
          .filter(e -> UpstreamErrorHandler.class.getName().equals(e.getLoggerName()))
          .toList();
    }
  }

  private static Stream<Throwable> clientCuts() {
    return Stream.of(
        AbortedException.beforeSend(),
        new IOException("Connection reset by peer"),
        new IOException("Broken pipe"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("clientCuts")
  @DisplayName(
      "SC-GW-024 — abandon du client : « Abandon du client » en INFO, jamais « Erreur amont »")
  void clientAbortIsNamedAndDoesNotBlameTheUpstream(Throwable error) {
    assertThat(handle(error, false))
        .singleElement()
        .satisfies(e -> {
          assertThat(e.getLevel()).isEqualTo(Level.INFO);
          assertThat(e.getFormattedMessage()).startsWith("Abandon du client");
          assertThat(e.getThrowableProxy()).isNull();
        });
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("clientCuts")
  @DisplayName("SC-GW-024 — même coupure, client toujours connecté : c'est une erreur amont")
  void sameCutWithClientStillConnectedBlamesTheUpstream(Throwable error) {
    assertThat(handle(error, true))
        .singleElement()
        .satisfies(e -> {
          assertThat(e.getLevel()).isEqualTo(Level.WARN);
          assertThat(e.getFormattedMessage()).startsWith("Erreur amont 502");
        });
  }
}
