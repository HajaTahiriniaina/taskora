package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-018 — clés de stockage libérées par une purge : exclusion de {@code NULL}, {@code ''} et
 * {@code '0'}, déduplication, ordre stable (pièce jointe, puis original, miniature, aperçu), blocs
 * de 5 000 au plus.
 */
class StorageKeysTest {

  private static AttachmentFileKeys row(long id, String original, String thumb, String preview) {
    return new AttachmentFileKeys(id, original, thumb, preview);
  }

  @Test
  @DisplayName("SC-TRASH-018 — ordre : par pièce jointe, puis original, miniature, aperçu")
  void order() {
    List<AttachmentFileKeys> rows =
        List.of(row(1, "a.png", "a-t.png", "a-p.png"), row(2, "b.pdf", null, null));
    assertThat(StorageKeys.collect(rows)).containsExactly("a.png", "a-t.png", "a-p.png", "b.pdf");
  }

  @Test
  @DisplayName("SC-TRASH-018 — NULL, chaîne vide et '0' sont exclus (array_filter de Symfony)")
  void falsyKeysExcluded() {
    List<AttachmentFileKeys> rows =
        List.of(row(1, "", "0", null), row(2, "0", "", "ok.png"), row(3, null, null, null));
    assertThat(StorageKeys.collect(rows)).containsExactly("ok.png");
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — « 00 », « 0.png » et un espace ne sont pas faux : ils sont conservés")
  void nearFalsyKeysKept() {
    List<AttachmentFileKeys> rows = List.of(row(1, "00", "0.png", " "));
    assertThat(StorageKeys.collect(rows)).containsExactly("00", "0.png", " ");
  }

  @Test
  @DisplayName("SC-TRASH-018 — déduplication par égalité de chaînes, première occurrence conservée")
  void deduplication() {
    List<AttachmentFileKeys> rows =
        List.of(row(1, "a.png", "a.png", "b.png"), row(2, "a.png", "c.png", "b.png"));
    assertThat(StorageKeys.collect(rows)).containsExactly("a.png", "b.png", "c.png");
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — la casse distingue deux clés (comparaison d'octets, pas de la collation)")
  void caseSensitive() {
    List<AttachmentFileKeys> rows = List.of(row(1, "Rapport.pdf", "rapport.pdf", null));
    assertThat(StorageKeys.collect(rows)).containsExactly("Rapport.pdf", "rapport.pdf");
  }

  @Test
  @DisplayName("SC-TRASH-018 — aucune ligne : aucune clé, aucun message")
  void nothing() {
    assertThat(StorageKeys.collect(List.of())).isEmpty();
    assertThat(StorageKeys.messages(List.of())).isEmpty();
    assertThat(StorageKeys.messages(List.of(row(1, "", "0", null)))).isEmpty();
  }

  @Test
  @DisplayName("SC-TRASH-018 — le plafond par message est 5 000")
  void limit() {
    assertThat(StorageKeys.MAX_PER_MESSAGE).isEqualTo(5_000);
  }

  private static List<String> keys(int n) {
    return IntStream.range(0, n).mapToObj(i -> "k" + i).toList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — 5 000 clés tiennent en un message, 5 001 en deux (5 000 puis 1), ordre conservé")
  void splitBoundaries() {
    assertThat(StorageKeys.split(keys(1))).hasSize(1);
    assertThat(StorageKeys.split(keys(4_999))).hasSize(1);
    assertThat(StorageKeys.split(keys(5_000))).hasSize(1);
    List<List<String>> two = StorageKeys.split(keys(5_001));
    assertThat(two).hasSize(2);
    assertThat(two.getFirst()).hasSize(5_000).startsWith("k0");
    assertThat(two.get(1)).containsExactly("k5000");
    List<List<String>> three = StorageKeys.split(keys(10_001));
    assertThat(three).extracting(List::size).containsExactly(5_000, 5_000, 1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — le découpage de 12 000 clés ne perd, ne répète et ne réordonne aucune clé")
  void splitLosesNothing() {
    List<String> all = keys(12_000);
    List<String> back = new ArrayList<>();
    StorageKeys.split(all).forEach(back::addAll);
    assertThat(back).containsExactlyElementsOf(all);
  }

  @Test
  @DisplayName("SC-TRASH-018 — messages() enchaîne collecte, déduplication et découpage")
  void messages() {
    List<AttachmentFileKeys> rows = new ArrayList<>();
    for (int i = 0; i < 5_001; i++) {
      rows.add(row(i, "k" + i, "k" + i, "")); // doublon miniature = original
    }
    List<List<String>> messages = StorageKeys.messages(rows);
    assertThat(messages).extracting(List::size).containsExactly(5_000, 1);
  }
}
