package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.TransferTestBase;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-055, 027 et 062 (délai) avec les échéances courtes de {@link
 * TransferTestBase.ShortDeadlines} : téléchargement 3 s, fenêtre de départ 1 s, envoi 2 s.
 */
@Import(TransferTestBase.ShortDeadlines.class)
class TrelloTransferSlowIT extends TransferTestBase {
  private static final String NETWORK = "Téléchargement impossible (réseau)";

  private void slowFirstFile() {
    trello(ok("contenu"));
    trello(1, dribble(Duration.ofSeconds(8)));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-055 jamais à temps : délai 1, délai 2, échec au troisième ; la file se vide")
  void alwaysTooSlow() {
    long slow = file(1);
    long small = file(2);
    slowFirstFile();

    JsonNode first = pass();

    assertRow(slow, "pending", "délai 1");
    assertThat(first.get("errors")).isEmpty();
    assertThat(retryAfter(first)).isNull();
    assertRow(small, "pending", null);
    assertThat(claims()).isZero();

    pass();
    assertRow(slow, "pending", "délai 2");

    JsonNode third = pass();
    assertRow(slow, "failed", NETWORK);
    assertThat(third.get("errors"))
        .isEqualTo(tree("[{\"name\":\"f1.bin\",\"error\":\"" + NETWORK + "\"}]"));

    pass();
    assertRow(small, "done", null);
    assertThat(count("pending")).isZero();
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-055 fichier interrompu en fin de passe (commencé tard) : non compté")
  void lateStartNotCounted() {
    long quick = file(2);
    long slow = file(1);
    slowFirstFile();
    // La première copie dure 1,5 s : le second fichier commence après la fenêtre.
    ATTACHMENT.onCall(c -> CLOCK.advance(Duration.ofMillis(1_500)));

    pass();

    assertRow(quick, "done", null);
    assertRow(slow, "pending", null);
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-055 retry remet le compteur à zéro")
  void retryResetsTheCounter() {
    long slow = file(1);
    slowFirstFile();
    pass();
    pass();
    pass();
    assertRow(slow, "failed", NETWORK);

    retry();
    assertRow(slow, "pending", null);
    pass();

    assertRow(slow, "pending", "délai 1");
  }

  @Test
  @DisplayName("SC-IMPORT-062 attachment trop lent : ligne en attente, retryAfter 10")
  void attachmentTimeout() {
    long id = file(1);
    trello(ok("contenu"));
    ATTACHMENT.script(Reply.slow(Duration.ofSeconds(6)));
    long start = System.nanoTime();

    JsonNode pass = pass();

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    assertThat(retryAfter(pass)).isEqualTo(10);
    assertRow(id, "pending", null);
    assertThat(claims()).isZero();
  }
}
