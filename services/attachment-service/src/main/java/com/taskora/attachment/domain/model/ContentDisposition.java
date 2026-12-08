package com.taskora.attachment.domain.model;

/** {@code HeaderUtils::makeDisposition} de Symfony 8.1, refus compris (A-ATT-4 point 4). */
public final class ContentDisposition {
  private ContentDisposition() {}

  /**
   * Construit l'en-tête.
   *
   * @param disposition {@code inline} ou {@code attachment}
   * @param filename nom affiché
   * @param fallback nom de repli ASCII
   * @return valeur de l'en-tête
   * @throws IllegalArgumentException mêmes refus et mêmes messages que Symfony
   */
  public static String make(String disposition, String filename, String fallback) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
