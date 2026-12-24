package com.taskora.imports.api;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.TransferTestBase;
import com.taskora.imports.support.TrelloSimulator;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-063 (important) — une place de téléchargement, disque borné, le reste reste servi. */
class TrelloTransferDiskIT extends TransferTestBase {
  private static final String MARKER = "T2MARK-DISQUE";
  private static final int SIZE = 5 * 1024 * 1024;
  private static final List<Integer> BOARDS = List.of(7010, 7011, 7012, 7013);

  private static byte[] content() {
    byte[] content = new byte[SIZE];
    Arrays.fill(content, (byte) 'z');
    byte[] marker = MARKER.getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(marker, 0, content, 0, marker.length);
    return content;
  }

  @BeforeEach
  void fourBoards() {
    List<String> sql = new ArrayList<>();
    for (int board : BOARDS) {
      sql.add(
          "INSERT INTO taskora.board (id, title, background, created_at, owner_id) VALUES ("
              + board
              + ", 'D', 'ocean', '2026-12-01 10:00:00', 7001)");
      sql.add(
          "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id) VALUES"
              + " ('owner', 0, '2026-12-01 10:00:00', "
              + board
              + ", 7001)");
      sql.add(
          "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES ("
              + board
              + ", 'L', 1, "
              + board
              + ")");
      sql.add(
          "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
              + " number, board_id) VALUES ("
              + (board * 10)
              + ", 'c', 1, 0, 'none', '2026-12-01 10:00:00', "
              + board
              + ", 1, "
              + board
              + ")");
    }
    ImportDatabase.rootExecute(sql);
  }

  private int drain(int board) {
    long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
    int passes = 0;
    while (true) {
      HttpResponse<String> r = transfer(board);
      assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
      JsonNode pass = tree(r.body());
      passes++;
      if (pass.get("pending").asInt() == 0) {
        return passes;
      }
      assertThat(System.nanoTime()).as("le tableau %d n'avance pas", board).isLessThan(limit);
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-063 4 tableaux en même temps : au plus un fichier sur disque, tous avancent")
  void oneFileOnDisk() throws Exception {
    int n = 0;
    for (int board : BOARDS) {
      for (int i = 0; i < 3; i++) {
        file(board, board * 10, ++n, "d" + n + ".bin");
      }
    }
    trello(aResponse().withStatus(200).withBody(content()).withFixedDelay(100));
    List<Integer> seen = new CopyOnWriteArrayList<>();
    AtomicBoolean running = new AtomicBoolean(true);
    ATTACHMENT.onCall(c -> seen.add(temporaryFiles(MARKER, 1).size()));

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var sampler =
          CompletableFuture.runAsync(
              () -> {
                while (running.get()) {
                  seen.add(temporaryFiles(MARKER, 1).size());
                  LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
                }
              },
              executor);
      var passes =
          BOARDS.stream()
              .map(b -> CompletableFuture.supplyAsync(() -> drain(b), executor))
              .toList();
      try {
        passes.forEach(CompletableFuture::join);
      } finally {
        running.set(false);
      }
      sampler.join();
    }

    assertThat(seen).as("le dossier temporaire a été observé").contains(1);
    assertThat(seen).allSatisfy(count -> assertThat(count).isLessThanOrEqualTo(1));
    assertThat(ATTACHMENT.maxConcurrent()).isEqualTo(1);
    assertThat(ATTACHMENT.calls()).hasSize(12);
    assertThat(temporaryFiles(MARKER, 1)).isEmpty();
  }

  @Test
  @DisplayName("SC-IMPORT-063 pendant une copie : /check et l'import d'un export restent servis")
  void otherRoutesStillServed() throws Exception {
    file(1);
    trello(ok(MARKER));
    TrelloSimulator.SERVER.stubFor(
        com.github.tomakehurst.wiremock.client.WireMock.get(
                com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo("/1/members/me"))
            .atPriority(1)
            .willReturn(ok("{\"fullName\":\"A\",\"username\":\"a\"}")));
    CountDownLatch copying = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ATTACHMENT.onCall(c -> {
      copying.countDown();
      try {
        release.await(30, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });
    var pass = CompletableFuture.supplyAsync(() -> transfer(BOARD_ID));
    try {
      assertThat(copying.await(20, TimeUnit.SECONDS)).as("copie en cours").isTrue();

      assertThat(send(request("POST", "/api/import/trello/check", ALICE, CREDENTIALS)).statusCode())
          .isEqualTo(200);
      assertThat(importExport().statusCode()).isEqualTo(201);
    } finally {
      release.countDown();
    }
    assertThat(pass.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
  }

  private HttpResponse<String> importExport() {
    String boundary = "frontiere-disque";
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.writeBytes(
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"e.json\"\r\n"
                + "Content-Type: application/json\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    out.writeBytes(Exports.bytes(Exports.oneCard()));
    out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    return send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/import/trello"))
            .header("Authorization", "Bearer " + Jwt.symfony(ALICE))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
            .build());
  }
}
