package com.taskora.board.adapter.in.web;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.TrelloImportCommand;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture <b>en flux</b> d'une commande d'import : un seul élément de tableau à la fois est tenu en
 * arbre, aussitôt converti en {@code record}. Forme stricte (champs requis, aucun champ inconnu,
 * aucune conversion de type) ; les bornes sont contrôlées par le domaine.
 */
final class TrelloImportCommandReader {
  private static final JsonMapper JSON =
      JsonMapper.builder(
              JsonFactory.builder()
                  .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                  // Le flux reste à l'appelant, qui le lit jusqu'au bout pour l'empreinte.
                  .disable(StreamReadFeature.AUTO_CLOSE_SOURCE)
                  // Le corps entier est déjà borné à 64 Mio.
                  .streamReadConstraints(
                      StreamReadConstraints.builder().maxStringLength(64 * 1024 * 1024).build())
                  .build())
          .build();

  private static final Set<String> ROOT =
      Set.of(
          "version",
          "ownerId",
          "board",
          "memberIds",
          "labels",
          "lists",
          "cards",
          "comments",
          "activities",
          "files",
          "cardSeq");

  private TrelloImportCommandReader() {}

  /**
   * Lit la commande jusqu'à la fin du flux.
   *
   * @throws ValidationException {@code JSON invalide.} ou champ mal formé
   */
  static TrelloImportCommand read(InputStream body) {
    try (JsonParser parser = JSON.createParser(body)) {
      return read(parser);
    } catch (JacksonException e) {
      throw new ValidationException(DomainMessages.INVALID_JSON);
    }
  }

  private static TrelloImportCommand read(JsonParser parser) {
    if (parser.nextToken() != JsonToken.START_OBJECT) {
      throw new ValidationException(DomainMessages.INVALID_JSON);
    }
    Map<String, Object> read = new LinkedHashMap<>();
    while (parser.nextToken() != JsonToken.END_OBJECT) {
      String name = parser.currentName();
      if (name == null || !ROOT.contains(name)) {
        throw invalid(Objects.toString(name));
      }
      parser.nextToken();
      read.put(
          name,
          switch (name) {
            case "version", "ownerId", "cardSeq" -> integer(parser.readValueAsTree(), name);
            case "board" -> board(parser.readValueAsTree());
            case "memberIds" -> array(parser, name, TrelloImportCommandReader::integer);
            case "labels" -> array(parser, name, TrelloImportCommandReader::label);
            case "lists" -> array(parser, name, TrelloImportCommandReader::list);
            case "cards" -> array(parser, name, TrelloImportCommandReader::card);
            case "comments" -> array(parser, name, TrelloImportCommandReader::comment);
            case "activities" -> array(parser, name, TrelloImportCommandReader::activity);
            default -> array(parser, name, TrelloImportCommandReader::file);
          });
    }
    if (parser.nextToken() != null) {
      throw new ValidationException(DomainMessages.INVALID_JSON);
    }
    return new TrelloImportCommand(
        required(read, "version"),
        required(read, "ownerId"),
        required(read, "board"),
        required(read, "memberIds"),
        required(read, "labels"),
        required(read, "lists"),
        required(read, "cards"),
        required(read, "comments"),
        required(read, "activities"),
        required(read, "files"),
        required(read, "cardSeq"));
  }

  @SuppressWarnings({"unchecked", "TypeParameterUnusedInFormals"})
  private static <T> T required(Map<String, Object> read, String name) {
    Object value = read.get(name);
    if (value == null) {
      throw invalid(name);
    }
    return (T) value;
  }

  private static <T> List<T> array(
      JsonParser parser, String path, BiFunction<JsonNode, String, T> element) {
    if (parser.currentToken() != JsonToken.START_ARRAY) {
      throw invalid(path);
    }
    List<T> out = new ArrayList<>();
    while (parser.nextToken() != JsonToken.END_ARRAY) {
      out.add(element.apply(parser.readValueAsTree(), path + "[" + out.size() + "]"));
    }
    return out;
  }

  private static <T> List<T> items(
      JsonNode node, String path, BiFunction<JsonNode, String, T> element) {
    if (!node.isArray()) {
      throw invalid(path);
    }
    List<T> out = new ArrayList<>(node.size());
    for (JsonNode item : node) {
      out.add(element.apply(item, path + "[" + out.size() + "]"));
    }
    return out;
  }

  private static TrelloImportCommand.Board board(JsonNode node) {
    Fields f = new Fields(node, "board", Set.of("title", "description", "background"));
    return new TrelloImportCommand.Board(
        f.string("title"), f.optionalString("description"), f.string("background"));
  }

  private static TrelloImportCommand.Label label(JsonNode node, String path) {
    Fields f = new Fields(node, path, Set.of("name", "color"));
    return new TrelloImportCommand.Label(f.string("name"), f.string("color"));
  }

  private static TrelloImportCommand.ListItem list(JsonNode node, String path) {
    Fields f = new Fields(node, path, Set.of("title", "position", "archivedAt"));
    return new TrelloImportCommand.ListItem(
        f.string("title"), f.integer("position"), f.optionalString("archivedAt"));
  }

  private static TrelloImportCommand.Card card(JsonNode node, String path) {
    Fields f =
        new Fields(
            node,
            path,
            Set.of(
                "list",
                "title",
                "position",
                "number",
                "createdAt",
                "archivedAt",
                "description",
                "dueDate",
                "completed",
                "cover",
                "labels",
                "assigneeIds",
                "checklist",
                "shortLink"));
    return new TrelloImportCommand.Card(
        f.integer("list"),
        f.string("title"),
        f.integer("position"),
        f.integer("number"),
        f.string("createdAt"),
        f.optionalString("archivedAt"),
        f.optionalString("description"),
        f.optionalString("dueDate"),
        f.bool("completed"),
        f.optionalString("cover"),
        items(f.value("labels"), f.path("labels"), TrelloImportCommandReader::integer),
        items(f.value("assigneeIds"), f.path("assigneeIds"), TrelloImportCommandReader::integer),
        items(f.value("checklist"), f.path("checklist"), TrelloImportCommandReader::checklistItem),
        f.optionalString("shortLink"));
  }

  private static TrelloImportCommand.ChecklistItem checklistItem(JsonNode node, String path) {
    Fields f = new Fields(node, path, Set.of("title", "done"));
    return new TrelloImportCommand.ChecklistItem(f.string("title"), f.bool("done"));
  }

  private static TrelloImportCommand.Comment comment(JsonNode node, String path) {
    Fields f =
        new Fields(
            node, path, Set.of("card", "authorId", "externalAuthor", "content", "createdAt"));
    return new TrelloImportCommand.Comment(
        f.integer("card"),
        f.integer("authorId"),
        f.optionalString("externalAuthor"),
        f.string("content"),
        f.string("createdAt"));
  }

  private static TrelloImportCommand.Activity activity(JsonNode node, String path) {
    Fields f =
        new Fields(
            node, path, Set.of("card", "userId", "type", "data", "createdAt", "externalActor"));
    JsonNode data = f.value("data");
    if (!data.isObject()) {
      throw invalid(f.path("data"));
    }
    return new TrelloImportCommand.Activity(
        f.integer("card"),
        f.optionalInteger("userId"),
        f.string("type"),
        object(data, f.path("data")),
        f.string("createdAt"),
        f.optionalString("externalActor"));
  }

  private static TrelloImportCommand.File file(JsonNode node, String path) {
    Fields f =
        new Fields(
            node,
            path,
            Set.of("card", "trelloId", "url", "name", "bytes", "date", "uploaderId", "cover"));
    return new TrelloImportCommand.File(
        f.integer("card"),
        f.string("trelloId"),
        f.string("url"),
        f.string("name"),
        f.integer("bytes"),
        f.string("date"),
        f.optionalInteger("uploaderId"),
        f.bool("cover"));
  }

  private static Map<String, @Nullable Object> object(JsonNode node, String path) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> e : node.properties()) {
      out.put(unicode(e.getKey(), path), plain(e.getValue(), path));
    }
    return out;
  }

  /** Valeur de {@code activity.data} sous la forme qu'encode {@code PhpJsonEncoder}. */
  private static @Nullable Object plain(JsonNode node, String path) {
    if (node.isNull()) {
      return null;
    }
    if (node.isString()) {
      return unicode(node.stringValue(), path);
    }
    if (node.isBoolean()) {
      return node.booleanValue();
    }
    if (node.isIntegralNumber() && node.canConvertToLong()) {
      return node.longValue();
    }
    if (node.isFloatingPointNumber() && Double.isFinite(node.doubleValue())) {
      return node.doubleValue();
    }
    if (node.isObject()) {
      return object(node, path);
    }
    if (node.isArray()) {
      List<@Nullable Object> out = new ArrayList<>(node.size());
      for (JsonNode item : node) {
        out.add(plain(item, path));
      }
      return out;
    }
    throw invalid(path);
  }

  private static Integer integer(JsonNode node, String path) {
    if (!node.isIntegralNumber() || !node.canConvertToInt()) {
      throw invalid(path);
    }
    return node.intValue();
  }

  /** Refuse un demi-codet isolé, que la base ne saurait pas écrire. */
  private static String unicode(String value, String path) {
    if (value.codePoints().anyMatch(c -> c >= 0xD800 && c <= 0xDFFF)) {
      throw invalid(path);
    }
    return value;
  }

  private static ValidationException invalid(String path) {
    return new ValidationException(DomainMessages.invalidField(path));
  }

  /** Objet aux champs tous requis et connus. */
  private static final class Fields {
    private final JsonNode node;
    private final String path;

    Fields(JsonNode node, String path, Set<String> allowed) {
      if (!node.isObject()) {
        throw invalid(path);
      }
      this.node = node;
      this.path = path;
      for (Map.Entry<String, JsonNode> e : node.properties()) {
        if (!allowed.contains(e.getKey())) {
          throw invalid(path(e.getKey()));
        }
      }
    }

    String path(String name) {
      return path + "." + name;
    }

    JsonNode value(String name) {
      JsonNode value = node.get(name);
      if (value == null) {
        throw invalid(path(name));
      }
      return value;
    }

    String string(String name) {
      JsonNode value = value(name);
      if (!value.isString()) {
        throw invalid(path(name));
      }
      return unicode(value.stringValue(), path(name));
    }

    @Nullable String optionalString(String name) {
      return value(name).isNull() ? null : string(name);
    }

    int integer(String name) {
      return TrelloImportCommandReader.integer(value(name), path(name));
    }

    @Nullable Integer optionalInteger(String name) {
      return value(name).isNull() ? null : integer(name);
    }

    boolean bool(String name) {
      JsonNode value = value(name);
      if (!value.isBoolean()) {
        throw invalid(path(name));
      }
      return value.booleanValue();
    }
  }
}
