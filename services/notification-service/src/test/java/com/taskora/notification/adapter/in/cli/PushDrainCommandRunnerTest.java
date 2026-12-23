package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.notification.application.port.in.AdministerPushQueueUseCase;
import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-NOTIF-035 (N-ADR-13 point 9) — {@link PushDrainCommandRunner} dans la JVM de test, ports
 * entrants simulés : analyse de la ligne de commande, codes 0, 1 et 2, sortie de nombres seulement.
 * {@code PushDrainCommandIT} couvre la commande réelle en JVM fille, dont l'attente de 30 s de
 * {@code abandon}.
 */
class PushDrainCommandRunnerTest {
  private static final String MODE = "--notification.push-drain=";
  private static final String TIMEOUT = "--notification.push-drain.timeout=";
  private static final String SECRET = "https://push.exemple.test/jeton-secret";

  private final DeliverPendingPushUseCase relay = mock();
  private final AdministerPushQueueUseCase queue = mock();
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

  private int run(boolean abandon, Duration timeout) {
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    return new PushDrainCommandRunner(relay, queue, out)
        .run(new PushDrainCommandRunner.Request(abandon, timeout));
  }

  private String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  @DisplayName("SC-NOTIF-035 option détectée seulement avec « --notification.push-drain= »")
  void requested() {
    assertThat(PushDrainCommandRunner.requested("--a", MODE + "send")).isTrue();
    assertThat(PushDrainCommandRunner.requested(MODE)).isTrue();
    assertThat(PushDrainCommandRunner.requested(TIMEOUT + "PT1S")).isFalse();
    assertThat(PushDrainCommandRunner.requested()).isFalse();
  }

  @Test
  @DisplayName("SC-NOTIF-035 analyse : send et abandon, attente par défaut de 2 min ou fournie")
  void parseValid() {
    assertThat(PushDrainCommandRunner.parse("--autre=1", MODE + "send"))
        .isEqualTo(new PushDrainCommandRunner.Request(false, Duration.ofMinutes(2)));
    assertThat(PushDrainCommandRunner.parse(TIMEOUT + "PT5S", MODE + "abandon"))
        .isEqualTo(new PushDrainCommandRunner.Request(true, Duration.ofSeconds(5)));
  }

  @ParameterizedTest(name = "mode \"{0}\", attente \"{1}\"")
  @CsvSource({"'',PT1S", "tout,PT1S", "SEND,PT1S", "send,2m", "send,''", "send,PT-1S"})
  @DisplayName("SC-NOTIF-035 analyse : mode inconnu ou attente invalide refusés")
  void parseInvalid(String mode, String timeout) {
    assertThat(PushDrainCommandRunner.parse(MODE + mode, TIMEOUT + timeout)).isNull();
  }

  @Test
  @DisplayName("SC-NOTIF-035 analyse : attente seule, sans mode, refusée")
  void parseWithoutMode() {
    assertThat(PushDrainCommandRunner.parse(TIMEOUT + "PT1S")).isNull();
  }

  @Test
  @DisplayName("SC-NOTIF-035 send : passages jusqu'à la file vide, total traité, code 0")
  void sendUntilEmpty() {
    when(relay.deliverDue()).thenReturn(3, 2);
    when(queue.countPending()).thenReturn(2L, 0L);

    assertThat(run(false, Duration.ofMinutes(2))).isZero();

    assertThat(output().lines()).containsExactly("push-drain.traitees=5", "push-drain.restantes=0");
    verify(queue, never()).abandonPending();
  }

  @Test
  @DisplayName("SC-NOTIF-035 send : attente épuisée avec des lignes restantes, code 2")
  void sendTimesOut() {
    when(queue.countPending()).thenReturn(4L);

    assertThat(run(false, Duration.ZERO)).isEqualTo(2);

    assertThat(output().lines()).containsExactly("push-drain.traitees=0", "push-drain.restantes=4");
  }

  @Test
  @DisplayName("SC-NOTIF-035 send : interrompu pendant l'attente, code 1 et drapeau conservé")
  void sendInterrupted() {
    when(queue.countPending()).thenReturn(1L);
    Thread.currentThread().interrupt();

    int code = run(false, Duration.ofMinutes(2));

    assertThat(Thread.interrupted()).isTrue();
    assertThat(code).isEqualTo(1);
    assertThat(output()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-035 abandon : interrompu avant la fin des baux, code 1, rien d'abandonné")
  void abandonInterrupted() {
    Thread.currentThread().interrupt();

    int code = run(true, Duration.ofMinutes(2));

    assertThat(Thread.interrupted()).isTrue();
    assertThat(code).isEqualTo(1);
    verify(queue, never()).abandonPending();
    verifyNoInteractions(relay);
  }

  @ParameterizedTest(name = "abandon={0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("SC-NOTIF-035 erreur technique : code 1, type de l'erreur sans son message")
  void technicalError(boolean abandon) {
    when(queue.countPending()).thenThrow(new IllegalStateException(SECRET));

    assertThat(run(abandon, Duration.ofMinutes(2))).isEqualTo(1);

    assertThat(output()).contains("IllegalStateException").doesNotContain(SECRET);
    verify(queue, never()).abandonPending();
  }
}
