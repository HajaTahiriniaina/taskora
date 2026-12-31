package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.out.SignupTokenPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-PROD-106 : seules les adresses de TASKORA_INVITERS reçoivent un lien. */
class SignupTokenServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-31T09:00:00Z");
  private static final String INVITED = "nouveau@exemple.test";

  private final SignupTokenPort port = mock(SignupTokenPort.class);

  private SignupTokenService service(String... inviters) {
    return new SignupTokenService(List.of(inviters), port, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @ParameterizedTest(name = "appelant « {0} »")
  @ValueSource(strings = {"alice@exemple.test", "ALICE@Exemple.TEST", "  alice@exemple.test  "})
  @DisplayName("SC-PROD-106 appelant listé (casse, espaces) : jeton de 7 jours pour l'invité")
  void listed(String caller) {
    when(port.issue(INVITED, NOW.plus(Duration.ofDays(7)))).thenReturn(Optional.of("jeton"));
    assertThat(service("autre@exemple.test", " Alice@EXEMPLE.test ").issue(caller, INVITED))
        .contains("jeton");
    verify(port).issue(INVITED, NOW.plus(Duration.ofDays(7)));
  }

  @ParameterizedTest(name = "appelant « {0} »")
  @ValueSource(
      strings = {
        "bruno@exemple.test",
        "alice@exemple.test.evil",
        "lice@exemple.test",
        "alice@exemple.test,autre@exemple.test",
        ""
      })
  @DisplayName("SC-PROD-106 appelant hors liste : rien n'est émis")
  void notListed(String caller) {
    assertThat(service("alice@exemple.test", "autre@exemple.test", "", "  ").issue(caller, INVITED))
        .isEmpty();
    verifyNoInteractions(port);
  }

  @Test
  @DisplayName("SC-PROD-106 liste vide : aucun lien")
  void emptyList() {
    assertThat(service().issue("alice@exemple.test", INVITED)).isEmpty();
    verifyNoInteractions(port);
  }

  @Test
  @DisplayName("SC-PROD-106 pas de secret (port vide) : aucun lien")
  void noSecret() {
    when(port.issue(any(), any())).thenReturn(Optional.empty());
    assertThat(service("alice@exemple.test").issue("alice@exemple.test", INVITED)).isEmpty();
  }
}
