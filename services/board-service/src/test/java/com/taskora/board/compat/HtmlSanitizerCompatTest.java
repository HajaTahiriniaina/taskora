package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.domain.model.PhpString;
import com.taskora.board.domain.model.RichText;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-CARD-041 — nettoyage HTML de la description : « Quand la description est enregistrée via
 * board-service puis via Symfony, alors le HTML stocké est équivalent (même arbre après analyse :
 * éléments, attributs, styles conservés) ». La comparaison se fait par arbre jsoup (B-ADR-7 : ni
 * guillemets, ni ordre des attributs, ni forme des entités ne comptent ; tout élément, attribut,
 * style ou nœud texte en plus ou en moins compte).
 *
 * <p>Entrées : le corpus partagé {@code src/test/resources/rich-text-corpus/} (écrit par le lot B,
 * lu ici à l'exécution : jamais modifié par ce test) plus un petit jeu intégré (vecteurs XSS,
 * sorties Tiptap, Markdown hérité) pour que le test garde un sens si le corpus évolue. Formats de
 * corpus acceptés : un fichier {@code .html}, {@code .md} ou {@code .txt} par entrée (les fichiers
 * dont le nom contient {@code .expected.} ou {@code .out.} sont des sorties attendues, pas des
 * entrées), ou un fichier {@code .json} : tableau, ou objet {@code {"cases": [...]}} (format réel
 * du lot B, {@code corpus.json}), d'objets {@code {"id"|"name","input"|"html"}} ou {@code
 * "inputRepeat": {prefix, unit, count, suffix}} ; {@code inputs.json} (doublon) est ignoré.
 *
 * <p>Limite d'entrée de 200 000 octets : {@link #limitOf200000Bytes} relève le comportement des
 * deux amonts (statut, arbre) sans présumer de la valeur : le contrat l'annonce comme HYPOTHÈSE
 * (troncature sans erreur) ; si le miroir la contredit, c'est lui qui a raison.
 *
 * <p>Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class HtmlSanitizerCompatTest {
  private static final Path CORPUS = Path.of("src/test/resources/rich-text-corpus");
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final int LIMIT = 200_000;

  static Account alice;
  static int card;

  /** Entrées intégrées (SC-COMMENT-005, Tiptap, Markdown hérité). */
  private static final List<String[]> BUILT_IN =
      List.of(
          new String[] {"xss-onclick", "<p onclick=\"alert(1)\">x</p>"},
          new String[] {"xss-script", "<script>alert(1)</script><p>ok</p>"},
          new String[] {"xss-javascript-href", "<p><a href=\"javascript:alert(1)\">x</a></p>"},
          new String[] {"xss-img-onerror", "<p><img src=\"x\" onerror=\"alert(1)\"></p>"},
          new String[] {"xss-iframe", "<p>a</p><iframe src=\"https://exemple.test\"></iframe>"},
          new String[] {"xss-svg", "<p>b</p><svg onload=\"alert(1)\"><circle/></svg>"},
          new String[] {"xss-style-url", "<p style=\"background:url(javascript:alert(1))\">x</p>"},
          new String[] {"style-hors-liste", "<p style=\"color: red; position: fixed\">x</p>"},
          new String[] {
            "style-liste-blanche",
            "<p style=\"text-align: center; color: #ef4444; background-color: rgb(1, 2, 3)\">x</p>"
          },
          new String[] {
            "lien-rel-target",
            "<p><a href=\"https://exemple.test/a\" target=\"_self\" rel=\"nofollow\">lien</a></p>"
          },
          new String[] {"lien-mailto", "<p><a href=\"mailto:a@exemple.test\">m</a></p>"},
          new String[] {"vide-p", "<p></p>"},
          new String[] {"vide-p-espace", "<p> </p>"},
          new String[] {"vide-p-br", "<p><br></p>"},
          new String[] {
            "img-seule", "<p><img src=\"/uploads/abc123.png\" alt=\"i\" width=\"10\"></p>"
          },
          new String[] {
            "tiptap-liste-de-taches",
            "<h1 style=\"text-align: center\">Titre</h1><ul data-type=\"taskList\"><li data-type=\"taskItem\" data-checked=\"true\"><label><input type=\"checkbox\" checked=\"checked\"><span></span></label><div><p>Fait</p></div></li></ul>"
          },
          new String[] {
            "tiptap-mention",
            "<p>Salut <span data-type=\"mention\" data-id=\"3\" data-label=\"Carla\">@Carla</span></p>"
          },
          new String[] {
            "tiptap-surlignage",
            "<p><mark data-color=\"#fde68a\" style=\"background-color: #fde68a; color: inherit\">m</mark></p>"
          },
          new String[] {
            "tiptap-code", "<pre><code>a &lt; b &amp;&amp; c</code></pre><p>&nbsp;</p>"
          },
          new String[] {"markdown-titre-liste", "# Titre\n\n- un\n- deux\n"},
          new String[] {"markdown-gras", "**gras** et _italique_"},
          new String[] {"texte-simple", "Un simple texte avec des accents é à ç."},
          new String[] {"texte-avec-balise-inconnue", "<custom-tag>x</custom-tag>"});

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Nettoyage");
    int board = T2Compat.createBoard(SYMFONY, alice, "Nettoyage HTML");
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Description").get("id").asInt();
  }

  // ------------------------------------------------------------------ corpus

  static Stream<Arguments> inputs() {
    List<Arguments> out = new ArrayList<>();
    BUILT_IN.forEach(c -> out.add(Arguments.of("intégré/" + c[0], c[1])));
    for (String[] c : corpusInputs()) {
      out.add(Arguments.of("corpus/" + c[0], c[1]));
    }
    return out.stream();
  }

  /** Entrées du corpus partagé (nom, contenu) ; vide si le dossier est absent. */
  static List<String[]> corpusInputs() {
    List<String[]> out = new ArrayList<>();
    if (!Files.isDirectory(CORPUS)) {
      return out;
    }
    try (Stream<Path> files = Files.walk(CORPUS)) {
      for (Path f : files.filter(Files::isRegularFile).sorted(Comparator.naturalOrder()).toList()) {
        String name = CORPUS.relativize(f).toString().replace('\\', '/');
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains(".expected.") || lower.contains(".out.") || lower.startsWith("readme")) {
          continue;
        }
        if ("inputs.json".equals(lower) && Files.exists(CORPUS.resolve("corpus.json"))) {
          continue; // doublon des entrées de corpus.json
        }
        if (lower.endsWith(".json")) {
          JsonNode root = JSON.readTree(Files.readString(f));
          JsonNode array = root.isArray() ? root : root.get("cases");
          if (array != null && array.isArray()) {
            int i = 0;
            for (JsonNode vector : array) {
              String in = inputOf(vector);
              if (in != null) {
                String label =
                    vector.has("id")
                        ? vector.get("id").asString()
                        : vector.has("name") ? vector.get("name").asString() : name + "#" + i;
                out.add(new String[] {label, in});
              }
              i++;
            }
          }
        } else if (lower.endsWith(".html") || lower.endsWith(".md") || lower.endsWith(".txt")) {
          out.add(new String[] {name, Files.readString(f)});
        }
      }
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    return out;
  }

  /**
   * Entrée d'un cas : {@code input}, {@code html}, ou {@code inputRepeat} {@code {prefix, unit,
   * count, suffix}} (prefix + unit répété count fois + suffix) ; null sinon.
   */
  private static String inputOf(JsonNode vector) {
    JsonNode in = vector.has("input") ? vector.get("input") : vector.get("html");
    if (in != null && in.isString()) {
      return in.asString();
    }
    JsonNode r = vector.get("inputRepeat");
    if (r != null && r.isObject()) {
      String prefix = r.has("prefix") ? r.get("prefix").asString() : "";
      String suffix = r.has("suffix") ? r.get("suffix").asString() : "";
      return prefix + r.get("unit").asString().repeat(r.get("count").asInt()) + suffix;
    }
    return null;
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — le corpus partagé src/test/resources/rich-text-corpus/ existe et contient des entrées (écrit par le lot B)")
  void sharedCorpusIsPresent() {
    assertThat(corpusInputs())
        .as("entrées du corpus partagé (%s), à fournir par le lot B", CORPUS)
        .isNotEmpty();
  }

  // ------------------------------------------------------------------ parité

  @ParameterizedTest(name = "{0}")
  @MethodSource("inputs")
  @DisplayName(
      "SC-CARD-041 — même description enregistrée via Symfony puis via board-service : même statut ; HTML (RichText.isHtml) : même arbre, aucun on*, javascript:, url(, iframe, svg, rel et target forcés ; texte hérité : stocké tel quel, chaîne identique à celle de Symfony")
  void sameTreeAsSymfony(String name, String input) {
    String body = "{\"description\":" + JSON.writeValueAsString(input) + "}";
    Response viaSymfony = send(SYMFONY, alice, "PATCH", "/api/cards/" + card, body);
    Response viaBoard = send(BOARD, alice, "PATCH", "/api/cards/" + card, body);

    assertThat(viaBoard.statusCode())
        .as("%s : statut (Symfony : %s)", name, viaSymfony.asString())
        .isEqualTo(viaSymfony.statusCode());
    if (viaSymfony.statusCode() != 200) {
      assertThat(json(viaBoard)).as("%s : corps d'erreur", name).isEqualTo(json(viaSymfony));
      return;
    }
    JsonNode expected = json(viaSymfony).get("description");
    JsonNode actual = json(viaBoard).get("description");
    assertThat(actual.isNull())
        .as("%s : null identique (Symfony : %s)", name, expected)
        .isEqualTo(expected.isNull());
    if (actual.isNull()) {
      return;
    }
    if (RichText.isHtml(PhpString.trim(input))) {
      assertThat(signature(actual.asString()))
          .as("%s : arbre de board-service (%s) contre Symfony (%s)", name, actual, expected)
          .isEqualTo(signature(expected.asString()));
      assertNoActiveContent(name, actual.asString());
    } else {
      // Texte ou Markdown hérité (par exemple « <script>… » ou « <svg … » en tête) : Symfony le
      // stocke tel quel, sans nettoyage ; le front le rend par DOMPurify. Aucun contenu actif n'est
      // exigé ici : seule l'égalité stricte avec Symfony compte.
      assertThat(actual.asString())
          .as("%s : texte hérité stocké tel quel, comme Symfony", name)
          .isEqualTo(expected.asString());
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — `<p></p>` et réductions vides → description null sur les deux amonts ; Markdown hérité conservé tel quel")
  void emptyBecomesNullAndMarkdownIsKept() {
    for (String empty : new String[] {"<p></p>", "<p> </p>", "   ", "<p><br></p>"}) {
      String body = "{\"description\":" + JSON.writeValueAsString(empty) + "}";
      JsonNode s = json(send(SYMFONY, alice, "PATCH", "/api/cards/" + card, body));
      JsonNode b = json(send(BOARD, alice, "PATCH", "/api/cards/" + card, body));
      assertThat(b.get("description").isNull())
          .as("« %s »", empty)
          .isEqualTo(s.get("description").isNull());
    }
    String markdown = "# Titre hérité\n\n- un\n- deux";
    String body = "{\"description\":" + JSON.writeValueAsString(markdown) + "}";
    assertThat(
            json(send(BOARD, alice, "PATCH", "/api/cards/" + card, body))
                .get("description")
                .asString())
        .isEqualTo(markdown);
    assertThat(
            json(send(SYMFONY, alice, "PATCH", "/api/cards/" + card, body))
                .get("description")
                .asString())
        .isEqualTo(markdown);
  }

  // ------------------------------------------------------------------ limite de 200 000

  static Stream<Arguments> limitInputs() {
    String filler = "a".repeat(LIMIT - 40);
    return Stream.of(
        Arguments.of("HTML ASCII juste sous la limite", "<p>" + "a".repeat(LIMIT - 20) + "</p>"),
        Arguments.of("HTML ASCII de 200 000 octets exactement", pad("<p>" + filler, "</p>", LIMIT)),
        Arguments.of("HTML ASCII de 200 001 octets", pad("<p>" + filler, "</p>", LIMIT + 1)),
        Arguments.of(
            "HTML ASCII de plus de 200 000 octets avec un paragraphe final après la coupure",
            "<p>" + "a".repeat(LIMIT + 50) + "</p><p>FIN-APRES-LA-LIMITE</p>"),
        Arguments.of(
            "HTML multi-octets : 100 100 caractères « é » = 200 200 octets",
            "<p>" + "é".repeat(100_100) + "</p>"),
        Arguments.of(
            "HTML multi-octets : 99 990 caractères « é » = moins de 200 000 octets",
            "<p>" + "é".repeat(99_990) + "</p>"),
        Arguments.of(
            "HTML balises imbriquées de plus de 200 000 octets",
            "<p>" + "<strong>x</strong>".repeat(LIMIT / 17 + 10) + "</p>"),
        Arguments.of(
            "texte non HTML (Markdown) de plus de 200 000 octets",
            "# Titre\n\n" + "mot ".repeat(LIMIT / 4 + 10)));
  }

  /**
   * Complète {@code head} avec des « b » puis {@code tail} pour atteindre exactement {@code bytes}
   * octets.
   */
  private static String pad(String head, String tail, int bytes) {
    int fill = bytes - head.getBytes(StandardCharsets.UTF_8).length - tail.length();
    return head + "b".repeat(Math.max(0, fill)) + tail;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("limitInputs")
  @DisplayName(
      "SC-CARD-041 — limite de 200 000 octets : entrée plus longue que la limite, même statut et même arbre sur les deux amonts (comportement relevé)")
  void limitOf200000Bytes(String name, String input) {
    String body = "{\"description\":" + JSON.writeValueAsString(input) + "}";
    Response viaSymfony = send(SYMFONY, alice, "PATCH", "/api/cards/" + card, body);
    Response viaBoard = send(BOARD, alice, "PATCH", "/api/cards/" + card, body);

    System.out.printf(
        "[SC-CARD-041 limite] %s : entrée %d octets / %d caractères ; Symfony %d (%s) ; board-service %d (%s)%n",
        name,
        input.getBytes(StandardCharsets.UTF_8).length,
        input.length(),
        viaSymfony.statusCode(),
        describe(viaSymfony),
        viaBoard.statusCode(),
        describe(viaBoard));

    assertThat(viaBoard.statusCode())
        .as("%s : statut (Symfony : %d)", name, viaSymfony.statusCode())
        .isEqualTo(viaSymfony.statusCode());
    assertThat(viaBoard.statusCode()).as("%s : jamais de 5xx", name).isLessThan(500);
    if (viaSymfony.statusCode() != 200) {
      assertThat(json(viaBoard)).as("%s : corps d'erreur", name).isEqualTo(json(viaSymfony));
      return;
    }
    JsonNode expected = json(viaSymfony).get("description");
    JsonNode actual = json(viaBoard).get("description");
    assertThat(actual.isNull()).as("%s : null identique", name).isEqualTo(expected.isNull());
    if (!actual.isNull()) {
      assertThat(signature(actual.asString()))
          .as("%s : même arbre après la limite", name)
          .isEqualTo(signature(expected.asString()));
    }
  }

  private static String describe(Response r) {
    if (r.statusCode() != 200) {
      String s = r.asString();
      return s.length() > 80 ? s.substring(0, 80) : s;
    }
    JsonNode d = json(r).get("description");
    return d.isNull() ? "null" : d.asString().getBytes(StandardCharsets.UTF_8).length + " octets";
  }

  // ------------------------------------------------------------------ arbres

  /**
   * Signature d'un arbre : éléments (nom en minuscules), attributs triés par nom (valeur décodée ;
   * le style normalisé : déclarations {@code nom: valeur} sans blancs superflus), nœuds texte
   * exacts. Les écarts de sérialisation tolérés par B-ADR-7 (guillemets, ordre des attributs,
   * entités, auto-fermants, casse) disparaissent à l'analyse.
   */
  static String signature(String html) {
    StringBuilder sb = new StringBuilder();
    for (Node n : Jsoup.parseBodyFragment(html).body().childNodes()) {
      append(sb, n);
    }
    return sb.toString();
  }

  private static void append(StringBuilder sb, Node n) {
    if (n instanceof TextNode t) {
      sb.append('"').append(t.getWholeText()).append('"');
    } else if (n instanceof Element e) {
      sb.append('<').append(e.tagName().toLowerCase(Locale.ROOT));
      e.attributes().asList().stream()
          .sorted(Comparator.comparing(a -> a.getKey().toLowerCase(Locale.ROOT)))
          .forEach(a ->
              sb.append(' ')
                  .append(a.getKey().toLowerCase(Locale.ROOT))
                  .append("=[")
                  .append(value(a))
                  .append(']'));
      sb.append('>');
      for (Node child : e.childNodes()) {
        append(sb, child);
      }
      sb.append("</>");
    }
  }

  private static String value(Attribute a) {
    String v = a.getValue();
    if ("style".equalsIgnoreCase(a.getKey())) {
      List<String> declarations = new ArrayList<>();
      for (String d : v.split(";")) {
        String[] kv = d.split(":", 2);
        if (kv.length == 2 && !kv[0].isBlank()) {
          declarations.add(
              kv[0].trim().toLowerCase(Locale.ROOT) + ":" + kv[1].trim().replaceAll("\\s+", " "));
        }
      }
      return String.join(";", declarations);
    }
    return v;
  }

  /** Aucun contenu actif dans l'arbre ; les liens portent rel et target forcés. */
  private static void assertNoActiveContent(String name, String html) {
    for (Element e : Jsoup.parseBodyFragment(html).body().getAllElements()) {
      String tag = e.tagName().toLowerCase(Locale.ROOT);
      assertThat(tag)
          .as("%s : élément interdit", name)
          .isNotIn("script", "iframe", "svg", "object", "embed", "style");
      for (Attribute a : e.attributes()) {
        String key = a.getKey().toLowerCase(Locale.ROOT);
        String value = a.getValue().toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        assertThat(key).as("%s : gestionnaire d'événement", name).doesNotStartWith("on");
        assertThat(value).as("%s : %s", name, key).doesNotContain("javascript:");
        if ("style".equals(key)) {
          assertThat(value).as("%s : style", name).doesNotContain("url(");
        }
      }
      if ("a".equals(tag)) {
        assertThat(e.attr("rel")).as("%s : rel forcé", name).isEqualTo("noopener noreferrer");
        assertThat(e.attr("target")).as("%s : target forcé", name).isEqualTo("_blank");
      }
    }
  }
}
