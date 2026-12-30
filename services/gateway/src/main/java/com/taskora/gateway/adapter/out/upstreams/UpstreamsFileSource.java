package com.taskora.gateway.adapter.out.upstreams;

import com.taskora.gateway.application.port.out.LoginLimitSwitchPort;
import com.taskora.gateway.application.port.out.UpstreamsFileState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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
 * Lit le fichier d'amonts de {@code taskora-upstream} ({@code map "" $variable { default "v"; }},
 * une ligne par variable) et le relit à chaud (G-ADR-12, G-ADR-14). Seule {@code
 * $gateway_login_limit} est interprétée ; les autres variables, inconnues ou anciennes, sont
 * ignorées sans journal.
 *
 * <ul>
 *   <li>Fichier reconnu : au moins une ligne lisible de variable {@code $upstream_*} ou {@code
 *       $gateway_login_limit}. Tant qu'aucun n'a été lu, {@link #loaded()} est faux.
 *   <li>Fichier devenu illisible ou non reconnu : le dernier état est gardé.
 *   <li>Ligne hors commentaire qui cite {@code gateway_login_limit} sans être lisible : tout le
 *       fichier est écarté, comme un fichier illisible.
 *   <li>Limite absente d'un fichier reconnu : {@code off}. Valeur hors format : l'état précédent
 *       est gardé ({@code off} à la première lecture).
 * </ul>
 *
 * <p>Les journaux ne reproduisent rien du fichier.
 */
public final class UpstreamsFileSource
    implements UpstreamsFileState, LoginLimitSwitchPort, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(UpstreamsFileSource.class);
  private static final Pattern LINE =
      Pattern.compile(
          "^\\s*map\\s+\"\"\\s+\\$([a-z0-9_]+)\\s*\\{\\s*default\\s+\"([^\"]*)\"\\s*;\\s*\\}\\s*$");
  private static final String LOGIN_LIMIT_VARIABLE = "gateway_login_limit";
  private static final String UPSTREAM_PREFIX = "upstream_";
  // Quantificateur possessif : coût linéaire, même sur une très longue ligne.
  private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_]++");

  private final Path file;
  private final ScheduledExecutorService scheduler;
  private final List<Runnable> loginLimitOffListeners = new CopyOnWriteArrayList<>();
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
    if (variables == null) {
      return;
    }
    if (variables.keySet().stream().noneMatch(UpstreamsFileSource::isRecognized)) {
      LOG.warn("Fichier d'amonts sans ligne reconnue : {}", kept());
      return;
    }
    applyLoginLimit(variables.get(LOGIN_LIMIT_VARIABLE));
    if (!loaded) {
      loaded = true;
      LOG.info("Fichier d'amonts lu : gateway prête");
    }
  }

  private static boolean isRecognized(String variable) {
    return variable.startsWith(UPSTREAM_PREFIX) || LOGIN_LIMIT_VARIABLE.equals(variable);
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

  /** Lignes lisibles du fichier, ou {@code null} si une ligne de la limite ne l'est pas. */
  private @Nullable Map<String, String> parse(String content) {
    Map<String, String> variables = new HashMap<>();
    int number = 0;
    for (String line : content.split("\\R")) {
      number++;
      Matcher matcher = LINE.matcher(line);
      if (matcher.matches()) {
        String variable = matcher.group(1);
        String value = matcher.group(2);
        if (variable != null && value != null) {
          variables.put(variable, value);
        }
      } else if (citesLoginLimit(line)) {
        LOG.warn(
            "Fichier d'amonts : ligne {} illisible ({}), {}", number, LOGIN_LIMIT_VARIABLE, kept());
        return null;
      }
    }
    return variables;
  }

  /** Vrai pour une ligne, hors commentaire, qui cite la limite de connexion. */
  private static boolean citesLoginLimit(String line) {
    if (line.stripLeading().startsWith("#")) {
      return false;
    }
    Matcher words = WORD.matcher(line);
    while (words.find()) {
      if (LOGIN_LIMIT_VARIABLE.equals(words.group().toLowerCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }
}
