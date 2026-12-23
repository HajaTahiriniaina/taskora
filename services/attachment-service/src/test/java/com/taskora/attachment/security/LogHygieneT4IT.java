package com.taskora.attachment.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Http;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-028 (volet T4) — journaux des trois endpoints internes, application en DEBUG. */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneT4IT extends T4WebTestBase {
  private static final String NAME = "Nom-Sentinelle-T4-" + Sentinels.hex(6);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(s3Driver(false));
    o.put("logging.level.com.taskora", () -> "DEBUG");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 tous les chemins de inspect, release et thumbnail : aucune clé, nom, secret, corps ni pile dans les journaux")
  void nothingSensitiveInLogs(CapturedOutput output) {
    int offset = output.getAll().length();
    String key = T1Data.key(NAME + ".pdf");
    storage().store().put(key, "abc".getBytes(StandardCharsets.US_ASCII));
    String outside = "legacy/" + NAME + ".png";
    String badSecret = "mauvais-" + Sentinels.hex(16);
    String body = "{\"keys\":[\"" + key + "\"]}";

    assertThat(inspect(List.of(key, outside)).status()).isEqualTo(200);
    assertThat(
            T4Http.send(
                    port,
                    "POST",
                    INSPECT,
                    body.getBytes(StandardCharsets.UTF_8),
                    "X-Internal-Secret",
                    badSecret)
                .status())
        .isEqualTo(401);
    assertThat(internal(INSPECT, "{\"keys\":[\"" + NAME + "\",\"" + NAME + "\"]}").status())
        .isEqualTo(400);
    assertThat(internal(INSPECT, "{\"keys\":\"" + NAME).status()).isEqualTo(400);
    T4Storage.failing("info");
    assertThat(inspect(List.of(key)).status()).isEqualTo(500);

    T4Storage.failing("delete", "deleteMany");
    String eventId = newEventId();
    assertThat(release(eventId, List.of(key, outside)).status()).isEqualTo(500);
    T4Storage.failing();
    assertThat(release(eventId, List.of(key, outside)).status()).isEqualTo(200);
    assertThat(release(eventId, List.of(key)).status()).isEqualTo(200);
    assertThat(internal(RELEASE, "{\"" + NAME + "\":1}").status()).isEqualTo(400);

    T4Data.Pic pic =
        T4Data.pic(storage().store(), NAME + ".png", "image/png", T2Images.png(900, 900), null);
    T4Storage.failing("put");
    assertThat(ensure(pic.id()).status()).isEqualTo(200);
    T4Storage.failing("read", "openStream", "download");
    assertThat(ensure(pic.id()).status()).isEqualTo(200);
    T4Storage.failing();
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER taskora.att_t4_log_fail BEFORE UPDATE ON taskora.attachment FOR EACH ROW"
                + " SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'echec-sentinelle-journal-t4'"));
    try {
      assertThat(ensure(pic.id()).status()).isEqualTo(500);
    } finally {
      AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t4_log_fail"));
    }
    assertThat(ensure(pic.id()).status()).isEqualTo(200);
    String thumb = T4Data.thumbKey(pic.id());
    assertThat(ensure(999999).status()).isEqualTo(404);

    String logs = output.getAll().substring(offset);
    assertThat(logs)
        .doesNotContain(NAME)
        .doesNotContain(key.substring(8, 40))
        .doesNotContain(pic.key())
        .doesNotContain(thumb)
        .doesNotContain("thumb.webp")
        .doesNotContain(badSecret)
        .doesNotContain("echec-sentinelle-journal-t4")
        .doesNotContain("\n\tat ")
        .doesNotContain("Caused by:");
    for (String secret : Sentinels.secrets()) {
      assertThat(logs).as("sentinelle").doesNotContain(secret);
    }
  }
}
