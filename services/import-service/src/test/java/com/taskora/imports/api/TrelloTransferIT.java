package com.taskora.imports.api;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.imports.support.FakeAttachment.Call;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.TransferTestBase;
import com.taskora.imports.support.TrelloSimulator;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-009, 010, 011, 013, 023 et 024 — une passe de transfert par la route. */
class TrelloTransferIT extends TransferTestBase {
  private static final String TOKEN_REFUSED =
      "{\"error\":\"Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau"
          + " jeton.\"}";
  private static final String MALFORMED =
      "{\"error\":\"Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.\"}";
  private static final Path SYMFONY =
      Path.of("src/test/resources/php-source/src/Service/TrelloFileTransfer.php");

  private static List<String> names(JsonNode entries) {
    List<String> out = new ArrayList<>();
    entries.forEach(e -> out.add(e.get("name").asString()));
    return out;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-009 cinq fichiers en boucle jusqu'à pending 0 : ordre des id, auteur, date, réponse exacte")
  void fiveFilesInALoop() {
    List<Long> ids = new ArrayList<>();
    String[] names = {"zeta.bin", "alpha.bin", "mu.bin", "beta.bin", "omega.bin"};
    for (int i = 0; i < names.length; i++) {
      ids.add(file(BOARD_ID, CARD, i + 1, names[i]));
    }
    trello(ok("contenu"));
    List<Long> claimSeconds = new ArrayList<>();
    List<Long> openTransactions = new ArrayList<>();
    ATTACHMENT.onCall(c -> {
      claimSeconds.add(
          ImportDatabase.count(
              "SELECT TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(3), MAX(claimed_until))"
                  + " FROM `import`.file_claim"));
      openTransactions.add(
          ImportDatabase.count(
              "SELECT COUNT(*) FROM information_schema.INNODB_TRX t"
                  + " JOIN information_schema.PROCESSLIST p ON p.ID = t.trx_mysql_thread_id"
                  + " WHERE p.USER = 'import'"));
      // Chaque copie prend 15 s : la passe n'en démarre plus après 40 s.
      CLOCK.advance(Duration.ofSeconds(15));
    });

    JsonNode first = pass();

    assertThat(first)
        .isEqualTo(
            tree(
                "{\"pending\":2,\"done\":3,\"failed\":0,\"total\":5,\"pendingBytes\":20,"
                    + "\"failures\":[],\"transferred\":["
                    + "{\"name\":\"zeta.bin\",\"cardId\":70010},"
                    + "{\"name\":\"alpha.bin\",\"cardId\":70010},"
                    + "{\"name\":\"mu.bin\",\"cardId\":70010}],"
                    + "\"errors\":[],\"retryAfter\":null}"));
    assertThat(first.propertyNames())
        .containsExactly(
            "pending",
            "done",
            "failed",
            "total",
            "pendingBytes",
            "failures",
            "transferred",
            "errors",
            "retryAfter");

    JsonNode second = pass();

    assertThat(second.get("pending").asInt()).isZero();
    assertThat(second.get("done").asInt()).isEqualTo(5);
    assertThat(names(second.get("transferred"))).containsExactly("beta.bin", "omega.bin");
    assertThat(ATTACHMENT.calls())
        .extracting(c -> c.header("idempotency-key"))
        .containsExactlyElementsOf(ids.stream().map(id -> "trello-file-" + id).toList());
    for (int i = 0; i < ids.size(); i++) {
      Call call = ATTACHMENT.calls().get(i);
      assertThat(call.fields())
          .containsEntry("boardId", "7001")
          .containsEntry("cardId", "70010")
          .containsEntry("trelloId", trelloId(i + 1))
          .containsEntry("name", names[i])
          .containsEntry("date", "2026-05-04 12:34:56")
          .containsEntry("cover", "false")
          .containsEntry("uploaderId", "7002");
      assertThat(call.fileSize()).isEqualTo(7);
      assertThat(row(ids.get(i)).get("status")).isEqualTo("done");
      assertThat(row(ids.get(i)).get("attachment_id")).isNotNull();
    }
    assertThat(attachments()).isEqualTo(5);
    assertThat(claims()).isZero();
    assertThat(claimSeconds).allSatisfy(s -> assertThat(s).isBetween(100L, 120L));
    assertThat(openTransactions).containsOnly(0L);
    assertThat(TrelloSimulator.SERVER.getAllServeEvents())
        .allSatisfy(e -> {
          assertThat(e.getRequest().getHeader("Authorization"))
              .isEqualTo("OAuth oauth_consumer_key=\"" + KEY + "\", oauth_token=\"" + TOKEN + "\"");
          assertThat(e.getRequest().getHeader("User-Agent")).isEqualTo("Taskora-Import/1.0");
        });
  }

  @Test
  @DisplayName("SC-IMPORT-010 messages exacts, les autres fichiers continuent")
  void failuresDoNotStopThePass() {
    long gone = file(1);
    long forbidden = file(2);
    long broken = file(3);
    long reset = file(4);
    long fine = file(5);
    trello(ok("contenu"));
    trello(1, status(404));
    trello(2, status(403));
    trello(3, status(503));
    trello(4, aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));

    JsonNode pass = pass();

    assertThat(pass.get("errors"))
        .isEqualTo(
            tree(
                "[{\"name\":\"f1.bin\",\"error\":\"Introuvable sur Trello (supprimé ?)\"},"
                    + "{\"name\":\"f2.bin\",\"error\":\"Refusé par Trello (HTTP 403)\"},"
                    + "{\"name\":\"f3.bin\",\"error\":\"Refusé par Trello (HTTP 503)\"},"
                    + "{\"name\":\"f4.bin\",\"error\":\"Téléchargement impossible (réseau)\"}]"));
    assertThat(names(pass.get("transferred"))).containsExactly("f5.bin");
    assertThat(retryAfter(pass)).isNull();
    assertRow(gone, "failed", "Introuvable sur Trello (supprimé ?)");
    assertRow(forbidden, "failed", "Refusé par Trello (HTTP 403)");
    assertRow(broken, "failed", "Refusé par Trello (HTTP 503)");
    assertRow(reset, "failed", "Téléchargement impossible (réseau)");
    assertRow(fine, "done", null);
    assertThat(pass.get("failures")).hasSize(4);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-011 401 de Trello : 422 immédiat, le copié reste, rien en échec")
  void tokenRefused() {
    long copied = file(1);
    long refused = file(2);
    long next = file(3);
    trello(ok("contenu"));
    trello(2, status(401));

    HttpResponse<String> r = transfer(BOARD_ID);

    assertThat(r.statusCode()).as(r.body()).isEqualTo(422);
    assertThat(tree(r.body())).isEqualTo(tree(TOKEN_REFUSED));
    assertRow(copied, "done", null);
    assertRow(refused, "pending", null);
    assertRow(next, "pending", null);
    assertThat(downloads()).isEqualTo(2);
    assertThat(attachments()).isEqualTo(1);
    assertThat(claims()).isZero();
  }

  @ParameterizedTest(name = "Retry-After {0} → {1}")
  @CsvSource(value = {"30,30", "600,60", "0,10", "NONE,10"})
  @DisplayName("SC-IMPORT-011 429 : fin de passe avec retryAfter borné, ligne en attente")
  void rateLimited(String header, int expected) {
    long first = file(1);
    long limited = file(2);
    long next = file(3);
    trello(ok("contenu"));
    var response = status(429);
    if (!"NONE".equals(header)) {
      response.withHeader("Retry-After", header);
    }
    trello(2, response);

    JsonNode pass = pass();

    assertThat(retryAfter(pass)).isEqualTo(expected);
    assertThat(pass.get("errors")).isEmpty();
    assertRow(first, "done", null);
    assertRow(limited, "pending", null);
    assertRow(next, "pending", null);
    assertThat(downloads()).isEqualTo(2);
    assertThat(claims()).isZero();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"key\":\"abc\",\"token\":\"abcdefghijklmnopqrstuvwxyz0123456789\"}",
        "{\"key\":\"5E171E570000CAFE5E171E570000F00D\",\"token\":\"abcdefghijklmnopqrstuvwxyz012345\"}",
        "{\"key\":\"5e171e570000cafe5e171e570000f00d\",\"token\":\"court\"}",
        "{\"key\":123,\"token\":456}",
        "[]"
      })
  @DisplayName("SC-IMPORT-008 clé ou jeton mal formé : 400 exact, aucun appel")
  void malformedCredentials(String body) {
    long id = file(1);

    HttpResponse<String> r = send(request("POST", base(BOARD_ID) + "/transfer", ALICE, body));

    assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
    assertThat(tree(r.body())).isEqualTo(tree(MALFORMED));
    assertRow(id, "pending", null);
    assertThat(downloads()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-008 espaces autour de la clé retirés ; corps illisible : JSON invalide")
  void credentialsTrimmed() {
    String path = base(BOARD_ID) + "/transfer";
    assertThat(
            send(request(
                    "POST",
                    path,
                    ALICE,
                    "{\"key\":\" " + KEY + "\\n\",\"token\":\"\\t" + TOKEN + " \"}"))
                .statusCode())
        .isEqualTo(200);
    HttpResponse<String> r = send(request("POST", path, ALICE, "{illisible"));
    assertThat(r.statusCode()).isEqualTo(400);
    assertThat(tree(r.body())).isEqualTo(tree("{\"error\":\"JSON invalide.\"}"));
  }

  @Test
  @DisplayName("SC-IMPORT-013 couverture, auteur absent, nom brut et date : transmis tels quels")
  void fieldsAsStored() {
    String raw = "dossier/..\\é \"n°2\".PNG";
    long id = file(BOARD_ID, CARD_2, 1, "a");
    ImportDatabase.rootExecute(
        List.of(
            "UPDATE taskora.trello_import_file SET name = '"
                + raw.replace("\\", "\\\\")
                + "', cover = 1, uploader_id = NULL, date = '2026-03-29 02:30:00' WHERE id = "
                + id));
    trello(ok("contenu"));

    JsonNode pass = pass();

    Call call = ATTACHMENT.calls().getFirst();
    assertThat(call.fields())
        .containsEntry("name", raw)
        .containsEntry("cardId", "70011")
        .containsEntry("cover", "true")
        .containsEntry("date", "2026-03-29 02:30:00")
        .doesNotContainKey("uploaderId");
    assertThat(names(pass.get("transferred"))).containsExactly(raw);
  }

  private static String symfony() {
    try {
      return Files.readString(SYMFONY);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-023 file au format de Symfony : motif et textes du PHP, mêmes lignes finales")
  void symfonyQueueTransferred() {
    String php = symfony();
    for (String literal :
        List.of(
            "'Plus de %d Mo'",
            "'Introuvable sur Trello (supprimé ?)'",
            "'Refusé par Trello (HTTP %d)'",
            "'Téléchargement impossible (réseau)'")) {
      assertThat(php).contains(literal);
    }
    var constant = Pattern.compile("FILE_URL = '#(.*)#';").matcher(php);
    assertThat(constant.find()).isTrue();
    Pattern fileUrlPattern = Pattern.compile(constant.group(1));
    String api =
        "https://api.trello.com/1/cards/"
            + "d".repeat(24)
            + "/attachments/"
            + trelloId(2)
            + "/download/Plan%20%C3%A9.pdf?x=1";
    assertThat(fileUrlPattern.matcher(api).matches()).isTrue();
    assertThat(fileUrlPattern.matcher(fileUrl(1)).matches()).isTrue();
    long plain = file(1);
    long encoded = file(BOARD_ID, CARD_2, 2, "Plan é.pdf", api);
    long big = file(3);
    set(big, "bytes = 104857601");
    long previousTimeout = file(4);
    set(previousTimeout, "error = 'délai 2'");
    long alreadyFailed = file(5);
    set(alreadyFailed, "status = 'failed', error = 'ancien'");
    List<Map<String, Object>> identity = queueIdentity();
    trello(ok("contenu"));

    JsonNode pass = pass();

    assertThat(pass.get("errors"))
        .isEqualTo(tree("[{\"name\":\"f3.bin\",\"error\":\"Plus de 100 Mo\"}]"));
    assertRow(plain, "done", null);
    assertRow(encoded, "done", null);
    assertRow(big, "failed", "Plus de 100 Mo");
    assertRow(previousTimeout, "done", null);
    assertRow(alreadyFailed, "failed", "ancien");
    assertThat(downloads()).isEqualTo(3);
    assertThat(queueIdentity())
        .as("seuls status, error et attachment_id changent")
        .isEqualTo(identity);
  }

  private static List<Map<String, Object>> queueIdentity() {
    return ImportDatabase.query(
        "SELECT id, trello_id, url, name, bytes, date, cover, board_id, card_id, uploader_id"
            + " FROM taskora.trello_import_file ORDER BY id");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-024 dix fichiers dont trois pris : Symfony voit les dix ; au retour rien n'est recopié")
  void symfonyTakesOverAndBack() {
    List<Long> ids = new ArrayList<>();
    for (int n = 1; n <= 10; n++) {
      ids.add(file(n));
    }
    for (int i = 0; i < 3; i++) {
      claim(ids.get(i), 120, "00000000-0000-0000-0000-00000000000" + i);
    }
    trello(ok("contenu"));
    // TrelloImportFileRepository::nextPending et ::stats : aucune notion de prise.
    String nextPending =
        "SELECT id FROM taskora.trello_import_file WHERE board_id = 7001 AND status = 'pending'"
            + " ORDER BY id";
    assertThat(ImportDatabase.query(nextPending)).hasSize(10);
    assertThat(state().get("pending").asInt()).isEqualTo(10);

    JsonNode pass = pass();

    assertThat(pass.get("done").asInt()).isEqualTo(7);
    assertThat(ImportDatabase.query(nextPending))
        .extracting(r -> ((Number) r.get("id")).longValue())
        .containsExactlyElementsOf(ids.subList(0, 3));

    // Retour arrière : Symfony copie les trois restants, sans regarder les prises.
    ImportDatabase.rootExecute(
        List.of(
            "UPDATE taskora.trello_import_file SET status = 'done', error = NULL"
                + " WHERE board_id = 7001 AND status = 'pending'"));
    TrelloSimulator.SERVER.resetRequests();
    int calls = ATTACHMENT.calls().size();

    JsonNode back = pass();

    assertThat(back.get("done").asInt()).isEqualTo(10);
    assertThat(back.get("transferred")).isEmpty();
    assertThat(downloads()).isZero();
    assertThat(ATTACHMENT.calls()).hasSize(calls);
  }
}
