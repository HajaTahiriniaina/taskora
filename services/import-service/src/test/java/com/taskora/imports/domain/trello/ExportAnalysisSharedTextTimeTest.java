package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.LIST_ID;
import static com.taskora.imports.support.Exports.MEMBER_ID;
import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.DeadlineMap;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-039 — le coût d'un texte tronqué ne dépend que de la longueur gardée, même quand ce
 * texte est partagé (contre-revue B1). Les textes commencent par « € » : hors Latin-1.
 */
class ExportAnalysisSharedTextTimeTest {
  private final DeadlineMap.Deadline deadline = new DeadlineMap.Deadline();

  private static String longText(int length) {
    return "€" + "a".repeat(length - 1);
  }

  private TrelloImportCommand parse(Map<String, Object> export, Duration limit) {
    deadline.start(limit);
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
      "SC-IMPORT-039 — 99 000 cartes de même id, un élément de checklist au nom non Latin-1 de 12 M caractères : temps borné, 255 caractères sur chaque carte")
  void longChecklistItemSharedByDuplicatedCards() {
    int cards = 99_000;
    Map<String, Object> export = Exports.export("Nom partagé");
    for (int i = 1; i <= cards; i++) {
      // Forme réduite : l'export reste sous 20 Mio.
      array(export, "cards").add(obj("id", CARD_ID, "idList", LIST_ID, "idShort", i));
    }
    Map<String, Object> item = obj("name", longText(12_000_000), "pos", 1, "state", "complete");
    array(export, "checklists")
        .add(obj("idCard", CARD_ID, "checkItems", arr(deadline.guard(item))));
    assertThat(Exports.bytes(export).length).isLessThan(20 * MIB);

    // Mesuré avant correction : 318 s.
    TrelloImportCommand command = parse(export, Duration.ofSeconds(30));

    var expected = new TrelloImportCommand.ChecklistItem(longText(255), true);
    assertThat(command.cards())
        .hasSize(cards)
        .allSatisfy(c -> assertThat(c.checklist()).containsExactly(expected));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — 10 000 commentaires d'un membre au fullName non Latin-1 de 16 M caractères : temps borné, auteur externe de 120 caractères")
  void longMemberNameRepeatedOnComments() {
    int comments = 10_000;
    Map<String, Object> export = Exports.export("Auteur partagé");
    array(export, "cards").add(card(CARD_ID, 1));
    array(export, "members").add(obj("id", MEMBER_ID, "fullName", longText(16_000_000)));
    for (int i = 0; i < comments; i++) {
      Map<String, Object> action = Exports.action("commentCard", obj("text", "commentaire " + i));
      action.put("idMemberCreator", MEMBER_ID);
      array(export, "actions").add(deadline.guard(action));
    }
    assertThat(Exports.bytes(export).length).isLessThan(20 * MIB);

    TrelloImportCommand command = parse(export, Duration.ofSeconds(10));

    assertThat(command.comments())
        .hasSize(comments)
        .allSatisfy(c -> assertThat(c.externalAuthor()).isEqualTo(longText(120)));
  }
}
