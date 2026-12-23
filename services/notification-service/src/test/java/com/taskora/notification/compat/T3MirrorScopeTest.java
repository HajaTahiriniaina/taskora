package com.taskora.notification.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.T3MirrorSeed.Case;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** SC-NOTIF-026 — périmètre du miroir de T3 (sans pile : le corpus est symbolique). */
@Tag("compat")
class T3MirrorScopeTest {
  private static final List<Case> CORPUS = T3MirrorSeed.corpus();

  @Test
  @DisplayName("SC-NOTIF-026 EN9 est la seule divergence, et elle est exercée")
  void onlyEn9() {
    assertThat(T3MirrorSeed.INTENTIONAL_DIVERGENCES).containsExactly("EN9");
    assertThat(CORPUS.stream().filter(c -> !c.compared()))
        .extracting(Case::divergence)
        .containsExactly("EN9");
  }

  @Test
  @DisplayName("SC-NOTIF-026 au moins 40 cas, aux libellés distincts")
  void enoughCases() {
    assertThat(CORPUS).hasSizeGreaterThanOrEqualTo(40);
    assertThat(CORPUS.stream().map(Case::label).distinct().count()).isEqualTo(CORPUS.size());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-026 le corpus couvre 200, 400, 401, chaque champ, chaque type et 500 destinataires")
  void corpusCoversTheContract() {
    assertThat(CORPUS).extracting(Case::status).contains(200, 400, 401);
    Set<String> expected = CORPUS.stream().map(Case::expected).collect(Collectors.toSet());
    for (String field : List.of("eventId", "type", "actorId", "recipientIds", "message")) {
      assertThat(expected)
          .contains(
              "Le champ \"" + field + "\" est obligatoire.",
              "Le champ \"" + field + "\" est invalide.");
    }
    assertThat(expected)
        .contains(
            "Le champ \"boardId\" est invalide.",
            "Le champ \"cardId\" est invalide.",
            "JSON invalide.",
            "0",
            "500");
    String bodies = CORPUS.stream().map(Case::body).collect(Collectors.joining("\n"));
    for (String type :
        List.of(
            "board_invite",
            "member_joined",
            "member_removed",
            "card_assigned",
            "card_moved",
            "card_due",
            "card_comment")) {
      assertThat(bodies).contains("\"" + type + "\"");
    }
  }

  @Test
  @DisplayName("SC-NOTIF-026 les repères du corpus sont tous connus de la graine")
  void placeholdersAreKnown() {
    Set<String> known =
        Set.of("eventId", "EVENTID", "xff", "alice", "bob", "carla", "board", "card", "many");
    Pattern p = Pattern.compile("\\{([A-Za-z0-9]+)}");
    for (Case c : CORPUS) {
      Matcher m = p.matcher(c.body());
      while (m.find()) {
        assertThat(known).as("%s : repère %s", c.label(), m.group(1)).contains(m.group(1));
      }
    }
  }
}
