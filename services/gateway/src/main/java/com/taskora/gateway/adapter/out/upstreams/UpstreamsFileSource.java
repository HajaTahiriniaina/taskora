package com.taskora.gateway.adapter.out.upstreams;

import com.taskora.gateway.application.port.out.LoginLimitSwitchPort;
import com.taskora.gateway.application.port.out.UpstreamSettingsSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.UpstreamSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lit le fichier d'amonts de {@code taskora-upstream} ({@code map "" $upstream_x { default "v"; }},
 * une ligne par clé) et le relit à chaud (G-ADR-12, G-ADR-14).
 *
 * <ul>
 *   <li>Tant qu'aucune lecture n'a donné au moins un amont valide, {@link #loaded()} est faux.
 *   <li>Fichier devenu illisible ou sans amont reconnu : les dernières valeurs sont gardées.
 *   <li>Clé absente d'un fichier lu : {@code api:80}. Valeur hors format : la précédente est gardée
 *       ; à la première lecture, où il n'y en a pas, le fichier vaut un fichier illisible.
 * </ul>
 *
 * <p>Les journaux ne reproduisent que des valeurs au format valide.
 */
public final class UpstreamsFileSource
    implements UpstreamSettingsSource, LoginLimitSwitchPort, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(UpstreamsFileSource.class);
  private static final Pattern LINE =
      Pattern.compile(
          "^\\s*map\\s+\"\"\\s+\\$([a-z0-9_]+)\\s*\\{\\s*default\\s+\"([^\"]*)\"\\s*;\\s*\\}\\s*$");
  private static final String LOGIN_LIMIT_VARIABLE = "gateway_login_limit";

  private final Path file;
  private final ScheduledExecutorService scheduler;
  private final List<Runnable> loginLimitOffListeners = new CopyOnWriteArrayList<>();
  private volatile UpstreamSettings current = UpstreamSettings.defaults();
  private volatile boolean loaded;
  private volatile boolean loginLimitOn;
  private long lastModified = -1;
  private long lastSize = -1;
  private boolean unreadableReported;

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
  public boolean loaded() {
    return loaded;
  }

  @Override
  public boolean isOn() {
    return loginLimitOn;
  }

  /**
   * Abonne une action au passage de la limite de connexion de {@code on} à {@code off}.
   *
   * @param listener action, exécutée sur le fil de relecture
   */
  public void onLoginLimitOff(Runnable listener) {
    loginLimitOffListeners.add(listener);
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
    String content;
    try {
      modified = Files.getLastModifiedTime(file).toMillis();
      size = Files.size(file);
      if (modified == lastModified && size == lastSize) {
        return;
      }
      content = Files.readString(file);
    } catch (IOException e) {
      reportUnreadable();
      return;
    }
    unreadableReported = false;
    lastModified = modified;
    lastSize = size;
    apply(content);
  }

  private void reportUnreadable() {
    // La date est oubliée : un fichier remis en place à l'identique sera relu.
    lastModified = -1;
    if (!unreadableReported) {
      unreadableReported = true;
      LOG.warn("Fichier d'amonts absent ou illisible : {}", kept());
    }
  }

  private String kept() {
    return loaded
        ? "dernières valeurs valides conservées"
        : "gateway non prête, aucun amont appelé";
  }

  private void apply(String content) {
    Map<String, String> variables = parse(content);
    UpstreamSettings previous = current;
    UpstreamSettings next = UpstreamSettings.defaults();
    List<Family> missing = new ArrayList<>();
    int recognized = 0;
    boolean invalid = false;
    for (Family family : Family.values()) {
      if (family == Family.DEFAULT) {
        continue;
      }
      String value = variables.get(family.nginxVariable());
      if (value == null) {
        missing.add(family);
      } else if (UpstreamSettings.isValidFormat(value)) {
        next = next.with(family, value);
        recognized++;
      } else {
        invalid = true;
        LOG.warn(
            "Fichier d'amonts : valeur hors format pour {}, {}",
            family.key(),
            loaded ? "valeur précédente conservée" : kept());
        next = next.with(family, previous.hostPort(family));
      }
    }
    // Première lecture : retomber sur api:80 annulerait en silence une tranche basculée.
    if (invalid && !loaded) {
      return;
    }
    if (recognized == 0) {
      LOG.warn("Fichier d'amonts sans amont reconnu : {}", kept());
      return;
    }
    missing.forEach(family ->
        LOG.warn(
            "Fichier d'amonts : clé {} absente, {} utilisé",
            family.key(),
            UpstreamSettings.DEFAULT_HOST_PORT));
    report(previous, next);
    current = next;
    applyLoginLimit(variables.get(LOGIN_LIMIT_VARIABLE));
    loaded = true;
  }

  private void report(UpstreamSettings previous, UpstreamSettings next) {
    List<String> effective = new ArrayList<>();
    for (Family family : Family.values()) {
      if (family == Family.DEFAULT) {
        continue;
      }
      String before = previous.hostPort(family);
      String after = next.hostPort(family);
      if (!loaded) {
        effective.add(family.key() + "=" + after);
      } else if (!before.equals(after)) {
        LOG.info("Amont {} {} → {}", family.key(), before, after);
      }
    }
    if (!loaded) {
      LOG.info("Amonts effectifs : {}", String.join(", ", effective));
    }
  }

  private void applyLoginLimit(@Nullable String value) {
    if (value != null && !"on".equals(value) && !"off".equals(value)) {
      LOG.warn("Fichier d'amonts : valeur hors format pour GATEWAY_LOGIN_LIMIT, ignorée");
      return;
    }
    boolean next = "on".equals(value);
    if (next == loginLimitOn) {
      return;
    }
    loginLimitOn = next;
    LOG.info("GATEWAY_LOGIN_LIMIT {}", next ? "off → on" : "on → off");
    if (!next) {
      loginLimitOffListeners.forEach(Runnable::run);
    }
  }

  private static Map<String, String> parse(String content) {
    Map<String, String> variables = new HashMap<>();
    for (String line : content.split("\\R")) {
      Matcher matcher = LINE.matcher(line);
      if (!matcher.matches()) {
        continue;
      }
      String variable = matcher.group(1);
      String value = matcher.group(2);
      if (variable != null && value != null) {
        variables.put(variable, value);
      }
    }
    return variables;
  }
}
