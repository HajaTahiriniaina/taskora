package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.SqlInstrumentation;
import com.taskora.notification.support.T3TestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** N-ADR-2 point 2 — reçu en premier, nombre de requêtes indépendant du nombre de destinataires. */
class InternalNotificationQueryCountIT extends T3TestBase {
  @MockitoBean PushWakeUpPort wakeUp;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private List<String> statementsFor(List<Object> recipients) {
    String body = json(requested(recipients.toArray()));
    SqlInstrumentation.reset();
    assertCreated(create(body), recipients.size());
    return SqlInstrumentation.statements().stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
  }

  @Test
  @DisplayName("SC-NOTIF-027 le reçu est la première requête ; aucun N+1 sur les destinataires")
  void constantQueryCount() {
    List<Object> many = new ArrayList<>();
    for (int id = 9700; id < 9740; id++) {
      NotifData.user(id, "U" + id);
      many.add(id);
    }

    List<String> one = statementsFor(List.of(BOB));
    List<String> forty = statementsFor(many);

    assertThat(one.getFirst()).contains("insert").contains("internal_event_receipt");
    assertThat(forty).as("40 destinataires : %s", forty).hasSameSizeAs(one);
  }
}
