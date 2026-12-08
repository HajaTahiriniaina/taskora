package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.domain.model.AttachmentView;

/**
 * Représentation JSON d'une pièce jointe, même arbre que {@code new
 * JsonResponse(Presenter::attachment($a))} (SC-ATTACH-029).
 */
public final class AttachmentJson {
  private AttachmentJson() {}

  /**
   * Écrit le JSON.
   *
   * @param view représentation
   * @return texte JSON (11 champs, {@code uploader} {@code {id, name, email, avatarColor}} ou
   *     {@code null})
   */
  public static String write(AttachmentView view) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
