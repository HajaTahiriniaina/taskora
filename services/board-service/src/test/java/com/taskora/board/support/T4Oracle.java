package com.taskora.board.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture de l'oracle PHP de T4 ({@code src/test/resources/php-oracle/t4-*}) : {@code
 * t4-corpus.json} (entrées, écrites par BackTesteur), {@code t4-comments.json} (sorties du VRAI
 * code de Symfony, générées par {@code t4-generate.sh} depuis l'image {@code api}, jamais écrites à
 * la main ; les tests ne relancent jamais PHP). B-ADR-16 point 10.
 */
public final class T4Oracle {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Répertoire de l'oracle dans le module. */
  public static final Path DIR = Path.of("src/test/resources/php-oracle");

  /** Racine du backend Symfony (empreintes des sources). */
  public static final Path BACKEND = Path.of("src/test/resources/php-source");

  private static @Nullable JsonNode corpus;
  private static @Nullable JsonNode output;

  private T4Oracle() {}

  /** Membre du contexte (id, nom). */
  public record Member(int id, String name) {}

  /** Fichier attendu ({@code files.created}). */
  public record Created(String key, String name, String type, long size, String activityData) {}

  /** Clé trouvée ({@code files.found}). */
  public record Found(String key, String name) {}

  /** Objet du stockage du contexte. */
  public record Stored(String type, long size) {}

  /**
   * Contexte d'une entrée (contexte commun surchargé par l'entrée).
   *
   * @param authorId auteur
   * @param cardId carte
   * @param cardTitle titre de la carte
   * @param boardId tableau
   * @param boardTitle titre du tableau
   * @param assigneeIds assignés (ordre du corpus)
   * @param creatorId créateur ou {@code null}
   * @param members membres (id croissant)
   * @param knownKeys clés stockées dans {@code attachment}
   * @param storage objets du stockage
   */
  public record Context(
      int authorId,
      int cardId,
      String cardTitle,
      int boardId,
      String boardTitle,
      List<Integer> assigneeIds,
      @Nullable Integer creatorId,
      List<Member> members,
      List<String> knownKeys,
      Map<String, Stored> storage) {
    /** Nom d'un membre. */
    public String nameOf(int id) {
      return members.stream().filter(m -> m.id() == id).findFirst().orElseThrow().name();
    }
  }

  /**
   * Une entrée (corpus + sortie).
   *
   * @param id identifiant stable
   * @param group groupe
   * @param comment commentaire du corpus
   * @param input valeur de {@code content} reconstituée ({@code null} : absente ou JSON null)
   * @param out sortie de l'oracle pour l'entrée
   * @param context contexte effectif
   */
  public record Entry(
      String id,
      String group,
      String comment,
      @Nullable String input,
      JsonNode out,
      Context context) {
    @Override
    public String toString() {
      return id + " (" + comment + ")";
    }

    public String status() {
      return out.path("status").asString();
    }

    public boolean ok() {
      return "ok".equals(status());
    }

    /** Champ texte de la sortie, ou {@code null} s'il est décrit par empreinte. */
    public @Nullable String text(String field) {
      JsonNode n = out.get(field);
      return n == null || n.isNull() ? null : n.asString();
    }

    /** Empreinte SHA-256 d'un champ décrit ({@code <field>Sha256}), ou {@code null}. */
    public @Nullable String sha(String field) {
      JsonNode n = out.get(field + "Sha256");
      return n == null ? null : n.asString();
    }

    public List<Long> chipIds() {
      List<Long> ids = new ArrayList<>();
      JsonNode n = out.path("chipIds");
      n.forEach(v -> ids.add(v.asLong()));
      return ids;
    }

    public List<Integer> textMatched() {
      return ints(out.path("textMatchedMemberIds"));
    }

    public List<Integer> recipients() {
      return ints(out.path("recipientIds"));
    }

    public List<Found> found() {
      List<Found> f = new ArrayList<>();
      out.path("files")
          .path("found")
          .forEach(n -> f.add(new Found(n.get("key").asString(), n.get("name").asString())));
      return f;
    }

    public List<String> inspected() {
      List<String> keys = new ArrayList<>();
      out.path("files").path("inspected").forEach(n -> keys.add(n.asString()));
      return keys;
    }

    public List<Created> created() {
      List<Created> c = new ArrayList<>();
      out.path("files")
          .path("created")
          .forEach(n ->
              c.add(
                  new Created(
                      n.get("key").asString(),
                      n.get("name").asString(),
                      n.get("type").asString(),
                      n.get("size").asLong(),
                      n.get("activityData").asString())));
      return c;
    }
  }

  /** Entrée du groupe {@code url} : URL et clé de {@code Uploads::keyFromUrl} (ou null). */
  public record UrlCase(String id, String url, @Nullable String key) {
    @Override
    public String toString() {
      return id + " " + url.replace("\n", "\\n");
    }
  }

  private static List<Integer> ints(JsonNode array) {
    List<Integer> out = new ArrayList<>();
    array.forEach(v -> out.add(v.asInt()));
    return out;
  }

  public static synchronized JsonNode corpus() {
    if (corpus == null) {
      corpus = read("t4-corpus.json");
    }
    return corpus;
  }

  public static synchronized JsonNode output() {
    if (output == null) {
      output = read("t4-comments.json");
    }
    return output;
  }

  public static JsonNode header() {
    return output().get("header");
  }

  private static JsonNode read(String name) {
    try {
      return JSON.readTree(Files.readString(DIR.resolve(name)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** SHA-256 hexadécimal d'un fichier. */
  public static String sha256(Path file) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
      return HexFormat.of().formatHex(digest);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** SHA-256 hexadécimal des octets UTF-8 d'une chaîne. */
  public static String sha256(String s) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Context context(JsonNode base, @Nullable JsonNode override) {
    Map<String, JsonNode> merged = new LinkedHashMap<>();
    base.properties().forEach(e -> merged.put(e.getKey(), e.getValue()));
    if (override != null) {
      override.properties().forEach(e -> merged.put(e.getKey(), e.getValue()));
    }
    List<Member> members = new ArrayList<>();
    merged
        .get("members")
        .forEach(m -> members.add(new Member(m.get("id").asInt(), m.get("name").asString())));
    List<String> known = new ArrayList<>(merged.get("knownKeys").propertyNames());
    Map<String, Stored> storage = new LinkedHashMap<>();
    merged
        .get("storage")
        .properties()
        .forEach(e ->
            storage.put(
                e.getKey(),
                new Stored(
                    e.getValue().get("type").asString(), e.getValue().get("size").asLong())));
    JsonNode creator = merged.get("creatorId");
    return new Context(
        merged.get("authorId").asInt(),
        merged.get("card").get("id").asInt(),
        merged.get("card").get("title").asString(),
        merged.get("board").get("id").asInt(),
        merged.get("board").get("title").asString(),
        ints(merged.get("assigneeIds")),
        creator == null || creator.isNull() ? null : creator.asInt(),
        members,
        known,
        storage);
  }

  /** Entrées de commentaire (tous les groupes sauf {@code url}), ordre du corpus. */
  public static List<Entry> entries() {
    JsonNode base = corpus().get("context");
    Map<String, JsonNode> outs = new LinkedHashMap<>();
    output().get("entries").forEach(o -> outs.put(o.get("id").asString(), o));
    List<Entry> list = new ArrayList<>();
    for (JsonNode c : corpus().get("entries")) {
      String id = c.get("id").asString();
      if ("url".equals(c.get("group").asString())) {
        continue;
      }
      JsonNode out = outs.get(id);
      if (out == null) {
        throw new IllegalStateException("entrée " + id + " absente de t4-comments.json");
      }
      String input = null;
      if (c.has("contentRepeat")) {
        JsonNode r = c.get("contentRepeat");
        input =
            r.get("prefix").asString()
                + r.get("unit").asString().repeat(r.get("count").asInt())
                + r.get("suffix").asString();
      } else {
        JsonNode raw = c.get("content");
        if (raw != null && raw.isString()) {
          input = raw.asString();
        } else if (raw != null && !raw.isNull()) {
          throw new IllegalStateException(id + " : content non chaîne non prévu par le corpus");
        }
      }
      list.add(
          new Entry(
              id,
              c.get("group").asString(),
              c.path("comment").asString(""),
              input,
              out,
              context(base, c.get("context"))));
    }
    return list;
  }

  /** Entrées du groupe {@code url}. */
  public static List<UrlCase> urls() {
    List<UrlCase> list = new ArrayList<>();
    for (JsonNode o : output().get("entries")) {
      if ("url".equals(o.get("group").asString())) {
        JsonNode key = o.get("key");
        list.add(
            new UrlCase(
                o.get("id").asString(),
                o.get("url").asString(),
                key == null || key.isNull() ? null : key.asString()));
      }
    }
    return list;
  }

  /** Entrée par identifiant. */
  public static Entry entry(String id) {
    return entries().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
  }
}
