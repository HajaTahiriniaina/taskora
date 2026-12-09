package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.support.LotBHtmlTrees;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Aides des tests de compatibilité de la tranche T4 (commentaires) : vrais téléversements par
 * Symfony ({@code POST /api/uploads} : les deux amonts inspectent le MÊME stockage), comparaison
 * des jumeaux avec, en plus de la normalisation de T2, les clés de stockage de chaque jumeau
 * remplacées par leur rang ({@code <key#0>}…), car chaque jumeau téléverse ses propres fichiers, et
 * le {@code content} des commentaires comparé par arbre HTML ({@link #contentAsTree}).
 *
 * <p>Les classes {@code compat} de T4 ne jouent leurs routes que si {@code
 * -Dcompat.t4.enabled=true} (demande CI B10). Amont attendu des routes T4 derrière nginx : {@code
 * -Dcompat.board.t4=board|api} (défaut {@code api}).
 */
final class T4Compat {
  private T4Compat() {}

  static String t4Upstream() {
    return System.getProperty("compat.board.t4", "api");
  }

  /** Fichier téléversé : URL {@code /uploads/<clé>}, clé, nom. */
  record Upload(String url, String key, String name) {}

  /** Téléversement réel par Symfony ({@code POST /api/uploads}, multipart {@code file}). */
  static Upload upload(Account who, String name, String mime, byte[] content) {
    Response r =
        CompatStack.as(SYMFONY, who).multiPart("file", name, content, mime).post("/api/uploads");
    assertThat(r.statusCode()).as("téléversement : %s", r.asString()).isEqualTo(201);
    String url = json(r).get("url").asString();
    assertThat(url).startsWith("/uploads/");
    return new Upload(url, url.substring("/uploads/".length()), json(r).get("name").asString());
  }

  /** Petit fichier texte « PDF » de test (contenu synthétique). */
  static Upload uploadPdf(Account who, String name) {
    return upload(
        who,
        name,
        "application/pdf",
        ("%PDF-1.4\n% t4-secret-" + name + "\n").getBytes(StandardCharsets.UTF_8));
  }

  /** Image PNG 1×1 de T2. */
  static Upload uploadPng(Account who, String name) {
    return upload(who, name, "image/png", T2Compat.PNG);
  }

  /** {@code {"content": <s>}}. */
  static String content(String s) {
    return "{\"content\":" + CompatStack.JSON.writeValueAsString(s) + "}";
  }

  static JsonNode comment(String base, Account who, int card, String html) {
    Response r = send(base, who, "POST", "/api/cards/" + card + "/comments", content(html));
    assertThat(r.statusCode()).as("commentaire sur %s : %s", base, r.asString()).isEqualTo(201);
    return json(r);
  }

  // ------------------------------------------------------------------ comparaison

  /** Remplace chaque clé connue du jumeau par son rang, dans toute chaîne du JSON. */
  static JsonNode byKeyRank(JsonNode n, List<String> keys) {
    if (n == null) {
      return null;
    }
    JsonNode out = n.deepCopy();
    walk(out, keys);
    return out;
  }

  private static String replaceKeys(String s, List<String> keys) {
    String out = s;
    for (int i = 0; i < keys.size(); i++) {
      out = out.replace(keys.get(i), "<key#" + i + ">");
    }
    return out;
  }

  private static void walk(JsonNode n, List<String> keys) {
    if (n instanceof ObjectNode o) {
      for (String name : List.copyOf(o.propertyNames())) {
        JsonNode child = o.get(name);
        if (child.isString()) {
          o.put(name, replaceKeys(child.asString(), keys));
        } else {
          walk(child, keys);
        }
      }
    } else if (n instanceof ArrayNode a) {
      for (int i = 0; i < a.size(); i++) {
        JsonNode child = a.get(i);
        if (child.isString()) {
          a.set(i, replaceKeys(child.asString(), keys));
        } else {
          walk(child, keys);
        }
      }
    }
  }

  /**
   * Copie où chaque propriété chaîne {@code content} (HTML d'un commentaire : réponse de création,
   * {@code comments[]} de la fiche) est remplacée par sa forme canonique {@link
   * LotBHtmlTrees#canonical} (B-ADR-7 point 4, comme {@code CommentSanitizerCompatTest} :
   * html-sanitizer de Symfony écrit {@code &#64;} ou {@code &#61;} là où board-service écrit
   * {@code @} ou {@code =}). Tout le reste du corps reste comparé exactement ; un élément, un
   * attribut, une valeur décodée ou un texte en plus ou en moins dans {@code content} fait toujours
   * échouer.
   */
  static JsonNode contentAsTree(JsonNode n) {
    if (n == null) {
      return null;
    }
    JsonNode out = n.deepCopy();
    canonicalContent(out);
    return out;
  }

  private static void canonicalContent(JsonNode n) {
    if (n instanceof ObjectNode o) {
      for (String name : List.copyOf(o.propertyNames())) {
        JsonNode child = o.get(name);
        if ("content".equals(name) && child.isString()) {
          o.put(name, "<arbre>" + LotBHtmlTrees.canonical(child.asString()));
        } else {
          canonicalContent(child);
        }
      }
    } else if (n instanceof ArrayNode a) {
      for (JsonNode child : a) {
        canonicalContent(child);
      }
    }
  }

  /**
   * Fiche ({@code comments[]}) : ordre et canonicalisation, AVANT la normalisation des dates de
   * {@link T2Compat#normalized}. Symfony trie {@code comments} par {@code createdAt DESC} seul
   * (Card.php l. 87), board-service par {@code created_at DESC, id ASC} ; {@code created_at} est à
   * la seconde et les jumeaux sont joués l'un après l'autre : à règle identique, l'ordre observé
   * peut différer selon la seconde où tombent les commentaires. Donc :
   *
   * <ol>
   *   <li>la règle d'ordre est vérifiée sur le corps BRUT de chaque jumeau : {@code createdAt} non
   *       croissant et, à {@code createdAt} égal, {@code id} strictement croissant ;
   *   <li>puis {@code comments} est réordonné par {@code id} croissant (ordre de création, le même
   *       dans les deux jumeaux puisque le script est le même), indépendant de l'horloge.
   * </ol>
   *
   * Un corps sans tableau {@code comments} est rendu tel quel.
   *
   * @param side amont du jumeau (pour le message d'échec)
   * @param step étape (pour le message d'échec)
   * @param raw corps brut
   * @return copie canonique, ou {@code raw} s'il ne porte pas de tableau {@code comments}
   */
  static JsonNode canonicalComments(String side, String step, JsonNode raw) {
    if (!(raw instanceof ObjectNode) || !(raw.get("comments") instanceof ArrayNode comments)) {
      return raw;
    }
    assertCommentOrder(side, step, comments);
    List<JsonNode> sorted = new ArrayList<>();
    comments.forEach(sorted::add);
    sorted.sort(Comparator.comparingLong(c -> c.path("id").asLong()));
    ObjectNode out = (ObjectNode) raw.deepCopy();
    ArrayNode canonical = out.putArray("comments");
    sorted.forEach(c -> canonical.add(c.deepCopy()));
    return out;
  }

  /** Règle d'ordre de {@code comments[]} : {@code createdAt} non croissant, puis {@code id} ASC. */
  private static void assertCommentOrder(String side, String step, ArrayNode comments) {
    for (int i = 1; i < comments.size(); i++) {
      JsonNode before = comments.get(i - 1);
      JsonNode after = comments.get(i);
      OffsetDateTime b = OffsetDateTime.parse(before.path("createdAt").asString());
      OffsetDateTime a = OffsetDateTime.parse(after.path("createdAt").asString());
      boolean later = a.toInstant().isAfter(b.toInstant());
      boolean tieNotAscending =
          a.toInstant().equals(b.toInstant())
              && after.path("id").asLong() <= before.path("id").asLong();
      if (later || tieNotAscending) {
        fail(
            "%s, étape « %s » : ordre de comments[] contraire à createdAt DESC puis id ASC entre"
                + " les rangs %d et %d : id %d (%s) puis id %d (%s)",
            side,
            step,
            i - 1,
            i,
            before.path("id").asLong(),
            before.path("createdAt").asString(),
            after.path("id").asLong(),
            after.path("createdAt").asString());
      }
    }
  }

  /** Étape d'un jumeau. */
  record Step(String label, int status, JsonNode body) {}

  /** Journal d'un jumeau ; {@link #keys} : clés téléversées par ce jumeau, dans l'ordre. */
  static final class Recorder {
    final List<Step> steps = new ArrayList<>();
    final List<String> keys = new ArrayList<>();
    private final String side;

    Recorder(String side) {
      this.side = side;
    }

    Response record(String label, Response r) {
      JsonNode body = r.asString() == null || r.asString().isEmpty() ? null : json(r);
      JsonNode canonical = canonicalComments(side, label, body);
      steps.add(new Step(label, r.statusCode(), T2Compat.normalized(byKeyRank(canonical, keys))));
      return r;
    }

    Upload keep(Upload u) {
      keys.add(u.key());
      return u;
    }
  }

  /** Jumeau : amont, tableau, listes, propriétaire, membre, carte de travail. */
  record Side(
      String base, int board, List<Integer> lists, Account owner, Account member, int card) {}

  interface Script {
    void run(Side side, Recorder rec);
  }

  /**
   * Deux jumeaux (un tableau par amont, mêmes membres, une carte créée par Symfony assignée au
   * membre), {@code script} rejoué sur chacun ; statuts et corps normalisés identiques étape par
   * étape. Rend les côtés (Symfony puis board-service).
   */
  static List<Side> twin(String title, Account owner, Account member, Script script) {
    Recorder onSymfony = new Recorder(SYMFONY);
    Recorder onBoard = new Recorder(BOARD);
    List<Side> sides = new ArrayList<>();
    for (String base : new String[] {SYMFONY, BOARD}) {
      int board = T2Compat.createBoard(SYMFONY, owner, title);
      T2Compat.addMember(owner, board, member);
      List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, owner, board));
      int card =
          T2Compat.createCard(SYMFONY, owner, lists.getFirst(), "Carte « T4 »").get("id").asInt();
      Response assign =
          send(
              SYMFONY,
              owner,
              "POST",
              "/api/cards/" + card + "/assignees",
              "{\"userId\":" + member.id() + "}");
      assertThat(assign.statusCode()).as(assign.asString()).isLessThan(300);
      Side side = new Side(base, board, lists, owner, member, card);
      sides.add(side);
      script.run(side, SYMFONY.equals(base) ? onSymfony : onBoard);
    }
    assertThat(onBoard.steps).hasSameSizeAs(onSymfony.steps);
    for (int i = 0; i < onSymfony.steps.size(); i++) {
      Step s = onSymfony.steps.get(i);
      Step b = onBoard.steps.get(i);
      assertThat(b.label()).isEqualTo(s.label());
      assertThat(b.status())
          .as("%s : statut (Symfony : %s)", s.label(), s.body())
          .isEqualTo(s.status());
      assertThat(contentAsTree(b.body()))
          .as(
              "%s : corps (content comparé par arbre HTML)\nSymfony : %s\nboard   : %s",
              s.label(), s.body(), b.body())
          .isEqualTo(contentAsTree(s.body()));
    }
    return sides;
  }

  // ------------------------------------------------------------------ notifications

  /**
   * Notifications {@code card_comment} d'un compte pour une carte (lues sur Symfony) :
   * multiensemble « type|message » (le titre de carte est le même sur les deux jumeaux).
   */
  static Map<String, Integer> commentNotifications(Account who, int card) {
    Response r = send(SYMFONY, who, "GET", "/api/notifications", null);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    Map<String, Integer> out = new HashMap<>();
    JsonNode body = json(r);
    JsonNode items = body.has("items") ? body.get("items") : body;
    for (JsonNode n : items) {
      if ("card_comment".equals(n.path("type").asString()) && n.path("cardId").asInt() == card) {
        out.merge(n.get("type").asString() + "|" + n.get("message").asString(), 1, Integer::sum);
      }
    }
    return out;
  }
}
