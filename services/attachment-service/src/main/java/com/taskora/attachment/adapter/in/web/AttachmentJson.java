package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.domain.model.AttachmentView;
import com.taskora.attachment.domain.model.PhpJsonEncoder;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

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
    Map<String, @Nullable Object> json = new LinkedHashMap<>();
    json.put("id", view.id());
    json.put("name", view.name());
    json.put("url", view.url());
    json.put("mime", view.mime());
    json.put("size", view.size());
    json.put("image", view.image());
    json.put("thumbUrl", view.thumbUrl());
    json.put("ext", view.ext());
    json.put("commentId", view.commentId());
    json.put("uploader", uploader(view.uploader()));
    json.put("createdAt", view.createdAt());
    return PhpJsonEncoder.encode(json);
  }

  private static @Nullable Map<String, Object> uploader(@Nullable UserSummaryRow user) {
    if (user == null) {
      return null;
    }
    Map<String, Object> json = new LinkedHashMap<>();
    json.put("id", user.id());
    json.put("name", user.name());
    json.put("email", user.email());
    json.put("avatarColor", user.avatarColor());
    return json;
  }
}
