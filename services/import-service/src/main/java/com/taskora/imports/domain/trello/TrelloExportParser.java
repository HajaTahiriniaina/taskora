package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** Analyseur pur d'un export Trello (I-ADR-3) : validation de forme, puis normalisation. */
public final class TrelloExportParser {
  private final ZoneId zone;

  /**
   * Crée l'analyseur.
   *
   * @param zone fuseau historique ({@code LEGACY_ZONE})
   */
  public TrelloExportParser(ZoneId zone) {
    this.zone = zone;
  }

  /**
   * Commande et rapport (sans {@code cardLinks}).
   *
   * @param command commande {@code TrelloImportCommand/v1}
   * @param report rapport calculé par l'analyseur
   */
  public record Parsed(TrelloImportCommand command, ImportReport report) {}

  /**
   * Analyse un export déjà décodé (Map/List/String/Number/Boolean/null, flottants en {@code
   * BigDecimal}, doublons de clé : le dernier l'emporte).
   *
   * @param json export
   * @param ownerId importateur
   * @param known utilisateurs rapprochables, importateur en tête
   * @param now instant courant
   * @return commande et rapport
   * @throws com.taskora.imports.domain.model.ImportValidationException forme invalide (IF4, EI2)
   */
  public Parsed parse(Object json, long ownerId, List<KnownUser> known, Instant now) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
