package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushConfiguredTestBase;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** EN7 (SC-NOTIF-024) — inscriptions simultanées du même endpoint (N-ADR-2 point 2). */
class PushSubscribeConcurrencyIT extends PushConfiguredTestBase {
  private static final int PARALLEL = 8;
  private static final int[] ACCOUNTS = {NotifData.BOB, NotifData.ALICE, NotifData.CARLA};

  private List<Response> simultaneously(String endpoint)
      throws InterruptedException, ExecutionException {
    String body = subscription(endpoint);
    CountDownLatch ready = new CountDownLatch(PARALLEL);
    CountDownLatch go = new CountDownLatch(1);
    try (ExecutorService pool = Executors.newFixedThreadPool(PARALLEL)) {
      List<Future<Response>> futures = new ArrayList<>();
      for (int i = 0; i < PARALLEL; i++) {
        int account = ACCOUNTS[i % ACCOUNTS.length];
        futures.add(
            pool.submit(() -> {
              ready.countDown();
              go.await();
              return subscribe(account, body);
            }));
      }
      ready.await();
      go.countDown();
      List<Response> responses = new ArrayList<>();
      for (Future<Response> f : futures) {
        responses.add(f.get());
      }
      return responses;
    }
  }

  private static void assertOneRowOneId(List<Response> responses, String endpoint) {
    assertThat(responses).extracting(Response::statusCode).containsOnly(201).hasSize(PARALLEL);
    List<Integer> ids = responses.stream().map(PushSubscribeConcurrencyIT::idOf).toList();
    List<Map<String, Object>> rows = rows();
    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst().get("endpoint")).isEqualTo(endpoint);
    assertThat(ids).containsOnly((Integer) rows.getFirst().get("id"));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-024 (EN7) 8 inscriptions simultanées du même endpoint neuf, comptes mêlés : 8 fois"
          + " 201, une ligne, même id")
  void newEndpoint() throws InterruptedException, ExecutionException {
    String endpoint = fcm("concurrent-neuf");
    assertOneRowOneId(simultaneously(endpoint), endpoint);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-024 (EN7) 8 inscriptions simultanées du même endpoint existant, comptes mêlés : 8"
          + " fois 201, une ligne, id d'origine")
  void existingEndpoint() throws InterruptedException, ExecutionException {
    String endpoint = fcm("concurrent-existant");
    device(751, ALICE, endpoint, "2026-07-01 09:08:07");
    List<Response> responses = simultaneously(endpoint);
    assertOneRowOneId(responses, endpoint);
    assertThat(rows().getFirst().get("id")).isEqualTo(751);
    assertThat(rows().getFirst().get("created_at")).isEqualTo("2026-07-01 09:08:07");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-024 (EN7) l'adaptateur écrit push_subscription et aucune source de src/main ne"
          + " contient ON DUPLICATE KEY (hors commentaires)")
  void noOnDuplicateKey() throws IOException {
    Path main = Path.of("src", "main");
    String adapter =
        code(
            main.resolve(
                "java/com/taskora/notification/adapter/out/persistence/JdbcPushSubscriptions.java"));
    assertThat(adapter).contains("push_subscription").contains("endpoint_hash");
    try (Stream<Path> files = Files.walk(main)) {
      for (Path file : files.filter(Files::isRegularFile).toList()) {
        assertThat(code(file).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "))
            .as(file.toString())
            .doesNotContain("ON DUPLICATE KEY");
      }
    }
  }

  private static String code(Path file) throws IOException {
    String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "");
  }
}
