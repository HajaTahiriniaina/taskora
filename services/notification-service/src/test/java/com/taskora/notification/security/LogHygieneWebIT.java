package com.taskora.notification.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationWebTestBase;
import com.taskora.notification.support.Sentinels;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-NOTIF-017 (volet T1) — après le parcours complet des 5 routes (succès, refus, jetons
 * invalides), le jeton, le texte du message, l'adresse e-mail et le titre du tableau n'apparaissent
 * dans aucun journal {@code INFO} (R-N9). Le T0 reste couvert par {@code LogHygieneIT}.
 */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneWebIT extends NotificationWebTestBase {

  @Test
  @DisplayName(
      "SC-NOTIF-017 parcours des 5 routes : ni jeton, ni texte de message, ni e-mail, ni titre de"
          + " tableau dans les journaux, ni valeur sentinelle")
  void noPersonalDataInLogs(CapturedOutput output) {
    String title = "Titre-" + Sentinels.hex(8);
    NotifData.world();
    NotifData.exec(
        "UPDATE taskora.board SET title = "
            + NotifData.lit(title)
            + " WHERE id = "
            + NotifData.BOARD);
    NotifData.notification(
        NotifData.BASE + 1,
        "card_comment",
        Sentinels.MESSAGE,
        false,
        "2026-12-01 10:00:00",
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.CARD);
    NotifData.notification(
        NotifData.BASE + 2,
        "card_comment",
        Sentinels.MESSAGE + "-2",
        false,
        "2026-12-01 10:00:01",
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.CARD);
    String token = NotifData.token(NotifData.BOB);
    String forged = Jwt.tampered(NotifData.email(NotifData.BOB));
    String expired = Jwt.expired(NotifData.email(NotifData.BOB));

    assertThat(get(NotifData.BOB, "/api/notifications").statusCode()).isEqualTo(200);
    assertThat(get(NotifData.BOB, "/api/notifications/unread-count").statusCode()).isEqualTo(200);
    assertThat(
            post(NotifData.BOB, "/api/notifications/" + (NotifData.BASE + 1) + "/read")
                .statusCode())
        .isEqualTo(200);
    assertThat(post(NotifData.BOB, "/api/notifications/read-all").statusCode()).isEqualTo(200);
    assertThat(delete(NotifData.BOB, "/api/notifications/" + (NotifData.BASE + 2)).statusCode())
        .isEqualTo(204);
    assertThat(delete(NotifData.BOB, "/api/notifications/" + (NotifData.BASE + 2)).statusCode())
        .isEqualTo(404);
    assertThat(post(NotifData.BOB, "/api/notifications/abc/read").statusCode()).isEqualTo(404);
    for (String bad : List.of(forged, expired, "pas.un.jeton")) {
      assertThat(
              http()
                  .header("Authorization", "Bearer " + bad)
                  .get("/api/notifications")
                  .statusCode())
          .isEqualTo(401);
    }
    assertThat(http().put("/api/notifications").statusCode()).isEqualTo(405);

    String all = output.getAll();
    List<String> forbidden =
        List.of(
            token,
            forged,
            expired,
            Sentinels.MESSAGE,
            NotifData.email(NotifData.BOB),
            NotifData.email(NotifData.ALICE),
            title);
    for (String value : forbidden) {
      assertThat(all).doesNotContain(value);
    }
    for (String secret : Sentinels.secrets()) {
      assertThat(all).doesNotContain(secret);
    }
    // l'en-tête brut, pas seulement le jeton
    assertThat(all).doesNotContain("Bearer " + token.substring(0, 20));
  }
}
