package com.taskora.board.adapter.in.web;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-045 — longueur d'un nom de champ que board lit : 50 000 octets UTF-8 du nom décodé.
 * import-service applique la même limite ({@code ExportThirdReviewBoundsTest}) : toute évolution
 * ici doit y être reportée.
 */
class TrelloImportCommandReaderNameBoundsTest {
  private static final int MAX_KEY_BYTES = 50_000;

  private static ByteArrayInputStream command(String jsonKey) {
    String json =
        "{\"version\":1,\"ownerId\":1,"
            + "\"board\":{\"title\":\"t\",\"description\":null,\"background\":\"ocean\"},"
            + "\"memberIds\":[],\"labels\":[],\"lists\":[],\"cards\":[],\"comments\":[],"
            + "\"activities\":[{\"card\":0,\"userId\":null,\"type\":\"renamed\",\"data\":{\"from\":{\""
            + jsonKey
            + "\":0},\"to\":\"x\"},\"createdAt\":\"2025-01-01 08:00:00\",\"externalActor\":null}],"
            + "\"files\":[],\"cardSeq\":0}";
    return new ByteArrayInputStream(json.getBytes(UTF_8));
  }

  /** Nom écrit en JSON {@code written}, valant {@code decoded} une fois lu. */
  private static Arguments unit(String what, String written, String decoded) {
    return Arguments.of(what, written, decoded);
  }

  static Stream<Arguments> units() {
    return Stream.of(
        unit("a", "a", "a"),
        unit("é", "é", "é"),
        unit("€", "€", "€"),
        unit("émoji", "\uD83D\uDE00", "\uD83D\uDE00"),
        unit("€ échappé", "\\u20ac", "€"),
        unit("caractère de contrôle", "\\u0001", "\u0001"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("units")
  @DisplayName("SC-IMPORT-045 — nom de champ de 50 000 octets UTF-8 : commande lue")
  void atTheLimit(String what, String written, String decoded) {
    int size = decoded.getBytes(UTF_8).length;
    int n = MAX_KEY_BYTES / size;
    String pad = "a".repeat(MAX_KEY_BYTES % size);
    String key = decoded.repeat(n) + pad;
    assertThat(key.getBytes(UTF_8)).hasSize(MAX_KEY_BYTES);
    assertThat(
            TrelloImportCommandReader.read(command(written.repeat(n) + pad))
                .activities()
                .getFirst()
                .data())
        .containsEntry("from", Map.of(key, 0L));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("units")
  @DisplayName("SC-IMPORT-045 — nom de champ de 50 001 octets UTF-8 : JSON invalide")
  void overTheLimit(String what, String written, String decoded) {
    int size = decoded.getBytes(UTF_8).length;
    String key = written.repeat(MAX_KEY_BYTES / size) + "a".repeat(MAX_KEY_BYTES % size + 1);
    assertThatThrownBy(() -> TrelloImportCommandReader.read(command(key)))
        .isInstanceOf(ValidationException.class)
        .hasMessage(DomainMessages.INVALID_JSON);
  }
}
