package com.taskora.gateway.support;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;

/** Capture de tous les journaux de la JVM de test (racine Logback), niveaux de production. */
public final class LogCapture implements AutoCloseable {
  private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  public LogCapture() {
    appender.start();
    root.addAppender(appender);
  }

  public List<ILoggingEvent> events() {
    return List.copyOf(appender.list);
  }

  /** Tout ce qu'un événement peut exposer : message formaté, trace, MDC, paires clé-valeur. */
  public static String everything(ILoggingEvent e) {
    StringBuilder sb = new StringBuilder(e.getFormattedMessage());
    if (e.getThrowableProxy() != null) {
      sb.append('\n').append(ThrowableProxyUtil.asString(e.getThrowableProxy()));
    }
    sb.append('\n').append(e.getMDCPropertyMap());
    if (e.getKeyValuePairs() != null) {
      sb.append('\n').append(e.getKeyValuePairs());
    }
    if (e.getArgumentArray() != null) {
      for (Object a : e.getArgumentArray()) {
        sb.append('\n').append(a);
      }
    }
    return sb.toString();
  }

  public String all() {
    return events().stream().map(LogCapture::everything).collect(Collectors.joining("\n"));
  }

  @Override
  public void close() {
    root.detachAppender(appender);
    appender.stop();
  }
}
