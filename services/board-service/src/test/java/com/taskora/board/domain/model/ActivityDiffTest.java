package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.domain.model.CardActivityDiff.CardSnapshot;
import com.taskora.board.domain.model.CardActivityDiff.CoverImage;
import com.taskora.board.domain.model.CardActivityDiff.Entry;
import com.taskora.board.domain.model.CardActivityDiff.LabelSnapshot;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Différentiel d'historique (SC-ACTIVITY-001, 002 ; E26) : fonction pure, règles de {@code
 * CardController::logChanges} de Symfony.
 */
class ActivityDiffTest {
  private static final LabelSnapshot URGENT = new LabelSnapshot(2401, "Urgent", "#ef4444");
  private static final LabelSnapshot PAIEMENT = new LabelSnapshot(2402, "paiement", "#f97316");
  private static final LabelSnapshot BUG = new LabelSnapshot(2403, "Bug", "#6366f1");
  private static final CoverImage PHOTO = new CoverImage(5001, "photo.png");
  private static final CoverImage SCHEMA = new CoverImage(5002, "schema.jpg");

  private static CardSnapshot base() {
    return new CardSnapshot("Titre", null, null, false, null, "none", null, List.of());
  }

  private static CardSnapshot with(
      CardSnapshot s,
      @Nullable String title,
      @Nullable String description,
      @Nullable Instant due,
      boolean completed,
      @Nullable String cover,
      @Nullable String priority,
      @Nullable CoverImage image,
      List<LabelSnapshot> labels) {
    return new CardSnapshot(
        title == null ? s.title() : title,
        description,
        due,
        completed,
        cover,
        priority == null ? s.priority() : priority,
        image,
        labels);
  }

  private static Map<String, Object> data(Object... pairs) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      m.put((String) pairs[i], pairs[i + 1]);
    }
    return m;
  }

  private static Entry entry(String type, Object... pairs) {
    return new Entry(type, data(pairs));
  }

  private static CardSnapshot coverOnly(@Nullable String color, @Nullable CoverImage image) {
    return new CardSnapshot("Titre", null, null, false, color, "none", image, List.of());
  }

  @Test
  @DisplayName("SC-ACTIVITY-001 — valeurs identiques : aucune entrée (E26)")
  void identicalValuesWriteNothing() {
    CardSnapshot s =
        new CardSnapshot(
            "Titre",
            "<p>d</p>",
            Instant.parse("2026-12-01T16:00:00Z"),
            true,
            "#ec4899",
            "high",
            null,
            List.of(URGENT, BUG));
    assertThat(CardActivityDiff.diff(s, s)).isEmpty();
    assertThat(CardActivityDiff.diff(base(), base())).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — titre, échéance, priorité et deux étiquettes : 5 entrées dans l'ordre de Symfony")
  void titleDueNamePriorityAndTwoLabels() {
    CardSnapshot after =
        new CardSnapshot(
            "Nouveau titre",
            null,
            Instant.parse("2026-12-01T16:00:00Z"),
            false,
            null,
            "urgent",
            null,
            List.of(URGENT, PAIEMENT));
    assertThat(CardActivityDiff.diff(base(), after))
        .containsExactly(
            entry("renamed", "from", "Titre", "to", "Nouveau titre"),
            entry("due_set", "due", "2026-12-01T16:00:00+00:00"),
            entry("priority", "to", "urgent"),
            entry("label_added", "name", "Urgent", "color", "#ef4444"),
            entry("label_added", "name", "paiement", "color", "#f97316"));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — toutes les catégories à la fois : ordre titre, description, échéance, achèvement, couverture, priorité, étiquettes ajoutées puis retirées")
  void everyCategoryKeepsSymfonyOrder() {
    CardSnapshot before =
        new CardSnapshot(
            "A",
            "<p>a</p>",
            Instant.parse("2026-11-30T10:00:00Z"),
            false,
            null,
            "none",
            null,
            List.of(URGENT, PAIEMENT));
    CardSnapshot after =
        new CardSnapshot(
            "B",
            "<p>b</p>",
            Instant.parse("2026-12-01T16:00:00Z"),
            true,
            null,
            "low",
            PHOTO,
            List.of(PAIEMENT, BUG));
    assertThat(CardActivityDiff.diff(before, after))
        .containsExactly(
            entry("renamed", "from", "A", "to", "B"),
            entry("description"),
            entry("due_set", "due", "2026-12-01T16:00:00+00:00"),
            entry("completed"),
            entry("cover_set", "image", "photo.png"),
            entry("priority", "to", "low"),
            entry("label_added", "name", "Bug", "color", "#6366f1"),
            entry("label_removed", "name", "Urgent", "color", "#ef4444"));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — description modifiée : entrée « description » sans donnée ; identique : rien")
  void descriptionEntryHasNoData() {
    CardSnapshot before = with(base(), null, "<p>a</p>", null, false, null, null, null, List.of());
    CardSnapshot after = with(base(), null, "<p>b</p>", null, false, null, null, null, List.of());
    List<Entry> entries = CardActivityDiff.diff(before, after);
    assertThat(entries).containsExactly(entry("description"));
    assertThat(entries.getFirst().data()).isEmpty();
    assertThat(CardActivityDiff.diff(before, before)).isEmpty();
    assertThat(
            CardActivityDiff.diff(
                with(base(), null, null, null, false, null, null, null, List.of()),
                with(base(), null, "<p>x</p>", null, false, null, null, null, List.of())))
        .containsExactly(entry("description"));
    assertThat(
            CardActivityDiff.diff(
                with(base(), null, "<p>x</p>", null, false, null, null, null, List.of()), base()))
        .containsExactly(entry("description"));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — échéance : même instant (fraction ignorée) → rien ; retirée → due_removed sans donnée")
  void dueDateRules() {
    CardSnapshot due =
        with(
            base(),
            null,
            null,
            Instant.parse("2026-12-01T16:00:00Z"),
            false,
            null,
            null,
            null,
            List.of());
    CardSnapshot sameSecond =
        with(
            base(),
            null,
            null,
            Instant.parse("2026-12-01T16:00:00.900Z"),
            false,
            null,
            null,
            null,
            List.of());
    assertThat(CardActivityDiff.diff(due, sameSecond)).isEmpty();
    assertThat(CardActivityDiff.diff(due, base())).containsExactly(entry("due_removed"));
    assertThat(CardActivityDiff.diff(due, base()).getFirst().data()).isEmpty();
    CardSnapshot later =
        with(
            base(),
            null,
            null,
            Instant.parse("2026-12-02T09:30:00Z"),
            false,
            null,
            null,
            null,
            List.of());
    assertThat(CardActivityDiff.diff(due, later))
        .containsExactly(entry("due_set", "due", "2026-12-02T09:30:00+00:00"));
    assertThat(CardActivityDiff.diff(base(), due))
        .containsExactly(entry("due_set", "due", "2026-12-01T16:00:00+00:00"));
  }

  @Test
  @DisplayName("SC-CARD-015 — achèvement : « completed » puis « reopened », sans donnée")
  void completedAndReopened() {
    CardSnapshot done = with(base(), null, null, null, true, null, null, null, List.of());
    assertThat(CardActivityDiff.diff(base(), done)).containsExactly(entry("completed"));
    assertThat(CardActivityDiff.diff(done, base())).containsExactly(entry("reopened"));
    assertThat(CardActivityDiff.diff(done, done)).isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-016 — priorité : priority {to}")
  void priorityEntry() {
    CardSnapshot urgent = with(base(), null, null, null, false, null, "urgent", null, List.of());
    assertThat(CardActivityDiff.diff(base(), urgent))
        .containsExactly(entry("priority", "to", "urgent"));
    assertThat(CardActivityDiff.diff(urgent, base()))
        .containsExactly(entry("priority", "to", "none"));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-002 — couleur remplacée par une image : une seule entrée cover_set {image}")
  void colorReplacedByImageIsOneEntry() {
    assertThat(CardActivityDiff.diff(coverOnly("#6366f1", null), coverOnly(null, SCHEMA)))
        .containsExactly(entry("cover_set", "image", "schema.jpg"));
  }

  @Test
  @DisplayName("SC-ACTIVITY-002 — image retirée : une seule entrée cover_removed, sans donnée")
  void imageRemovedIsOneEntry() {
    List<Entry> entries = CardActivityDiff.diff(coverOnly(null, PHOTO), coverOnly(null, null));
    assertThat(entries).containsExactly(entry("cover_removed"));
    assertThat(entries.getFirst().data()).isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-017 — image remplacée par une couleur : une seule entrée cover_set {color}")
  void imageReplacedByColorIsOneEntry() {
    assertThat(CardActivityDiff.diff(coverOnly(null, PHOTO), coverOnly("#ec4899", null)))
        .containsExactly(entry("cover_set", "color", "#ec4899"));
  }

  @Test
  @DisplayName(
      "SC-CARD-017 — couleur retirée : cover_removed avec {color: null} (comme logChanges de Symfony)")
  void colorRemovedKeepsTheNullColorData() {
    List<Entry> entries = CardActivityDiff.diff(coverOnly("#6366f1", null), coverOnly(null, null));
    assertThat(entries).hasSize(1);
    assertThat(entries.getFirst().type()).isEqualTo("cover_removed");
    assertThat(entries.getFirst().data()).containsOnlyKeys("color").containsEntry("color", null);
  }

  @Test
  @DisplayName("SC-CARD-017 — couleur posée, changée, identique ; image changée, identique")
  void otherCoverTransitions() {
    assertThat(CardActivityDiff.diff(coverOnly(null, null), coverOnly("#ec4899", null)))
        .containsExactly(entry("cover_set", "color", "#ec4899"));
    assertThat(CardActivityDiff.diff(coverOnly("#6366f1", null), coverOnly("#ec4899", null)))
        .containsExactly(entry("cover_set", "color", "#ec4899"));
    assertThat(CardActivityDiff.diff(coverOnly("#ec4899", null), coverOnly("#ec4899", null)))
        .isEmpty();
    assertThat(CardActivityDiff.diff(coverOnly(null, null), coverOnly(null, SCHEMA)))
        .containsExactly(entry("cover_set", "image", "schema.jpg"));
    assertThat(CardActivityDiff.diff(coverOnly(null, PHOTO), coverOnly(null, SCHEMA)))
        .containsExactly(entry("cover_set", "image", "schema.jpg"));
    assertThat(CardActivityDiff.diff(coverOnly(null, PHOTO), coverOnly(null, PHOTO))).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — étiquettes : ajoutées (ordre de la carte) puis retirées (ordre d'avant), nom et couleur d'instantané")
  void labelEntries() {
    CardSnapshot before =
        with(base(), null, null, null, false, null, null, null, List.of(URGENT, PAIEMENT));
    CardSnapshot after =
        with(base(), null, null, null, false, null, null, null, List.of(URGENT, BUG));
    assertThat(CardActivityDiff.diff(before, after))
        .containsExactly(
            entry("label_added", "name", "Bug", "color", "#6366f1"),
            entry("label_removed", "name", "paiement", "color", "#f97316"));
    List<Entry> added = CardActivityDiff.diff(base(), after);
    assertThat(added).hasSize(2);
    assertThat(added.getFirst().data().keySet()).containsExactly("name", "color");
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — même étiquette (même id) renommée entre les deux instantanés : aucune entrée")
  void sameLabelIdWritesNothing() {
    CardSnapshot before = with(base(), null, null, null, false, null, null, null, List.of(URGENT));
    CardSnapshot after =
        with(
            base(),
            null,
            null,
            null,
            false,
            null,
            null,
            null,
            List.of(new LabelSnapshot(2401, "Urgent !", "#000000")));
    assertThat(CardActivityDiff.diff(before, after)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — titre : l'ancien et le nouveau titre sont conservés tels quels dans from et to")
  void renamedKeepsExactTitles() {
    CardSnapshot before =
        new CardSnapshot("Café", null, null, false, null, "none", null, List.of());
    CardSnapshot after =
        new CardSnapshot("Thé / « x »", null, null, false, null, "none", null, List.of());
    assertThat(CardActivityDiff.diff(before, after))
        .containsExactly(entry("renamed", "from", "Café", "to", "Thé / « x »"));
  }
}
