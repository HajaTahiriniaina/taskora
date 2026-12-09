package com.taskora.attachment.domain.model;

/**
 * Affinage du type MIME par l'extension finale (Q-T0-1 = b, A-ATT-16) : règle pure, livrée en T1,
 * branchée en T2. Squelette de T1.
 */
public final class MimeRefinement {
  private MimeRefinement() {}

  /**
   * Affine un type générique.
   *
   * @param detected type brut détecté (Tika)
   * @param finalExtension extension finale du nom ou de la clé, sans le point (casse indifférente)
   * @return type affiné, ou {@code detected} inchangé
   */
  public static String refine(String detected, String finalExtension) {
    throw new UnsupportedOperationException("T1 : MimeRefinement.refine");
  }
}
