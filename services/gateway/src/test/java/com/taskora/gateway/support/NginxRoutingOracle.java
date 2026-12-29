package com.taskora.gateway.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Oracle de routage : lit {@code frontend/nginx.conf} (écoute 80) et applique l'algorithme
 * d'emplacements de nginx (G-ADR-4) : correspondance exacte {@code =}, plus long préfixe (arrêt si
 * {@code ^~}), expressions régulières {@code ~} dans l'ordre du fichier, sinon le plus long
 * préfixe. Le corpus de chemins est GÉNÉRÉ à partir des expressions du fichier, jamais recopié.
 */
public final class NginxRoutingOracle {
  /** Route sans service : aucune famille (404, ou 200 de santé, émis sans amont). */
  public static final String DEFAULT = "DEFAULT";

  private static final String NOT_UPSTREAM = "NOT_UPSTREAM";

  private record Location(String modifier, String pattern, Pattern regex, String target) {}

  private final List<Location> locations;

  private NginxRoutingOracle(List<Location> locations) {
    this.locations = locations;
  }

  /**
   * nginx.conf : propriété {@code nginx.conf.path}, sinon recherche en remontant l'arborescence.
   */
  public static Path locate() {
    String configured = System.getProperty("nginx.conf.path");
    if (configured != null) {
      return Path.of(configured);
    }
    Path dir = Path.of("").toAbsolutePath();
    while (dir != null) {
      Path candidate = dir.resolve("frontend").resolve("nginx.conf");
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
      dir = dir.getParent();
    }
    throw new IllegalStateException(
        "frontend/nginx.conf introuvable : monter tout le dépôt ou passer -Dnginx.conf.path");
  }

  public static NginxRoutingOracle load() {
    try {
      return parse(Files.readString(locate()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static NginxRoutingOracle parse(String conf) {
    String text = conf.replaceAll("(?m)^\\s*#.*$", "");
    int first = text.indexOf("server {");
    int second = text.indexOf("server {", first + 1);
    String server = text.substring(first, second < 0 ? text.length() : second);
    Matcher m =
        Pattern.compile("location\\s+(?:(=|\\^~|~\\*|~)\\s+)?(\\S+)\\s*\\{").matcher(server);
    List<Location> found = new ArrayList<>();
    int from = 0;
    while (m.find(from)) {
      int depth = 1;
      int i = m.end();
      while (depth > 0 && i < server.length()) {
        char c = server.charAt(i++);
        depth += c == '{' ? 1 : c == '}' ? -1 : 0;
      }
      String body = server.substring(m.end(), i);
      from = i;
      String modifier = m.group(1) == null ? "" : m.group(1);
      String pattern = m.group(2);
      if (pattern.startsWith("@") || "~*".equals(modifier)) {
        continue;
      }
      Pattern regex = "~".equals(modifier) ? Pattern.compile(pattern) : null;
      found.add(new Location(modifier, pattern, regex, target(pattern, body, text)));
    }
    return new NginxRoutingOracle(found);
  }

  /**
   * G1 (G-ADR-10) : un emplacement peut lire {@code $route_…}, une {@code map} de {@code
   * $upstream_api_gateway}. L'oracle la résout par sa branche {@code legacy} (le routage des
   * tranches, que la gateway doit reproduire). Une {@code map} absente ou sans branche {@code
   * legacy} échoue.
   */
  private static String legacyBranch(String variable, String conf) {
    Matcher map =
        Pattern.compile(
                "map\\s+\\$upstream_api_gateway\\s+\\$"
                    + Pattern.quote(variable)
                    + "\\s*\\{([^}]*)\\}")
            .matcher(conf);
    if (!map.find()) {
      throw new IllegalStateException("map introuvable : " + variable);
    }
    Matcher legacy =
        Pattern.compile("(?m)(?:^|;)\\s*legacy\\s+(?:\\$([a-z0-9_]+)|([a-z0-9.-]+:[0-9]+))\\s*;")
            .matcher(map.group(1));
    if (!legacy.find()) {
      throw new IllegalStateException("branche legacy absente : " + variable);
    }
    return legacy.group(1) != null ? legacy.group(1) : legacy.group(2);
  }

  /**
   * Cible d'un emplacement. Sous /api/, ce qui ne vise aucune famille vaut {@link #DEFAULT} :
   * {@code $route_default} quelle que soit sa branche {@code legacy}, {@code $upstream_api_gateway}
   * seul, ou une réponse rendue par nginx ({@code return}). Les formes d'avant et d'après le
   * retrait de Symfony sont lues toutes deux. Une variable d'amont inconnue échoue.
   */
  private static String target(String pattern, String body, String conf) {
    Matcher set = Pattern.compile("set\\s+\\$\\w+\\s+\"http://\\$([a-z0-9_]+)\"").matcher(body);
    if (set.find()) {
      String var = set.group(1);
      if ("route_default".equals(var) || "upstream_api_gateway".equals(var)) {
        return DEFAULT;
      }
      if (var.startsWith("route_")) {
        var = legacyBranch(var, conf);
        if ("api:80".equals(var)) {
          return DEFAULT;
        }
      }
      // Avant le retrait, une « map » par méthode ; après, la variable de T1 directement.
      if ("attachment_t1_content_upstream".equals(var)) {
        return "ATTACHMENT_T1_UPSTREAM";
      }
      if ("upstream_identity".equals(var)) {
        return "IDENTITY_UPSTREAM";
      }
      Matcher family =
          Pattern.compile("upstream_(board|attachment|notification|import)_t(\\d)").matcher(var);
      if (family.matches()) {
        return family.group(1).toUpperCase(Locale.ROOT) + "_T" + family.group(2) + "_UPSTREAM";
      }
      throw new IllegalStateException("variable d'amont inconnue : " + var);
    }
    if (body.contains("proxy_pass http://api:80")) {
      return DEFAULT;
    }
    boolean underApi = pattern.startsWith("/api") || pattern.startsWith("^/api");
    boolean answeredByNginx =
        !body.contains("proxy_pass")
            && Pattern.compile("\\breturn\\s+[0-9]{3}\\b").matcher(body).find();
    return underApi && answeredByNginx ? DEFAULT : NOT_UPSTREAM;
  }

  /** Clé d'amont (ex. BOARD_T2_UPSTREAM) ou {@link #DEFAULT} pour un chemin sous /api/. */
  public String resolve(String method, String path) {
    String target = null;
    for (Location l : locations) {
      if ("=".equals(l.modifier) && l.pattern.equals(path)) {
        target = l.target;
        break;
      }
    }
    if (target == null) {
      Location best = null;
      for (Location l : locations) {
        boolean prefix = l.modifier.isEmpty() || "^~".equals(l.modifier);
        if (prefix
            && path.startsWith(l.pattern)
            && (best == null || l.pattern.length() > best.pattern.length())) {
          best = l;
        }
      }
      if (best != null && "^~".equals(best.modifier)) {
        target = best.target;
      } else {
        for (Location l : locations) {
          if (l.regex != null && l.regex.matcher(path).find()) {
            target = l.target;
            break;
          }
        }
        if (target == null && best != null) {
          target = best.target;
        }
      }
    }
    if (target == null || NOT_UPSTREAM.equals(target)) {
      throw new IllegalStateException("chemin non relayé par nginx vers un amont : " + path);
    }
    return target;
  }

  /** Chemins générés depuis chaque emplacement de /api, plus leurs variantes limites. */
  public Set<String> corpus() {
    Set<String> samples = new LinkedHashSet<>();
    for (Location l : locations) {
      if (!l.pattern.startsWith("/api") && !l.pattern.startsWith("^/api")) {
        continue;
      }
      if (l.regex != null) {
        String re = l.pattern.replaceFirst("^\\^", "").replaceFirst("\\$$", "");
        samples.addAll(expand(re));
      } else {
        samples.add(l.pattern);
        samples.add(l.pattern + "zz");
        samples.add(l.pattern + "zz/1");
      }
    }
    Set<String> withLimits = new LinkedHashSet<>(samples);
    for (String s : samples) {
      withLimits.add(s + "X");
      withLimits.add(s + "/x");
      withLimits.add(s + "/");
    }
    withLimits.add("/api/import/trello");
    withLimits.add("/api/health");
    withLimits.add("/api/boards/1/trello-files/x");
    withLimits.add("/api/boards/1/trello-files");
    withLimits.add("/api/attachments/1/content");
    withLimits.add("/api/attachments/abc/content");
    withLimits.add("/api/notificationsX");
    withLimits.add("/api/pushX");
    return withLimits;
  }

  /** Développe une expression régulière simple en exemples de chaînes qui la satisfont. */
  static List<String> expand(String re) {
    return new ArrayList<>(new LinkedHashSet<>(alternation(re, new int[] {0})));
  }

  private static List<String> alternation(String re, int[] p) {
    List<String> out = new ArrayList<>(sequence(re, p));
    while (p[0] < re.length() && re.charAt(p[0]) == '|') {
      p[0]++;
      out.addAll(sequence(re, p));
    }
    return out;
  }

  private static List<String> sequence(String re, int[] p) {
    List<String> acc = List.of("");
    while (p[0] < re.length()) {
      char c = re.charAt(p[0]);
      if (c == '|' || c == ')') {
        break;
      }
      List<String> atom;
      if (c == '(') {
        p[0]++;
        if (re.startsWith("?:", p[0])) {
          p[0] += 2;
        }
        atom = alternation(re, p);
        p[0]++;
      } else if (re.startsWith("[^/]+", p[0])) {
        p[0] += 5;
        atom = List.of("1");
      } else if (re.startsWith(".*", p[0])) {
        p[0] += 2;
        atom = List.of("", "x/y");
      } else if (c == '\\') {
        atom = List.of(String.valueOf(re.charAt(p[0] + 1)));
        p[0] += 2;
      } else {
        atom = List.of(String.valueOf(c));
        p[0]++;
      }
      if (p[0] < re.length() && re.charAt(p[0]) == '?') {
        p[0]++;
        List<String> optional = new ArrayList<>(atom);
        optional.add("");
        atom = optional;
      }
      List<String> next = new ArrayList<>();
      for (String a : acc) {
        for (String b : atom) {
          next.add(a + b);
        }
      }
      acc = next;
    }
    return acc;
  }
}
