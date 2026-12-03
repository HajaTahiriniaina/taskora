package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Conversions de PHP (B-ADR-14 point 2) : {@code (int)}, {@code (array)}, « falsy ». Les valeurs
 * attendues sont celles de PHP 8.4 (golden produit dans un conteneur jetable, {@code (int) $v},
 * {@code !$v}, {@code array_values((array) $v)}), pas des hypothèses. Servent aux champs {@code
 * userId} (SC-CARD-009), {@code labelIds} (SC-CARD-010), {@code dueDate} (SC-CARD-013), {@code
 * coverAttachmentId} (SC-CARD-018), {@code listId} et {@code position} (SC-CARD-007).
 */
class PhpValuesTest {

  private static Map<String, Object> object(Object... pairs) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      m.put((String) pairs[i], pairs[i + 1]);
    }
    return m;
  }

  static Stream<Arguments> toIntCases() {
    return Stream.of(
        Arguments.of(null, 0L),
        Arguments.of(true, 1L),
        Arguments.of(false, 0L),
        Arguments.of(0, 0L),
        Arguments.of(42, 42L),
        Arguments.of(-7, -7L),
        Arguments.of(4_294_967_297L, 4_294_967_297L),
        Arguments.of(12.9, 12L),
        Arguments.of(-12.9, -12L),
        Arguments.of(0.99, 0L),
        Arguments.of(-0.0, 0L),
        Arguments.of(1e3, 1000L),
        Arguments.of(new BigDecimal("7.5"), 7L),
        Arguments.of("12", 12L),
        Arguments.of(" 12", 12L),
        Arguments.of("\t\n 12", 12L),
        Arguments.of("\f12", 12L),
        Arguments.of("\u000b12", 12L),
        Arguments.of("\r\n12", 12L),
        Arguments.of("12 ", 12L),
        Arguments.of("12\u0000", 12L),
        Arguments.of("12abc", 12L),
        Arguments.of("1 2", 1L),
        Arguments.of("abc", 0L),
        Arguments.of("", 0L),
        Arguments.of("e5", 0L),
        Arguments.of("1e3", 1000L),
        Arguments.of("1E3", 1000L),
        Arguments.of(" 1e3", 1000L),
        Arguments.of("1e3abc", 1000L),
        Arguments.of("1.5e3", 1500L),
        Arguments.of("5e-1", 0L),
        Arguments.of("-.5e1", -5L),
        Arguments.of("+.5e1", 5L),
        Arguments.of("1e", 1L),
        Arguments.of("0x1A", 0L),
        Arguments.of("0b11", 0L),
        Arguments.of("1_000", 1L),
        Arguments.of("012", 12L),
        Arguments.of("+5", 5L),
        Arguments.of("-5", -5L),
        Arguments.of("-0", 0L),
        Arguments.of("12.7", 12L),
        Arguments.of(".5", 0L),
        Arguments.of("5.", 5L),
        Arguments.of("  -3.9xyz", -3L),
        Arguments.of(" 12", 0L),
        Arguments.of("٣", 0L),
        Arguments.of("4294967297", 4_294_967_297L),
        Arguments.of("9223372036854775807", Long.MAX_VALUE),
        Arguments.of("9223372036854775808", Long.MAX_VALUE),
        Arguments.of("99999999999999999999", Long.MAX_VALUE),
        Arguments.of("-9223372036854775809", Long.MIN_VALUE),
        Arguments.of(List.of(), 0L),
        Arguments.of(List.of(0), 1L),
        Arguments.of(List.of(1, 2), 1L),
        Arguments.of(Map.of(), 0L),
        Arguments.of(object("a", 1), 1L));
  }

  @ParameterizedTest(name = "(int) {0} = {1}")
  @MethodSource("toIntCases")
  @DisplayName(
      "SC-CARD-009 — (int) de PHP : table de cas (userId, listId, position, coverAttachmentId)")
  void toIntFollowsPhp(Object value, long expected) {
    assertThat(PhpValues.toInt(value)).isEqualTo(expected);
  }

  static Stream<Arguments> falsyCases() {
    return Stream.of(
        Arguments.of(null, true),
        Arguments.of(false, true),
        Arguments.of(0, true),
        Arguments.of(0L, true),
        Arguments.of(0.0, true),
        Arguments.of(-0.0, true),
        Arguments.of("", true),
        Arguments.of("0", true),
        Arguments.of(List.of(), true),
        Arguments.of(Map.of(), true),
        Arguments.of(true, false),
        Arguments.of(1, false),
        Arguments.of(-1, false),
        Arguments.of(0.1, false),
        Arguments.of(1e-320, false),
        Arguments.of("0.0", false),
        Arguments.of("00", false),
        Arguments.of(" ", false),
        Arguments.of("false", false),
        Arguments.of("a", false),
        Arguments.of("\u0000", false),
        Arguments.of(List.of(0), false),
        Arguments.of(Arrays.asList((Object) null), false),
        Arguments.of(object("a", 1), false),
        Arguments.of(object("a", 0), false));
  }

  @ParameterizedTest(name = "falsy({0}) = {1}")
  @MethodSource("falsyCases")
  @DisplayName(
      "SC-CARD-013 — valeurs « falsy » de PHP : null, false, 0, 0.0, \"\", \"0\", [] seulement")
  void falsyFollowsPhp(Object value, boolean expected) {
    assertThat(PhpValues.isFalsy(value)).isEqualTo(expected);
  }

  static Stream<Arguments> toArrayCases() {
    return Stream.of(
        Arguments.of(null, List.of()),
        Arguments.of(5, List.of(5)),
        Arguments.of("x", List.of("x")),
        Arguments.of("", List.of("")),
        Arguments.of(false, List.of(false)),
        Arguments.of(true, List.of(true)),
        Arguments.of(1.5, List.of(1.5)),
        Arguments.of(List.of(1, 2), List.of(1, 2)),
        Arguments.of(List.of(), List.of()),
        Arguments.of(List.of(List.of(1)), List.of(List.of(1))),
        Arguments.of(object("a", 1, "b", 2), List.of(1, 2)));
  }

  @ParameterizedTest(name = "(array) {0}")
  @MethodSource("toArrayCases")
  @DisplayName(
      "SC-CARD-010 — (array) de PHP : scalaire encapsulé, null vide, objet = ses valeurs (labelIds)")
  void toArrayFollowsPhp(Object value, List<Object> expected) {
    assertThat(PhpValues.toArray(value)).containsExactlyElementsOf(expected);
  }

  @ParameterizedTest(name = "labelIds {0} → ids {1}")
  @MethodSource("labelIdCases")
  @DisplayName("SC-CARD-010 — labelIds : (array) puis (int) de chaque élément")
  void labelIdsConversion(Object labelIds, List<Long> expectedIds) {
    List<Long> ids = PhpValues.toArray(labelIds).stream().map(PhpValues::toInt).toList();
    assertThat(ids).containsExactlyElementsOf(expectedIds);
  }

  static Stream<Arguments> labelIdCases() {
    return Stream.of(
        Arguments.of(List.of(1, 9), List.of(1L, 9L)),
        Arguments.of(List.of("1", "2x", "abc", true, 3.9), List.of(1L, 2L, 0L, 1L, 3L)),
        Arguments.of(7, List.of(7L)),
        Arguments.of("7", List.of(7L)),
        Arguments.of(null, List.of()),
        Arguments.of(object("x", 4, "y", "5"), List.of(4L, 5L)),
        Arguments.of(List.of(List.of(8), List.of()), List.of(1L, 0L)));
  }
}
