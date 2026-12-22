package com.taskora.notification.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.T2MirrorSeed.Case;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** SC-NOTIF-024 — périmètre du miroir de T2 (sans pile : le corpus est symbolique). */
@Tag("compat")
class T2MirrorScopeTest {
  private static final List<Case> CORPUS = T2MirrorSeed.corpus();

  @Test
  @DisplayName(
      "SC-NOTIF-024 la liste des divergences intentionnelles est exactement celle du contrat")
  void divergencesAreTheContractOnes() {
    assertThat(T2MirrorSeed.INTENTIONAL_DIVERGENCES)
        .containsExactlyInAnyOrder(
            "EN5", "EN6", "EN7", "U13", "N-DV-1", "N-DV-2", "N-DV-3", "N-DV-6", "N-DV-8", "N-DV-9",
            "N-DV-10");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-024 au moins 40 cas ; chacun est comparé ou rattaché à une divergence nommée")
  void everyCaseIsComparedOrNamed() {
    assertThat(CORPUS).hasSizeGreaterThanOrEqualTo(40);
    for (Case c : CORPUS) {
      if (!c.compared()) {
        assertThat(T2MirrorSeed.INTENTIONAL_DIVERGENCES)
            .as("%s : divergence non nommée", c.label())
            .contains(c.divergence());
        if (!"N-DV-8".equals(c.divergence())) {
          assertThat(c.rule().symfony()).as(c.label()).isNotEmpty();
          assertThat(c.rule().service()).as(c.label()).isNotNull();
        }
      }
    }
    assertThat(CORPUS.stream().map(Case::label).distinct().count()).isEqualTo(CORPUS.size());
  }

  @Test
  @DisplayName("SC-NOTIF-024 chaque divergence intentionnelle est exercée par au moins un cas")
  void everyDivergenceIsExercised() {
    Set<String> used =
        CORPUS.stream()
            .filter(c -> !c.compared())
            .map(Case::divergence)
            .collect(Collectors.toSet());
    assertThat(used).containsExactlyInAnyOrderElementsOf(T2MirrorSeed.INTENTIONAL_DIVERGENCES);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-024 POST /api/push/test sur un abonnement existant : seulement le cas N-DV-9")
  void testPushOnExistingSubscriptionOnlyWithoutVapid() {
    List<Case> onExisting =
        CORPUS.stream().filter(Case::testsAnExistingSubscriptionOfItsAccount).toList();
    assertThat(onExisting).extracting(Case::divergence).containsExactly("N-DV-9");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-024 le corpus couvre les 5 opérations, HEAD, les 405, les 401 et la barre finale")
  void corpusCoversTheOperations() {
    Set<String> signatures =
        CORPUS.stream().map(c -> c.method() + " " + c.path()).collect(Collectors.toSet());
    assertThat(signatures)
        .contains(
            "GET /api/push",
            "HEAD /api/push",
            "GET /api/push/",
            "POST /api/push/subscriptions",
            "DELETE /api/push/subscriptions",
            "DELETE /api/push/devices/{bobDevice}",
            "POST /api/push/test",
            "GET /api/push/subscriptions",
            "GET /api/push/test",
            "PUT /api/push");
    Set<String> labels = CORPUS.stream().map(Case::label).collect(Collectors.toSet());
    assertThat(labels).anyMatch(l -> l.startsWith("401 ")).anyMatch(l -> l.startsWith("405 "));
  }

  @Test
  @DisplayName("SC-NOTIF-024 les repères du corpus sont tous connus de la graine")
  void placeholdersAreKnown() {
    Set<String> known =
        Set.of(
            "run",
            "p256dh",
            "auth",
            "aliceEndpoint",
            "bobEndpoint",
            "aliceDevice",
            "bobDevice",
            "missing");
    Pattern p = Pattern.compile("\\{([A-Za-z0-9]+)}");
    for (Case c : CORPUS) {
      Matcher m = p.matcher(c.path() + " " + (c.body() == null ? "" : c.body()));
      while (m.find()) {
        assertThat(known).as("%s : repère %s", c.label(), m.group(1)).contains(m.group(1));
      }
    }
  }
}
