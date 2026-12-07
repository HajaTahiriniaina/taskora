package com.taskora.board.domain.model;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Options d'un champ personnalisé : règles E22 / H3 du contrat ({@code CustomFieldOptionInput}),
 * puis nettoyage {@code cleanOptions} de Symfony (B-ADR-15 point 1). Valeur immuable.
 */
public final class CustomFieldOptions {

  /**
   * Option nettoyée (clés dans l'ordre {@code id}, {@code label}, {@code color}).
   *
   * @param id identifiant (chaîne reçue telle quelle, ou généré)
   * @param label libellé (trim de PHP, 60 points de code)
   * @param color couleur (reçue telle quelle, ou {@code #94a3b8})
   */
  public record Option(String id, String label, String color) {}

  /** Message 400 : élément d'options qui n'est pas un objet JSON (H3). */
  public static final String OPTION_NOT_OBJECT = "Chaque option doit être un objet.";

  /** Couleur d'une option sans {@code color} ({@code cleanOptions}). */
  public static final String DEFAULT_COLOR = "#94a3b8";

  /** Longueur maximale d'un libellé, en points de code. */
  public static final int LABEL_MAX = 60;

  private static final String FIELD = "options";
  private static final List<String> STRING_KEYS = List.of("id", "label", "color");

  private final List<Option> options;

  private CustomFieldOptions(List<Option> options) {
    this.options = List.copyOf(options);
  }

  /**
   * Options déjà nettoyées (lecture de {@code custom_field.options}).
   *
   * @param options options, dans l'ordre
   * @return valeur
   */
  public static CustomFieldOptions of(List<Option> options) {
    return new CustomFieldOptions(options);
  }

  /**
   * Analyse et nettoie la valeur JSON de {@code options}. {@code null} → aucune option. Non-tableau
   * → 400 {@code Le champ "options" doit être un tableau.} ; élément non objet → 400 {@code Chaque
   * option doit être un objet.} ; {@code id}, {@code label}, {@code color} présents, non {@code
   * null} et non chaîne → 400 {@code Le champ "options.<clé>" doit être une chaîne de caractères.}
   * (éléments dans l'ordre ; pour chacun : objet, puis {@code id}, {@code label}, {@code color}).
   * Puis : libellé absent ou vide après trim → élément ignoré ; {@code id} absent ou {@code null} →
   * {@code idGenerator} ; {@code color} absente ou {@code null} → {@code #94a3b8} ; clés en trop
   * perdues ; ordre conservé.
   *
   * @param raw valeur reçue (liste, table, chaîne, nombre, booléen ou {@code null})
   * @param idGenerator identifiant d'une option sans {@code id} (8 hexadécimaux en production)
   * @return options nettoyées
   * @throws com.taskora.board.domain.exception.ValidationException entrée invalide
   */
  public static CustomFieldOptions clean(@Nullable Object raw, Supplier<String> idGenerator) {
    if (raw == null) {
      return new CustomFieldOptions(List.of());
    }
    if (!(raw instanceof List<?> items)) {
      throw new ValidationException(DomainMessages.notArray(FIELD));
    }
    List<Map<?, ?>> objects = new ArrayList<>();
    for (Object item : items) {
      if (!(item instanceof Map<?, ?> option)) {
        throw new ValidationException(OPTION_NOT_OBJECT);
      }
      for (String key : STRING_KEYS) {
        Object value = option.get(key);
        if (value != null && !(value instanceof String)) {
          throw new ValidationException(DomainMessages.notString(FIELD + "." + key));
        }
      }
      objects.add(option);
    }
    List<Option> out = new ArrayList<>();
    for (Map<?, ?> option : objects) {
      String label = PhpString.trim(text(option, "label", ""));
      if (label.isEmpty()) {
        continue;
      }
      String id = option.get("id") instanceof String s ? s : idGenerator.get();
      out.add(
          new Option(
              id, PhpString.truncate(label, LABEL_MAX), text(option, "color", DEFAULT_COLOR)));
    }
    return new CustomFieldOptions(out);
  }

  private static String text(Map<?, ?> option, String key, String fallback) {
    return option.get(key) instanceof String s ? s : fallback;
  }

  /**
   * Options nettoyées, dans l'ordre.
   *
   * @return options
   */
  public List<Option> options() {
    return options;
  }

  /**
   * Texte JSON stocké dans {@code custom_field.options} (R5 : encodage de Doctrine ; {@code []} si
   * vide).
   *
   * @return texte JSON
   */
  public String toJson() {
    List<Map<String, @Nullable Object>> out = new ArrayList<>();
    for (Option option : options) {
      Map<String, @Nullable Object> map = new LinkedHashMap<>();
      map.put("id", option.id());
      map.put("label", option.label());
      map.put("color", option.color());
      out.add(map);
    }
    return PhpJsonEncoder.encode(out);
  }
}
