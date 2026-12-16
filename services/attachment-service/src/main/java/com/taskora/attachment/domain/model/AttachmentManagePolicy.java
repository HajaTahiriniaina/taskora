package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/** Garde E3 (DV-16) : auteur ou gestionnaire (A-ATT-19 point 5). Squelette de T2. */
public final class AttachmentManagePolicy {
  private AttachmentManagePolicy() {}

  /**
   * Dit si l'appelant peut renommer ou supprimer la pièce jointe.
   *
   * @param uploaderId auteur de la pièce jointe, nul s'il n'existe plus
   * @param callerId appelant
   * @param role rôle de l'appelant dans le tableau
   * @return vrai pour l'auteur, un {@code owner} ou un {@code admin}
   */
  public static boolean canManage(@Nullable Long uploaderId, long callerId, @Nullable String role) {
    throw new UnsupportedOperationException("T2 : AttachmentManagePolicy.canManage");
  }
}
