package com.taskora.imports.adapter.json;

/**
 * Décodage JSON d'un export, partagé par le web et la commande en ligne (I-ADR-13 point 5) :
 * sémantique de {@code json_decode} (I-ADR-1 point 5) et borne de jetons d'I-ADR-11.
 *
 * <p>Squelette de signature (lot TI) : à remplir par le lot CI1.
 */
public final class ExportJson {
  private ExportJson() {}

  /**
   * Décode un export.
   *
   * @param content octets reçus
   * @return objet ({@code Map}) ou tableau ({@code List}) sous forme neutre
   * @throws com.taskora.imports.domain.model.ImportValidationException {@code JSON invalide.}
   */
  public static Object decode(byte[] content) {
    throw new UnsupportedOperationException("Lot CI1 : ExportJson.decode");
  }
}
