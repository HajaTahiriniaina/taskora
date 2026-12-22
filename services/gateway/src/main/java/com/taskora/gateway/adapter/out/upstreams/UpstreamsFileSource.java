package com.taskora.gateway.adapter.out.upstreams;

import com.taskora.gateway.application.port.out.UpstreamSettingsSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.UpstreamSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lit le fichier d'amonts de {@code taskora-upstream} ({@code map "" $upstream_x { default "v"; }},
 * une ligne par clé) et le relit à chaud. Fichier absent ou illisible, ou valeur hors format : la
 * dernière valeur valide est gardée, sinon {@code api:80}. Les journaux ne reproduisent jamais le
 * contenu du fichier.
 */
public final class UpstreamsFileSource implements UpstreamSettingsSource, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(UpstreamsFileSource.class);
  private static final Pattern LINE =
      Pattern.compile(
          "^\\s*map\\s+\"\"\\s+\\$([a-z0-9_]+)\\s*\\{\\s*default\\s+\"([^\"]*)\"\\s*;\\s*\\}\\s*$");

  private final Path file;
  private final ScheduledExecutorService scheduler;
  private volatile UpstreamSettings current = UpstreamSettings.defaults();
  private long lastModified = -1;
  private long lastSize = -1;
  private boolean missingReported;

  private UpstreamsFileSource(Path file) {
    this.file = file;
    this.scheduler =
        Executors.newSingleThreadScheduledExecutor(runnable -> {
          Thread thread = new Thread(runnable, "upstreams-file-poll");
          thread.setDaemon(true);
          return thread;
        });
  }

  /**
   * Charge le fichier puis le surveille.
   *
   * @param file fichier d'amonts
   * @param poll période de contrôle de la date de modification
   * @return la source, à fermer à l'arrêt
   */
  public static UpstreamsFileSource watch(Path file, Duration poll) {
    UpstreamsFileSource source = new UpstreamsFileSource(file);
    source.refresh();
    long periodMillis = Math.max(poll.toMillis(), 10);
    source.scheduler.scheduleWithFixedDelay(
        source::refresh, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    return source;
  }

  @Override
  public UpstreamSettings current() {
    return current;
  }

  @Override
  public void close() {
    scheduler.shutdownNow();
  }

  private void refresh() {
    try {
      doRefresh();
    } catch (RuntimeException e) {
      LOG.warn("Fichier d'amonts : relecture impossible ({})", e.getClass().getSimpleName());
    }
  }

  private void doRefresh() {
    long modified;
    long size;
    try {
      modified = Files.getLastModifiedTime(file).toMillis();
      size = Files.size(file);
    } catch (IOException e) {
      if (!missingReported) {
        missingReported = true;
        LOG.warn("Fichier d'amonts absent ou illisible : dernières valeurs valides conservées");
      }
      return;
    }
    missingReported = false;
    if (modified == lastModified && size == lastSize) {
      return;
    }
    String content;
    try {
      content = Files.readString(file);
    } catch (IOException | RuntimeException e) {
      LOG.warn("Fichier d'amonts illisible : dernières valeurs valides conservées");
      return;
    }
    lastModified = modified;
    lastSize = size;
    current = merge(current, content);
  }

  private static UpstreamSettings merge(UpstreamSettings previous, String content) {
    Map<String, Family> byVariable = new HashMap<>();
    for (Family family : Family.values()) {
      if (family != Family.DEFAULT) {
        byVariable.put(family.nginxVariable(), family);
      }
    }
    UpstreamSettings result = previous;
    for (String line : content.split("\\R")) {
      Matcher matcher = LINE.matcher(line);
      if (!matcher.matches()) {
        continue;
      }
      String variable = matcher.group(1);
      String value = matcher.group(2);
      if (variable == null || value == null) {
        continue;
      }
      Family family = byVariable.get(variable);
      if (family == null) {
        continue;
      }
      if (UpstreamSettings.isValidFormat(value)) {
        result = result.with(family, value);
      } else {
        LOG.warn(
            "Fichier d'amonts : valeur hors format pour {}, valeur précédente conservée", family);
      }
    }
    return result;
  }
}
