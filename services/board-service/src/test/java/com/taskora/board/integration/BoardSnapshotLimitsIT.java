package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.in.CopyBoardQuery;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * SC-MOB-034 — bornes vues par HTTP : 503 et {@code Retry-After} quand les places sont prises, 422
 * au-delà de la taille permise, autres lectures toujours servies. Limites réduites pour le test.
 */
@TestPropertySource(
    properties = {
      "board.copy.places=1",
      "board.copy.waiting=1",
      "board.copy.max-wait=100ms",
      "board.copy.max-size=1MB"
    })
class BoardSnapshotLimitsIT extends T2ApiTestBase {
  private static final String BOARD = "/api/boards/" + T2Fixture.BOARD;

  @Test
  @DisplayName(
      "SC-MOB-034 — places prises : 503 et Retry-After ; refus d'accès et lectures intacts")
  void busy() throws Exception {
    String etag = get(member(), BOARD + "/snapshot").getHeader("ETag");
    CountDownLatch taken = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CopyBoardQuery copies = bean(CopyBoardQuery.class);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<?> running =
          pool.submit(() ->
              copies.copy(
                  new UserId(Fixture.ALICE),
                  new BoardId(T2Fixture.BOARD),
                  copy -> {
                    taken.countDown();
                    try {
                      release.await();
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    }
                  }));
      assertThat(taken.await(10, TimeUnit.SECONDS)).isTrue();

      Response r = api(member()).header("If-None-Match", etag).get(BOARD + "/snapshot");
      assertError(r, 503, "Trop de copies en cours, réessayez.");
      assertThat(r.getHeader("Retry-After")).isEqualTo("5");
      assertThat(r.getHeader("ETag")).isNull();
      assertThat(r.getHeader("Cache-Control")).contains("no-store");

      assertStatus(get(nonMember(), BOARD + "/snapshot"), 404);
      assertStatus(get(member(), BOARD), 200);

      release.countDown();
      running.get(10, TimeUnit.SECONDS);
      assertStatus(get(member(), BOARD + "/snapshot"), 200);
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("SC-MOB-034 — au-delà de la taille permise : 422, sans Retry-After, puis 200 allégé")
  void tooLarge() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.comment SET content = REPEAT('é', 600000) WHERE id = 6001");

    Response r = get(member(), BOARD + "/snapshot");
    assertError(r, 422, "Ce tableau est trop volumineux pour être copié.");
    assertThat(r.getHeader("Retry-After")).isNull();
    assertThat(r.getHeader("ETag")).isNull();

    // Une carte archivée n'est pas copiée : elle ne compte pas.
    assertStatus(post(member(), "/api/cards/3001/archive", null), 200);
    assertStatus(get(member(), BOARD + "/snapshot"), 200);
  }
}
