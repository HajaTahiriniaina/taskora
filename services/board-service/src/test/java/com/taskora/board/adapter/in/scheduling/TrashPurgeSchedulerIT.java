package com.taskora.board.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.in.TrashPurgePassReport.Outcome;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.T5Fixture;
import com.taskora.board.support.T5SchedulerTestBase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-008 (purge planifiée) et SC-TRASH-012 (cadence, interrupteur, verrous) — pilotée par
 * {@link TrashPurgeScheduler#tick()} et l'horloge injectée, sans sleep. Chaque test démarre un
 * contexte neuf (la cadence est un état du contexte) à {@link Fixture#NOW}.
 */
@ExtendWith(OutputCaptureExtension.class)
class TrashPurgeSchedulerIT extends T5SchedulerTestBase {
  private static final String EXECUTED_PREFIX = "trash-purge pass side=board outcome=executed";

  /**
   * Carte, liste et tableau échus ; carte à la seconde du seuil de la passe, et après le seuil,
   * conservées. La première passe tourne à {@code NOW + FIRST_DELAY} : son seuil est celui de
   * {@link T5Fixture#bound()} décalé de {@code FIRST_DELAY}.
   */
  private void arrangeExpiredAndKept() {
    expire("card", T5Fixture.CARD_TRASHED);
    expire("board_list", T5Fixture.LIST_TRASHED);
    expire("board", T5Fixture.BOARD_TRASHED);
    T5Fixture.trashedBeforeBound(
        "card", T5Fixture.CARD_TRASHED_NO_FILES, -FIRST_DELAY.toMinutes()); // = seuil : conservée
    T5Fixture.trashedBeforeBound("card", T5Fixture.CARD_EMPTY_KEYS, -1440); // 29 jours : conservée
  }

  private static TrashPurgePassReport executed(Optional<TrashPurgePassReport> r) {
    assertThat(r).as("une passe est due").isPresent();
    assertThat(r.get().outcome()).isEqualTo(Outcome.EXECUTED);
    return r.get();
  }

  // ------------------------------------------------------------------ SC-TRASH-008

  @Test
  @DisplayName(
      "SC-TRASH-008 — la passe purge les tableaux, listes et cartes échus (strictement avant le seuil) et laisse les autres ; compteurs et clés exacts")
  void purgesExpiredOnly(CapturedOutput output) {
    arrangeExpiredAndKept();
    TrashPurgePassReport r = executed(tickAfter(FIRST_DELAY));
    assertThat(r.boards()).isEqualTo(1);
    assertThat(r.lists()).isEqualTo(1);
    assertThat(r.cards()).isEqualTo(1);
    assertThat(r.failedItems()).isZero();
    assertThat(r.interrupted()).isFalse();
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isFalse();
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED)).isFalse();
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isFalse();
    assertThat(exists("card", T5Fixture.CARD_TRASHED_NO_FILES)).as("= seuil").isTrue();
    assertThat(exists("card", T5Fixture.CARD_EMPTY_KEYS)).as("29 jours").isTrue();
    assertThat(exists("card", T5Fixture.CARD_LIVE)).isTrue();
    assertThat(exists("board", T5Fixture.BOARD_TRASHED_2)).isTrue();
    assertThat(r.keys()).isEqualTo(10);
    assertThat(r.messages()).isEqualTo(3);
    assertThat(storageKeys()).hasSize(10).contains(T5Fixture.KEY_PHOTO, T5Fixture.KEY_LIST_LIVE);
    assertThat(output.getOut())
        .contains(
            EXECUTED_PREFIX
                + " boards=1 lists=1 cards=1 keys=10 messages=3 failed=0 interrupted=no");
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — événements de la purge planifiée : trigger schedule, actorId null, un par élément purgé, aucune activité ni notification")
  void scheduledEvents() {
    arrangeExpiredAndKept();
    long activities = count("SELECT COUNT(*) FROM taskora.activity");
    executed(tickAfter(FIRST_DELAY));
    for (String type : List.of("CardPurged", "ListPurged", "BoardPurged")) {
      List<Map<String, Object>> events = heldEvents(type);
      assertThat(events).as(type).hasSize(1);
      JsonNode p = payload(events.getFirst());
      assertThat(p.get("trigger").asText()).isEqualTo("schedule");
      assertThat(p.get("actorId").isNull()).isTrue();
      assertThat(p.get("version").asInt()).isEqualTo(1);
    }
    assertThat(
            count(
                "SELECT COUNT(*) FROM board.outbox_message WHERE destination = 'symfony-notifications'"))
        .isZero();
    // 52951 (carte purgée) disparaît par cascade ; rien n'est ajouté
    assertThat(count("SELECT COUNT(*) FROM taskora.activity")).isLessThanOrEqualTo(activities);
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — l'ordre de la passe : tableaux, puis listes, puis cartes (événements écrits dans cet ordre)")
  void containersFirst() {
    arrangeExpiredAndKept();
    executed(tickAfter(FIRST_DELAY));
    List<String> types =
        outbox().stream()
            .map(m -> String.valueOf(m.get("type")))
            .filter(t -> t.endsWith("Purged"))
            .toList();
    assertThat(types).containsExactly("BoardPurged", "ListPurged", "CardPurged");
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — 250 cartes échues sont toutes purgées (lots de 100 par id) en une passe")
  void batchesOfOneHundred() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
            + " priority, created_at, list_id, created_by_id, number, board_id,"
            + " cover_attachment_id, archived_at, deleted_at, deleted_by_id)"
            + " SELECT 60000 + seq, 'lot', NULL, 1000 + seq, NULL, 0, NULL, 'none',"
            + " '2026-01-01 00:00:00', 52201, 1, 1000 + seq, 52101, NULL, NULL,"
            + " '2000-01-01 00:00:00', 1 FROM seq_1_to_250");
    TrashPurgePassReport r = executed(tickAfter(FIRST_DELAY));
    assertThat(r.cards()).isEqualTo(250);
    assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE id > 60000")).isZero();
    assertThat(heldEvents("CardPurged")).hasSize(250);
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — une erreur sur un élément ne bloque pas la passe : l'élément reste, les autres sont purgés, le compteur failed le dit")
  void failureIsolatedPerItem(CapturedOutput output) {
    arrangeExpiredAndKept();
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER board.t5_fail BEFORE INSERT ON board.outbox_message FOR EACH ROW"
                + " BEGIN IF NEW.type = 'CardPurged' THEN SIGNAL SQLSTATE '45000'"
                + " SET MESSAGE_TEXT = 'test'; END IF; END"));
    try {
      TrashPurgePassReport r = executed(tickAfter(FIRST_DELAY));
      assertThat(r.failedItems()).isEqualTo(1);
      assertThat(r.boards()).isEqualTo(1);
      assertThat(r.lists()).isEqualTo(1);
      assertThat(r.cards()).isZero();
      assertThat(exists("card", T5Fixture.CARD_TRASHED)).as("annulée, donc conservée").isTrue();
      assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isFalse();
      assertThat(output.getOut()).contains("failed=1");
    } finally {
      BoardDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS board.t5_fail"));
    }
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — la passe suivante, six heures plus tard, purge ce qui est devenu échu entre-temps")
  void nextPassAfterInterval() {
    arrangeExpiredAndKept();
    executed(tickAfter(FIRST_DELAY));
    expire("card", T5Fixture.CARD_TRASHED_NO_FILES);
    assertThat(tickAfter(INTERVAL.minusSeconds(1))).as("avant l'intervalle").isEmpty();
    assertThat(exists("card", T5Fixture.CARD_TRASHED_NO_FILES)).isTrue();
    TrashPurgePassReport r = executed(tickAfter(Duration.ofSeconds(1)));
    assertThat(r.cards()).isEqualTo(1);
    assertThat(exists("card", T5Fixture.CARD_TRASHED_NO_FILES)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — une carte restaurée entre la sélection et la purge n'est pas purgée (relecture sous verrou)")
  void restoredItemSkipped() {
    arrangeExpiredAndKept();
    T5Fixture.restore("card", T5Fixture.CARD_TRASHED);
    TrashPurgePassReport r = executed(tickAfter(FIRST_DELAY));
    assertThat(r.cards()).isZero();
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — le journal de la passe ne contient que des nombres : ni titre, ni clé de stockage, ni contenu")
  void logsNumbersOnly(CapturedOutput output) {
    arrangeExpiredAndKept();
    executed(tickAfter(FIRST_DELAY));
    assertThat(output.getAll())
        .doesNotContain("Carte T5")
        .doesNotContain("2026/12/52a")
        .doesNotContain(T5Fixture.SECRET_MARK)
        .doesNotContain("T5 vivante");
  }

  // ------------------------------------------------------------------ SC-TRASH-012 : cadence

  @Test
  @DisplayName("SC-TRASH-012 — aucune passe avant start + 5 min, la première à 5 min pile")
  void firstDelay() {
    arrangeExpiredAndKept();
    assertThat(scheduler().tick()).isEmpty();
    assertThat(tickAfter(FIRST_DELAY.minusSeconds(1))).isEmpty();
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
    executed(tickAfter(Duration.ofSeconds(1)));
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — interrupteur sur api : la passe due est jouée mais sautée (switch-off), rien n'est purgé, et le journal le dit")
  void switchApiSkips(CapturedOutput output) {
    arrangeExpiredAndKept();
    setSwitch("api");
    TrashPurgePassReport r = tickAfter(FIRST_DELAY).orElseThrow();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("switch-off");
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
    assertThat(outbox()).isEmpty();
    assertThat(output.getOut())
        .contains("trash-purge pass side=board outcome=skipped reason=switch-off owner=api");
  }

  @Test
  @DisplayName("SC-TRASH-012 — interrupteur sur none : passe sautée (switch-off), owner=none")
  void switchNoneSkips(CapturedOutput output) {
    arrangeExpiredAndKept();
    setSwitch("none");
    TrashPurgePassReport r = tickAfter(FIRST_DELAY).orElseThrow();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("switch-off");
    assertThat(output.getOut()).contains("outcome=skipped reason=switch-off owner=none");
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — fichier d'interrupteur absent : passe sautée (switch-unreadable), rien n'est purgé")
  void switchAbsentSkips(CapturedOutput output) {
    arrangeExpiredAndKept();
    deleteSwitchFile();
    TrashPurgePassReport r = tickAfter(FIRST_DELAY).orElseThrow();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("switch-unreadable");
    assertThat(output.getOut())
        .contains("outcome=skipped reason=switch-unreadable owner=unreadable");
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — fichier d'interrupteur non conforme (deux lignes) : switch-unreadable")
  void switchMalformedSkips() {
    arrangeExpiredAndKept();
    writeSwitchFile(
        """
        map "" $trash_purge_owner { default "board"; }
        map "" $trash_purge_owner { default "board"; }
        """);
    TrashPurgePassReport r = tickAfter(FIRST_DELAY).orElseThrow();
    assertThat(r.reason()).isEqualTo("switch-unreadable");
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — passage api → board : la prochaine passe est repoussée à maintenant + 5 min, l'ancienne échéance est abandonnée")
  void transitionToBoardWaitsFirstDelay() {
    arrangeExpiredAndKept();
    setSwitch("api");
    assertThat(tickAfter(Duration.ofSeconds(60))).isEmpty();
    setSwitch("board");
    assertThat(tickAfter(Duration.ofSeconds(60))).as("transition observée à +2 min").isEmpty();
    assertThat(tickAfter(Duration.ofMinutes(3)))
        .as("+5 min = ancienne échéance, abandonnée")
        .isEmpty();
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
    executed(tickAfter(Duration.ofMinutes(2)));
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — retour de l'interrupteur sur board après une pause : chaque transition repart de 5 min")
  void everyTransitionWaits() {
    arrangeExpiredAndKept();
    executed(tickAfter(FIRST_DELAY));
    expire("card", T5Fixture.CARD_TRASHED_NO_FILES);
    setSwitch("api");
    assertThat(tickAfter(Duration.ofMinutes(10))).isEmpty();
    setSwitch("board");
    assertThat(tickAfter(Duration.ofMinutes(1))).isEmpty();
    assertThat(tickAfter(Duration.ofMinutes(4))).isEmpty();
    assertThat(exists("card", T5Fixture.CARD_TRASHED_NO_FILES)).isTrue();
    executed(tickAfter(Duration.ofMinutes(1)));
    assertThat(exists("card", T5Fixture.CARD_TRASHED_NO_FILES)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — un arrêt de trois jours ne rattrape pas les passes manquées : une seule passe")
  void longStallSinglePass() {
    arrangeExpiredAndKept();
    executed(tickAfter(Duration.ofDays(3)));
    assertThat(scheduler().tick()).isEmpty();
    assertThat(tickAfter(Duration.ofMinutes(1))).isEmpty();
  }

  // ------------------------------------------------------------------ SC-TRASH-012 : verrous

  @Test
  @DisplayName(
      "SC-TRASH-012 — verrou d'instance pris par une autre instance : passe sautée (instance-lock), rien n'est purgé")
  void instanceLockHeld(CapturedOutput output) {
    arrangeExpiredAndKept();
    BoardDatabase.rootExecute(
        "INSERT INTO board.scheduler_lock (name, lock_until, locked_at, locked_by)"
            + " VALUES ('trash-purge', '2026-11-27 11:00:00', '2026-11-27 10:00:00', 'autre-instance')");
    TrashPurgePassReport r = tickAfter(FIRST_DELAY).orElseThrow();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("instance-lock");
    assertThat(output.getOut()).contains("outcome=skipped reason=instance-lock owner=board");
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName("SC-TRASH-012 — verrou d'instance expiré : repris et la passe s'exécute")
  void expiredInstanceLockTaken() {
    arrangeExpiredAndKept();
    BoardDatabase.rootExecute(
        "INSERT INTO board.scheduler_lock (name, lock_until, locked_at, locked_by)"
            + " VALUES ('trash-purge', '2026-11-27 09:00:00', '2026-11-27 08:00:00', 'ancienne-instance')");
    executed(tickAfter(FIRST_DELAY));
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — verrou nommé GET_LOCK pris par Symfony : passe sautée (global-lock) ; une fois libéré, la passe suivante s'exécute")
  void globalLockHeldBySymfony(CapturedOutput output) throws SQLException {
    arrangeExpiredAndKept();
    try (Connection symfony = BoardDatabase.rootConnection();
        Statement st = symfony.createStatement()) {
      try (ResultSet rs = st.executeQuery("SELECT GET_LOCK('taskora.trash-purge', 0)")) {
        rs.next();
        assertThat(rs.getInt(1)).isEqualTo(1);
      }
      TrashPurgePassReport r = tickAfter(FIRST_DELAY).orElseThrow();
      assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
      assertThat(r.reason()).isEqualTo("global-lock");
      assertThat(output.getOut()).contains("outcome=skipped reason=global-lock owner=board");
      assertThat(exists("card", T5Fixture.CARD_TRASHED)).isTrue();
      try (ResultSet rs = st.executeQuery("SELECT RELEASE_LOCK('taskora.trash-purge')")) {
        rs.next();
      }
    }
    executed(tickAfter(INTERVAL));
    assertThat(exists("card", T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — le verrou nommé est libéré à la fin de la passe : Symfony peut le prendre immédiatement")
  void globalLockReleasedAfterPass() throws SQLException {
    arrangeExpiredAndKept();
    executed(tickAfter(FIRST_DELAY));
    try (Connection symfony = BoardDatabase.rootConnection();
        Statement st = symfony.createStatement()) {
      try (ResultSet rs = st.executeQuery("SELECT GET_LOCK('taskora.trash-purge', 0)")) {
        rs.next();
        assertThat(rs.getInt(1)).as("GET_LOCK").isEqualTo(1);
      } finally {
        // la connexion retourne au pool : sans RELEASE_LOCK, le verrou fuit vers les autres tests
        st.execute("DO RELEASE_LOCK('taskora.trash-purge')");
      }
    }
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — le verrou d'instance est libéré à la fin de la passe (lock_until ramené à maintenant ou ligne supprimée)")
  void instanceLockReleasedAfterPass() {
    arrangeExpiredAndKept();
    executed(tickAfter(FIRST_DELAY));
    assertThat(
            count(
                "SELECT COUNT(*) FROM board.scheduler_lock WHERE name = 'trash-purge'"
                    + " AND lock_until > '2026-11-27 10:05:00'"))
        .isZero();
  }
}
