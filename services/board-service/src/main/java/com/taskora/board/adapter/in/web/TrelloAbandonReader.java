package com.taskora.board.adapter.in.web;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.PhpString;
import com.taskora.board.domain.model.TrelloLink;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture <b>en flux</b> de {@code {"files":[{cardId, name, url}]}} : chaque élément est contrôlé à
 * sa lecture, le premier en trop n'est pas lu.
 */
final class TrelloAbandonReader {
  static final int MAX_FILES = 500;
  private static final int MAX_NAME = 255;
  private static final int MAX_URL = 1000;
  private static final JsonMapper JSON =
      JsonMapper.builder(
              JsonFactory.builder()
                  .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                  .disable(StreamReadFeature.AUTO_CLOSE_SOURCE)
                  .build())
          .build();

  private TrelloAbandonReader() {}

  /**
   * Lit le corps jusqu'à la fin.
   *
   * @throws ValidationException {@code JSON invalide.} ou champ mal formé
   */
  static List<TrelloLink> read(InputStream body) {
    try (JsonParser parser = JSON.createParser(body)) {
      if (parser.nextToken() != JsonToken.START_OBJECT) {
        throw new ValidationException(DomainMessages.INVALID_JSON);
      }
      List<TrelloLink> files = new ArrayList<>();
      while (parser.nextToken() != JsonToken.END_OBJECT) {
        String name = String.valueOf(parser.currentName());
        if (!"files".equals(name)) {
          throw invalid(name);
        }
        if (parser.nextToken() != JsonToken.START_ARRAY) {
          throw invalid("files");
        }
        files(parser, files);
      }
      if (files.isEmpty()) {
        throw invalid("files");
      }
      if (parser.nextToken() != null) {
        throw new ValidationException(DomainMessages.INVALID_JSON);
      }
      return files;
    } catch (JacksonException e) {
      throw new ValidationException(DomainMessages.INVALID_JSON);
    }
  }

  private static void files(JsonParser parser, List<TrelloLink> files) {
    JsonToken token = parser.nextToken();
    while (token != JsonToken.END_ARRAY) {
      if (files.size() == MAX_FILES) {
        throw invalid("files");
      }
      String path = "files[" + files.size() + "]";
      if (token != JsonToken.START_OBJECT) {
        throw invalid(path);
      }
      files.add(file(parser, path));
      token = parser.nextToken();
    }
  }

  private static TrelloLink file(JsonParser parser, String path) {
    Integer cardId = null;
    String name = null;
    String url = null;
    while (parser.nextToken() != JsonToken.END_OBJECT) {
      String field = String.valueOf(parser.currentName());
      switch (field) {
        case "cardId" -> cardId = cardId(parser, path + ".cardId");
        case "name" -> name = text(parser, MAX_NAME, path + ".name");
        case "url" -> url = text(parser, MAX_URL, path + ".url");
        default -> throw invalid(path + "." + field);
      }
    }
    return new TrelloLink(
        required(cardId, path + ".cardId"),
        required(name, path + ".name"),
        required(url, path + ".url"));
  }

  private static int cardId(JsonParser parser, String path) {
    if (parser.nextToken() != JsonToken.VALUE_NUMBER_INT
        || parser.getNumberType() != JsonParser.NumberType.INT
        || parser.getIntValue() < 1) {
      throw invalid(path);
    }
    return parser.getIntValue();
  }

  private static String text(JsonParser parser, int max, String path) {
    if (parser.nextToken() != JsonToken.VALUE_STRING) {
      throw invalid(path);
    }
    String value = parser.getString();
    if (value.isEmpty()
        || PhpString.length(value) > max
        // Un demi-codet isolé, que la base ne saurait pas écrire.
        || value.codePoints().anyMatch(c -> c >= 0xD800 && c <= 0xDFFF)) {
      throw invalid(path);
    }
    return value;
  }

  private static <T> T required(@Nullable T value, String path) {
    if (value == null) {
      throw invalid(path);
    }
    return value;
  }

  private static ValidationException invalid(String path) {
    return new ValidationException(DomainMessages.invalidField(path));
  }
}
