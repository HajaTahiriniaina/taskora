package com.taskora.gateway.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import reactor.netty.channel.AbortedException;
import reactor.netty.http.client.PrematureCloseException;

/**
 * Reactor et Reactor Netty journalisent avec leur pile des coupures ordinaires (abandon du client,
 * amont qui ferme), que {@code UpstreamErrorHandler} traite déjà en une ligne courte. Deux cas sont
 * écartés, et eux seuls :
 *
 * <ul>
 *   <li>les erreurs de connexion du client Reactor Netty ;
 *   <li>l'erreur de lecture côté client arrivée après la fin de l'échange, que Reactor abandonne
 *       ({@code onErrorDropped}) : course entre l'abandon du client et la coupure de l'envoi.
 * </ul>
 *
 * <p>Toute autre erreur reste journalisée avec sa pile. Déclaré dans {@code logback-spring.xml}.
 *
 * <p>Limite : une erreur abandonnée ne dit pas de quel côté elle vient. Une remise à zéro d'un
 * amont, abandonnée par Reactor, est donc écartée comme celle d'un client. Une ligne au niveau INFO
 * donnerait une seconde ligne par échange (SC-GW-011) : la trace n'est écrite qu'en DEBUG.
 */
public final class InterruptedExchangeTurboFilter extends TurboFilter {
  private static final org.slf4j.Logger LOG =
      LoggerFactory.getLogger(InterruptedExchangeTurboFilter.class);
  private static final String CLIENT_LOGGER = "reactor.netty.http.client.HttpClientConnect";
  private static final String DROPPED_LOGGER = "reactor.core.publisher.Operators";

  /** Message exact de la fermeture de la connexion entrante dans Reactor Netty. */
  private static final String INBOUND_CLOSED = "Connection has been closed";

  @Override
  public FilterReply decide(
      @Nullable Marker marker,
      Logger logger,
      Level level,
      @Nullable String format,
      Object @Nullable [] params,
      @Nullable Throwable error) {
    if (error == null) {
      return FilterReply.NEUTRAL;
    }
    boolean ignored =
        switch (logger.getName()) {
          case CLIENT_LOGGER -> isInterruption(error);
          case DROPPED_LOGGER -> isInboundInterruption(error);
          default -> false;
        };
    if (!ignored) {
      return FilterReply.NEUTRAL;
    }
    // Sans erreur en argument : ce filtre reste neutre sur cette ligne.
    LOG.debug("Coupure écartée ({}) : {}", logger.getName(), error.getClass().getSimpleName());
    return FilterReply.DENY;
  }

  private static boolean isInboundInterruption(Throwable error) {
    return error instanceof AbortedException && INBOUND_CLOSED.equals(error.getMessage())
        || isReset(error);
  }

  private static boolean isInterruption(Throwable error) {
    return error instanceof AbortedException
        || error instanceof PrematureCloseException
        || error instanceof ClosedChannelException
        || isReset(error);
  }

  private static boolean isReset(Throwable error) {
    String message = error instanceof IOException ? error.getMessage() : null;
    return message != null
        && (message.contains("Connection reset") || message.contains("Broken pipe"));
  }
}
