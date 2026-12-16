package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-012 — garde E3 (D-ATT-6 = b, DV-16) : seuls l'auteur de la pièce jointe et les
 * gestionnaires ({@code owner}, {@code admin}) peuvent la renommer ou la supprimer ; une pièce sans
 * auteur ({@code uploader_id} nul) n'est gérée que par les gestionnaires.
 */
class AttachmentManagePolicyTest {
  @Test
  @DisplayName("SC-ATTACH-012 — l'auteur, même simple membre, peut gérer sa pièce")
  void authorCanManage() {
    assertThat(AttachmentManagePolicy.canManage(7L, 7L, "member")).isTrue();
  }

  @Test
  @DisplayName("SC-ATTACH-012 — owner et admin peuvent gérer la pièce d'un autre")
  void managersCanManage() {
    assertThat(AttachmentManagePolicy.canManage(7L, 8L, "owner")).isTrue();
    assertThat(AttachmentManagePolicy.canManage(7L, 8L, "admin")).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-012 — un membre ni auteur ni gestionnaire ne peut pas gérer la pièce d'un autre")
  void otherMemberCannotManage() {
    assertThat(AttachmentManagePolicy.canManage(7L, 8L, "member")).isFalse();
  }

  @Test
  @DisplayName("SC-ATTACH-012 — pièce sans auteur : gestionnaires seulement")
  void orphanAttachment() {
    assertThat(AttachmentManagePolicy.canManage(null, 8L, "member")).isFalse();
    assertThat(AttachmentManagePolicy.canManage(null, 8L, "owner")).isTrue();
    assertThat(AttachmentManagePolicy.canManage(null, 8L, "admin")).isTrue();
  }

  @Test
  @DisplayName("SC-ATTACH-012 — rôle inconnu : jamais gestionnaire")
  void unknownRoleIsNotAManager() {
    assertThat(AttachmentManagePolicy.canManage(7L, 8L, "viewer")).isFalse();
    assertThat(AttachmentManagePolicy.canManage(7L, 8L, "ADMIN")).isFalse();
    assertThat(AttachmentManagePolicy.canManage(7L, 8L, null)).isFalse();
  }
}
