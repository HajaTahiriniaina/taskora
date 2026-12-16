package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Renommage corrigé de T2 (DV-15, D-ATT-7 = a) : {@code /}, {@code \} et NUL retirés avant le
 * {@code trim}, puis {@link RenameRule} (parité).
 */
public final class CorrectedRenameRule {
  private CorrectedRenameRule() {}

  /**
   * Applique la règle.
   *
   * @param oldName nom actuel
   * @param rawName valeur brute de {@code name} (nulle si absente)
   * @return nouveau nom ou refus
   */
  public static RenameResult apply(String oldName, @Nullable Object rawName) {
    if (rawName instanceof String s) {
      return RenameRule.apply(oldName, s.replace("\0", "").replace("/", "").replace("\\", ""));
    }
    return RenameRule.apply(oldName, rawName);
  }
}
