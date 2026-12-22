package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportValidationException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Dates de l'export vers heure murale {@code yyyy-MM-dd HH:mm:ss} (I-ADR-3 point 2). */
public final class TrelloDates {
  private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
  private static final Pattern ID_TIMESTAMP = Pattern.compile("^([0-9a-f]{8})");
  private static final Pattern ISO =
      Pattern.compile(
          "([0-9]{4})-([0-9]{2})-([0-9]{2})"
              + "(?:[T ]([0-9]{2}):([0-9]{2})(?::([0-9]{2})(?:\\.[0-9]+)?)?"
              + "([Zz]|[+-][0-9]{2}(?::?[0-9]{2})?)?)?");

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
    Matcher hex = ID_TIMESTAMP.matcher(id);
    Instant instant =
        hex.find() ? Instant.ofEpochSecond(Long.parseLong(String.valueOf(hex.group(1)), 16)) : now;
    return wall(instant, zone);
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
    Matcher m = ISO.matcher(PhpString.trim(text));
    if (!m.matches()) {
      throw ImportValidationException.notAnExport();
    }
    int day = number(m.group(3));
    if (day < 1 || day > 31) {
      throw ImportValidationException.notAnExport();
    }
    try {
      // Comme PHP, « 2026-02-30 » déborde sur le mois suivant.
      LocalDate date = LocalDate.of(number(m.group(1)), number(m.group(2)), 1).plusDays(day - 1L);
      LocalDateTime read =
          date.atTime(LocalTime.of(number(m.group(4)), number(m.group(5)), number(m.group(6))));
      LocalDateTime written = m.group(7) == null ? read.atZone(zone).toLocalDateTime() : read;
      return WALL.format(written);
    } catch (DateTimeException e) {
      throw ImportValidationException.notAnExport();
    }
  }

  /** Instant en heure murale du fuseau historique, secondes entières. */
  static String wall(Instant instant, ZoneId zone) {
    return WALL.format(LocalDateTime.ofInstant(instant, zone));
  }

  private static int number(@Nullable String digits) {
    return digits == null ? 0 : Integer.parseInt(digits);
  }
}
