package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.DeadlineMap;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-039 — la clé de tri d'une carte ne se calcule qu'une fois (seconde contre-revue M2).
 */
class ExportIdListTimeTest {
  private static final int CARDS = 20_500;
  // Mesuré avant correction : environ 20 s (la clé à chaque comparaison) ; une clé par carte :
  // quelques
  // secondes au plus, machine chargée comprise.
  private static final Duration LIMIT = Duration.ofSeconds(10);

  private record Source(int list, int pos, int idShort) {}

  @Test
  @DisplayName(
      "SC-IMPORT-039 — 20 500 cartes à idList numérique de 960 chiffres : temps borné, ordre par liste puis pos, ex æquo dans l'ordre de l'export (PHP)")
  void longNumericListIds() {
    // Même nombre de chiffres : l'ordre des chaînes est celui des nombres.
    List<BigInteger> ids =
        List.of(
            new BigInteger("1" + "7".repeat(958) + "1"),
            new BigInteger("1" + "7".repeat(958) + "2"));
    DeadlineMap.Deadline deadline = new DeadlineMap.Deadline();
    Map<String, Object> export =
        obj(
            "name", "Listes numériques",
            "lists",
                arr(
                    obj("id", ids.getFirst(), "name", "A", "pos", 1),
                    obj("id", ids.get(1), "name", "B", "pos", 2)),
            "cards", arr());
    Random random = new Random(39);
    List<Source> sources = new ArrayList<>();
    for (int i = 1; i <= CARDS; i++) {
      Source source = new Source(random.nextInt(2), random.nextInt(5_000), i);
      sources.add(source);
      array(export, "cards")
          .add(
              deadline.guard(
                  obj("idList", ids.get(source.list()), "pos", source.pos(), "idShort", i)));
    }
    assertThat(Exports.bytes(export).length).isLessThan(20 * MIB);

    deadline.start(LIMIT);
    TrelloImportCommand command =
        new TrelloExportParser(Fixtures.PARIS)
            .parse(
                export,
                Fixtures.OWNER,
                List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
                Fixtures.NOW)
            .command();

    List<Integer> expected =
        sources.stream()
            .sorted(Comparator.comparingInt(Source::list).thenComparingInt(Source::pos))
            .map(Source::idShort)
            .toList();
    assertThat(command.cards())
        .extracting(TrelloImportCommand.Card::number)
        .containsExactlyElementsOf(expected);
  }
}
