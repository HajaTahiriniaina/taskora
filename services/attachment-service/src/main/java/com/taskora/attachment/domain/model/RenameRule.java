package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Renommage (AF11) : {@code ApiController::requireString} puis {@code AttachmentController::rename}
 * et {@code Attachment::setName}, parité stricte par défaut (A-ATT-10, DV-8), troncature comprise.
 */
public final class RenameRule {
  private RenameRule() {}

  /**
   * Applique la règle.
   *
   * @param oldName nom actuel
   * @param rawName valeur JSON de {@code name} (chaîne, nombre, booléen, liste, table) ou nul si
   *     absente ou {@code null}
   * @return nom final ou refus
   */
  public static RenameResult apply(String oldName, @Nullable Object rawName) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
