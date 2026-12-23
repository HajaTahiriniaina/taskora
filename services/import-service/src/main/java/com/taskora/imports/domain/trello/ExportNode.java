package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportValidationException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Lecture typée du JSON neutre (I-ADR-1 point 5) : tout type inattendu est refusé (EI2). Un objet
 * ou un tableau vide valent l'un pour l'autre, comme avec {@code json_decode}.
 */
final class ExportNode {
  /** SC-IMPORT-039 : borne de chaque collection de l'export, et des éléments produits. */
  static final int MAX_ELEMENTS = 200_000;

  private static final Pattern LEADING_INTEGER = Pattern.compile("^\\s*([+-]?[0-9]{1,18})");

  private static final BigInteger MIN_LONG = BigInteger.valueOf(Long.MIN_VALUE);
  private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);

  private ExportNode() {}

  /** Objet ; absent ou vide : objet vide. */
  static Map<String, @Nullable Object> object(@Nullable Object value) {
    if (value == null || value instanceof List<?> list && list.isEmpty()) {
      return Map.of();
    }
    if (value instanceof Map<?, ?> map) {
      @SuppressWarnings("unchecked")
      Map<String, @Nullable Object> typed = (Map<String, @Nullable Object>) map;
      return typed;
    }
    throw ImportValidationException.notAnExport();
  }

  /**
   * Tableau ; absent ou objet vide : tableau vide. Seul accès aux collections de l'export : au-delà
   * de {@code MAX_ELEMENTS}, refusé avant que le moindre élément soit lu, retenu ou indexé.
   */
  static List<@Nullable Object> array(@Nullable Object value) {
    if (value == null || value instanceof Map<?, ?> map && map.isEmpty()) {
      return List.of();
    }
    if (value instanceof List<?> list && list.size() <= MAX_ELEMENTS) {
      @SuppressWarnings("unchecked")
      List<@Nullable Object> typed = (List<@Nullable Object>) list;
      return typed;
    }
    throw ImportValidationException.notAnExport();
  }

  /** Tableau d'objets. */
  static List<Map<String, @Nullable Object>> objects(@Nullable Object value) {
    List<Map<String, @Nullable Object>> out = new ArrayList<>();
    for (Object item : array(value)) {
      if (item == null) {
        throw ImportValidationException.notAnExport();
      }
      out.add(object(item));
    }
    return out;
  }

  /** Clé d'un tableau PHP ({@code $map[$x['id'] ?? '']}). */
  static String key(@Nullable Object value) {
    return PhpString.of(value);
  }

  /** {@code $value ?? $fallback}, converti en chaîne. */
  static String text(@Nullable Object value, String fallback) {
    return value == null ? fallback : PhpString.of(value);
  }

  /** {@code pos ?? 0} : un nombre exact. */
  static BigDecimal position(@Nullable Object value) {
    if (value == null) {
      return BigDecimal.ZERO;
    }
    if (value instanceof BigDecimal decimal) {
      return decimal;
    }
    if (value instanceof BigInteger integer) {
      return new BigDecimal(integer);
    }
    if (value instanceof Integer || value instanceof Long) {
      return BigDecimal.valueOf(((Number) value).longValue());
    }
    throw ImportValidationException.notAnExport();
  }

  /** {@code idShort} : entier ou absent (ID3). */
  static int cardNumber(@Nullable Object value) {
    try {
      return position(value).intValueExact();
    } catch (ArithmeticException e) {
      throw ImportValidationException.notAnExport();
    }
  }

  /** {@code (int) ($value ?? 0)}. */
  static long integer(@Nullable Object value) {
    if (value == null) {
      return 0;
    }
    if (value instanceof BigInteger big) {
      return big.max(MIN_LONG).min(MAX_LONG).longValue();
    }
    if (value instanceof Number number) {
      return number.longValue();
    }
    Matcher leading = LEADING_INTEGER.matcher(PhpString.of(value));
    return leading.find() ? Long.parseLong(String.valueOf(leading.group(1))) : 0;
  }
}
