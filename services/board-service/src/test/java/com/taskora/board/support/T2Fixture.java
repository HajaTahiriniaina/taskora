package com.taskora.board.support;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Identifiants du jeu de la tranche T2 ({@code fixtures/board-t2.sql}, chargé par-dessus {@code
 * board-reference.sql} par {@link T2ApiTestBase}). Données synthétiques. L'en-tête du fichier SQL
 * décrit chaque carte ; ici, les constantes à utiliser dans les tests.
 *
 * <p>Rôles du tableau {@link #BOARD} : {@link Fixture#ALICE} owner, {@link Fixture#BRUNO} admin,
 * {@link Fixture#CARLA} et {@link Fixture#MARC} members ; {@link Fixture#NADIA} et {@link
 * Fixture#DORA} non-membres. Tableau {@link #BOARD_B} : {@link Fixture#EVE} owner, {@link
 * Fixture#DORA} member (Alice n'y est pas).
 */
public final class T2Fixture {
  // ------------------------------------------------------------------ horloge

  /** Instant de référence (Fixture.NOW) en heure murale UTC, comme {@code card.due_date} (E31). */
  public static final LocalDateTime NOW_WALL = LocalDateTime.ofInstant(Fixture.NOW, ZoneOffset.UTC);

  // ------------------------------------------------------------------ tableaux

  /** Tableau T2 d'Alice : card_seq 175, listes 2201 à 2208. */
  public static final int BOARD = 2101;

  public static final String BOARD_TITLE = "Tableau T2 Alice";

  /** Tableau B : Alice n'est pas membre (Ève owner, Dora member), card_seq 3. */
  public static final int BOARD_B = 2102;

  /** Tableau importé : plus grand numéro 248, carte 3205 numérotée 249, card_seq 249. */
  public static final int BOARD_IMPORTED = 2103;

  public static final int BOARD_SEQ = 175;
  public static final int BOARD_IMPORTED_SEQ = 249;

  /** Tableau d'Alice déjà dans la corbeille (jeu de référence) : liste 207, carte 410. */
  public static final int TRASHED_BOARD = Fixture.OLD_TRASHED;

  public static final int TRASHED_BOARD_LIST = 207;
  public static final int TRASHED_BOARD_CARD = 410;

  // ------------------------------------------------------------------ rôles

  public static final int OWNER = Fixture.ALICE;
  public static final int ADMIN = Fixture.BRUNO;
  public static final int MEMBER = Fixture.CARLA;
  public static final int MEMBER_2 = Fixture.MARC;
  public static final int NON_MEMBER = Fixture.NADIA;
  public static final int NON_MEMBER_2 = Fixture.DORA;

  // ------------------------------------------------------------------ listes du tableau BOARD

  /** « À faire » : 3001 à 3005 ouvertes (positions 0 à 4) ; position de liste 0. */
  public static final int LIST_TODO = 2201;

  /** « En cours » : 28 cartes de filtres 3010 à 3037 ; position de liste 1. */
  public static final int LIST_FILTERS = 2202;

  /** « Terminé » : vide ; position de liste 2. */
  public static final int LIST_EMPTY = 2203;

  /** « Grande liste » : 75 cartes ouvertes dont 10 positions en doublon (SC-LIST-014). */
  public static final int LIST_BIG = 2204;

  /** Archivée, même tableau (« L4 » de SC-CARD-036) : cartes 3310, 3311 ouvertes, 3312 archivée. */
  public static final int LIST_ARCHIVED = 2205;

  /** Dans la corbeille : cartes 3320 à 3322 (positions 0 à 2 conservées), 3323 supprimée (−1). */
  public static final int LIST_TRASHED = 2206;

  /** Archivée au même instant que {@link #LIST_ARCHIVED} (tri des archives). */
  public static final int LIST_ARCHIVED_2 = 2207;

  /** Dans la corbeille au même instant que {@link #LIST_TRASHED} (tri de la corbeille). */
  public static final int LIST_TRASHED_2 = 2208;

  /**
   * Listes ouvertes : positions 0 à 3. Toutes les listes : 0 à 7 (création = 8, restauration = 4).
   */
  public static final List<Integer> OPEN_LISTS =
      List.of(LIST_TODO, LIST_FILTERS, LIST_EMPTY, LIST_BIG);

  public static final int NEXT_LIST_POSITION_ON_CREATE = 8;
  public static final int NEXT_LIST_POSITION_ON_RESTORE = 4;

  // ------------------------------------------------------------------ listes des autres tableaux

  /** « L2 » de SC-CARD-036 : liste ouverte d'un autre tableau (cartes 3101, 3102). */
  public static final int LIST_B_OPEN = 2211;

  /** « L3 » de SC-CARD-036 : liste archivée d'un autre tableau (carte 3103). */
  public static final int LIST_B_ARCHIVED = 2212;

  /** Liste du tableau importé (cartes 3201 à 3205). */
  public static final int LIST_IMPORT = 2221;

  // ------------------------------------------------------------------ cartes de la liste LIST_TODO

  /**
   * Carte riche : description HTML, assignée à Carla, étiquette Urgent, couverture image (5001), 4
   * pièces jointes, 3 commentaires, checklist 4/2, 12 entrées d'historique.
   */
  public static final int CARD_DETAIL = 3001;

  /** Description Markdown hérité, couleur de couverture, priorité low ; pièce jointe 5005. */
  public static final int CARD_B = 3002;

  /** Sans couverture ; image sans miniature 5006. */
  public static final int CARD_C = 3003;

  /** 75 entrées d'historique (SC-ACTIVITY-003), par groupes de 3 à la même seconde. */
  public static final int CARD_HISTORY_75 = 3004;

  public static final int CARD_E = 3005;

  /** Cartes ouvertes de LIST_TODO, dans l'ordre (position, id). */
  public static final List<Integer> TODO_OPEN = List.of(3001, 3002, 3003, 3004, 3005);

  /** Archivées (position −1, archivedAt 2026-11-10 puis 2026-11-12). */
  public static final int CARD_ARCHIVED_1 = 3006;

  public static final int CARD_ARCHIVED_2 = 3007;

  /** Dans la corbeille, supprimée par Alice (2026-11-24 09:00:00). */
  public static final int CARD_TRASHED = 3008;

  /** Archivée puis dans la corbeille (supprimée par Bruno, même instant que 3008). */
  public static final int CARD_ARCHIVED_AND_TRASHED = 3009;

  /** Carte ouverte de la liste archivée. */
  public static final int CARD_IN_ARCHIVED_LIST = 3310;

  /** Carte archivée dans la liste archivée (même archivedAt que 3007). */
  public static final int CARD_ARCHIVED_IN_ARCHIVED_LIST = 3312;

  /** Cartes ouvertes de la liste dans la corbeille (positions conservées 0 à 2). */
  public static final List<Integer> TRASHED_LIST_CARDS = List.of(3320, 3321, 3322);

  /** Carte supprimée avant sa liste (−1, deleted_by NULL). */
  public static final int CARD_TRASHED_BEFORE_LIST = 3323;

  // ------------------------------------------------------------------ cartes de filtres
  // (LIST_FILTERS)

  /** Titre « Paiement facture » (q=paiement : titre). */
  public static final int F_TITLE_PAIEMENT = 3010;

  /** Étiquette « paiement » (q=paiement : étiquette). */
  public static final int F_LABEL_PAIEMENT = 3011;

  /** Numéro 12 (q=#12 et q=12). */
  public static final int F_NUMBER_12 = 3012;

  /** Assignée à Marc (q=marc@exemple : e-mail d'assigné). */
  public static final int F_ASSIGNEE_MARC = 3013;

  /** Valeur de champ « paiement-v2 » (q=paiement : valeur JSON) ; assignées Carla et Marc. */
  public static final int F_FIELD_VALUE = 3014;

  /**
   * Assignée à Alice, Client acme, Bloquant true, échéance 2026-11-27 18:00:00 (jour), Urgent+Bug.
   */
  public static final int F_ACME_BLOCKING = 3015;

  /** Client globex, Bloquant true, achevée. */
  public static final int F_GLOBEX_BLOCKING = 3016;

  /** Client « opt_é » (encodage PHP é), Bloquant true, assignée à Carla. */
  public static final int F_ACCENT_OPTION = 3017;

  /** Titre avec « % » littéral. */
  public static final int F_PERCENT = 3018;

  /** Titre sans « % » (ne doit pas répondre à q=50%). Client globex, Bloquant false. */
  public static final int F_NO_PERCENT = 3019;

  /** Titre avec « _ » littéral (« Code a_b »). */
  public static final int F_UNDERSCORE = 3020;

  /** « Code axb » : ne doit pas répondre à q=a_b. */
  public static final int F_NO_UNDERSCORE = 3021;

  /** « Éléphant à l'école » : q=elephant (collation unicode_ci). */
  public static final int F_ACCENTED_TITLE = 3022;

  /** « Café du matin » et « Cafe du soir » : q=cafe répond aux deux. */
  public static final int F_CAFE_ACCENT = 3023;

  public static final int F_CAFE_PLAIN = 3024;

  /** Échéances (voir {@link #dueBuckets}). */
  public static final int F_DUE_OVERDUE = 3025;

  public static final int F_DUE_PAST_DONE = 3026;
  public static final int F_DUE_IN_2H = 3027;
  public static final int F_DUE_IN_3D = 3028;
  public static final int F_DUE_IN_20D = 3029;
  public static final int F_DUE_BEYOND = 3030;
  public static final int F_DUE_EDGE_NOW = 3031;
  public static final int F_DUE_EDGE_PLUS_1D = 3032;
  public static final int F_DUE_EDGE_PLUS_7D = 3033;
  public static final int F_DUE_EDGE_PLUS_30D = 3034;
  public static final int F_DUE_MINUS_1S = 3035;

  /** Échéance « comme Symfony » l'hiver : 2026-12-01 16:00:00 → …T16:00:00+00:00. */
  public static final int F_DUE_WINTER = 3036;

  /** Échéance « comme Symfony » l'été : 2026-07-01 15:00:00 → …T15:00:00+00:00. */
  public static final int F_DUE_SUMMER = 3037;

  public static final String DUE_WINTER_WALL = "2026-12-01 16:00:00";
  public static final String DUE_WINTER_ATOM = "2026-12-01T16:00:00+00:00";
  public static final String DUE_SUMMER_WALL = "2026-07-01 15:00:00";
  public static final String DUE_SUMMER_ATOM = "2026-07-01T15:00:00+00:00";

  /** Les 28 cartes de LIST_FILTERS dans l'ordre (position, id) : 3010 à 3037. */
  public static final List<Integer> FILTER_CARDS = range(3010, 3037);

  // ------------------------------------------------------------------ étiquettes et champs

  public static final int LABEL_URGENT = 2401;
  public static final int LABEL_PAIEMENT = 2402;
  public static final int LABEL_BUG = 2403;

  /** Étiquette du tableau B (IDOR : refusée sur une carte de BOARD). */
  public static final int LABEL_OTHER_BOARD = 2411;

  public static final int FIELD_CLIENT = 2301;
  public static final int FIELD_BLOCKING = 2302;
  public static final int FIELD_ESTIMATE = 2303;
  public static final int FIELD_NOTE = 2304;
  public static final int FIELD_OTHER_BOARD = 2311;

  /** Id de l'option select « opt_é » (stockée {@code "opt_é"}, encodage PHP). */
  public static final String OPTION_ACCENT = "opt_é";

  // ------------------------------------------------------------------ pièces jointes, commentaires

  /** Image AVEC miniature (thumb_key), couverture de 3001. */
  public static final int ATT_IMAGE_WITH_THUMB = 5001;

  /** Image SANS miniature, carte 3001. */
  public static final int ATT_IMAGE_NO_THUMB = 5002;

  /** Fichier non image (PDF), carte 3001. */
  public static final int ATT_NOT_IMAGE = 5003;

  /** Fichier posté dans le commentaire 6001 (comment_id), carte 3001. */
  public static final int ATT_COMMENT_FILE = 5004;

  /** Image d'une AUTRE carte (3002). */
  public static final int ATT_OTHER_CARD_IMAGE = 5005;

  /** Image sans miniature sur la carte 3003 (sans couverture). */
  public static final int ATT_IMAGE_NO_THUMB_CARD_C = 5006;

  /** Pièce jointe du tableau B (carte 3101). */
  public static final int ATT_OTHER_BOARD = 5007;

  /** {@code coverImage} de 3001 : {@code /uploads/} + thumb_key (miniature de préférence). */
  public static final String COVER_URL_WITH_THUMB = "/uploads/t2/thumb/photo-couverture.png";

  public static final String ATT_IMAGE_STORAGE_KEY = "t2/photo-couverture.png";
  public static final String ATT_IMAGE_THUMB_KEY = "t2/thumb/photo-couverture.png";

  public static final int COMMENT_1 = 6001;

  /** Même seconde que 6001 (tri createdAt DESC puis id ASC, ordre de Symfony : 6001 avant 6002). */
  public static final int COMMENT_2 = 6002;

  /** Commentaire importé de Trello (external_author = « Trello »). */
  public static final int COMMENT_EXTERNAL = 6003;

  // ------------------------------------------------------------------ historique

  /** Entrées de la carte 3001, de la plus récente à la plus ancienne (createdAt DESC, id DESC). */
  public static final List<Integer> DETAIL_ACTIVITY_ORDER =
      List.of(7010, 7012, 7011, 7007, 7006, 7005, 7004, 7003, 7002, 7001, 7009, 7008);

  /** Cinq entrées à la même seconde (2026-11-21 09:00:00), ids croissants. */
  public static final List<Integer> DETAIL_ACTIVITY_SAME_SECOND =
      List.of(7005, 7006, 7007, 7011, 7012);

  /** Acteur externe « Trello » (actor_id NULL). */
  public static final int ACTIVITY_EXTERNAL = 7008;

  /** Acteur supprimé (actor_id NULL, pas d'acteur externe). */
  public static final int ACTIVITY_DELETED_ACTOR = 7009;

  /** {@code data} « [] ». */
  public static final int ACTIVITY_EMPTY_DATA = 7010;

  /** Entrées de la carte 3004 : ids 7101 à 7175, groupes de 3 à la même seconde. */
  public static final int HISTORY_75_FIRST_ID = 7101;

  public static final int HISTORY_75_COUNT = 75;

  /** Entrée du tableau B (carte 3101) : IDOR du curseur {@code before}. */
  public static final int ACTIVITY_OTHER_BOARD = 7013;

  // ------------------------------------------------------------------ grande liste (SC-LIST-014)

  public static final int BIG_FIRST_CARD = 4001;
  public static final int BIG_CARD_COUNT = 75;
  public static final int BIG_DUPLICATED_POSITIONS = 10;

  /** Numéro de la carte 4000 + k : 100 + k. */
  public static int bigCardNumber(int k) {
    return 100 + k;
  }

  /** Position de la carte 4000 + k : k − 1 si k ≤ 65, sinon k − 66 (4066 à 4075 doublent 0 à 9). */
  public static int bigCardPosition(int k) {
    return k <= 65 ? k - 1 : k - 66;
  }

  /**
   * Ordre attendu (position, id) de la grande liste : 4001, 4066, 4002, 4067, …, 4010, 4075, 4011 à
   * 4065.
   */
  public static List<Integer> bigListOrder() {
    List<Integer> ids = new ArrayList<>();
    for (int p = 0; p < BIG_DUPLICATED_POSITIONS; p++) {
      ids.add(4001 + p);
      ids.add(4066 + p);
    }
    for (int id = 4011; id <= 4065; id++) {
      ids.add(id);
    }
    return List.copyOf(ids);
  }

  // ------------------------------------------------------------------ tableau B et import

  public static final int CARD_B_1 = 3101;
  public static final int CARD_B_2 = 3102;
  public static final int CARD_B_IN_ARCHIVED_LIST = 3103;

  /** Carte sans idShort, numérotée 249 : la prochaine carte du tableau reçoit 250 (SC-CARD-032). */
  public static final int CARD_NO_ID_SHORT = 3205;

  public static final int IMPORTED_MAX_NUMBER_WITH_ID_SHORT = 248;

  /** Cartes du tableau importé (positions 0 à 4). */
  public static final List<Integer> IMPORTED_CARDS = range(3201, 3205);

  private T2Fixture() {}

  private static List<Integer> range(int from, int toInclusive) {
    List<Integer> out = new ArrayList<>();
    for (int i = from; i <= toInclusive; i++) {
      out.add(i);
    }
    return List.copyOf(out);
  }

  // ------------------------------------------------------------------ échéances relatives (E31)

  /**
   * Heure murale UTC écrite dans {@code card.due_date} pour un instant (E31 : UTC, comme le front
   * et Symfony).
   */
  public static LocalDateTime dueWall(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  /**
   * Catégories de filtre {@code due} auxquelles une carte répond à l'instant {@code now} (contrat,
   * paramètre FilterDue, maintenant en UTC) : {@code none} (sans échéance), {@code overdue}
   * (échéance &lt; now et non achevée), {@code day} / {@code week} / {@code month} (now ≤ échéance
   * &lt; now + 1 / 7 / 30 jours, achevée ou non). Les catégories sont cumulatives (une carte « dans
   * 2 h » répond à day, week et month).
   *
   * @param dueWallUtc valeur de {@code due_date} (heure murale UTC) ou {@code null}
   * @param completed carte achevée
   * @param now instant courant (l'horloge des tests)
   * @return ensemble ordonné des catégories
   */
  public static Set<String> dueBuckets(LocalDateTime dueWallUtc, boolean completed, Instant now) {
    Set<String> out = new LinkedHashSet<>();
    if (dueWallUtc == null) {
      out.add("none");
      return out;
    }
    Instant due = dueWallUtc.toInstant(ZoneOffset.UTC);
    if (due.isBefore(now) && !completed) {
      out.add("overdue");
    }
    boolean notBefore = !due.isBefore(now);
    if (notBefore && due.isBefore(now.plus(Duration.ofDays(1)))) {
      out.add("day");
    }
    if (notBefore && due.isBefore(now.plus(Duration.ofDays(7)))) {
      out.add("week");
    }
    if (notBefore && due.isBefore(now.plus(Duration.ofDays(30)))) {
      out.add("month");
    }
    return out;
  }

  /**
   * Fixe l'échéance d'une carte à {@code now + offset} (heure murale UTC) : pour rejouer les
   * filtres relatifs avec une autre horloge ou des bornes précises sans dépendre des dates
   * statiques.
   *
   * @param cardId carte
   * @param now horloge des tests (par exemple {@code CLOCK.instant()})
   * @param offset décalage (négatif = passé)
   */
  public static void setDueRelative(int cardId, Instant now, Duration offset) {
    BoardDatabase.rootExecute(
        "UPDATE taskora.card SET due_date = ? WHERE id = ?", dueWall(now.plus(offset)), cardId);
  }
}
