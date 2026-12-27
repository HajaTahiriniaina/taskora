package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.application.service.AbandonLimits;
import com.taskora.imports.support.AbandonTestBase;
import com.taskora.imports.support.FakeBoard.Reply;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/** SC-IMPORT-064 — board muet : la requête ne dépasse pas son échéance (réduite à 3 s). */
@Import(TrelloAbandonDeadlineIT.Short.class)
class TrelloAbandonDeadlineIT extends AbandonTestBase {

  @TestConfiguration(proxyBeanMethods = false)
  static class Short {
    @Bean
    @Primary
    AbandonLimits testAbandonLimits() {
      return new AbandonLimits(Duration.ofSeconds(3));
    }
  }

  @Test
  @DisplayName("SC-IMPORT-064 board muet : réponse à l'échéance, fichier gardé, prise rendue")
  void silentBoard() {
    long id = file(1);
    CountDownLatch release = new CountDownLatch(1);
    BOARD.script(Reply.heldNoContent(release), Reply.heldNoContent(release));
    try {
      long start = System.nanoTime();

      HttpResponse<String> r = abandon(BOARD_ID);

      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
      // §3.6 point 6 : « board en échec → 500 » et « limite de temps → état restant » se
      // recouvrent.
      assertThat(r.statusCode()).as(r.body()).isIn(200, 500);
      assertRow(id, "pending", null);
      assertThat(claims()).isZero();
    } finally {
      release.countDown();
    }
  }
}
