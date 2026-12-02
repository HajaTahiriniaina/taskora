package com.taskora.board.support;

import java.util.ArrayList;
import java.util.List;

/**
 * Volume de mesure F1 (ordre de travail T2, §1.3 point 11) généré en SQL : un tableau d'Alice avec
 * 300 listes ouvertes, 9 000 cartes ouvertes dont 501 dans la première liste, 48 activités par
 * carte, des listes et cartes archivées, des listes et cartes dans la corbeille ; et un tableau «
 * petit » de même FORME (au moins un élément de chaque sorte) mais d'un seul élément, pour comparer
 * le nombre de requêtes à volume différent sans qu'une requête soit sautée faute de données.
 *
 * <p>Chaque carte ouverte porte 1 assigné, 1 étiquette, 1 valeur de champ, 1 commentaire, 1 élément
 * de checklist, 1 pièce jointe ; la carte « héroïne » porte en plus {@code heroChildren} - 1
 * commentaires, pièces jointes et éléments de checklist, 4 assignés, 5 étiquettes, 2 valeurs.
 */
public final class LotCVolume {
  private LotCVolume() {}

  /** Taille d'un jeu. */
  public record Shape(
      int boardId,
      int listBase,
      int cardBase,
      int openLists,
      int firstListCards,
      int openCards,
      int archivedLists,
      int cardsPerArchivedList,
      int archivedCards,
      int trashedLists,
      int cardsPerTrashedList,
      int trashedCards,
      int activitiesPerCard,
      int heroChildren) {

    /** Volume F1 : 300 listes, 9 000 cartes, 501 dans la première liste, 48 activités par carte. */
    public static Shape f1() {
      return new Shape(2901, 100_000, 1_000_000, 300, 501, 9_000, 40, 10, 600, 40, 5, 350, 48, 50);
    }

    /** Un seul élément de chaque sorte, mêmes sortes de données. */
    public static Shape one() {
      return new Shape(2900, 90_000, 900_000, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
    }
  }

  /** Identifiants utiles d'un jeu chargé. */
  public record Loaded(Shape shape) {
    public int boardId() {
      return shape.boardId();
    }

    /** Liste ouverte numéro {@code n} (1 = la première, celle des 501 cartes). */
    public int openList(int n) {
      return shape.listBase() + n;
    }

    /** Identifiants des {@code count} premières listes ouvertes. */
    public List<Integer> openLists(int count) {
      List<Integer> ids = new ArrayList<>();
      for (int i = 1; i <= count; i++) {
        ids.add(openList(i));
      }
      return ids;
    }

    /** Carte ouverte numéro {@code k} (numéro de carte = k). */
    public int openCard(int k) {
      return shape.cardBase() + k;
    }

    /** Carte « héroïne » : la première carte de la première liste, avec le plus d'éléments liés. */
    public int heroCard() {
      return openCard(1);
    }

    /** Une carte ouverte quelconque autre que l'héroïne (au milieu de la première liste). */
    public int plainCard() {
      return openCard(Math.max(1, Math.min(shape.firstListCards(), shape.openCards()) / 2 + 1));
    }

    /** Une carte archivée (hors liste archivée). */
    public int archivedCard(int k) {
      return shape.cardBase() + 20_000 + k;
    }

    public int labelId(int i) {
      return shape.boardId() * 100 + i;
    }

    public int fieldId(int i) {
      return shape.boardId() * 100 + i;
    }
  }

  /**
   * Charge le jeu (tables de taskora, compte root). À appeler après le chargement de référence.
   *
   * @param s taille
   * @return identifiants
   */
  public static Loaded load(Shape s) {
    int b = s.boardId();
    int lb = s.listBase();
    int cb = s.cardBase();
    int r = Math.max(1, s.openLists() - 1);
    int f = s.firstListCards();
    int n = s.openCards();
    int al = s.archivedLists();
    int ac = s.archivedCards();
    int tl = s.trashedLists();
    int tc = s.trashedCards();
    int perA = s.cardsPerArchivedList();
    int perT = s.cardsPerTrashedList();
    int cardsInArchivedLists = al * perA;
    int cardsInTrashedLists = tl * perT;
    int numArchivedListCards = n;
    int numArchived = numArchivedListCards + cardsInArchivedLists;
    int numTrashedListCards = numArchived + ac;
    int numTrashed = numTrashedListCards + cardsInTrashedLists;
    int maxNumber = numTrashed + tc;

    List<String> sql = new ArrayList<>();
    sql.add(
        "INSERT INTO taskora.board (id, title, description, background, created_at, owner_id,"
            + " card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES ("
            + b
            + ", 'Volume F1 "
            + b
            + "', NULL, 'ocean', '2026-11-01 09:00:00', 1, "
            + maxNumber
            + ", 1, NULL, NULL)");
    sql.add(
        "INSERT INTO taskora.board_member (id, role, favorite, joined_at, board_id, user_id) VALUES ("
            + (b * 10 + 1)
            + ", 'owner', 0, '2026-11-01 09:00:00', "
            + b
            + ", 1), ("
            + (b * 10 + 2)
            + ", 'admin', 0, '2026-11-01 09:01:00', "
            + b
            + ", 2), ("
            + (b * 10 + 3)
            + ", 'member', 0, '2026-11-01 09:02:00', "
            + b
            + ", 3), ("
            + (b * 10 + 4)
            + ", 'member', 0, '2026-11-01 09:03:00', "
            + b
            + ", 4)");
    StringBuilder labels = new StringBuilder();
    for (int i = 1; i <= 5; i++) {
      labels
          .append(i > 1 ? ", " : "")
          .append("(")
          .append(b * 100 + i)
          .append(", 'Etiquette ")
          .append(i)
          .append("', '#6366f1', ")
          .append(b)
          .append(")");
    }
    sql.add("INSERT INTO taskora.label (id, name, color, board_id) VALUES " + labels);
    sql.add(
        "INSERT INTO taskora.custom_field (id, name, type, options, show_on_card, position, board_id)"
            + " VALUES ("
            + (b * 100 + 1)
            + ", 'Client', 'select', '[{\"id\":\"acme\",\"label\":\"ACME\"}]', 1, 0, "
            + b
            + "), ("
            + (b * 100 + 2)
            + ", 'Note', 'text', '[]', 0, 1, "
            + b
            + ")");

    // listes : ouvertes, archivées (position à la suite), dans la corbeille
    sql.add(
        "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
            + " deleted_at, deleted_by_id) SELECT "
            + lb
            + " + x.n, CONCAT('Liste ', x.n), x.n - 1, NULL, "
            + b
            + ", NULL, NULL, NULL FROM "
            + LotCReads.nums(s.openLists())
            + " x");
    sql.add(
        "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
            + " deleted_at, deleted_by_id) SELECT "
            + (lb + 1000)
            + " + x.n, CONCAT('Archivee ', x.n), "
            + s.openLists()
            + " + x.n - 1, NULL, "
            + b
            + ", TIMESTAMPADD(MINUTE, x.n DIV 2, '2026-11-10 08:00:00'), NULL, NULL FROM "
            + LotCReads.nums(al)
            + " x");
    sql.add(
        "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
            + " deleted_at, deleted_by_id) SELECT "
            + (lb + 2000)
            + " + x.n, CONCAT('Corbeille ', x.n), "
            + (s.openLists() + al)
            + " + x.n - 1, NULL, "
            + b
            + ", NULL, TIMESTAMPADD(MINUTE, x.n DIV 2, '2026-11-20 08:00:00'), 1 FROM "
            + LotCReads.nums(tl)
            + " x");

    String cardInsert =
        "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
            + " priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id,"
            + " archived_at, deleted_at, deleted_by_id) SELECT ";
    // cartes ouvertes : 1..f dans la première liste, le reste réparti sur les autres
    sql.add(
        cardInsert
            + cb
            + " + x.n, CONCAT('Carte ', x.n), NULL, IF(x.n <= "
            + f
            + ", x.n - 1, (x.n - "
            + f
            + " - 1) DIV "
            + r
            + "), NULL, 0, NULL, 'none', TIMESTAMPADD(SECOND, x.n, '2026-11-01 08:00:00'), IF(x.n <= "
            + f
            + ", "
            + (lb + 1)
            + ", "
            + (lb + 2)
            + " + ((x.n - "
            + f
            + " - 1) MOD "
            + r
            + ")), 1, x.n, "
            + b
            + ", NULL, NULL, NULL, NULL FROM "
            + LotCReads.nums(n)
            + " x");
    // cartes ouvertes des listes archivées
    sql.add(
        cardInsert
            + (cb + 10_000)
            + " + x.n, CONCAT('Carte de liste archivee ', x.n), NULL, (x.n - 1) MOD "
            + perA
            + ", NULL, 0, NULL, 'none', '2026-11-02 08:00:00', "
            + (lb + 1000)
            + " + 1 + (x.n - 1) DIV "
            + perA
            + ", 1, "
            + numArchivedListCards
            + " + x.n, "
            + b
            + ", NULL, NULL, NULL, NULL FROM "
            + LotCReads.nums(cardsInArchivedLists)
            + " x");
    // cartes archivées (dans la première liste ouverte), position -1
    sql.add(
        cardInsert
            + (cb + 20_000)
            + " + x.n, CONCAT('Archivee ', x.n), NULL, -1, NULL, 0, NULL, 'none',"
            + " '2026-11-02 08:00:00', "
            + (lb + 1)
            + ", 1, "
            + numArchived
            + " + x.n, "
            + b
            + ", NULL, TIMESTAMPADD(MINUTE, x.n DIV 3, '2026-11-05 08:00:00'), NULL, NULL FROM "
            + LotCReads.nums(ac)
            + " x");
    // cartes (ouvertes) des listes dans la corbeille : positions conservées
    sql.add(
        cardInsert
            + (cb + 30_000)
            + " + x.n, CONCAT('Carte de liste corbeille ', x.n), NULL, (x.n - 1) MOD "
            + perT
            + ", NULL, 0, NULL, 'none', '2026-11-02 08:00:00', "
            + (lb + 2000)
            + " + 1 + (x.n - 1) DIV "
            + perT
            + ", 1, "
            + numTrashedListCards
            + " + x.n, "
            + b
            + ", NULL, NULL, NULL, NULL FROM "
            + LotCReads.nums(cardsInTrashedLists)
            + " x");
    // cartes dans la corbeille (dans la première liste ouverte), position -1
    sql.add(
        cardInsert
            + (cb + 40_000)
            + " + x.n, CONCAT('Supprimee ', x.n), NULL, -1, NULL, 0, NULL, 'none',"
            + " '2026-11-02 08:00:00', "
            + (lb + 1)
            + ", 1, "
            + numTrashed
            + " + x.n, "
            + b
            + ", NULL, NULL, TIMESTAMPADD(SECOND, x.n DIV 2, '2026-11-18 08:00:00'), 1 FROM "
            + LotCReads.nums(tc)
            + " x");

    String openRange = "c.id BETWEEN " + (cb + 1) + " AND " + (cb + n);
    // une donnée liée de chaque sorte sur CHAQUE carte ouverte
    sql.add(
        "INSERT INTO taskora.card_assignee (card_id, user_id) SELECT c.id, 1 FROM taskora.card c"
            + " WHERE "
            + openRange);
    sql.add(
        "INSERT INTO taskora.card_label (card_id, label_id) SELECT c.id, "
            + (b * 100 + 1)
            + " FROM taskora.card c WHERE "
            + openRange);
    sql.add(
        "INSERT INTO taskora.custom_field_value (value, card_id, field_id) SELECT '\"acme\"', c.id, "
            + (b * 100 + 1)
            + " FROM taskora.card c WHERE "
            + openRange);
    sql.add(
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id, external_author)"
            + " SELECT '<p>Commentaire</p>', '2026-11-03 10:00:00', c.id, 1, NULL FROM taskora.card c"
            + " WHERE "
            + openRange);
    sql.add(
        "INSERT INTO taskora.checklist_item (content, done, position, card_id) SELECT 'Element',"
            + " 0, 0, c.id FROM taskora.card c WHERE "
            + openRange);
    sql.add(
        "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id, comment_id, thumb_key, preview_key) SELECT 'piece.pdf', CONCAT('f1/',"
            + " c.id, '.pdf'), 'application/pdf', 1024, '2026-11-03 10:00:00', c.id, 1, NULL, NULL,"
            + " NULL FROM taskora.card c WHERE "
            + openRange);

    // la carte héroïne : beaucoup d'éléments liés (le nombre de requêtes n'en dépend pas)
    int hero = cb + 1;
    int extra = Math.max(0, s.heroChildren() - 1);
    if (extra > 0) {
      sql.add(
          "INSERT INTO taskora.comment (content, created_at, card_id, author_id, external_author)"
              + " SELECT CONCAT('<p>Commentaire ', x.n, '</p>'), TIMESTAMPADD(MINUTE, x.n DIV 2,"
              + " '2026-11-04 10:00:00'), "
              + hero
              + ", 1 + (x.n MOD 4), NULL FROM "
              + LotCReads.nums(extra)
              + " x");
      sql.add(
          "INSERT INTO taskora.checklist_item (content, done, position, card_id) SELECT"
              + " CONCAT('Element ', x.n), x.n MOD 2, x.n, "
              + hero
              + " FROM "
              + LotCReads.nums(extra)
              + " x");
      sql.add(
          "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at, card_id,"
              + " uploader_id, comment_id, thumb_key, preview_key) SELECT CONCAT('piece', x.n,"
              + " '.png'), CONCAT('f1/hero-', x.n, '.png'), 'image/png', 2048,"
              + " TIMESTAMPADD(MINUTE, x.n DIV 2, '2026-11-04 10:00:00'), "
              + hero
              + ", 1 + (x.n MOD 4), NULL, CONCAT('f1/thumb/hero-', x.n, '.png'), NULL FROM "
              + LotCReads.nums(extra)
              + " x");
    }
    sql.add(
        "INSERT INTO taskora.card_assignee (card_id, user_id) VALUES ("
            + hero
            + ", 2), ("
            + hero
            + ", 3), ("
            + hero
            + ", 4)");
    sql.add(
        "INSERT INTO taskora.card_label (card_id, label_id) VALUES ("
            + hero
            + ", "
            + (b * 100 + 2)
            + "), ("
            + hero
            + ", "
            + (b * 100 + 3)
            + "), ("
            + hero
            + ", "
            + (b * 100 + 4)
            + "), ("
            + hero
            + ", "
            + (b * 100 + 5)
            + ")");
    sql.add(
        "INSERT INTO taskora.custom_field_value (value, card_id, field_id) VALUES ('\"note\"', "
            + hero
            + ", "
            + (b * 100 + 2)
            + ")");

    // historique : activitiesPerCard entrées par carte ouverte, secondes en partie à égalité
    sql.add(
        "INSERT INTO taskora.activity (external_actor, type, data, created_at, card_id, actor_id)"
            + " SELECT NULL, 'renamed', '{\"from\":\"A\",\"to\":\"B\"}', TIMESTAMPADD(SECOND, x.n DIV"
            + " 2, '2026-11-10 08:00:00'), c.id, 1 FROM taskora.card c CROSS JOIN "
            + LotCReads.nums(s.activitiesPerCard())
            + " x WHERE "
            + openRange);

    BoardDatabase.rootExecute(sql);
    return new Loaded(s);
  }
}
