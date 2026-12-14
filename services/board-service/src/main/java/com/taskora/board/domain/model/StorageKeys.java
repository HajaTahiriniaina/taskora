package com.taskora.board.domain.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Clés de stockage à libérer après une purge (B-ADR-17 point 4, SC-TRASH-018) : exclusion de {@code
 * NULL}, {@code ''} et {@code '0'} (comme {@code array_filter}), déduplication par égalité de
 * chaînes (première occurrence), ordre stable (id de pièce jointe, puis original, miniature,
 * aperçu), blocs de 5 000 au plus.
 */
public final class StorageKeys {
  /** Contrat {@code maxItems} de {@code StorageKeysReleased}. */
  public static final int MAX_PER_MESSAGE = 5_000;

  private StorageKeys() {}

  /**
   * Clés distinctes non vides, dans l'ordre des lignes.
   *
   * @param rows lignes {@code attachment} lues, par id croissant
   * @return clés à libérer
   */
  public static List<String> collect(List<AttachmentFileKeys> rows) {
    Set<String> distinct = new LinkedHashSet<>();
    for (AttachmentFileKeys row : rows) {
      addIfUsable(distinct, row.original());
      addIfUsable(distinct, row.thumbnail());
      addIfUsable(distinct, row.preview());
    }
    return List.copyOf(distinct);
  }

  private static void addIfUsable(Set<String> into, @Nullable String key) {
    if (key != null && !key.isEmpty() && !"0".equals(key)) {
      into.add(key);
    }
  }

  /**
   * Découpe en blocs de {@link #MAX_PER_MESSAGE} clés au plus, dans l'ordre.
   *
   * @param keys clés distinctes
   * @return un bloc par message
   */
  public static List<List<String>> split(List<String> keys) {
    List<List<String>> blocks = new ArrayList<>();
    for (int from = 0; from < keys.size(); from += MAX_PER_MESSAGE) {
      int to = Math.min(keys.size(), from + MAX_PER_MESSAGE);
      blocks.add(List.copyOf(keys.subList(from, to)));
    }
    return List.copyOf(blocks);
  }

  /**
   * {@link #split} de {@link #collect}.
   *
   * @param rows lignes {@code attachment} lues
   * @return un bloc par message ({@code []} sans clé)
   */
  public static List<List<String>> messages(List<AttachmentFileKeys> rows) {
    return split(collect(rows));
  }
}
