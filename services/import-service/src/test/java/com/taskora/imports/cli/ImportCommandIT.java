package com.taskora.imports.cli;

import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.CommandJvm;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.Sentinels;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-016 et 051 — {@code --import.trello} dans une JVM fille. La base est au schéma à jour
 * (le contexte de la classe l'a migrée), board-service est simulé.
 */
class ImportCommandIT extends ImportWebTestBase {
  @TempDir Path tmp;

  private Map<String, String> env() {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    env.put("IMPORT_DB_URL", ImportDatabase.jdbcUrl("taskora"));
    env.put("BOARD_INTERNAL_URL", BOARD.url());
    return env;
  }

  private Path file(byte[] content) throws IOException {
    return Files.write(tmp.resolve("export.json"), content);
  }

  private CommandJvm.Result importCommand(Path file, String email) {
    return CommandJvm.run(env(), "--import.trello=" + file, "--import.owner=" + email);
  }

  private static void assertFailed(CommandJvm.Result r) {
    assertThat(r.servedHttp()).as("aucun serveur HTTP").isFalse();
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output()).isNotBlank().doesNotContain("Migrating schema");
    Sentinels.secrets().forEach(s -> assertThat(r.output()).doesNotContain(s));
  }

  private static Map<String, Object> export() {
    Map<String, Object> export = Exports.oneCard();
    export.put("name", "Import par commande");
    array(export, "members").add(obj("id", "m1", "fullName", "Bob Lemoine"));
    array(export, "actions").add(action("commentCard", obj("text", "bonjour")));
    return export;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-016 — même commande envoyée à board que par l'API, code 0, « Tableau #id « titre » importé. » et rapport")
  void sameAsTheApi() throws IOException {
    byte[] content = Exports.bytes(export());
    HttpResponse<String> api = importFile(content);
    assertThat(api.statusCode()).as(api.body()).isEqualTo(201);
    JsonNode expected = JSON.readTree(BOARD.requests().getFirst().text());
    BOARD.reset();

    CommandJvm.Result r = importCommand(file(content), ALICE);

    assertThat(r.servedHttp()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(JSON.readTree(BOARD.requests().getFirst().text())).isEqualTo(expected);
    assertThat(BOARD.requests().getFirst().header("Idempotency-Key")).isNotNull();
    assertThat(r.output()).contains("Tableau #77 « Import par commande » importé.");
    for (Map.Entry<String, JsonNode> entry : json(api).get("report").properties()) {
      assertThat(r.output()).as("rapport : %s", entry.getKey()).contains(entry.getKey());
    }
    assertThat(r.output())
        .containsPattern("\\bcards\\b\\D*1\\b")
        .containsPattern("\\bcardLinks\\b\\D*3\\b")
        .contains("Bob Lemoine")
        .doesNotContain(ALICE)
        .doesNotContain("Migrating schema");
    assertThat(Pattern.compile("Import par commande").matcher(r.output()).results().count())
        .as("le titre n'est que sur la ligne de résultat, pas dans les journaux")
        .isEqualTo(1);
    Sentinels.secrets().forEach(s -> assertThat(r.output()).doesNotContain(s));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-016 / SC-IMPORT-051 — e-mail inconnu : code 1, « Aucun compte pour <e-mail> »")
  void unknownOwner() throws IOException {
    CommandJvm.Result r =
        importCommand(file(Exports.bytes(export())), "inconnu@web-it.exemple.test");
    assertFailed(r);
    assertThat(r.output()).contains("Aucun compte pour inconnu@web-it.exemple.test");
    assertThat(BOARD.connections()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-051 — fichier absent : code 1, « Fichier illisible : <chemin> »")
  void missingFile() {
    Path absent = tmp.resolve("absent.json");
    CommandJvm.Result r = importCommand(absent, ALICE);
    assertFailed(r);
    assertThat(r.output()).contains("Fichier illisible : " + absent);
    assertThat(BOARD.connections()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-016 — ID8 : JSON invalide → code 1, « JSON invalide. »")
  void invalidJson() throws IOException {
    CommandJvm.Result r = importCommand(file("{".getBytes(StandardCharsets.UTF_8)), ALICE);
    assertFailed(r);
    assertThat(r.output()).contains("JSON invalide.");
    assertThat(BOARD.connections()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-016 — ID8 : fichier de plus de 20 Mio → code 1, board jamais appelé")
  void tooLarge() throws IOException {
    CommandJvm.Result r = importCommand(file(Exports.padded(export(), 20 * MIB + 1)), ALICE);
    assertFailed(r);
    assertThat(BOARD.connections()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-016 — board en échec : code 1, jamais « importé »")
  void boardFailure() throws IOException {
    BOARD.script(Reply.error(500));
    CommandJvm.Result r = importCommand(file(Exports.bytes(export())), ALICE);
    assertFailed(r);
    assertThat(r.output()).doesNotContain("importé.");
  }

  static Stream<List<String>> wrongCommandLines() {
    return Stream.of(
        List.of("--import.trello={file}"),
        List.of("--import.trello", "--import.owner=" + ALICE),
        List.of("--import.owner=" + ALICE),
        List.of("--import.Trello={file}", "--import.owner=" + ALICE),
        List.of("--import.verifi=check"),
        List.of("--import.verify=autre"),
        List.of(
            "--import.trello={file}",
            "--import.owner=" + ALICE,
            "--import.verify=baseline",
            "--import.verify.baseline-file={state}"));
  }

  @ParameterizedTest
  @MethodSource("wrongCommandLines")
  @DisplayName(
      "SC-IMPORT-051 — option inconnue, incomplète ou combinée : code 1, aucun serveur, rien envoyé")
  void strictCommandLine(List<String> args) throws IOException {
    Path file = file(Exports.bytes(export()));
    String[] resolved =
        args.stream()
            .map(a -> a.replace("{file}", file.toString()))
            .map(a -> a.replace("{state}", tmp.resolve("etat.json").toString()))
            .toArray(String[]::new);
    assertFailed(CommandJvm.run(env(), resolved));
    assertThat(BOARD.connections()).isZero();
    assertThat(tmp.resolve("etat.json")).doesNotExist();
  }
}
