package com.taskora.board.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-TRASH-024 — lecture de la liste d'attachment-service : entière et conforme, ou refusée. */
class StoredFilesListTest {
  /** Contrat commun, produit à l'identique par {@code StorageListRunnerTest} (attachment). */
  private static final Path CONTRACT =
      Path.of("../../docs/contracts/fixtures/stored-files/liste.txt");

  private static final String KEY = "2026/01/0f000000000000000000000000000001.png";

  private static List<String> parse(String text) throws IOException {
    InputStream in = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    return StoredFilesList.read(in);
  }

  @Test
  @DisplayName("SC-TRASH-024 — le contrat commun est lu : trois clés, dans l'ordre")
  void contract() throws IOException {
    List<String> lines = Files.readAllLines(CONTRACT);
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      assertThat(StoredFilesList.read(in)).hasSize(3).isEqualTo(lines.subList(0, 3));
    }
  }

  @Test
  @DisplayName("SC-TRASH-024 — contrat coupé à n'importe quel octet : refusé")
  void truncatedAnywhere() throws IOException {
    String whole = Files.readString(CONTRACT);
    // Le dernier octet est le saut de ligne : sans lui, la ligne de fin est encore entière.
    for (int length = 0; length < whole.length() - 1; length++) {
      String cut = whole.substring(0, length);
      assertThatThrownBy(() -> parse(cut))
          .as("%d octets", length)
          .isInstanceOf(StoredFilesList.InvalidListException.class);
    }
  }

  @Test
  @DisplayName("SC-TRASH-024 — liste vide mais terminée (« fin 0 ») : acceptée")
  void emptyList() throws IOException {
    assertThat(parse("fin 0\n")).isEmpty();
  }

  static Stream<Arguments> invalid() {
    return Stream.of(
        Arguments.of("aucune entrée", "", "liste-incomplete"),
        Arguments.of("sans ligne de fin", KEY + "\n", "liste-incomplete"),
        Arguments.of("compte trop grand", KEY + "\nfin 2\n", "compte-faux"),
        Arguments.of("compte trop petit", KEY + "\nfin 0\n", "compte-faux"),
        Arguments.of("compte énorme", KEY + "\nfin 99999999999999999999\n", "compte-faux"),
        Arguments.of("lignes après la fin", "fin 0\n" + KEY + "\n", "ligne-non-conforme"),
        Arguments.of("deux fins", "fin 0\nfin 0\n", "ligne-non-conforme"),
        Arguments.of("ligne vide", "\nfin 0\n", "ligne-non-conforme"),
        Arguments.of("journal mêlé", "INFO démarrage\n" + KEY + "\nfin 2\n", "ligne-non-conforme"),
        Arguments.of("autre préfixe", "autre/" + KEY + "\nfin 1\n", "ligne-non-conforme"),
        Arguments.of("compte négatif", "fin -1\n", "ligne-non-conforme"),
        Arguments.of("clé répétée", KEY + "\n" + KEY + "\nfin 2\n", "cle-repetee"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalid")
  @DisplayName("SC-TRASH-024 — liste invalide : refusée avec un code, sans citer la ligne")
  void refused(String label, String text, String code) {
    assertThatThrownBy(() -> parse(text))
        .as(label)
        .isInstanceOf(StoredFilesList.InvalidListException.class)
        .hasMessage(code);
  }
}
