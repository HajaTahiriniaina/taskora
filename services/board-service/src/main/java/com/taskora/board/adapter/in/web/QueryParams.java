package com.taskora.board.adapter.in.web;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Lecture des paramètres de requête (B-ADR-14 point 3, {@code QueryInvalid}) : chaque paramètre est
 * lu comme une <b>chaîne unique</b> (en cas de répétition, la dernière valeur l'emporte, comme
 * {@code parse_str}) ; un tableau là où un scalaire est attendu ({@code q[]=x}, {@code q[a]=x}) ou
 * un entier mal formé ({@code offset}, {@code limit}, {@code before}) donne 400 {@code Paramètre
 * invalide.} Jamais d'autre exception, jamais 5xx.
 */
public final class QueryParams {
  /** {@code FILTER_VALIDATE_INT} : signe facultatif, {@code 0} ou chiffres sans zéro initial. */
  private static final Pattern INTEGER = Pattern.compile("[+-]?(0|[1-9][0-9]*)");

  private final Map<String, List<String>> raw;

  private QueryParams(Map<String, List<String>> raw) {
    this.raw = raw;
  }

  /**
   * Paramètres d'une requête servlet.
   *
   * @param parameterMap {@code request.getParameterMap()} ou {@code MultiValueMap} converti
   * @return paramètres
   */
  public static QueryParams ofArrays(Map<String, String[]> parameterMap) {
    Map<String, List<String>> copy = new LinkedHashMap<>();
    parameterMap.forEach((name, values) -> copy.put(name, List.of(values)));
    return new QueryParams(copy);
  }

  /**
   * Paramètres déjà regroupés par nom brut.
   *
   * @param parameters valeurs par nom tel qu'envoyé ({@code members[]}, {@code cf[12]}…)
   * @return paramètres
   */
  public static QueryParams of(Map<String, List<String>> parameters) {
    return new QueryParams(parameters);
  }

  /**
   * Tous les paramètres, par nom brut, pour l'analyse complète des filtres (CardFilter#parse).
   *
   * @return valeurs par nom brut
   */
  public Map<String, List<String>> raw() {
    return raw;
  }

  /**
   * Valeur d'un paramètre scalaire.
   *
   * @param name nom
   * @return dernière valeur envoyée, ou vide si le paramètre est absent
   * @throws ValidationException {@code Paramètre invalide.} si le paramètre est envoyé en tableau
   */
  public Optional<String> single(String name) {
    for (String key : raw.keySet()) {
      if (key.startsWith(name + "[")) {
        throw invalid();
      }
    }
    List<String> values = raw.get(name);
    if (values == null || values.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(values.getLast());
  }

  /**
   * Entier d'un paramètre ({@code getInt} de Symfony 8, {@code FILTER_VALIDATE_INT}) : espaces de
   * tête et de queue ignorés, signe facultatif, pas de zéro initial, tient dans un entier 64 bits.
   *
   * @param name nom
   * @param defaultValue valeur si le paramètre est absent
   * @return entier
   * @throws ValidationException {@code Paramètre invalide.} si le paramètre est un tableau ou n'est
   *     pas un entier
   */
  public long integer(String name, long defaultValue) {
    Optional<String> value = single(name);
    return value.isEmpty() ? defaultValue : parseInteger(value.get());
  }

  /**
   * Entier facultatif d'un paramètre ({@code before}).
   *
   * @param name nom
   * @return entier, ou vide si le paramètre est absent
   * @throws ValidationException {@code Paramètre invalide.} si le paramètre est un tableau ou n'est
   *     pas un entier
   */
  public Optional<Long> optionalInteger(String name) {
    return single(name).map(QueryParams::parseInteger);
  }

  private static long parseInteger(String text) {
    String trimmed = trimPhp(text);
    if (!INTEGER.matcher(trimmed).matches()) {
      throw invalid();
    }
    try {
      return Long.parseLong(trimmed.startsWith("+") ? trimmed.substring(1) : trimmed);
    } catch (NumberFormatException e) {
      throw invalid();
    }
  }

  private static String trimPhp(String text) {
    int start = 0;
    int end = text.length();
    while (start < end && isSpace(text.charAt(start))) {
      start++;
    }
    while (end > start && isSpace(text.charAt(end - 1))) {
      end--;
    }
    return text.substring(start, end);
  }

  private static boolean isSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0x0B || c == '\f';
  }

  private static ValidationException invalid() {
    return new ValidationException(DomainMessages.INVALID_PARAMETER);
  }

  /** Égalité de contenu des paramètres. */
  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof QueryParams params && raw.equals(params.raw);
  }

  /** Empreinte du contenu. */
  @Override
  public int hashCode() {
    return raw.hashCode();
  }

  /** Noms seulement : les valeurs peuvent contenir des données personnelles. */
  @Override
  public String toString() {
    return "QueryParams" + raw.keySet();
  }
}
