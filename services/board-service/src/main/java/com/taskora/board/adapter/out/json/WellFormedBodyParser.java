package com.taskora.board.adapter.out.json;

import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Refuse un corps dont une clé ou une chaîne contient un substitut UTF-16 isolé ({@code
 * {"title":"\ud800"}}) : {@code json_decode} de PHP échoue ({@code JSON_ERROR_UTF16}), donc Symfony
 * répond 400 {@code JSON invalide.} avant tout traitement ; Jackson, lui, l'accepte, et la valeur
 * ne pourrait être ni stockée en UTF-8 ni encodée dans l'historique (R5). L'analyse proprement dite
 * est celle de l'analyseur décoré.
 */
public class WellFormedBodyParser implements RequestBodyParser {
  private final RequestBodyParser delegate;

  /**
   * Décore un analyseur.
   *
   * @param delegate analyseur JSON
   */
  public WellFormedBodyParser(RequestBodyParser delegate) {
    this.delegate = delegate;
  }

  @Override
  public ParsedBody parse(byte[] raw) {
    ParsedBody body = delegate.parse(raw);
    if (!wellFormed(body.fields())) {
      throw new ValidationException(DomainMessages.INVALID_JSON);
    }
    return body;
  }

  private static boolean wellFormed(@Nullable Object value) {
    return switch (value) {
      case String text -> wellFormed(text);
      case Map<?, ?> map ->
          map.entrySet().stream().allMatch(e -> wellFormed(e.getKey()) && wellFormed(e.getValue()));
      case Iterable<?> items -> {
        for (Object item : items) {
          if (!wellFormed(item)) {
            yield false;
          }
        }
        yield true;
      }
      case null, default -> true;
    };
  }

  private static boolean wellFormed(String text) {
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
          return false;
        }
        i++;
      } else if (Character.isLowSurrogate(c)) {
        return false;
      }
    }
    return true;
  }
}
