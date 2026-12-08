package com.taskora.board.domain.model;

import java.util.Optional;

/**
 * Date d'une valeur de champ (H2, B-ADR-15 point 9), analysée à la main (aucun analyseur permissif)
 * : {@code AAAA-MM-JJ} ou date-heure RFC 3339 {@code AAAA-MM-JJTHH:MM[:SS[.f{1,9}]](Z|±HH:MM)}
 * ({@code T} et {@code Z} majuscules, heures 00–23, minutes et secondes 00–59, décalage ±00:00 à
 * ±23:59), date de calendrier valide (grégorien proleptique). La date retenue est celle
 * <b>écrite</b>, sans conversion de fuseau.
 *
 * @param year année (0 à 9999)
 * @param month mois (1 à 12)
 * @param day jour du mois
 */
public record CustomValueDate(int year, int month, int day) {
  private static final int DATE_LENGTH = 10;
  private static final int MAX_FRACTION = 9;
  private static final int HOURS = 23;
  private static final int MINUTES = 59;
  private static final int FEBRUARY = 2;

  /**
   * Analyse une chaîne.
   *
   * @param text valeur reçue
   * @return date, ou vide si la chaîne sort de la grammaire ou désigne une date impossible
   */
  public static Optional<CustomValueDate> parse(String text) {
    if (text.length() < DATE_LENGTH
        || text.charAt(4) != '-'
        || text.charAt(7) != '-'
        || !digits(text, 0, 4)
        || !digits(text, 5, 7)
        || !digits(text, 8, 10)) {
      return Optional.empty();
    }
    int year = number(text, 0, 4);
    int month = number(text, 5, 7);
    int day = number(text, 8, 10);
    if (month < 1 || month > 12 || day < 1 || day > daysIn(year, month)) {
      return Optional.empty();
    }
    if (text.length() > DATE_LENGTH && !validTime(text, DATE_LENGTH)) {
      return Optional.empty();
    }
    return Optional.of(new CustomValueDate(year, month, day));
  }

  /** {@code THH:MM[:SS[.f{1,9}]](Z|±HH:MM)} à partir de {@code i}, jusqu'au bout de la chaîne. */
  private static boolean validTime(String t, int start) {
    int i = start;
    if (t.charAt(i) != 'T' || !twoDigits(t, i + 1, HOURS) || at(t, i + 3) != ':') {
      return false;
    }
    if (!twoDigits(t, i + 4, MINUTES)) {
      return false;
    }
    i += 6;
    if (at(t, i) == ':') {
      if (!twoDigits(t, i + 1, MINUTES)) {
        return false;
      }
      i += 3;
      if (at(t, i) == '.') {
        int digits = 0;
        i++;
        while (i < t.length() && isDigit(t.charAt(i))) {
          i++;
          digits++;
        }
        if (digits < 1 || digits > MAX_FRACTION) {
          return false;
        }
      }
    }
    char zone = at(t, i);
    if (zone == 'Z') {
      return i + 1 == t.length();
    }
    if (zone != '+' && zone != '-') {
      return false;
    }
    return twoDigits(t, i + 1, HOURS)
        && at(t, i + 3) == ':'
        && twoDigits(t, i + 4, MINUTES)
        && i + 6 == t.length();
  }

  private static boolean twoDigits(String t, int i, int max) {
    return i + 2 <= t.length() && digits(t, i, i + 2) && number(t, i, i + 2) <= max;
  }

  private static boolean digits(String t, int from, int to) {
    for (int i = from; i < to; i++) {
      if (!isDigit(t.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static int number(String t, int from, int to) {
    int n = 0;
    for (int i = from; i < to; i++) {
      n = n * 10 + (t.charAt(i) - '0');
    }
    return n;
  }

  private static char at(String t, int i) {
    return i < t.length() ? t.charAt(i) : '\0';
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  private static int daysIn(int year, int month) {
    return switch (month) {
      case FEBRUARY -> leap(year) ? 29 : 28;
      case 4, 6, 9, 11 -> 30;
      default -> 31;
    };
  }

  private static boolean leap(int year) {
    return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
  }

  /**
   * Texte stocké ({@code format('Y-m-d')}).
   *
   * @return {@code AAAA-MM-JJ}
   */
  public String iso() {
    return pad(year, 4) + "-" + pad(month, 2) + "-" + pad(day, 2);
  }

  /**
   * Texte affiché ({@code format('d/m/Y')}).
   *
   * @return {@code JJ/MM/AAAA}
   */
  public String display() {
    return pad(day, 2) + "/" + pad(month, 2) + "/" + pad(year, 4);
  }

  private static String pad(int value, int width) {
    String s = Integer.toString(value);
    return "0".repeat(Math.max(0, width - s.length())) + s;
  }
}
