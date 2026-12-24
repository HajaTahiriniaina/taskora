package com.taskora.board.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.TrelloImportCommand;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-045 — board borne à 200 000 les valeurs imbriquées (clés et éléments) des données
 * d'historique, pendant la lecture (seconde contre-revue B3). Preuve de l'absence d'allocation : le
 * flux n'est pas lu jusqu'au bout.
 */
class TrelloImportCommandReaderBoundsTest {
  private static final int MAX = 200_000;
  private static final int MIB = 1024 * 1024;

  private static String array(int n, String element) {
    return "[" + String.join(",", Collections.nCopies(n, element)) + "]";
  }

  private static String keys(int n) {
    return IntStream.range(0, n)
        .mapToObj(i -> "\"k" + i + "\":0")
        .collect(Collectors.joining(",", "{", "}"));
  }

  private static String activity(String from) {
    return "{\"card\":0,\"userId\":null,\"type\":\"renamed\",\"data\":{\"from\":"
        + from
        + ",\"to\":\"x\"},\"createdAt\":\"2025-01-01 08:00:00\",\"externalActor\":null}";
  }

  private static ByteArrayInputStream command(List<String> activities) {
    String json =
        "{\"version\":1,\"ownerId\":1,"
            + "\"board\":{\"title\":\"t\",\"description\":null,\"background\":\"ocean\"},"
            + "\"memberIds\":[],\"labels\":[],\"lists\":[],\"cards\":[],\"comments\":[],"
            + "\"activities\":["
            + String.join(",", activities)
            + "],\"files\":[],\"cardSeq\":0}";
    return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
  }

  static Stream<Arguments> underTheBound() {
    return Stream.of(
        Arguments.of("199 990 entiers", array(MAX - 10, "0")),
        Arguments.of("99 990 objets {\"a\":0}", array(MAX / 2 - 10, "{\"a\":0}")),
        Arguments.of("66 660 tableaux [[0]]", array(MAX / 3 - 6, "[[0]]")),
        Arguments.of("un objet de 199 990 clés", keys(MAX - 10)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("underTheBound")
  @DisplayName("SC-IMPORT-045 — valeurs d'historique juste sous la borne : commande lue")
  void acceptedJustUnder(String what, String from) {
    TrelloImportCommand command = TrelloImportCommandReader.read(command(List.of(activity(from))));
    assertThat(command.activities()).hasSize(1);
  }

  private static void assertStoppedEarly(ByteArrayInputStream body, int readAtMost) {
    int total = body.available();
    assertThatThrownBy(() -> TrelloImportCommandReader.read(body))
        .isInstanceOf(ValidationException.class)
        .hasMessageStartingWith("Le champ \"activities[");
    assertThat(total - body.available()).as("octets lus sur %d", total).isLessThan(readAtMost);
  }

  static Stream<Arguments> overTheBound() {
    // Le flux compte au moins le triple du seuil de chaque forme : l'arrêt avant la fin est prouvé.
    // « clés d'un objet » : 2,5 Mio et non 2, car les 199 990 clés acceptées plus haut imposent à
    // elles seules de lire 2 288 770 octets avant la borne.
    return Stream.of(
        Arguments.of("entiers", array(2_400_000, "0"), 2 * MIB),
        Arguments.of("objets {\"a\":0}", array(600_000, "{\"a\":0}"), 2 * MIB),
        Arguments.of("tableaux [[0]]", array(800_000, "[[0]]"), 2 * MIB),
        Arguments.of("clés d'un objet", keys(600_000), 5 * MIB / 2));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("overTheBound")
  @DisplayName(
      "SC-IMPORT-045 — une activité au-delà de la borne : refus pendant la lecture, flux non lu jusqu'au bout")
  void stoppedInsideOneActivity(String what, String from, int readAtMost) {
    assertStoppedEarly(command(List.of(activity(from))), readAtMost);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-045 — la borne additionne toutes les activités : lecture arrêtée en cours de tableau")
  void stoppedAcrossActivities() {
    // 100 activités de 10 000 valeurs : la borne tombe à la 20e, vers 400 Kio sur 2 Mio.
    assertStoppedEarly(
        command(Collections.nCopies(100, activity(array(10_000, "0")))), 1024 * 1024);
  }
}
