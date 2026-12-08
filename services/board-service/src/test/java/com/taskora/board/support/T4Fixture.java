package com.taskora.board.support;

import java.sql.Connection;
import java.sql.SQLException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * Identifiants du jeu de la tranche T4 ({@code fixtures/board-t4.sql}, chargé par-dessus {@code
 * board-reference.sql} et {@code board-t2.sql} par {@link T4ApiTestBase}). Données synthétiques ;
 * l'en-tête du fichier SQL décrit chaque ligne. Les contenus de commentaire portent le marqueur
 * {@link #SECRET_MARK} (jamais en {@code INFO}, SC-BOARD-026).
 *
 * <p>Rôles du tableau {@link #BOARD} : {@link Fixture#ALICE} owner, {@link Fixture#BRUNO} admin,
 * {@link Fixture#CARLA}, {@link Fixture#MARC}, {@link #DAN}, {@link #DAN_MARTIN}, {@link #ELODIE}
 * members ; {@link Fixture#NADIA} non-membre. Tableau {@link #BOARD_B} : {@link Fixture#EVE} owner,
 * {@link Fixture#DORA} member. Tableau {@link #BOARD_TRASHED} : dans la corbeille.
 */
public final class T4Fixture {
  private T4Fixture() {}

  /** Charge {@code fixtures/board-t4.sql} (sans rien vider). */
  public static void load() {
    try (Connection c = BoardDatabase.rootConnection()) {
      ScriptUtils.executeSqlScript(c, new ClassPathResource("fixtures/board-t4.sql"));
    } catch (SQLException e) {
      throw new IllegalStateException("chargement du jeu de la tranche T4 impossible", e);
    }
  }

  /** Marqueur des contenus de commentaire (absent de tout journal {@code INFO}). */
  public static final String SECRET_MARK = "t4-secret-";

  // ------------------------------------------------------------------ utilisateurs

  public static final int DAN = 42001;
  public static final String DAN_EMAIL = "dan@exemple.test";
  public static final int DAN_MARTIN = 42002;
  public static final String DAN_MARTIN_EMAIL = "dan.martin@exemple.test";
  public static final int ELODIE = 42003;
  public static final String ELODIE_EMAIL = "elodie@exemple.test";

  // ------------------------------------------------------------------ tableaux, listes

  public static final int BOARD = 42101;
  public static final String BOARD_TITLE = "Tableau T4 « Commentaires »";
  public static final int BOARD_B = 42102;
  public static final int BOARD_TRASHED = 42103;

  public static final int LIST_OPEN = 42201;
  public static final int LIST_TRASHED = 42202;

  // ------------------------------------------------------------------ cartes

  /** Créée par Bruno, assignée à Carla et Marc. */
  public static final int CARD = 42301;

  public static final String CARD_TITLE = "Carte T4 « été »";

  /** Créateur NULL, sans assigné. */
  public static final int CARD_NO_CREATOR = 42302;

  /** Créée par Alice, sans assigné. */
  public static final int CARD_BY_ALICE = 42303;

  /** Archivée : commentable. */
  public static final int CARD_ARCHIVED = 42304;

  public static final int CARD_TRASHED = 42305;
  public static final int CARD_IN_TRASHED_LIST = 42306;
  public static final int CARD_B = 42307;
  public static final int CARD_IN_TRASHED_BOARD = 42308;

  /** Commentaires hérités écrits par Symfony et pièces jointes de commentaire. */
  public static final int CARD_LEGACY = 42309;

  /** Carte vierge (écritures des tests). */
  public static final int CARD_BLANK = 42310;

  // ------------------------------------------------------------------ commentaires

  /** Carla, sur {@link #CARD}. */
  public static final int COMMENT_CARLA = 42401;

  /** Texte hérité sans HTML (Marc). */
  public static final int COMMENT_TEXT = 42402;

  /** Markdown hérité (Alice). */
  public static final int COMMENT_MARKDOWN = 42403;

  /** Auteur externe Trello Bob (author = Alice). */
  public static final int COMMENT_EXTERNAL = 42404;

  public static final String EXTERNAL_AUTHOR = "Trello Bob";

  /** Carla, avec les pièces jointes {@link #ATT_PHOTO} (couverture) et {@link #ATT_PLAN}. */
  public static final int COMMENT_FILES = 42405;

  /** Bruno, sur la carte archivée. */
  public static final int COMMENT_ON_ARCHIVED = 42406;

  public static final int COMMENT_ON_TRASHED_CARD = 42407;
  public static final int COMMENT_IN_TRASHED_LIST = 42408;
  public static final int COMMENT_BOARD_B = 42409;
  public static final int COMMENT_IN_TRASHED_BOARD = 42410;

  /** Dan, sur {@link #CARD}. */
  public static final int COMMENT_DAN = 42411;

  // ------------------------------------------------------------------ pièces jointes, stockage

  /** photo.png du commentaire {@link #COMMENT_FILES}, couverture de {@link #CARD_LEGACY}. */
  public static final int ATT_PHOTO = 42501;

  /**
   * plan.pdf du commentaire {@link #COMMENT_FILES}, liée au fichier Trello {@link #TRELLO_FILE}.
   */
  public static final int ATT_PLAN = 42502;

  /** Pièce jointe hors commentaire, clé {@link #KEY_KNOWN}. */
  public static final int ATT_KNOWN = 42503;

  /** Pièce jointe hors commentaire, clé {@link #KEY_REPORT}. */
  public static final int ATT_REPORT = 42504;

  public static final int TRELLO_FILE = 42601;

  public static final String KEY_PHOTO = "2026/12/42a0000000000000000000000000c501.png";
  public static final String KEY_PLAN = "2026/12/42a0000000000000000000000000c502/plan.pdf";

  /** Clé connue (sur une autre carte). */
  public static final String KEY_KNOWN = "2026/12/42a0000000000000000000000000c503/connu.pdf";

  /** Clé connue dont {@link #KEY_REPORT_OTHER_CASE} ne diffère que par la casse. */
  public static final String KEY_REPORT = "2026/12/42a0000000000000000000000000c504/Rapport.pdf";

  public static final String KEY_REPORT_OTHER_CASE =
      "2026/12/42a0000000000000000000000000c504/rapport.pdf";

  /**
   * Clé de téléversement synthétique {@code 2026/12/<32 hexadécimaux>/<nom>} (jamais connue du
   * jeu).
   */
  public static String fileKey(int n, String name) {
    return "2026/12/" + String.format("%032x", 0x7b0000 + n) + "/" + name;
  }

  /** Clé d'image synthétique {@code 2026/12/<32 hexadécimaux>.png}. */
  public static String imageKey(int n) {
    return "2026/12/" + String.format("%032x", 0x7c0000 + n) + ".png";
  }
}
