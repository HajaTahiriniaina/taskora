package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import io.restassured.response.Response;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-044 — idempotence (I-ADR-10 point 5) ; ordre des contrôles du contrat. */
class TrelloImportIdempotencyIT extends ImportApiTestBase {
  private static final String CONFLICT = "Clé d'idempotence déjà utilisée pour une autre commande.";

  private static byte[] small() {
    return ImportCommands.bytes(ImportCommands.small());
  }

  private static byte[] other() {
    Map<String, Object> command = ImportCommands.small();
    command.put("memberIds", ImportCommands.arr(2, 3));
    return ImportCommands.bytes(command);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-044 — rejeu : 200, même {boardId, cardLinks}, un seul tableau, rien d'écrit")
  void replay() {
    String key = key();
    Response first = apply(key, small());
    assertStatus(first, 201);
    assertThat(json(first).get("cardLinks").asInt()).isEqualTo(1);
    Map<String, Object> after = everything();
    Response second = apply(key, small());
    assertStatus(second, 200);
    assertThat(json(second)).isEqualTo(json(first));
    assertThat(everything()).isEqualTo(after);
    assertThat(boardsNamed("Petit import")).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-044 — reçu : clé, sha-256 des octets reçus, résultat, created_at en UTC")
  void receipt() throws NoSuchAlgorithmException {
    String key = key();
    int board = created(apply(key, small()));
    Map<String, Object> row =
        query("SELECT * FROM board.import_receipt WHERE idempotency_key = ?", key).getFirst();
    assertThat(row.get("command_sha256"))
        .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(small())));
    assertThat(((Number) row.get("board_id")).intValue()).isEqualTo(board);
    assertThat(((Number) row.get("card_links")).intValue()).isEqualTo(1);
    assertThat(row.get("created_at"))
        .isEqualTo(LocalDateTime.ofInstant(Fixture.NOW, ZoneOffset.UTC));
  }

  @Test
  @DisplayName("SC-IMPORT-044 — même clé, autre commande : 409, rien d'écrit")
  void conflict() {
    String key = key();
    created(apply(key, small()));
    Map<String, Object> after = everything();
    assertError(apply(key, other()), 409, CONFLICT);
    assertThat(everything()).isEqualTo(after);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-044 — deux clés, même commande : deux tableaux (pas d'idempotence par contenu)")
  void twoKeysTwoBoards() {
    int a = created(apply(key(), small()));
    int b = created(apply(key(), small()));
    assertThat(b).isNotEqualTo(a);
    assertThat(boardsNamed("Petit import")).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-044 — reçu lu avant les droits : le rejeu reste 200 après le retrait du voisinage ; une autre commande reste 409")
  void receiptBeforeRights() {
    String key = key();
    Response first = apply(key, small());
    assertStatus(first, 201);
    BoardDatabase.rootExecute(List.of("DELETE FROM taskora.board_member WHERE user_id = 2"));
    Response replay = apply(key, small());
    assertStatus(replay, 200);
    assertThat(json(replay)).isEqualTo(json(first));
    assertError(apply(key, other()), 409, CONFLICT);
  }

  @Test
  @DisplayName("SC-IMPORT-044 — forme avant le reçu : même clé et corps invalide → 400, pas 409")
  void formBeforeReceipt() {
    String key = key();
    created(apply(key, small()));
    assertError(apply(key, "{".getBytes(StandardCharsets.UTF_8)), 400, "JSON invalide.");
  }

  @Test
  @DisplayName("SC-IMPORT-044 — une commande refusée pour les droits ne consomme pas la clé")
  void refusalLeavesKeyFree() {
    String key = key();
    Map<String, Object> forged = ImportCommands.small();
    forged.put("ownerId", 9_999);
    assertStatus(apply(key, ImportCommands.bytes(forged)), 400);
    assertThat(receipts()).isZero();
    created(apply(key, small()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "pas-un-uuid", "1-1-1-1-1", "0123456789012345678901234567890123456"})
  @DisplayName(
      "SC-IMPORT-044 — Idempotency-Key vide ou non UUID : 400 avant la lecture de la forme, rien d'écrit")
  void invalidKey(String key) {
    Map<String, Object> before = everything();
    assertKeyRefused(apply(key, "{".getBytes(StandardCharsets.UTF_8)));
    assertNothingWritten(before);
  }

  @Test
  @DisplayName("SC-IMPORT-044 — Idempotency-Key absent : 400, rien d'écrit")
  void missingKey() {
    Map<String, Object> before = everything();
    assertKeyRefused(apply(null, small()));
    assertNothingWritten(before);
  }

  private static void assertKeyRefused(Response r) {
    assertStatus(r, 400);
    assertThat(json(r).get("error").asString())
        .contains("Idempotency-Key")
        .isNotEqualTo("JSON invalide.");
  }

  @Tag("concurrency")
  @RepeatedTest(20)
  @DisplayName(
      "SC-IMPORT-044 — deux envois simultanés de la même requête : un 201, un 200, même corps, un seul tableau")
  void simultaneousReplay() throws Exception {
    String key = key();
    byte[] body = small();
    CompletableFuture<HttpResponse<String>> a = applyAsync(key, body);
    CompletableFuture<HttpResponse<String>> b = applyAsync(key, body);
    HttpResponse<String> first = a.get(60, TimeUnit.SECONDS);
    HttpResponse<String> second = b.get(60, TimeUnit.SECONDS);
    assertThat(List.of(first.statusCode(), second.statusCode()))
        .containsExactlyInAnyOrder(201, 200);
    assertThat(json(first.body())).isEqualTo(json(second.body()));
    assertThat(boardsNamed("Petit import")).isEqualTo(1);
    assertThat(receipts()).isEqualTo(1);
  }
}
