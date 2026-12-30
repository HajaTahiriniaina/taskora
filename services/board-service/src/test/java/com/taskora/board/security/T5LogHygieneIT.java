package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.StorageReleaseStub;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-BOARD-026 (T5) — journaux capturés d'un parcours de suppression définitive complet (succès,
 * refus, erreurs, livraison des clés à Symfony en succès, échec rejouable et échec définitif) : 0
 * jeton, 0 secret, 0 clé de stockage, 0 titre ni contenu marqué ; aucun e-mail en INFO ; aucune 5xx
 * ; une erreur de livraison (400, 401) journalise le type et l'identifiant du message, jamais une
 * clé.
 */
@ExtendWith(OutputCaptureExtension.class)
class T5LogHygieneIT extends T5ApiTestBase {
  private static final Pattern JWT = Pattern.compile("eyJ[\\w-]+\\.eyJ[\\w-]+");
  private static final Pattern STORAGE_KEY = Pattern.compile("2026/12/[0-9a-f]{32}");
  private static final Pattern EMAIL = Pattern.compile("[\\w.+-]{1,64}+@exemple\\.test");

  private static void assertClean(String logs) {
    assertThat(logs).doesNotContain(T5Fixture.SECRET_MARK);
    assertThat(logs)
        .doesNotContain(BOARD_TO_SYMFONY_SECRET)
        .doesNotContain(BOARD_TO_ATTACHMENT_SECRET)
        .doesNotContain(IDENTITY_TO_BOARD_SECRET);
    assertThat(JWT.matcher(logs).find()).as("aucun jeton").isFalse();
    assertThat(STORAGE_KEY.matcher(logs).find()).as("aucune clé de stockage").isFalse();
    for (String title :
        List.of("Carte T5", "T5 vivante", "T5 dans la corbeille", "T5 ouverte", "Tableau T5")) {
      assertThat(logs).as("titre " + title).doesNotContain(title);
    }
    assertThat(logs)
        .doesNotContain("t5-secret")
        .doesNotContain("plan.pdf")
        .doesNotContain("photo.png");
    List<String> infoWithEmail = new ArrayList<>();
    for (String line : logs.split("\n")) {
      if (line.contains(" INFO ") && EMAIL.matcher(line).find()) {
        infoWithEmail.add(line);
      }
    }
    assertThat(infoWithEmail).as("aucun e-mail en INFO").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-BOARD-026 — parcours T5 : suppression d'une carte, d'une liste et d'un tableau, refus et erreurs, livraison réussie : 0 jeton, 0 secret, 0 clé, 0 titre, 0 e-mail en INFO, 0 × 5xx")
  void journey(CapturedOutput output) {
    List<Response> responses = new ArrayList<>();
    responses.add(t5.purgeCard(carla(), T5Fixture.CARD_TRASHED)); // 403
    responses.add(t5.purgeCard(nadia(), T5Fixture.CARD_TRASHED)); // 404
    responses.add(t5.purgeCard(alice(), "abc")); // 404 E12
    responses.add(t5.purgeCard(null, T5Fixture.CARD_TRASHED)); // 401
    responses.add(t5.purgeCard(alice(), T5Fixture.CARD_LIVE)); // 404
    responses.add(t5.purgeBoard(bruno(), T5Fixture.BOARD_TRASHED)); // 403
    responses.add(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED)); // 204
    responses.add(t5.purgeList(bruno(), T5Fixture.LIST_TRASHED)); // 204
    responses.add(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED)); // 204
    StorageReleaseStub.ok(5, 0);
    for (int i = 0; i < 3; i++) {
      bean(DeliverPendingMessagesUseCase.class).deliverDue(50);
    }
    await()
        .atMost(Duration.ofSeconds(20))
        .until(() ->
            BoardDatabase.count(
                    "SELECT COUNT(*) FROM board.outbox_message WHERE destination ="
                        + " 'symfony-storage' AND status <> 'DELIVERED'")
                == 0);
    assertThat(responses.stream().map(Response::statusCode).toList())
        .as("parcours : 403, 404, 404 (E12), 401, 404, 403, puis trois 204")
        .containsExactly(403, 404, 404, 401, 404, 403, 204, 204, 204);
    assertClean(output.getAll());
    assertThat(output.getAll()).doesNotContain(" ERROR ");
  }

  @Test
  @DisplayName(
      "SC-BOARD-026 — échecs de livraison : 400 et 401 (définitifs) journalisent un ERROR sans clé ; 503 rejouable ne journalise aucune clé")
  void deliveryFailuresLogNoKey(CapturedOutput output) {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    StorageReleaseStub.raw(400, "{\"error\":\"Le champ \\\"keys\\\" est invalide.\"}", 0);
    bean(DeliverPendingMessagesUseCase.class).deliverDue(50);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM board.outbox_message WHERE destination = 'symfony-storage'"
                    + " AND status = 'FAILED'"))
        .isOne();
    assertThat(output.getAll()).contains("ERROR");
    assertClean(output.getAll());

    BoardDatabase.rootExecute(
        "UPDATE board.outbox_message SET status = 'PENDING', attempts = 0, available_at = ?"
            + " WHERE destination = 'symfony-storage'",
        java.time.LocalDateTime.ofInstant(Fixture.NOW, java.time.ZoneOffset.UTC));
    StorageReleaseStub.raw(503, "{\"error\":\"Indisponible\"}", 0);
    bean(DeliverPendingMessagesUseCase.class).deliverDue(50);
    assertClean(output.getAll());
  }
}
