package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.checklist;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-039 — le temps d'analyse est borné par les éléments comptés (revue B1). */
class ExportAnalysisTimeTest {
  /** Sous la borne de 200 000 éléments, avec la liste et un élément par carte. */
  private static final int SAME_ID = 99_000;

  // Large pour la CI (l'analyse attendue prend quelques secondes au plus), et loin sous les minutes
  // du parcours « cartes × checklists ».
  private static final Duration LIMIT = Duration.ofSeconds(30);

  private static TrelloImportCommand parse(Map<String, Object> export) {
    return new TrelloExportParser(Fixtures.PARIS)
        .parse(
            export,
            Fixtures.OWNER,
            List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
            Fixtures.NOW)
        .command();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — 99 000 cartes de même id et 99 000 checklists vides, sous 20 Mio : temps borné, checklist non vide reçue par chaque carte (PHP)")
  void manyEmptyChecklistsOfDuplicatedCards() {
    Map<String, Object> export = Exports.export("Listes vides");
    for (int i = 1; i <= SAME_ID; i++) {
      array(export, "cards").add(card(CARD_ID, i));
    }
    for (int i = 0; i < SAME_ID; i++) {
      // « checkItems » vide ou absent : les deux formes d'une checklist sans élément.
      array(export, "checklists")
          .add(i % 2 == 0 ? obj("idCard", CARD_ID, "checkItems", arr()) : obj("idCard", CARD_ID));
    }
    array(export, "checklists").add(checklist(CARD_ID, 1));
    assertThat(Exports.bytes(export).length).isLessThan(20 * MIB);

    TrelloImportCommand command = assertTimeoutPreemptively(LIMIT, () -> parse(export));

    assertThat(command.cards())
        .hasSize(SAME_ID)
        .allSatisfy(c -> assertThat(c.checklist()).hasSize(1));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — cartes de même id : les checklists vides ne changent ni le contenu ni l'ordre des autres")
  void emptyChecklistsBetweenFilledOnes() {
    Map<String, Object> export = Exports.export("Doublons");
    array(export, "cards").add(card(CARD_ID, 1));
    array(export, "cards").add(card(CARD_ID, 2));
    for (String name : List.of("premier", "second")) {
      array(export, "checklists").add(obj("idCard", CARD_ID, "checkItems", arr()));
      array(export, "checklists")
          .add(obj("idCard", CARD_ID, "checkItems", arr(obj("name", name, "pos", 1))));
    }
    assertThat(parse(export).cards())
        .hasSize(2)
        .allSatisfy(c ->
            assertThat(c.checklist())
                .extracting(TrelloImportCommand.ChecklistItem::title)
                .containsExactly("premier", "second"));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — « checkItems » d'un type inattendu sur une carte retenue : toujours refusé")
  void wrongCheckItemsTypeStillRefused() {
    Map<String, Object> export = Exports.oneCard();
    array(export, "checklists").add(obj("idCard", CARD_ID, "checkItems", "abc"));
    assertThatThrownBy(() -> parse(export))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }
}
