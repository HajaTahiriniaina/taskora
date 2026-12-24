package com.taskora.gateway.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Marker;
import reactor.netty.channel.AbortedException;
import reactor.netty.http.client.PrematureCloseException;

/**
 * Le client Reactor Netty journalise avec sa pile toute erreur de connexion, coupures ordinaires
 * comprises (abandon du client, amont qui ferme). Ces seules coupures sont écartées : la même
 * erreur atteint {@code UpstreamErrorHandler}, qui écrit une ligne courte. Toute autre erreur reste
 * journalisée avec sa pile. Déclaré dans {@code logback-spring.xml}.
 */
public final class InterruptedExchangeTurboFilter extends TurboFilter {
  private static final String CLIENT_LOGGER = "reactor.netty.http.client.HttpClientConnect";

  @Override
  public FilterReply decide(
      @Nullable Marker marker,
      Logger logger,
      Level level,
      @Nullable String format,
      Object @Nullable [] params,
      @Nullable Throwable error) {
    return error != null && CLIENT_LOGGER.equals(logger.getName()) && isInterruption(error)
        ? FilterReply.DENY
        : FilterReply.NEUTRAL;
  }

  private static boolean isInterruption(Throwable error) {
    if (error instanceof AbortedException
        || error instanceof PrematureCloseException
        || error instanceof ClosedChannelException) {
      return true;
    }
    String message = error instanceof IOException ? error.getMessage() : null;
    return message != null
        && (message.contains("Connection reset") || message.contains("Broken pipe"));
  }
}
