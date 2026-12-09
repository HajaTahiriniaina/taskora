package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * R5 corrigée (B-ADR-15 point 3) — {@link PhpJsonEncoder} étendu aux nombres, booléens et listes,
 * octet pour octet comme le type {@code json} de Doctrine DBAL 4 ({@code json_encode} avec {@code
 * JSON_PRESERVE_ZERO_FRACTION}, {@code serialize_precision = -1}). Attendus mesurés le 07/12/2026
 * dans un conteneur jetable de l'image {@code api} (PHP 8.4.28, doctrine/dbal 4.6.0) : {@code
 * Type::getType('json')->convertToDatabaseValue($v, new MariaDBPlatform())}.
 */
class PhpJsonEncoderTest {

  static Stream<Arguments> doubles() {
    return Stream.of(
        Arguments.of(1000.0, "1000.0"),
        Arguments.of(1e20, "1.0e+20"),
        Arguments.of(-1.5e-7, "-1.5e-7"),
        Arguments.of(0.1 + 0.2, "0.30000000000000004"),
        Arguments.of(1e14, "100000000000000.0"),
        Arguments.of(1e15, "1000000000000000.0"),
        Arguments.of(1e16, "10000000000000000.0"),
        Arguments.of(1e17, "1.0e+17"),
        Arguments.of(1e-4, "0.0001"),
        Arguments.of(1e-5, "1.0e-5"),
        Arguments.of(-0.0, "-0.0"),
        Arguments.of(0.0, "0.0"),
        Arguments.of(123.456, "123.456"),
        Arguments.of(1.5e300, "1.5e+300"),
        Arguments.of(5e-324, "5.0e-324"),
        Arguments.of(Double.MAX_VALUE, "1.7976931348623157e+308"),
        Arguments.of(12.5, "12.5"),
        Arguments.of(-12.0, "-12.0"),
        Arguments.of(2.5e-5, "2.5e-5"),
        Arguments.of(1e21, "1.0e+21"),
        Arguments.of(0.001, "0.001"),
        Arguments.of(0.1, "0.1"),
        Arguments.of(100.0, "100.0"),
        Arguments.of(1e22, "1.0e+22"),
        Arguments.of(123456789012345680000.0, "1.2345678901234568e+20"),
        Arguments.of(1.2345678901234567e-5, "1.2345678901234568e-5"));
  }

  @ParameterizedTest(name = "{0} → {1}")
  @MethodSource("doubles")
  @DisplayName(
      "SC-ATTACH-029 — (reprise de board, SC-CARD-044) flottant : chiffres les plus courts, exponentielle hors de [1e-4, 1e17[,"
          + " « .0 » ajouté (JSON_PRESERVE_ZERO_FRACTION), comme Doctrine")
  void doubleLikeDoctrine(double value, String expected) {
    assertThat(PhpJsonEncoder.encode(value)).isEqualTo(expected);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-029 — (reprise de board, SC-CARD-044) entiers sans .0 ni double intermédiaire : 0, -7, 2⁵³+1, PHP_INT_MAX,"
          + " PHP_INT_MIN")
  void integers() {
    assertThat(PhpJsonEncoder.encode(0)).isEqualTo("0");
    assertThat(PhpJsonEncoder.encode(-7)).isEqualTo("-7");
    assertThat(PhpJsonEncoder.encode(9007199254740993L)).isEqualTo("9007199254740993");
    assertThat(PhpJsonEncoder.encode(Long.MAX_VALUE)).isEqualTo("9223372036854775807");
    assertThat(PhpJsonEncoder.encode(Long.MIN_VALUE)).isEqualTo("-9223372036854775808");
    assertThat(PhpJsonEncoder.encode(Integer.MAX_VALUE)).isEqualTo("2147483647");
  }

  @Test
  @DisplayName("SC-ATTACH-029 — (reprise de board, SC-CARD-044) booléens et null littéraux")
  void literals() {
    assertThat(PhpJsonEncoder.encode(true)).isEqualTo("true");
    assertThat(PhpJsonEncoder.encode(false)).isEqualTo("false");
    assertThat(PhpJsonEncoder.encode(null)).isEqualTo("null");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-029 — (reprise de board, R5) listes : [1,2.0,\"a\\/\\u00e9\"], [] vide, [[]] imbriquée, [true,false,null], tables"
          + " imbriquées ({\"k\":[]})")
  void lists() {
    assertThat(PhpJsonEncoder.encode(List.of(1, 2.0, "a/é"))).isEqualTo("[1,2.0,\"a\\/\\u00e9\"]");
    assertThat(PhpJsonEncoder.encode(List.of())).isEqualTo("[]");
    assertThat(PhpJsonEncoder.encode(List.of(List.of()))).isEqualTo("[[]]");
    assertThat(PhpJsonEncoder.encode(Arrays.asList(true, false, null)))
        .isEqualTo("[true,false,null]");
    assertThat(PhpJsonEncoder.encode(List.of(List.of(1, List.of(2.5))))).isEqualTo("[[1,[2.5]]]");
    Map<String, @Nullable Object> map = new LinkedHashMap<>();
    map.put("k", new ArrayList<>());
    assertThat(PhpJsonEncoder.encode(map)).isEqualTo("{\"k\":[]}");
    List<Map<String, @Nullable Object>> options = new ArrayList<>();
    Map<String, @Nullable Object> o = new LinkedHashMap<>();
    o.put("id", "a1b2c3d4");
    o.put("label", "Société");
    o.put("color", "#94a3b8");
    options.add(o);
    assertThat(PhpJsonEncoder.encode(options))
        .isEqualTo(
            "[{\"id\":\"a1b2c3d4\",\"label\":\"Soci\\u00e9t\\u00e9\",\"color\":\"#94a3b8\"}]");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-029 — (reprise de board, SC-ACTIVITY-008) historique inchangé : {\"field\":…,\"value\":null} et"
          + " {\"item\":…} comme en T2")
  void historyUnchanged() {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("field", "F");
    data.put("value", null);
    assertThat(PhpJsonEncoder.encode(data)).isEqualTo("{\"field\":\"F\",\"value\":null}");
    assertThat(PhpJsonEncoder.encode(Map.of("item", "Café/été")))
        .isEqualTo("{\"item\":\"Caf\\u00e9\\/\\u00e9t\\u00e9\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-029 — (reprise de board, SC-CARD-044) infini et NaN refusés (json_encode de PHP échoue) : IllegalArgumentException")
  void infinityRefused() {
    for (double d : new double[] {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN}) {
      assertThatThrownBy(() -> PhpJsonEncoder.encode(d))
          .as("%s", d)
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> PhpJsonEncoder.encode(List.of(d)))
          .as("[%s]", d)
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-029 — (reprise de board, R5) un type inconnu reste refusé (BigDecimal, objet quelconque)")
  void unknownTypeStillRefused() {
    assertThatThrownBy(() -> PhpJsonEncoder.encode(new BigDecimal("1.5")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> PhpJsonEncoder.encode(new Object()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
