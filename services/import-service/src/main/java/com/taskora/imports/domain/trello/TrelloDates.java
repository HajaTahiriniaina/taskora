package com.taskora.imports.domain.trello;

import java.time.Instant;
import java.time.ZoneId;

/** Dates de l'export vers heure murale {@code yyyy-MM-dd HH:mm:ss} (I-ADR-3 point 2). */
public final class TrelloDates {
  private TrelloDates() {}

  /**
   * {@code TrelloImporter::dateFromId} : horodatage des 8 premiers hexadécimaux minuscules de
   * l'identifiant, sinon maintenant ; rendu en heure murale du fuseau historique.
   *
   * @param id identifiant Trello
   * @param zone fuseau historique
   * @param now instant courant
   * @return heure murale
   */
  public static String dateFromId(String id, ZoneId zone, Instant now) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  /**
   * {@code new DateTimeImmutable($text)} puis écriture Doctrine : les chiffres de la date lue (avec
   * {@code Z} ou décalage : ceux du texte, sans conversion ; sans décalage : fuseau historique,
   * heure inexistante décalée vers l'avant).
   *
   * @param text date de l'export
   * @param zone fuseau historique
   * @return heure murale
   * @throws com.taskora.imports.domain.model.ImportValidationException date illisible (EI2, ID3)
   */
  public static String wallTime(String text, ZoneId zone) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
