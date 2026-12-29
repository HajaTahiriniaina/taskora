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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
 *   <li>Ligne hors commentaire qui cite une clé connue sans être lisible : tout le fichier est
 *       écarté, comme un fichier illisible.
 *   <li>Clé absente d'un fichier lu : service Java de la famille. Une valeur refusée ({@link
 *       UpstreamSettings#isRefused}) vaut une clé absente, mais sa ligne est reconnue.
 *   <li>Valeur hors format : la précédente est gardée ; à la première lecture, où il n'y en a pas,
 *       le fichier vaut un fichier illisible.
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
  // « set » échoue tant que le fichier porte api:80 : seule la réécriture par « init » répare.
  private static final String REPAIR_COMMAND =
      "docker compose run --rm --no-deps --entrypoint taskora-upstream web init --replace-api";
  private static final String LOGIN_LIMIT_VARIABLE = "gateway_login_limit";
  // Quantificateur possessif : coût linéaire, même sur une très longue ligne.
  private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_]++");
  private static final Set<String> KNOWN_NAMES = knownNames();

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
    if (variables == null) {
      return;
    }
    UpstreamSettings previous = current;
    UpstreamSettings next = UpstreamSettings.defaults();
    List<Family> missing = new ArrayList<>();
    Map<Family, String> refused = new EnumMap<>(Family.class);
    int recognized = 0;
    boolean invalid = false;
    for (Family family : Family.values()) {
      if (family == Family.DEFAULT) {
        continue;
      }
      String value = variables.get(family.nginxVariable());
      if (value == null) {
        missing.add(family);
      } else if (UpstreamSettings.isRefused(value)) {
        refused.put(family, value);
        recognized++;
      } else if (UpstreamSettings.isValidFormat(value)) {
        next = next.with(family, value);
        recognized++;
      } else {
        invalid = true;
        LOG.warn(
            "Fichier d'amonts : valeur hors format pour {}, {}",
            family.key(),
            loaded ? "valeur précédente conservée" : kept());
        String before = previous.hostPort(family);
        if (before != null) {
          next = next.with(family, before);
        }
      }
    }
    // Première lecture : retomber sur les défauts annulerait en silence une tranche basculée.
    if (invalid && !loaded) {
      return;
    }
    if (recognized == 0) {
      LOG.warn("Fichier d'amonts sans amont reconnu : {}", kept());
      return;
    }
    UpstreamSettings effective = next;
    missing.forEach(family ->
        LOG.warn(
            "Fichier d'amonts : clé {} absente, {} utilisé",
            family.key(),
            address(effective, family)));
    refused.forEach((family, value) ->
        LOG.warn(
            "Fichier d'amonts : {}={} refusé, {} utilisé. Réparer : {}",
            family.key(),
            value,
            address(effective, family),
            REPAIR_COMMAND));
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
      String before = address(previous, family);
      String after = address(next, family);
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

  /** Adresse à journaliser ; les familles du fichier ont toutes un amont. */
  private static String address(UpstreamSettings settings, Family family) {
    return String.valueOf(settings.hostPort(family));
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

  /** Lignes lisibles du fichier, ou {@code null} si la ligne d'une clé connue ne l'est pas. */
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
        continue;
      }
      String cited = citedName(line);
      if (cited != null) {
        LOG.warn("Fichier d'amonts : ligne {} illisible ({}), {}", number, cited, kept());
        return null;
      }
    }
    return variables;
  }

  /** Première clé connue citée par une ligne qui n'est pas un commentaire. */
  private static @Nullable String citedName(String line) {
    if (line.stripLeading().startsWith("#")) {
      return null;
    }
    Matcher words = WORD.matcher(line);
    while (words.find()) {
      String word = words.group().toLowerCase(Locale.ROOT);
      if (KNOWN_NAMES.contains(word)) {
        return word;
      }
    }
    return null;
  }

  /** Variables nginx et clés d'environnement lues par la gateway, en minuscules. */
  private static Set<String> knownNames() {
    Set<String> names = new HashSet<>();
    names.add(LOGIN_LIMIT_VARIABLE);
    for (Family family : Family.values()) {
      if (family != Family.DEFAULT) {
        names.add(family.nginxVariable());
        names.add(family.key().toLowerCase(Locale.ROOT));
      }
    }
    return Set.copyOf(names);
  }
}
