package com.taskora.imports.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import com.taskora.imports.application.port.out.BoardImportException;
import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.ImportValidationException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SC-IMPORT-016 et 051 : {@code --import.trello}, cas d'utilisation simulé. */
class ImportCommandRunnerTest {
  private static final String EMAIL = "alice@cli.exemple.test";
  private static final int MAX = 20 * 1024 * 1024;

  private final ImportTrelloExportUseCase useCase = mock();
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private String title = "Titre";

  @TempDir Path tmp;

  private int run(Path file, String email) {
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    return new ImportCommandRunner(
            useCase,
            e -> EMAIL.equals(e) ? OptionalLong.of(7) : OptionalLong.empty(),
            () -> title,
            out)
        .run(file.toString(), email);
  }

  private String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  private Path export() throws IOException {
    return Files.writeString(tmp.resolve("export.json"), "{}");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-016 succès : code 0, rapport dans l'ordre, caractères de contrôle retirés")
  void imported() throws IOException {
    title = "Titre\u001b[2J\nfaux";
    ImportReport report =
        new ImportReport(
            1,
            2,
            3,
            4,
            5,
            6,
            7,
            8,
            9L,
            10,
            11,
            12,
            13,
            14,
            15,
            16,
            List.of("Bob\rLemoine", "Zoé"),
            List.of(),
            17);
    when(useCase.importExport(anyLong(), any()))
        .thenReturn(new ImportTrelloExportUseCase.Outcome(77, report));

    assertThat(run(export(), EMAIL)).isZero();

    verify(useCase).importExport(org.mockito.ArgumentMatchers.eq(7L), any());
    assertThat(output().lines())
        .containsExactly(
            "Tableau #77 « Titre [2J faux » importé.",
            "lists : 1",
            "cards : 2",
            "labels : 3",
            "comments : 4",
            "history : 5",
            "commentsInTrello : 6",
            "attachments : 7",
            "files : 8",
            "filesBytes : 9",
            "filesMalicious : 10",
            "cardLinks : 11",
            "assignments : 12",
            "archivedLists : 13",
            "skippedArchivedLists : 14",
            "archivedCards : 15",
            "skippedArchivedCards : 16",
            "membersMatched : Bob Lemoine, Zoé",
            "membersUnmatched : ",
            "nextCardNumber : 17");
  }

  @Test
  @DisplayName("SC-IMPORT-016 e-mail inconnu : code 1, rien n'est importé")
  void unknownOwner() throws IOException {
    assertThat(run(export(), "inconnu@cli.exemple.test")).isEqualTo(1);

    assertThat(output().strip()).isEqualTo("Aucun compte pour inconnu@cli.exemple.test");
    verifyNoInteractions(useCase);
  }

  @Test
  @DisplayName("SC-IMPORT-051 fichier absent ou chemin invalide : code 1, « Fichier illisible »")
  void unreadable() {
    assertThat(run(tmp.resolve("absent.json"), EMAIL)).isEqualTo(1);
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    assertThat(
            new ImportCommandRunner(useCase, e -> OptionalLong.of(7), () -> title, out)
                .run("a\u0000b", EMAIL))
        .isEqualTo(1);

    assertThat(output().lines())
        .containsExactly(
            "Fichier illisible : " + tmp.resolve("absent.json"), "Fichier illisible : a\u0000b");
    verifyNoInteractions(useCase);
  }

  @Test
  @DisplayName("SC-IMPORT-016 borne : un octet au-delà de 20 Mio est refusé avant tout décodage")
  void tooBig() throws IOException {
    Path file = Files.write(tmp.resolve("gros.json"), new byte[MAX + 1]);

    assertThat(run(file, EMAIL)).isEqualTo(1);

    assertThat(output().strip()).isEqualTo("Fichier trop volumineux (20 Mo max).");
    verifyNoInteractions(useCase);
  }

  @Test
  @DisplayName("SC-IMPORT-016 export refusé : code 1 et message exact du domaine")
  void invalidExport() throws IOException {
    when(useCase.importExport(anyLong(), any())).thenThrow(ImportValidationException.notAnExport());

    assertThat(run(export(), EMAIL)).isEqualTo(1);

    assertThat(output().strip()).isEqualTo(ImportValidationException.NOT_AN_EXPORT);
  }

  @Test
  @DisplayName("SC-IMPORT-044 board a peut-être écrit : code 1, vérifier avant de relancer")
  void maybeApplied() throws IOException {
    when(useCase.importExport(anyLong(), any())).thenThrow(new BoardImportException(0));

    assertThat(run(export(), EMAIL)).isEqualTo(1);

    assertThat(output())
        .contains("le tableau a peut-être été créé", "avant de relancer")
        .doesNotContain("importé.");
  }

  @Test
  @DisplayName("SC-IMPORT-016 board a refusé : l'échec remonte, sans annoncer d'écriture possible")
  void notApplied() throws IOException {
    BoardImportException refused = new BoardImportException(500);
    when(useCase.importExport(anyLong(), any())).thenThrow(refused);
    Path file = export();

    assertThatThrownBy(() -> run(file, EMAIL)).isSameAs(refused);

    assertThat(output()).isEmpty();
  }
}
