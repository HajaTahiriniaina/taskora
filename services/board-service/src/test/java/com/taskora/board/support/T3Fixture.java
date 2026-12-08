package com.taskora.board.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * Identifiants du jeu de la tranche T3 ({@code fixtures/board-t3.sql}, chargé par-dessus {@code
 * board-reference.sql} et {@code board-t2.sql} par {@link T3ApiTestBase}). Données synthétiques ;
 * l'en-tête du fichier SQL décrit chaque ligne.
 *
 * <p>Rôles du tableau {@link #BOARD} : {@link Fixture#ALICE} owner, {@link Fixture#BRUNO} admin,
 * {@link Fixture#CARLA} et {@link Fixture#MARC} members ; {@link Fixture#NADIA} non-membre. Tableau
 * {@link #BOARD_B} : {@link Fixture#EVE} owner, {@link Fixture#DORA} member (Alice n'y est pas).
 * Tableau {@link #BOARD_TRASHED} : dans la corbeille (Alice owner, Carla member).
 */
public final class T3Fixture {
  private T3Fixture() {}

  /** Charge {@code fixtures/board-t3.sql} (sans rien vider). */
  public static void load() {
    try (Connection c = BoardDatabase.rootConnection()) {
      ScriptUtils.executeSqlScript(c, new ClassPathResource("fixtures/board-t3.sql"));
    } catch (SQLException e) {
      throw new IllegalStateException("chargement du jeu de la tranche T3 impossible", e);
    }
  }

  // ------------------------------------------------------------------ tableaux, listes

  public static final int BOARD = 41001;
  public static final int BOARD_B = 41002;
  public static final int BOARD_TRASHED = 41003;

  public static final int LIST_OPEN = 41201;
  public static final int LIST_TRASHED = 41202;
  public static final int LIST_B = 41203;
  public static final int LIST_IN_TRASHED_BOARD = 41204;

  // ------------------------------------------------------------------ cartes

  /** Les 10 cartes portant l'étiquette {@link #LABEL_E} et une valeur du champ {@link #FIELD_F}. */
  public static final List<Integer> CARDS_E_F =
      List.of(41301, 41302, 41303, 41304, 41305, 41306, 41307, 41308, 41309, 41310);

  /** Porte aussi les valeurs héritées 12.5 (Estimation), false (Validé), a1b2c3d4 (Client). */
  public static final int CARD_1 = 41301;

  /** Valeur héritée 1000.0 (Estimation). */
  public static final int CARD_2 = 41302;

  /** Valeur héritée 1.0e+20 (Estimation). */
  public static final int CARD_3 = 41303;

  /** Checklist de 3 éléments : 41701 « Un » (0), 41702 « Deux » (1, fait), 41703 « Trois » (2). */
  public static final int CARD_CHECKLIST = 41311;

  public static final int ITEM_ONE = 41701;
  public static final int ITEM_TWO = 41702;
  public static final int ITEM_THREE = 41703;

  /** Checklist héritée à positions en doublon (E25) ; ordre (position, id) attendu. */
  public static final int CARD_LEGACY_CHECKLIST = 41312;

  public static final List<Integer> LEGACY_CHECKLIST_ORDER = List.of(41705, 41704, 41706, 41707);

  /** Carte sans valeur ni checklist. */
  public static final int CARD_BLANK = 41313;

  /** Carte archivée (checklist 41708) : reste modifiable (§1.3). */
  public static final int CARD_ARCHIVED = 41314;

  public static final int ITEM_OF_ARCHIVED_CARD = 41708;

  /** Carte dans la corbeille (checklist 41709). */
  public static final int CARD_TRASHED = 41315;

  public static final int ITEM_OF_TRASHED_CARD = 41709;

  /** Carte d'une liste dans la corbeille (checklist 41710). */
  public static final int CARD_IN_TRASHED_LIST = 41316;

  public static final int ITEM_OF_CARD_IN_TRASHED_LIST = 41710;

  /** Carte du tableau B (checklist 41711). */
  public static final int CARD_B = 41317;

  public static final int ITEM_OF_BOARD_B = 41711;

  /** Carte du tableau dans la corbeille (checklist 41712). */
  public static final int CARD_IN_TRASHED_BOARD = 41318;

  public static final int ITEM_OF_TRASHED_BOARD = 41712;

  /** Valeurs héritées de chaque type écrites par Symfony ; étiquette {@link #LABEL_URGENT}. */
  public static final int CARD_LEGACY_VALUES = 41319;

  // ------------------------------------------------------------------ étiquettes

  /** « E t3 », #ef4444, sur les 10 cartes {@link #CARDS_E_F}. */
  public static final int LABEL_E = 41401;

  /** « Urgent t3 », #f97316, sur {@link #CARD_LEGACY_VALUES}. */
  public static final int LABEL_URGENT = 41402;

  public static final int LABEL_B = 41403;
  public static final int LABEL_TRASHED_BOARD = 41404;

  // ------------------------------------------------------------------ champs (tableau BOARD)

  /** F : « Notes », text, position 0, 10 valeurs ({@code "note 1"} … {@code "note 10"}). */
  public static final int FIELD_F = 41501;

  /** « Estimation », number, position 1. */
  public static final int FIELD_NUMBER = 41502;

  /** « Échéance client », date, position 2, non affiché sur la carte. */
  public static final int FIELD_DATE = 41503;

  /** « Validé », checkbox, position 3. */
  public static final int FIELD_CHECKBOX = 41504;

  /**
   * « Client », select, position 4 : options a1b2c3d4 (Société), dup (Premier), dup (Second), ""
   * (Vide), opt_é (Étiquette é) ; valeur orpheline zz9 sur {@link #CARD_LEGACY_VALUES}.
   */
  public static final int FIELD_SELECT = 41505;

  /** « Lien », url, position 5. */
  public static final int FIELD_URL = 41506;

  /** « Région », select à options non ASCII (rég, 漢), position 5 (doublon hérité). */
  public static final int FIELD_SELECT_NON_ASCII = 41507;

  /** « Commentaire », text, position 6 (plus grande position : prochain champ en 7). */
  public static final int FIELD_TEXT = 41510;

  /** Prochaine position de champ du tableau (max + 1, E25 corrigé). */
  public static final int NEXT_FIELD_POSITION = 7;

  /** Champ du tableau B (H5). */
  public static final int FIELD_B = 41508;

  /** Champ du tableau dans la corbeille. */
  public static final int FIELD_TRASHED_BOARD = 41509;

  /** Champs du tableau dans l'ordre de lecture (position, id). */
  public static final List<Integer> FIELDS_IN_ORDER =
      List.of(41501, 41502, 41503, 41504, 41505, 41506, 41507, 41510);

  /** Options de {@link #FIELD_SELECT} telles que stockées (R5). */
  public static final String SELECT_OPTIONS_STORED =
      "[{\"id\":\"a1b2c3d4\",\"label\":\"Soci\\u00e9t\\u00e9\",\"color\":\"#94a3b8\"},"
          + "{\"id\":\"dup\",\"label\":\"Premier\",\"color\":\"#94a3b8\"},"
          + "{\"id\":\"dup\",\"label\":\"Second\",\"color\":\"#94a3b8\"},"
          + "{\"id\":\"\",\"label\":\"Vide\",\"color\":\"#94a3b8\"},"
          + "{\"id\":\"opt_\\u00e9\",\"label\":\"\\u00c9tiquette \\u00e9\",\"color\":\"#94a3b8\"}]";

  // ------------------------------------------------------------------ inexistants

  /** Identifiant inexistant (étiquette, champ, carte, élément), entier valide. */
  public static final int MISSING = 8_888_888;
}
