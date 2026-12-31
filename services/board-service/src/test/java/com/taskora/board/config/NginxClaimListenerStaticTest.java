package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * U14 (phase-3-board-workorder-t0-t1.md §14.1 A1–A3, §14.3 U14-T2), durci pour le lot N2 + m1
 * (phase-3-board-workorder-t2.md §6.2 ; revue docs/reviews/2026-12-01-board-u14-claim-routing.md
 * m1) — analyse statique de {@code frontend/nginx.conf}.
 *
 * <p>Le fichier n'est plus un gabarit envsubst : il est copié tel quel dans {@code
 * /etc/nginx/conf.d/default.conf}. La commutation vers la gateway ({@code $upstream_api_gateway})
 * vient du fichier monté et persistant {@code /etc/nginx/taskora-upstreams/upstreams.conf}, inclus
 * avant tout {@code map} et tout {@code server}. Les adresses des services sont fixes
 * (D-AMONTS-FIXES) : une {@code map} par famille ({@code $upstream_identity}, {@code
 * $upstream_board}…), pour que nginx les résolve à la requête. Aucun motif {@code ${NOM}} ne
 * subsiste : aucune valeur ne peut revenir de l'environnement du conteneur au redémarrage.
 *
 * <p>Écoute interne 8088 : seul {@code POST /internal/invitations/claim} est relayé (toute autre
 * méthode → 404), vers board ({@code $upstream_board}, même variable que les routes de board), avec
 * une URI fixe ({@code $claim_upstream/internal/invitations/claim}) et non l'URI brute du client.
 * Refus explicite de {@code /internal/} sur l'écoute publique, et aucun secret ni corps dans la
 * configuration ou les journaux. Hors {@code compat} : lancé par {@code verify}.
 */
class NginxClaimListenerStaticTest {
  private static final Path NGINX_CONF = Path.of("../../frontend/nginx.conf");
  private static final String CLAIM_LOCATION = "location = /internal/invitations/claim";
  private static final String UPSTREAMS_INCLUDE = "/etc/nginx/taskora-upstreams/upstreams.conf";
  private static final String CLAIM_PROXY_PASS = "$claim_upstream/internal/invitations/claim";
  private static final Pattern ENVSUBST = Pattern.compile("\\$\\{[A-Z_][A-Z0-9_]*\\}");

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

  /**
   * Durée nginx ({@code 500ms}, {@code 1s}, {@code 1m}, nombre seul = secondes) en millisecondes.
   */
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
            s -> s.directives("listen").stream().anyMatch(l -> l.args().getFirst().equals(port)))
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
    return followingNamedLocations(s.orElseThrow());
  }

  /**
   * Envois (SC-PROD-213) : « try_files /_absent @nom; » mène toujours à l'emplacement nommé, qui
   * relaie. Les deux sont lus comme un seul emplacement, celui du chemin public ; un emplacement
   * nommé doit servir exactement une fois.
   */
  private static Block followingNamedLocations(Block server) {
    List<Block> named =
        server.blocks("location").stream()
            .filter(l -> l.header().getLast().startsWith("@"))
            .toList();
    List<Block> followed = new ArrayList<>();
    List<Node> children = new ArrayList<>();
    for (Node node : server.children()) {
      if (!(node instanceof Block location) || !isBlock(node, "location")) {
        children.add(node);
        continue;
      }
      if (named.contains(location)) {
        continue;
      }
      List<Node> merged = new ArrayList<>(location.children());
      for (Directive jump : location.directives("try_files")) {
        if (!"/_absent".equals(jump.args().getFirst())) {
          continue;
        }
        assertThat(jump.args()).as("saut de « %s »", location.headerText()).hasSize(2);
        Block target =
            named.stream()
                .filter(n -> n.header().equals(List.of("location", jump.args().get(1))))
                .findFirst()
                .orElseThrow();
        merged.remove(jump);
        merged.addAll(target.children());
        followed.add(target);
      }
      children.add(new Block(location.header(), merged));
    }
    assertThat(followed)
        .as("emplacements nommés, suivis une fois")
        .hasSameElementsAs(
            named.stream().filter(n -> !n.allDirectives("proxy_pass").isEmpty()).toList());
    assertThat(followed).doesNotHaveDuplicates();
    return new Block(server.header(), children);
  }

  private static Block claimLocation() {
    List<Block> claim =
        internalServer().blocks("location").stream()
            .filter(l -> CLAIM_LOCATION.equals(l.headerText()))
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
        .anyMatch(r -> !r.args().isEmpty() && "404".equals(r.args().getFirst()));
  }

  /** Tous les blocs, à toute profondeur, sous {@code block} (lui exclu). */
  private static List<Block> allBlocks(Block block) {
    List<Block> out = new ArrayList<>();
    block.children().stream()
        .filter(Block.class::isInstance)
        .map(Block.class::cast)
        .forEach(b -> {
          out.add(b);
          out.addAll(allBlocks(b));
        });
    return out;
  }

  /** Position du premier enfant direct qui satisfait {@code test}, -1 sinon. */
  private static int indexOf(Block block, Predicate<Node> test) {
    List<Node> children = block.children();
    for (int i = 0; i < children.size(); i++) {
      if (test.test(children.get(i))) {
        return i;
      }
    }
    return -1;
  }

  private static boolean isDirective(Node n, String name) {
    return n instanceof Directive d && d.name().equals(name);
  }

  private static boolean isBlock(Node n, String name) {
    return n instanceof Block b && !b.header().isEmpty() && b.header().getFirst().equals(name);
  }

  /** Nombre d'occurrences de la variable nginx {@code $nom} (ou {@code ${nom}}), borne de mot. */
  private static int countVariable(String text, String name) {
    Matcher m =
        Pattern.compile(
                "\\$(?:\\{"
                    + Pattern.quote(name)
                    + "\\}|"
                    + Pattern.quote(name)
                    + "(?![A-Za-z0-9_]))")
            .matcher(text);
    int count = 0;
    while (m.find()) {
      count++;
    }
    return count;
  }

  /**
   * Une location relaie par {@code set $var "http://$amont";} puis {@code proxy_pass $var;} : un
   * seul proxy_pass (à toute profondeur), enfant direct, d'argument exactement {@code $var}, et un
   * seul {@code set $var}, d'argument exactement {@code http://$amont}, déclaré avant.
   */
  private static void assertRelaysThrough(Block location, String var, String upstream) {
    String what = location.headerText();
    assertThat(location.allDirectives("proxy_pass"))
        .as("un seul proxy_pass dans « %s »", what)
        .hasSize(1);
    List<Directive> pass = location.directives("proxy_pass");
    assertThat(pass).as("proxy_pass enfant direct de « %s »", what).hasSize(1);
    assertThat(pass.getFirst().args()).as("proxy_pass de « %s »", what).containsExactly(var);
    List<Directive> sets =
        location.allDirectives("set").stream()
            .filter(d -> !d.args().isEmpty() && d.args().getFirst().equals(var))
            .toList();
    assertThat(sets).as("un seul « set %s … » dans « %s »", var, what).hasSize(1);
    assertThat(location.directives("set"))
        .as("set %s \"http://%s\" dans « %s »", var, upstream, what)
        .anyMatch(d -> d.args().equals(List.of(var, "http://" + upstream)));
    int set =
        indexOf(
            location,
            n ->
                n instanceof Directive d
                    && "set".equals(d.name())
                    && d.args().getFirst().equals(var));
    int proxy = indexOf(location, n -> isDirective(n, "proxy_pass"));
    assertThat(set).as("set %s avant proxy_pass dans « %s »", var, what).isLessThan(proxy);
  }

  // ------------------------------------------------------------------ écoute interne 8088

  @Test
  @DisplayName("U14-T2 — nginx.conf : un bloc server écoute sur 8088 (adresse fixe du claim)")
  void internalListenerExists() {
    internalServer();
  }

  @Test
  @DisplayName(
      "U14-T2 — écoute 8088 : huit locations relayées, exactement le claim, « location = /internal/notifications » (T3), « location = /internal/imports/trello » (SC-IMPORT-049), les deux de l'import T2 (files et abandon) et les trois du port de stockage (SC-ATTACH-066)")
  void onlyClaimIsRelayed() {
    List<Block> relayed =
        internalServer().blocks("location").stream()
            .filter(l -> !l.allDirectives("proxy_pass").isEmpty())
            .toList();
    assertThat(relayed)
        .extracting(Block::headerText)
        .containsExactlyInAnyOrder(
            CLAIM_LOCATION,
            "location = /internal/notifications",
            "location = /internal/imports/trello",
            "location = /internal/imports/files",
            "location ~ ^/internal/imports/trello/(?<import_board_id>[0-9]+)/abandon$",
            "location = /internal/storage/inspect",
            "location = /internal/storage/release",
            "location ~ ^/internal/attachments/(?<storage_attachment_id>[0-9]+)/thumbnail$");
  }

  @Test
  @DisplayName(
      "U14-T2 / A3 — le claim relaie vers $upstream_board (set $claim_upstream \"http://$upstream_board\")")
  void claimUsesBoardUpstream() {
    Block claim = claimLocation();
    List<Directive> sets = new ArrayList<>(claim.allDirectives("set"));
    sets.addAll(internalServer().directives("set"));
    List<Directive> claimSets =
        sets.stream()
            .filter(d -> !d.args().isEmpty() && "$claim_upstream".equals(d.args().getFirst()))
            .toList();
    assertThat(claimSets)
        .as("set $claim_upstream … (location ou server de l'écoute 8088)")
        .isNotEmpty();
    assertThat(claimSets)
        .as("toute définition de $claim_upstream vaut exactement \"http://$upstream_board\"")
        .allMatch(d -> d.args().equals(List.of("$claim_upstream", "http://$upstream_board")));
  }

  @Test
  @DisplayName(
      "m1 — claim : un seul proxy_pass, d'argument exactement « $claim_upstream/internal/invitations/claim » (URI fixe)")
  void claimProxyPassHasFixedUri() {
    Block claim = claimLocation();
    assertThat(claim.allDirectives("proxy_pass"))
        .as("un seul proxy_pass dans la location du claim")
        .hasSize(1);
    List<Directive> pass = claim.directives("proxy_pass");
    assertThat(pass).as("proxy_pass enfant direct de la location (pas dans un if)").hasSize(1);
    assertThat(pass.getFirst().args())
        .as("URI fixe : nginx n'envoie jamais l'URI brute du client")
        .containsExactly(CLAIM_PROXY_PASS);
  }

  @Test
  @DisplayName(
      "m1 — claim : toute méthode autre que POST → 404 (if ($request_method != POST) { return 404 … } avant le proxy_pass)")
  void claimRefusesNonPost() {
    Block claim = claimLocation();
    Predicate<Node> postGuard =
        n ->
            isBlock(n, "if")
                && "if($request_method!=POST)".equals(String.join("", ((Block) n).header()));
    List<Block> guards = claim.blocks("if").stream().filter(postGuard::test).toList();
    assertThat(guards)
        .as("if ($request_method != POST) { … } dans la location du claim")
        .hasSize(1);
    Block guard = guards.getFirst();
    assertThat(returns404(guard)).as("return 404 … dans le if").isTrue();
    assertThat(guard.allDirectives("proxy_pass")).as("aucun proxy_pass dans le if").isEmpty();
    int guardIndex = indexOf(claim, postGuard);
    int proxyIndex = indexOf(claim, n -> isDirective(n, "proxy_pass"));
    assertThat(proxyIndex).as("proxy_pass dans la location du claim").isNotNegative();
    assertThat(guardIndex).as("if avant le proxy_pass").isLessThan(proxyIndex);
  }

  @Test
  @DisplayName("U14-T2 — écoute 8088 : « location / » répond 404 (aucun autre chemin relayé)")
  void everythingElseIs404() {
    List<Block> fallback =
        internalServer().blocks("location").stream()
            .filter(l -> "location /".equals(l.headerText()))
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

  private static final Pattern HTTP_VARIABLE = Pattern.compile("\\$http_[a-z0-9_]+");
  private static final List<String> ALLOWED_HTTP_VARIABLES =
      List.of("$http_referer", "$http_user_agent");

  /** Variables $http_ d'un log_format qui ne sont pas dans la liste blanche. */
  static List<String> forbiddenHttpVariables(String formatArgs) {
    List<String> forbidden = new ArrayList<>();
    Matcher m = HTTP_VARIABLE.matcher(formatArgs.toLowerCase(Locale.ROOT));
    while (m.find()) {
      if (!ALLOWED_HTTP_VARIABLES.contains(m.group())) {
        forbidden.add(m.group());
      }
    }
    return forbidden;
  }

  @Test
  @DisplayName(
      "U14-T2 — liste blanche $http_ : referer et user_agent admis, authorization et cookie refusés")
  void httpVariablesWhitelist() {
    assertThat(forbiddenHttpVariables("'$remote_addr \"$http_referer\" \"$http_user_agent\"'"))
        .isEmpty();
    assertThat(forbiddenHttpVariables("'$remote_addr \"$http_authorization\"'"))
        .containsExactly("$http_authorization");
    assertThat(forbiddenHttpVariables("'\"$http_referer\" $HTTP_COOKIE'"))
        .containsExactly("$http_cookie");
  }

  @Test
  @DisplayName(
      "U14-T2 — aucun secret ni corps : ni $http_x_internal_secret, ni $request_body, ni $http_ hors liste blanche (referer, user_agent) dans un log_format, ni proxy_set_header X-Internal-Secret")
  void noSecretAnywhere() {
    String effective = withoutComments(source).toLowerCase(Locale.ROOT);
    assertThat(effective).doesNotContain("$http_x_internal_secret").doesNotContain("$request_body");
    List<Directive> formats = root.allDirectives("log_format");
    for (Block s : servers()) {
      formats.addAll(s.allDirectives("log_format"));
    }
    root.blocks("http").forEach(h -> formats.addAll(h.allDirectives("log_format")));
    for (Directive f : formats) {
      assertThat(forbiddenHttpVariables(String.join(" ", f.args())))
          .as("log_format : variables $http_ hors liste blanche (referer, user_agent)")
          .isEmpty();
    }
    List<Directive> headers = new ArrayList<>(root.allDirectives("proxy_set_header"));
    root.blocks("http").forEach(h -> headers.addAll(h.allDirectives("proxy_set_header")));
    for (Block s : servers()) {
      headers.addAll(s.allDirectives("proxy_set_header"));
    }
    assertThat(headers)
        .as("aucun proxy_set_header X-Internal-Secret")
        .noneMatch(h -> "X-Internal-Secret".equalsIgnoreCase(h.args().getFirst()));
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
      if ("location ^~ /internal/".equals(h)) {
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

  // ------------------------------------------------------------------ N2 : amonts inclus,
  // rechargement

  @Test
  @DisplayName(
      "N2 — aucun motif envsubst ${NOM} hors commentaires (aucun amont ne vient de l'environnement du conteneur)")
  void noEnvsubstPlaceholder() {
    Matcher m = ENVSUBST.matcher(withoutComments(source));
    List<String> found = new ArrayList<>();
    while (m.find()) {
      found.add(m.group());
    }
    assertThat(found).as("motifs envsubst dans le texte effectif").isEmpty();
  }

  @Test
  @DisplayName(
      "N2 — « include /etc/nginx/taskora-upstreams/upstreams.conf; » une seule fois, au premier niveau, avant tout map et tout server")
  void upstreamsFileIncludedFirst() {
    List<Directive> includes = root.allDirectives("include");
    List<Directive> upstreams =
        includes.stream().filter(d -> d.args().contains(UPSTREAMS_INCLUDE)).toList();
    assertThat(upstreams).as("include du fichier d'amonts, dans tout le fichier").hasSize(1);
    List<Directive> topLevel =
        root.directives("include").stream()
            .filter(d -> d.args().equals(List.of(UPSTREAMS_INCLUDE)))
            .toList();
    assertThat(topLevel)
        .as("include %s; au premier niveau, argument exact", UPSTREAMS_INCLUDE)
        .hasSize(1);
    int include =
        indexOf(
            root,
            n ->
                isDirective(n, "include")
                    && ((Directive) n).args().equals(List.of(UPSTREAMS_INCLUDE)));
    int firstMap = indexOf(root, n -> isBlock(n, "map"));
    int firstServer = indexOf(root, n -> isBlock(n, "server"));
    assertThat(firstServer).as("au moins un bloc server au premier niveau").isNotNegative();
    assertThat(include).as("include avant le premier server").isLessThan(firstServer);
    if (firstMap >= 0) {
      assertThat(include).as("include avant le premier map").isLessThan(firstMap);
    }
  }

  private static final List<String> FAMILIES =
      List.of("identity", "board", "attachment", "notification", "import");

  @Test
  @DisplayName(
      "D-AMONTS-FIXES — nginx.conf définit les seules adresses des cinq familles (map \"\" $upstream_x { default \"x:8080\"; }) ; ni $upstream_api_gateway ni $identity_write_freeze")
  void fixedFamilyAddresses() {
    for (String family : FAMILIES) {
      List<Block> maps =
          allBlocks(root).stream()
              .filter(b -> !b.header().isEmpty() && "map".equals(b.header().getFirst()))
              .filter(b -> ("$upstream_" + family).equals(b.header().getLast()))
              .toList();
      assertThat(maps).as("une seule map $upstream_%s", family).hasSize(1);
      assertThat(maps.getFirst().header()).containsExactly("map", "", "$upstream_" + family);
      assertThat(maps.getFirst().children())
          .containsExactly(new Directive(List.of("default", family + ":8080")));
    }
    List<String> defined = new ArrayList<>();
    for (Block b : allBlocks(root)) {
      List<String> h = b.header();
      if (!h.isEmpty() && List.of("map", "geo", "split_clients").contains(h.getFirst())) {
        defined.add(h.getLast());
      }
    }
    for (String name : List.of("set", "js_set", "perl_set")) {
      root.allDirectives(name).stream()
          .filter(d -> !d.args().isEmpty())
          .forEach(d -> defined.add(d.args().getFirst()));
    }
    assertThat(defined.stream().filter(v -> v.startsWith("$upstream_")).toList())
        .containsExactlyInAnyOrderElementsOf(FAMILIES.stream().map(f -> "$upstream_" + f).toList());
    assertThat(defined).doesNotContain("$identity_write_freeze", "${identity_write_freeze}");
  }

  @Test
  @DisplayName(
      "SC-GW-014 / D-AMONTS-FIXES — comptes hors commentaires : $upstream_board ×7 (sa map, les routes T1 à T5, le claim), $upstream_identity ×2")
  void upstreamVariableCounts() {
    String effective = withoutComments(source);
    assertThat(countVariable(effective, "upstream_board")).as("$upstream_board").isEqualTo(7);
    assertThat(countVariable(effective, "upstream_identity")).as("$upstream_identity").isEqualTo(2);
  }

  @Test
  @DisplayName("Gel d'identité retiré : aucune variable du gel dans nginx.conf")
  void noFreezeVariableLeft() {
    assertThat(source).doesNotContainIgnoringCase("identity_write_freeze", "identity_write_frozen");
  }

  @Test
  @DisplayName(
      "SC-GW-014 / N2 — écoute 80 : chaque tranche T1…T5 fait set $board_upstream \"http://$route_board_tN\" puis proxy_pass $board_upstream ; map : legacy $upstream_board, sinon la gateway")
  void slicesRelayThroughIncludedVariables() {
    List<Block> locations = publicServer().blocks("location");
    for (int n = 1; n <= 5; n++) {
      String upstream = "$route_board_t" + n;
      List<Block> slice =
          locations.stream()
              .filter(l ->
                  l.allDirectives("set").stream()
                      .anyMatch(d ->
                          d.args().size() == 2 && d.args().get(1).equals("http://" + upstream)))
              .toList();
      assertThat(slice).as("une seule location de l'écoute 80 pour la tranche T%d", n).hasSize(1);
      Block location = slice.getFirst();
      assertThat(location.headerText())
          .as("tranche T%d : location par expression régulière", n)
          .startsWith("location ~ ");
      assertRelaysThrough(location, "$board_upstream", upstream);
      assertRouteMap(upstream, "$upstream_board");
    }
  }

  @Test
  @DisplayName(
      "SC-GW-014 / N2 — /api/auth/ et = /api/me : set $identity_upstream \"http://$route_identity\" puis proxy_pass $identity_upstream ; map : legacy $upstream_identity, sinon la gateway")
  void identityRelaysThroughIncludedVariable() {
    for (String header : List.of("location /api/auth/", "location = /api/me")) {
      List<Block> found =
          publicServer().blocks("location").stream()
              .filter(l -> header.equals(l.headerText()))
              .toList();
      assertThat(found).as("« %s » dans l'écoute 80", header).hasSize(1);
      assertRelaysThrough(found.getFirst(), "$identity_upstream", "$route_identity");
    }
    assertRouteMap("$route_identity", "$upstream_identity");
  }

  // ------------------------------------------------------------------ G1 : commutation vers la
  // gateway (G-ADR-10)

  /** Cible d'un emplacement relayé : un chemin qu'il sert, sa variable et son amont « legacy ». */
  private record Route(String sample, String variable, String legacy) {}

  private static final List<Route> ROUTES =
      List.of(
          new Route("/api/auth/login", "$route_identity", "$upstream_identity"),
          new Route("/api/me", "$route_identity", "$upstream_identity"),
          new Route("/api/boards", "$route_board_t1", "$upstream_board"),
          new Route("/api/boards/1/lists", "$route_board_t2", "$upstream_board"),
          new Route("/api/boards/1/labels", "$route_board_t3", "$upstream_board"),
          new Route("/api/cards/1/comments", "$route_board_t4", "$upstream_board"),
          new Route("/api/trash/cards/1", "$route_board_t5", "$upstream_board"),
          new Route("/api/attachments/1/content", "$route_attachment_t1", "$upstream_attachment"),
          new Route("/api/uploads", "$route_attachment_t2", "$upstream_attachment"),
          new Route("/api/attachments/1/preview", "$route_attachment_t3", "$upstream_attachment"),
          new Route("/api/notifications", "$route_notification_t1", "$upstream_notification"),
          new Route("/api/push", "$route_notification_t2", "$upstream_notification"),
          new Route("/api/import/trello", "$route_import_t1", "$upstream_import"),
          new Route("/api/boards/1/trello-files", "$route_import_t2", "$upstream_import"),
          // Reste de /api/ : en « legacy », nginx répond lui-même (aucun amont).
          new Route("/api/health", "$route_default", "nginx"));

  private static List<Block> routeMaps() {
    return allBlocks(root).stream()
        .filter(b -> b.header().size() == 3 && "map".equals(b.header().getFirst()))
        .filter(b -> "$upstream_api_gateway".equals(b.header().get(1)))
        .toList();
  }

  /** Une seule map, exactement « default $upstream_api_gateway; legacy &lt;amont&gt;; ». */
  private static void assertRouteMap(String variable, String legacy) {
    List<Block> maps =
        routeMaps().stream().filter(b -> variable.equals(b.header().get(2))).toList();
    assertThat(maps).as("une seule map $upstream_api_gateway %s", variable).hasSize(1);
    assertThat(maps.getFirst().children())
        .as("contenu exact de la map %s", variable)
        .containsExactly(
            new Directive(List.of("default", "$upstream_api_gateway")),
            new Directive(List.of("legacy", legacy)));
  }

  /**
   * Emplacement de l'écoute 80 que nginx choisit : « = », puis « ~ » dans l'ordre, puis préfixe.
   */
  private static Block locationFor(String path) {
    List<Block> locations = publicServer().blocks("location");
    Optional<Block> exact =
        locations.stream().filter(l -> ("location = " + path).equals(l.headerText())).findFirst();
    Optional<Block> regex =
        locations.stream()
            .filter(l -> l.header().size() == 3 && "~".equals(l.header().get(1)))
            .filter(l -> Pattern.compile(l.header().get(2)).matcher(path).find())
            .findFirst();
    Optional<Block> prefix =
        locations.stream()
            .filter(l -> l.header().size() == 2 && path.startsWith(l.header().get(1)))
            .max(java.util.Comparator.comparingInt(l -> l.header().get(1).length()));
    return exact.or(() -> regex).or(() -> prefix).orElseThrow();
  }

  private static List<Block> relayedApiLocations() {
    return publicServer().blocks("location").stream()
        .filter(l ->
            l.header().getLast().startsWith("/api") || l.header().getLast().startsWith("^/api"))
        .filter(l -> !l.allDirectives("proxy_pass").isEmpty())
        .toList();
  }

  @Test
  @DisplayName(
      "SC-GW-014 — écoute 80 : 15 emplacements de /api/ relayés, tous par une variable $route_… (aucun proxy_pass fixe)")
  void fifteenApiLocationsRelayThroughRouteVariables() {
    List<Block> relayed = relayedApiLocations();
    assertThat(relayed).hasSize(15);
    for (Block location : relayed) {
      List<Directive> pass = location.allDirectives("proxy_pass");
      assertThat(pass).as("un seul proxy_pass dans « %s »", location.headerText()).hasSize(1);
      String var = pass.getFirst().args().getFirst();
      assertThat(location.directives("set"))
          .as("set %s \"http://$route_…\" dans « %s »", var, location.headerText())
          .anyMatch(d ->
              d.args().size() == 2
                  && d.args().getFirst().equals(var)
                  && d.args().get(1).startsWith("http://$route_"));
    }
  }

  @Test
  @DisplayName(
      "SC-GW-014 — chaque cible a son emplacement, sa variable et sa map exacte ; aucune autre map de $upstream_api_gateway")
  void everyTargetHasItsExactMap() {
    for (Route route : ROUTES) {
      Block location = locationFor(route.sample());
      assertThat(location.directives("set"))
          .as("%s : « %s » relaie par %s", route.sample(), location.headerText(), route.variable())
          .anyMatch(
              d -> d.args().size() == 2 && d.args().get(1).equals("http://" + route.variable()));
      assertRouteMap(route.variable(), route.legacy());
    }
    assertThat(ROUTES.stream().map(r -> locationFor(r.sample())).distinct().toList())
        .as("les 15 emplacements relayés, chacun une fois")
        .containsExactlyInAnyOrderElementsOf(relayedApiLocations());
    assertThat(routeMaps())
        .extracting(b -> b.header().get(2))
        .containsExactlyInAnyOrderElementsOf(
            ROUTES.stream().map(Route::variable).distinct().toList());
    assertThat(countVariable(withoutComments(source), "upstream_api_gateway"))
        .as("$upstream_api_gateway : seulement la clé et le défaut des maps")
        .isEqualTo(2 * routeMaps().size());
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-009, SC-RETRAIT-010 — legacy : nginx rend lui-même la santé et le 404 du reste de /api/, corps et en-têtes exacts")
  void legacyRemainderIsAnsweredByNginx() {
    List<Block> maps =
        allBlocks(root).stream()
            .filter(b -> !b.header().isEmpty() && "map".equals(b.header().getFirst()))
            .filter(b -> "$legacy_api_answer".equals(b.header().getLast()))
            .toList();
    assertThat(maps).as("une seule map $legacy_api_answer").hasSize(1);
    assertThat(maps.getFirst().header())
        .containsExactly("map", "$route_default:$request_method:$uri", "$legacy_api_answer");
    assertThat(maps.getFirst().children())
        .containsExactly(
            new Directive(List.of("default", "relay")),
            new Directive(List.of("~^nginx:(?:GET|HEAD):/api/health$", "health")),
            new Directive(List.of("~^nginx:", "not_found")));
    Block rest = locationFor("/api/health");
    assertThat(rest.headerText()).isEqualTo("location /api/");
    assertThat(locationFor("/api/inconnu")).isEqualTo(rest);
    assertNginxAnswer(rest, "health", "200", "{\"status\":\"ok\",\"app\":\"Taskora\"}");
    assertNginxAnswer(rest, "not_found", "404", "{\"error\":\"Ressource introuvable.\"}");
    assertThat(rest.directives("default_type"))
        .extracting(Directive::args)
        .containsExactly(List.of("application/json"));
    assertThat(withoutComments(source)).as("Symfony est retiré").doesNotContain("api:80");
  }

  private static void assertNginxAnswer(Block location, String answer, String status, String body) {
    List<Block> branches =
        location.blocks("if").stream()
            .filter(b -> b.headerText().equals("if ($legacy_api_answer = " + answer + ")"))
            .toList();
    assertThat(branches).as("branche %s", answer).hasSize(1);
    Block branch = branches.getFirst();
    assertThat(branch.directives("return"))
        .extracting(Directive::args)
        .containsExactly(List.of(status, body));
    assertThat(branch.directives("add_header"))
        .extracting(d -> d.args().subList(0, 2))
        .containsExactlyInAnyOrder(
            List.of("Cache-Control", "no-cache, private"),
            List.of("X-Content-Type-Options", "nosniff"));
  }

  @Test
  @DisplayName("SC-GW-014 — aucun emplacement /index.php, sur aucune écoute")
  void noIndexPhpLocation() {
    for (Block s : servers()) {
      assertThat(allBlocks(s))
          .extracting(Block::headerText)
          .noneMatch(h -> h.contains("index.php") || h.contains("index\\.php"));
    }
  }

  @Test
  @DisplayName(
      "SC-GW-014 — écoute 8088 et /uploads/ : amonts directs, jamais $route_… ni la gateway")
  void internalListenerAndUploadsKeepDirectUpstreams() {
    assertThat(internalServer().allDirectives("set"))
        .extracting(d -> d.args().get(1))
        .containsExactlyInAnyOrder(
            "http://$upstream_board",
            "http://$upstream_notification",
            "http://board:8080",
            "http://attachment:8080",
            "http://board:8080",
            "http://$upstream_attachment",
            "http://$upstream_attachment",
            "http://$upstream_attachment");
    List<Block> uploads =
        publicServer().blocks("location").stream()
            .filter(l -> "location ^~ /uploads/".equals(l.headerText()))
            .toList();
    assertThat(uploads).hasSize(1);
    assertRelaysThrough(uploads.getFirst(), "$attachment_upstream", "$upstream_attachment");
  }

  @Test
  @DisplayName(
      "SC-GW-020 (P-G1-7) — proxy_connect_timeout 5s sur les 15 emplacements de /api/ et eux seuls ; /uploads/ et écoute 8088 inchangés")
  void connectTimeoutOnTheFifteenApiLocationsOnly() {
    List<Block> relayed = relayedApiLocations();
    assertThat(relayed).hasSize(15);
    // Écoute 8088 : valeurs propres, d'avant G1 ; rien hérité du server ni du contexte http.
    assertThat(
            internalServer().blocks("location").stream()
                .filter(l -> !l.allDirectives("proxy_connect_timeout").isEmpty())
                .map(l -> l.headerText() + " " + connectTimeouts(l)))
        .containsExactlyInAnyOrder(
            CLAIM_LOCATION + " [1s]",
            "location = /internal/notifications [1s]",
            "location = /internal/imports/trello [2s]",
            "location = /internal/imports/files [2s]",
            "location ~ ^/internal/imports/trello/(?<import_board_id>[0-9]+)/abandon$ [2s]",
            "location = /internal/storage/inspect [1s]",
            "location = /internal/storage/release [1s]",
            "location ~ ^/internal/attachments/(?<storage_attachment_id>[0-9]+)/thumbnail$ [1s]");
    // Posée plus haut, la directive toucherait aussi /uploads/ (délai par défaut conservé).
    assertThat(root.directives("proxy_connect_timeout")).isEmpty();
    root.blocks("http").forEach(h -> assertThat(h.directives("proxy_connect_timeout")).isEmpty());
    servers().forEach(s -> assertThat(s.directives("proxy_connect_timeout")).isEmpty());
    assertThat(
            publicServer().blocks("location").stream()
                .filter(l -> !l.allDirectives("proxy_connect_timeout").isEmpty())
                .filter(l -> !relayed.contains(l))
                .map(l -> l.headerText() + " " + connectTimeouts(l)))
        .as("hors des 15 : contrôle interne du jeton seul (SC-PROD-209), jamais /uploads/")
        .containsExactly("location = /_jeton [5s]");
    assertThat(
            relayed.stream()
                .filter(l ->
                    !"[5s]".equals(connectTimeouts(l))
                        || l.directives("proxy_connect_timeout").size() != 1)
                .map(l -> l.headerText() + " " + connectTimeouts(l)))
        .as("emplacements de /api/ sans « proxy_connect_timeout 5s; » exactement une fois")
        .isEmpty();
  }

  /** Arguments des « proxy_connect_timeout » d'un emplacement, à toute profondeur. */
  private static String connectTimeouts(Block location) {
    return location.allDirectives("proxy_connect_timeout").stream()
        .flatMap(d -> d.args().stream())
        .toList()
        .toString();
  }
}
