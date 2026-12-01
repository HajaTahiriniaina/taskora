package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * U14 (phase-3-board-workorder-t0-t1.md §14.1 A1–A3, §14.3 U14-T2) — analyse statique du gabarit
 * {@code frontend/nginx.conf} : écoute interne 8088 qui ne relaie que {@code POST
 * /internal/invitations/claim} vers l'amont de T1 ({@code ${BOARD_T1_UPSTREAM}}, même variable que
 * les routes de T1), refus explicite de {@code /internal/} sur l'écoute publique, et aucun secret
 * ni corps dans la configuration ou les journaux. Hors {@code compat} : lancé par {@code verify}.
 */
class NginxClaimListenerStaticTest {
  private static final Path NGINX_CONF = Path.of("../../frontend/nginx.conf");
  private static final String CLAIM_LOCATION = "location = /internal/invitations/claim";
  private static final String T1_VARIABLE = "${BOARD_T1_UPSTREAM}";

  private static String source;
  private static Block root;

  // ------------------------------------------------------------------ analyse minimale du gabarit

  /** Directive simple ({@code nom arg…;}) ou bloc ({@code en-tête { … }}). */
  sealed interface Node permits Directive, Block {}

  record Directive(List<String> words) implements Node {
    String name() {
      return words.getFirst();
    }

    List<String> args() {
      return words.subList(1, words.size());
    }
  }

  record Block(List<String> header, List<Node> children) implements Node {
    String headerText() {
      return String.join(" ", header);
    }

    List<Directive> directives(String name) {
      return children.stream()
          .filter(Directive.class::isInstance)
          .map(Directive.class::cast)
          .filter(d -> d.name().equals(name))
          .toList();
    }

    List<Block> blocks(String name) {
      return children.stream()
          .filter(Block.class::isInstance)
          .map(Block.class::cast)
          .filter(b -> !b.header().isEmpty() && b.header().getFirst().equals(name))
          .toList();
    }

    /** Toutes les directives de ce bloc et de ses sous-blocs. */
    List<Directive> allDirectives(String name) {
      List<Directive> out = new ArrayList<>(directives(name));
      children.stream()
          .filter(Block.class::isInstance)
          .map(Block.class::cast)
          .forEach(b -> out.addAll(b.allDirectives(name)));
      return out;
    }
  }

  /** Découpe en mots (guillemets simples ou doubles respectés), commentaires {@code #} retirés. */
  private static final class Parser {
    private final String text;
    private int pos;

    Parser(String text) {
      this.text = text;
    }

    Block parse() {
      Block b = new Block(List.of(), readChildren());
      assertThat(pos).as("accolades équilibrées dans nginx.conf").isEqualTo(text.length());
      return b;
    }

    private List<Node> readChildren() {
      List<Node> nodes = new ArrayList<>();
      List<String> words = new ArrayList<>();
      while (pos < text.length()) {
        char c = text.charAt(pos);
        if (Character.isWhitespace(c)) {
          pos++;
        } else if (c == '#') {
          while (pos < text.length() && text.charAt(pos) != '\n') {
            pos++;
          }
        } else if (c == ';') {
          pos++;
          nodes.add(new Directive(List.copyOf(words)));
          words.clear();
        } else if (c == '{') {
          pos++;
          List<String> header = List.copyOf(words);
          words.clear();
          nodes.add(new Block(header, readChildren()));
        } else if (c == '}') {
          pos++;
          assertThat(words).as("directive sans « ; » avant « } »").isEmpty();
          return nodes;
        } else {
          words.add(readWord());
        }
      }
      assertThat(words).as("directive sans « ; » en fin de fichier").isEmpty();
      return nodes;
    }

    private String readWord() {
      StringBuilder w = new StringBuilder();
      while (pos < text.length()) {
        char c = text.charAt(pos);
        if (c == '\'' || c == '"') {
          int end = text.indexOf(c, pos + 1);
          assertThat(end).as("guillemet fermant dans nginx.conf").isPositive();
          w.append(text, pos + 1, end);
          pos = end + 1;
        } else if (c == '$' && pos + 1 < text.length() && text.charAt(pos + 1) == '{') {
          // ${VARIABLE} du gabarit (envsubst), à ne pas prendre pour un bloc
          int end = text.indexOf('}', pos);
          w.append(text, pos, end + 1);
          pos = end + 1;
        } else if (Character.isWhitespace(c) || c == ';' || c == '{' || c == '}' || c == '#') {
          break;
        } else {
          w.append(c);
          pos++;
        }
      }
      return w.toString();
    }
  }

  /** Texte du gabarit sans ses commentaires (guillemets respectés). */
  private static String withoutComments(String text) {
    StringBuilder out = new StringBuilder();
    char quote = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (quote != 0) {
        if (c == quote) {
          quote = 0;
        }
        out.append(c);
      } else if (c == '\'' || c == '"') {
        quote = c;
        out.append(c);
      } else if (c == '#') {
        while (i < text.length() && text.charAt(i) != '\n') {
          i++;
        }
        out.append('\n');
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /** Durée nginx ({@code 500ms}, {@code 1s}, {@code 1m}, nombre seul = secondes) en millisecondes. */
  private static long millis(String value) {
    Matcher m = Pattern.compile("(\\d+)(ms|s|m)?").matcher(value);
    assertThat(m.matches()).as("durée nginx lisible : %s", value).isTrue();
    long n = Long.parseLong(m.group(1));
    String unit = m.group(2) == null ? "s" : m.group(2);
    return switch (unit) {
      case "ms" -> n;
      case "m" -> n * 60_000;
      default -> n * 1_000;
    };
  }

  @BeforeAll
  static void load() throws IOException {
    assertThat(Files.exists(NGINX_CONF)).as("gabarit %s", NGINX_CONF).isTrue();
    source = Files.readString(NGINX_CONF);
    root = new Parser(source).parse();
  }

  private static List<Block> servers() {
    List<Block> out = new ArrayList<>(root.blocks("server"));
    root.blocks("http").forEach(h -> out.addAll(h.blocks("server")));
    return out;
  }

  private static Optional<Block> server(String port) {
    return servers().stream()
        .filter(
            s ->
                s.directives("listen").stream()
                    .anyMatch(l -> l.args().getFirst().equals(port)))
        .findFirst();
  }

  private static Block internalServer() {
    Optional<Block> s = server("8088");
    assertThat(s).as("bloc server avec « listen 8088; » (U14 A1)").isPresent();
    return s.orElseThrow();
  }

  private static Block publicServer() {
    Optional<Block> s = server("80");
    assertThat(s).as("bloc server « listen 80; »").isPresent();
    return s.orElseThrow();
  }

  private static Block claimLocation() {
    List<Block> claim =
        internalServer().blocks("location").stream()
            .filter(l -> l.headerText().equals(CLAIM_LOCATION))
            .toList();
    assertThat(claim).as("« %s » dans l'écoute 8088", CLAIM_LOCATION).hasSize(1);
    return claim.getFirst();
  }

  /** Valeur d'une directive à un argument, cherchée dans la location puis dans le server. */
  private static Optional<String> inherited(Block location, Block server, String name) {
    for (Block b : List.of(location, server)) {
      List<Directive> d = b.directives(name);
      if (!d.isEmpty()) {
        return Optional.of(d.getLast().args().getFirst());
      }
    }
    return root.directives(name).stream().map(d -> d.args().getFirst()).findFirst();
  }

  private static boolean returns404(Block location) {
    return location.directives("return").stream()
        .anyMatch(r -> !r.args().isEmpty() && r.args().getFirst().equals("404"));
  }

  // ------------------------------------------------------------------ écoute interne 8088

  @Test
  @DisplayName("U14-T2 — nginx.conf : un bloc server écoute sur 8088 (adresse fixe du claim)")
  void internalListenerExists() {
    internalServer();
  }

  @Test
  @DisplayName(
      "U14-T2 — écoute 8088 : une seule location relayée, exactement « location = /internal/invitations/claim »")
  void onlyClaimIsRelayed() {
    List<Block> relayed =
        internalServer().blocks("location").stream()
            .filter(l -> !l.allDirectives("proxy_pass").isEmpty())
            .toList();
    assertThat(relayed).extracting(Block::headerText).containsExactly(CLAIM_LOCATION);
  }

  @Test
  @DisplayName(
      "U14-T2 / A3 — le proxy_pass du claim est une variable construite sur ${BOARD_T1_UPSTREAM}")
  void claimUsesT1Upstream() {
    Block claim = claimLocation();
    List<Directive> pass = claim.directives("proxy_pass");
    assertThat(pass).as("un proxy_pass dans la location du claim").hasSize(1);
    String target = pass.getFirst().args().getFirst();
    assertThat(target).as("proxy_pass vers une variable (résolution à la requête)").matches("\\$\\w+");
    List<Directive> set = new ArrayList<>(claim.directives("set"));
    set.addAll(internalServer().directives("set"));
    assertThat(set)
        .as("set %s \"http://%s\"", target, T1_VARIABLE)
        .anyMatch(
            d ->
                d.args().size() == 2
                    && d.args().get(0).equals(target)
                    && d.args().get(1).equals("http://" + T1_VARIABLE));
  }

  @Test
  @DisplayName("U14-T2 — écoute 8088 : « location / » répond 404 (aucun autre chemin relayé)")
  void everythingElseIs404() {
    List<Block> fallback =
        internalServer().blocks("location").stream()
            .filter(l -> l.headerText().equals("location /"))
            .toList();
    assertThat(fallback).as("« location / » dans l'écoute 8088").hasSize(1);
    assertThat(returns404(fallback.getFirst())).as("return 404 …").isTrue();
    assertThat(fallback.getFirst().allDirectives("proxy_pass")).isEmpty();
  }

  @Test
  @DisplayName(
      "U14-T2 — claim : proxy_connect_timeout ≤ 1 s et proxy_read_timeout ≥ 4 s (identity décide du rejeu)")
  void claimTimeouts() {
    Block claim = claimLocation();
    Block server = internalServer();
    Optional<String> connect = inherited(claim, server, "proxy_connect_timeout");
    Optional<String> read = inherited(claim, server, "proxy_read_timeout");
    assertThat(connect).as("proxy_connect_timeout explicite (défaut nginx : 60 s)").isPresent();
    assertThat(read).as("proxy_read_timeout explicite").isPresent();
    assertThat(millis(connect.orElseThrow())).isLessThanOrEqualTo(1_000);
    assertThat(millis(read.orElseThrow())).isGreaterThanOrEqualTo(4_000);
  }

  // ------------------------------------------------------------------ tout le fichier

  @Test
  @DisplayName(
      "U14-T2 — aucun secret ni corps : ni $http_x_internal_secret, ni $request_body, ni $http_ dans un log_format, ni proxy_set_header X-Internal-Secret")
  void noSecretAnywhere() {
    String effective = withoutComments(source).toLowerCase(Locale.ROOT);
    assertThat(effective).doesNotContain("$http_x_internal_secret").doesNotContain("$request_body");
    List<Directive> formats = root.allDirectives("log_format");
    for (Block s : servers()) {
      formats.addAll(s.allDirectives("log_format"));
    }
    root.blocks("http").forEach(h -> formats.addAll(h.allDirectives("log_format")));
    assertThat(formats)
        .as("log_format sans en-tête de requête")
        .noneMatch(f -> String.join(" ", f.args()).toLowerCase(Locale.ROOT).contains("$http_"));
    List<Directive> headers = new ArrayList<>(root.allDirectives("proxy_set_header"));
    root.blocks("http").forEach(h -> headers.addAll(h.allDirectives("proxy_set_header")));
    for (Block s : servers()) {
      headers.addAll(s.allDirectives("proxy_set_header"));
    }
    assertThat(headers)
        .as("aucun proxy_set_header X-Internal-Secret")
        .noneMatch(h -> h.args().getFirst().equalsIgnoreCase("X-Internal-Secret"));
  }

  @Test
  @DisplayName(
      "U14-T2 / A2 — écoute 80 : « location ^~ /internal/ » → 404, déclarée avant les « location ~ »")
  void publicInternalRefused() {
    List<Block> locations = publicServer().blocks("location");
    int internal = -1;
    int firstRegex = -1;
    for (int i = 0; i < locations.size(); i++) {
      String h = locations.get(i).headerText();
      if (h.equals("location ^~ /internal/")) {
        internal = i;
      }
      if (firstRegex < 0 && (h.startsWith("location ~ ") || h.startsWith("location ~* "))) {
        firstRegex = i;
      }
    }
    assertThat(internal).as("« location ^~ /internal/ » dans l'écoute 80").isNotNegative();
    Block refused = locations.get(internal);
    assertThat(returns404(refused)).as("return 404 …").isTrue();
    assertThat(refused.allDirectives("proxy_pass")).as("jamais relayé").isEmpty();
    assertThat(internal).as("avant la première « location ~ »").isLessThan(firstRegex);
  }

  @Test
  @DisplayName(
      "U14-T2 / A3 — ${BOARD_T1_UPSTREAM} référencé exactement 2 fois (route T1 et claim)")
  void t1UpstreamReferencedTwice() {
    String effective = withoutComments(source);
    int count = 0;
    for (int i = effective.indexOf(T1_VARIABLE); i >= 0; i = effective.indexOf(T1_VARIABLE, i + 1)) {
      count++;
    }
    assertThat(count).isEqualTo(2);
  }
}
