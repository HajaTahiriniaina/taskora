package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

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
  public Parsed parse(@Nullable Object json, long ownerId, List<KnownUser> known, Instant now) {
    if (!(json instanceof Map<?, ?> map)
        || map.get("name") == null
        || !isArray(map.get("lists"))
        || !isArray(map.get("cards"))) {
      throw ImportValidationException.notAnExport();
    }
    return new ExportAnalysis(ExportNode.object(json), ownerId, zone, now).run(known);
  }

  /** {@code is_array} : un objet vide vaut un tableau vide (I-ADR-11). */
  private static boolean isArray(@Nullable Object value) {
    return value instanceof List<?> || value instanceof Map<?, ?> map && map.isEmpty();
  }
}
