package com.taskora.board.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * Identifiants du jeu de la tranche T5 ({@code fixtures/board-t5.sql}, chargé par-dessus {@code
 * board-reference.sql} par {@link T5ApiTestBase}). Données synthétiques ; l'en-tête du fichier SQL
 * décrit chaque ligne.
 *
 * <p>Rôles du tableau {@link #BOARD} : {@link Fixture#ALICE} owner, {@link Fixture#BRUNO} admin,
 * {@link Fixture#CARLA} et {@link Fixture#MARC} members ; {@link Fixture#NADIA} non-membre. Tableau
 * {@link #BOARD_B} : {@link Fixture#EVE} owner, {@link Fixture#DORA} member.
 */
public final class T5Fixture {
  private T5Fixture() {}

  /** Charge {@code fixtures/board-t5.sql} (sans rien vider). */
  public static void load() {
    try (Connection c = BoardDatabase.rootConnection()) {
      ScriptUtils.executeSqlScript(c, new ClassPathResource("fixtures/board-t5.sql"));
    } catch (SQLException e) {
      throw new IllegalStateException("chargement du jeu de la tranche T5 impossible", e);
    }
  }

  /** Marqueur des contenus de la tranche (absent de tout journal {@code INFO}, SC-BOARD-026). */
  public static final String SECRET_MARK = "t5-secret-";

  // ------------------------------------------------------------------ tableaux, listes

  public static final int BOARD = 52101;
  public static final int BOARD_B = 52102;

  /**
   * Dans la corbeille, avec une liste vivante (52204), une carte vivante et une dans la corbeille.
   */
  public static final int BOARD_TRASHED = 52103;

  /**
   * Dans la corbeille, avec une liste (52205) et une carte (52310) elles-mêmes dans la corbeille.
   */
  public static final int BOARD_TRASHED_2 = 52104;

  public static final int LIST_OPEN = 52201;

  /** Dans la corbeille : contient {@link #CARD_LIVE_IN_TRASHED_LIST} et deux autres cartes. */
  public static final int LIST_TRASHED = 52202;

  public static final int LIST_B = 52203;
  public static final int LIST_OF_TRASHED_BOARD = 52204;
  public static final int LIST_TRASHED_IN_TRASHED_BOARD = 52205;

  // ------------------------------------------------------------------ cartes

  /** Dans la corbeille ; pièces jointes 52501 à 52503, couverture 52501. */
  public static final int CARD_TRASHED = 52301;

  /** Vivante, jamais purgée. */
  public static final int CARD_LIVE = 52302;

  /** Dans la corbeille, sans pièce jointe. */
  public static final int CARD_TRASHED_NO_FILES = 52303;

  /** Dans la corbeille, tableau B. */
  public static final int CARD_B = 52304;

  public static final int CARD_LIVE_IN_TRASHED_LIST = 52305;
  public static final int CARD_ARCHIVED_IN_TRASHED_LIST = 52306;
  public static final int CARD_TRASHED_IN_TRASHED_LIST = 52307;
  public static final int CARD_LIVE_IN_TRASHED_BOARD = 52308;
  public static final int CARD_TRASHED_IN_TRASHED_BOARD = 52309;
  public static final int CARD_IN_TRASHED_BOARD_2 = 52310;

  /** Dans la corbeille ; clés '' et '0' seulement. */
  public static final int CARD_EMPTY_KEYS = 52311;

  // ------------------------------------------------------------------ clés de stockage

  private static String key(int n, String suffix) {
    return "2026/12/52a" + String.format("%029x", n) + suffix;
  }

  public static final String KEY_PHOTO = key(1, ".png");
  public static final String KEY_THUMB = key(2, ".png");
  public static final String KEY_PREVIEW = key(3, ".png");
  public static final String KEY_PLAN = key(4, "/plan.pdf");
  public static final String KEY_LIST_LIVE = key(5, "/a.pdf");
  public static final String KEY_LIST_TRASHED = key(6, "/b.pdf");
  public static final String KEY_LIST_ARCHIVED = key(7, "/c.pdf");
  public static final String KEY_LIVE = key(8, "/live.pdf");
  public static final String KEY_BOARD_B = key(9, ".png");
  public static final String KEY_PHOTO_BIS = key(11, ".png");
  public static final String KEY_SHARED_THUMB_OWNER = key(12, ".png");

  /** Clés de la carte {@link #CARD_TRASHED}, dans l'ordre attendu du message. */
  public static final List<String> KEYS_OF_TRASHED_CARD =
      List.of(KEY_PHOTO, KEY_THUMB, KEY_PREVIEW, KEY_PLAN, KEY_PHOTO_BIS);

  // ------------------------------------------------------------------ dates

  public static final ZoneId PARIS = ZoneId.of("Europe/Paris");

  /** Seuil de la purge planifiée à {@link Fixture#NOW} (heure d'hiver, sans cas limite). */
  public static LocalDateTime bound() {
    return LocalDateTime.ofInstant(Fixture.NOW, PARIS)
        .truncatedTo(ChronoUnit.SECONDS)
        .minusDays(30);
  }

  /**
   * Antidate {@code deleted_at} d'un élément de {@code minutes} avant le seuil (négatif : après).
   */
  public static void trashedBeforeBound(String table, int id, long minutes) {
    BoardDatabase.rootExecute(
        "UPDATE taskora.`" + table + "` SET deleted_at = ? WHERE id = ?",
        bound().minusMinutes(minutes),
        id);
  }

  /** Remet {@code deleted_at} à {@code NULL}. */
  public static void restore(String table, int id) {
    BoardDatabase.rootExecute(
        "UPDATE taskora.`" + table + "` SET deleted_at = NULL WHERE id = ?", id);
  }
}
