package com.taskora.attachment.domain.model;

/** Équivalent d'{@code AsciiSlugger::slug} sans locale (A-ATT-4 point 3). */
public interface Slugger {
  /**
   * Translittère et remplace tout ce qui n'est pas {@code [A-Za-z0-9]} par {@code -}.
   *
   * @param input texte
   * @return slug (casse conservée)
   */
  String slug(String input);
}
