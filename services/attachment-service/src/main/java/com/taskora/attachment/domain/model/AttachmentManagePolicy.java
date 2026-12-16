package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/** Garde E3 (DV-16) : auteur ou gestionnaire (A-ATT-19 point 5). */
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
    if (role == null) {
      return false;
    }
    return (uploaderId != null && uploaderId.longValue() == callerId)
        || "owner".equals(role)
        || "admin".equals(role);
  }
}
