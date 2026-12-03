package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2Actor;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-004 (fiche complète et exacte), SC-ARCHIVE-007 (carte archivée lisible), SC-CARD-028
 * (accès direct par identifiant : erreurs), SC-CARD-039 (volet board-service : une pièce jointe
 * ajoutée par Symfony est visible à la requête suivante, aucune donnée en cache, R9). Toute réponse
 * est validée contre {@code CardDetail} ; les corps attendus sont écrits à la main d'après {@code
 * fixtures/board-t2.sql} et le {@code Presenter} de Symfony.
 */
@Import(SqlCounter.class)
class GetCardIT extends T2ApiTestBase {
  private static final String DETAIL_3001 =
      """
      {"id":3001,"listId":2201,"number":1,"title":"Carte T2-A",
       "description":"<p>Description <strong>riche</strong></p>","position":0,"dueDate":null,
       "completed":false,"archivedAt":null,"cover":null,
       "coverImage":"/uploads/t2/thumb/photo-couverture.png","coverAttachmentId":5001,
       "priority":"none","labelIds":[2401],
       "assignees":[{"id":3,"name":"Carla Membre","email":"carla@exemple.test","avatarColor":"#14b8a6"}],
       "commentCount":3,"attachmentCount":4,"checklistTotal":4,"checklistDone":2,"customValues":{},
       "createdAt":"2026-11-20T10:00:00+01:00",
       "listTitle":"À faire","listArchived":false,
       "createdBy":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
       "comments":[
         {"id":6001,"content":"<p>Premier commentaire</p>",
          "author":{"id":3,"name":"Carla Membre","email":"carla@exemple.test","avatarColor":"#14b8a6"},
          "createdAt":"2026-11-21T15:00:00+01:00"},
         {"id":6002,"content":"<p>Deuxième commentaire</p>",
          "author":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
          "createdAt":"2026-11-21T15:00:00+01:00"},
         {"id":6003,"content":"<p>Commentaire importé</p>",
          "author":{"id":0,"name":"Trello","email":"","avatarColor":"#94a3b8","external":true},
          "createdAt":"2026-07-14T09:15:00+02:00"}],
       "checklist":[
         {"id":6101,"content":"Écrire le plan","done":true,"position":0},
         {"id":6102,"content":"Relire","done":false,"position":1},
         {"id":6103,"content":"Publier","done":false,"position":2},
         {"id":6104,"content":"Annoncer","done":true,"position":3}],
       "attachments":[
         {"id":5004,"name":"releve.csv","url":"/uploads/t2/releve-commentaire.csv","mime":"text/csv",
          "size":2048,"image":false,"thumbUrl":null,"ext":"csv","commentId":6001,
          "uploader":{"id":3,"name":"Carla Membre","email":"carla@exemple.test","avatarColor":"#14b8a6"},
          "createdAt":"2026-11-21T15:00:00+01:00"},
         {"id":5003,"name":"contrat.pdf","url":"/uploads/t2/contrat.pdf","mime":"application/pdf",
          "size":51200,"image":false,"thumbUrl":null,"ext":"pdf","commentId":null,
          "uploader":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
          "createdAt":"2026-11-20T10:12:00+01:00"},
         {"id":5002,"name":"schema.jpg","url":"/uploads/t2/schema-sans-miniature.jpg","mime":"image/jpeg",
          "size":30720,"image":true,"thumbUrl":null,"ext":"jpg","commentId":null,
          "uploader":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
          "createdAt":"2026-11-20T10:11:00+01:00"},
         {"id":5001,"name":"photo.png","url":"/uploads/t2/photo-couverture.png","mime":"image/png",
          "size":20480,"image":true,"thumbUrl":"/uploads/t2/thumb/photo-couverture.png","ext":"png",
          "commentId":null,
          "uploader":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
          "createdAt":"2026-11-20T10:10:00+01:00"}]}
      """;

  private static final String DETAIL_3002 =
      """
      {"id":3002,"listId":2201,"number":2,"title":"Carte T2-B","description":"Markdown **hérité**",
       "position":1,"dueDate":null,"completed":false,"archivedAt":null,"cover":"#6366f1",
       "coverImage":null,"coverAttachmentId":null,"priority":"low","labelIds":[],"assignees":[],
       "commentCount":0,"attachmentCount":1,"checklistTotal":1,"checklistDone":0,"customValues":{},
       "createdAt":"2026-11-20T10:01:00+01:00","listTitle":"À faire","listArchived":false,
       "createdBy":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
       "comments":[],
       "checklist":[{"id":6105,"content":"Un seul élément","done":false,"position":0}],
       "attachments":[
         {"id":5005,"name":"autre-carte.png","url":"/uploads/t2/autre-carte.png","mime":"image/png",
          "size":10240,"image":true,"thumbUrl":"/uploads/t2/thumb/autre-carte.png","ext":"png",
          "commentId":null,
          "uploader":{"id":1,"name":"Alice Martin","email":"alice@exemple.test","avatarColor":"#6366f1"},
          "createdAt":"2026-11-20T10:13:00+01:00"}]}
      """;

  private JsonNode detail(String token, int cardId) {
    Response r = t2.getCard(token, cardId);
    assertStatus(r, 200);
    return json(r);
  }

  // ------------------------------------------------------------------ SC-CARD-004

  @Test
  @DisplayName(
      "SC-CARD-004 — fiche complète et exacte : commentaires, checklist, pièces jointes (commentId compris), compteurs, couverture, assignés, étiquettes")
  void fullDetail() {
    assertThat(detail(owner(), T2Fixture.CARD_DETAIL)).isEqualTo(LotBCards.tree(DETAIL_3001));
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — carte à description Markdown et couleur de couverture : corps exact, aucun champ en trop")
  void markdownCardWithColourCover() {
    assertThat(detail(owner(), T2Fixture.CARD_B)).isEqualTo(LotBCards.tree(DETAIL_3002));
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(
      value = T2Actor.class,
      names = {"OWNER", "ADMIN", "MEMBER", "MEMBER_2"})
  @DisplayName(
      "SC-CARD-004 — tout membre (owner, admin, member, jeton Symfony ou identity) obtient la même fiche")
  void everyMemberReadsTheSameCard(T2Actor actor) {
    assertThat(detail(token(actor), T2Fixture.CARD_DETAIL)).isEqualTo(LotBCards.tree(DETAIL_3001));
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — customValues : valeur JSON relue telle quelle (chaîne, booléen, nombre entier et décimal, option accentuée)")
  void customValuesAreReadAsStored() {
    assertThat(detail(owner(), T2Fixture.F_ACME_BLOCKING).get("customValues"))
        .isEqualTo(LotBCards.tree("{\"2301\":\"acme\",\"2302\":true}"));
    assertThat(detail(owner(), T2Fixture.F_ACCENT_OPTION).get("customValues"))
        .isEqualTo(LotBCards.tree("{\"2301\":\"opt_é\",\"2302\":true}"));
    assertThat(detail(owner(), 3012).get("customValues")).isEqualTo(LotBCards.tree("{\"2303\":8}"));
    assertThat(detail(owner(), 3013).get("customValues"))
        .isEqualTo(LotBCards.tree("{\"2303\":12.5}"));
    assertThat(detail(owner(), T2Fixture.F_FIELD_VALUE).get("customValues"))
        .isEqualTo(LotBCards.tree("{\"2304\":\"paiement-v2\"}"));
  }

  @Test
  @DisplayName("SC-CARD-004 — assignés et étiquettes triés par id, même créés dans un autre ordre")
  void assigneesAndLabelsAreSortedById() {
    JsonNode card = detail(owner(), T2Fixture.F_FIELD_VALUE);
    assertThat(LotBCards.idsOf(card.get("assignees"))).containsExactly(3, 4);
    JsonNode acme = detail(owner(), T2Fixture.F_ACME_BLOCKING);
    assertThat(LotBCards.ints(acme.get("labelIds")))
        .containsExactly(T2Fixture.LABEL_URGENT, T2Fixture.LABEL_BUG);
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — tris de la fiche : commentaires createdAt décroissant puis id CROISSANT à égalité (ordre de Symfony, revue T2 B1), pièces jointes createdAt puis id décroissants, checklist par position puis id")
  void orderingsOfTheContract() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.comment (id, content, created_at, card_id, author_id, external_author)"
            + " VALUES (6010, '<p>même seconde, id plus grand</p>', '2026-11-21 15:00:00', 3001, 2, NULL)");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.checklist_item (id, content, done, position, card_id) VALUES"
            + " (6110, 'égalité de position', 0, 1, 3001), (6109, 'égalité de position bis', 0, 1, 3001)");
    LotBCards.insertAttachmentLikeSymfony(
        5010, 3001, "dernier.png", "t2/dernier.png", "image/png", 10, "2026-11-21 15:00:00");
    JsonNode card = detail(owner(), T2Fixture.CARD_DETAIL);
    assertThat(LotBCards.idsOf(card.get("comments"))).containsExactly(6001, 6002, 6010, 6003);
    assertThat(LotBCards.idsOf(card.get("checklist")))
        .containsExactly(6101, 6102, 6109, 6110, 6103, 6104);
    assertThat(LotBCards.idsOf(card.get("attachments")))
        .containsExactly(5010, 5004, 5003, 5002, 5001);
    assertThat(card.get("commentCount").asInt()).isEqualTo(4);
    assertThat(card.get("attachmentCount").asInt()).isEqualTo(5);
    assertThat(card.get("checklistTotal").asInt()).isEqualTo(6);
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — commentaires de la même seconde (6001 et 6002) : createdAt décroissant puis id croissant, 6001 avant 6002 ; le plus ancien (6003) en dernier")
  void commentsTiedOnCreatedAtAreOrderedByAscendingId() {
    JsonNode card = detail(owner(), T2Fixture.CARD_DETAIL);
    JsonNode comments = card.get("comments");
    assertThat(comments.get(0).get("createdAt").asString())
        .isEqualTo(comments.get(1).get("createdAt").asString());
    assertThat(LotBCards.idsOf(comments)).containsExactly(6001, 6002, 6003);
    // le sens inverse (id décroissant) était celui du contrat avant la revue : il est interdit
    assertThat(LotBCards.idsOf(comments)).isNotEqualTo(List.of(6002, 6001, 6003));
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — départage de huit commentaires à la même seconde : id croissant, quel que soit l'ordre d'insertion")
  void manyTiedCommentsAreOrderedByAscendingId() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.comment (id, content, created_at, card_id, author_id, external_author)"
            + " VALUES (6030, '<p>t30</p>', '2026-11-21 15:00:00', 3001, 2, NULL),"
            + " (6020, '<p>t20</p>', '2026-11-21 15:00:00', 3001, 2, NULL),"
            + " (6025, '<p>t25</p>', '2026-11-21 15:00:00', 3001, 2, NULL),"
            + " (6010, '<p>t10</p>', '2026-11-21 15:00:00', 3001, 2, NULL),"
            + " (6040, '<p>plus récent</p>', '2026-11-21 15:00:01', 3001, 2, NULL)");
    assertThat(LotBCards.idsOf(detail(owner(), T2Fixture.CARD_DETAIL).get("comments")))
        .containsExactly(6040, 6001, 6002, 6010, 6020, 6025, 6030, 6003);
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — échéance écrite par Symfony relue comme UTC (E31) : hiver, été et jour des filtres")
  void dueDatesAreReadAsUtc() {
    assertAtom(detail(owner(), T2Fixture.F_DUE_WINTER).get("dueDate"), T2Fixture.DUE_WINTER_ATOM);
    assertAtom(detail(owner(), T2Fixture.F_DUE_SUMMER).get("dueDate"), T2Fixture.DUE_SUMMER_ATOM);
    assertAtom(
        detail(owner(), T2Fixture.F_ACME_BLOCKING).get("dueDate"), "2026-11-27T18:00:00+00:00");
    assertThat(detail(owner(), T2Fixture.CARD_DETAIL).get("dueDate").isNull()).isTrue();
  }

  // ------------------------------------------------------------------ SC-ARCHIVE-007

  @Test
  @DisplayName(
      "SC-ARCHIVE-007 — carte archivée lisible : 200, position −1, archivedAt en heure de Paris, titre de sa liste")
  void archivedCardIsReadable() {
    JsonNode card = detail(owner(), T2Fixture.CARD_ARCHIVED_1);
    assertThat(card.get("id").asInt()).isEqualTo(3006);
    assertThat(card.get("position").asInt()).isEqualTo(-1);
    assertAtom(card.get("archivedAt"), "2026-11-10T08:00:00+01:00");
    assertThat(card.get("listTitle").asString()).isEqualTo("À faire");
    assertThat(card.get("listArchived").asBoolean()).isFalse();
    assertThat(card.get("title").asString()).isEqualTo("Carte archivée 1");
    assertAtom(
        detail(member(), T2Fixture.CARD_ARCHIVED_2).get("archivedAt"), "2026-11-12T08:00:00+01:00");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-007 — carte d'une liste archivée (ouverte ou archivée) : 200 avec listArchived = true")
  void cardsOfAnArchivedListAreReadable() {
    JsonNode open = detail(owner(), T2Fixture.CARD_IN_ARCHIVED_LIST);
    assertThat(open.get("listArchived").asBoolean()).isTrue();
    assertThat(open.get("listTitle").asString()).isEqualTo("Liste archivée");
    assertThat(open.get("position").asInt()).isZero();
    JsonNode archived = detail(owner(), T2Fixture.CARD_ARCHIVED_IN_ARCHIVED_LIST);
    assertThat(archived.get("listArchived").asBoolean()).isTrue();
    assertThat(archived.get("position").asInt()).isEqualTo(-1);
  }

  // ------------------------------------------------------------------ SC-CARD-028

  @ParameterizedTest(name = "carte {0}")
  @ValueSource(ints = {3008, 3009, 3320, 3323})
  @DisplayName(
      "SC-CARD-028 — carte dans la corbeille (directement, archivée puis supprimée, par sa liste) : 404 « Cet élément est dans la corbeille. » pour un membre")
  void trashedCardIsGoneForMembers(int cardId) {
    assertError(t2.getCard(owner(), cardId), 404, "Cet élément est dans la corbeille.");
    assertError(t2.getCard(member(), cardId), 404, "Cet élément est dans la corbeille.");
  }

  @Test
  @DisplayName(
      "SC-CARD-028 — carte d'un tableau dans la corbeille : 404 « Cet élément est dans la corbeille. »")
  void cardOfATrashedBoard() {
    assertError(
        t2.getCard(owner(), T2Fixture.TRASHED_BOARD_CARD),
        404,
        "Cet élément est dans la corbeille.");
  }

  @Test
  @DisplayName(
      "SC-CARD-028 — carte d'un autre tableau (non membre) ou inexistante : 404 « Ressource introuvable. » indiscernable (statut, corps, en-têtes)")
  void otherBoardAndMissingCardsAreIndistinguishable() {
    Response foreign = t2.getCard(owner(), T2Fixture.CARD_B_1);
    assertError(foreign, 404, "Ressource introuvable.");
    Response missing = t2.getCard(owner(), 99999);
    assertError(missing, 404, "Ressource introuvable.");
    assertIndistinguishable(foreign, missing, "carte d'un autre tableau et carte inexistante");
    Response outsider = t2.getCard(nonMember(), T2Fixture.CARD_DETAIL);
    assertIndistinguishable(
        outsider, t2.getCard(nonMember(), 99999), "non-membre et carte inexistante");
    assertError(outsider, 404, "Ressource introuvable.");
    assertThat(outsider.asString()).doesNotContain("Carte T2-A");
  }

  @ParameterizedTest(name = "id {0}")
  @ValueSource(strings = {"abc", "0", "-1", "99999999999", "1.5", "%20", "3001abc"})
  @DisplayName(
      "SC-CARD-028 — identifiant non numérique ou hors bornes : 404 « Ressource introuvable. » (E12), jamais 500")
  void nonNumericId(String id) {
    assertError(t2.getCard(owner(), id), 404, "Ressource introuvable.");
  }

  @Test
  @DisplayName("SC-CARD-028 — sans jeton : 401 au format Lexik")
  void anonymousIsRejected() {
    assertAuthError(t2.getCard(null, T2Fixture.CARD_DETAIL), "JWT Token not found");
  }

  // ------------------------------------------------------------------ SC-CARD-039 (volet
  // board-service)

  @Test
  @DisplayName(
      "SC-CARD-039 — pièce jointe ajoutée par Symfony visible dès la requête suivante : liste, compteur, couverture, aucune donnée en cache (R9)")
  void attachmentAddedBySymfonyIsVisibleOnTheNextRequest() {
    JsonNode before = detail(owner(), T2Fixture.CARD_DETAIL);
    assertThat(before.get("attachmentCount").asInt()).isEqualTo(4);
    LotBCards.insertAttachmentLikeSymfony(
        5100,
        3001,
        "ajout-symfony.png",
        "t2/ajout-symfony.png",
        "image/png",
        2048,
        "2026-11-27 11:00:00");
    JsonNode after = detail(owner(), T2Fixture.CARD_DETAIL);
    assertThat(after.get("attachmentCount").asInt()).isEqualTo(5);
    assertThat(LotBCards.idsOf(after.get("attachments")))
        .containsExactly(5100, 5004, 5003, 5002, 5001);
    JsonNode added = after.get("attachments").get(0);
    assertThat(added.get("name").asString()).isEqualTo("ajout-symfony.png");
    assertThat(added.get("url").asString()).isEqualTo("/uploads/t2/ajout-symfony.png");
    assertThat(added.get("image").asBoolean()).isTrue();
    assertThat(added.get("thumbUrl").isNull()).isTrue();
    assertThat(added.get("commentId").isNull()).isTrue();
    assertThat(added.get("uploader")).isEqualTo(LotBCards.user(1));
    assertAtom(added.get("createdAt"), "2026-11-27T11:00:00+01:00");
    assertThat(after.get("commentCount")).isEqualTo(before.get("commentCount"));
  }

  @Test
  @DisplayName(
      "SC-CARD-039 — miniature générée par Symfony après coup, commentaire, élément de checklist et valeur de champ ajoutés hors board-service : relus à chaque requête")
  void everythingWrittenBySymfonyIsReadFresh() {
    assertThat(detail(owner(), 3001).get("coverImage").asString())
        .isEqualTo(T2Fixture.COVER_URL_WITH_THUMB);
    BoardDatabase.rootExecute(
        "UPDATE taskora.attachment SET thumb_key = 't2/thumb/regeneree.webp' WHERE id = 5001");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.comment (id, content, created_at, card_id, author_id, external_author)"
            + " VALUES (6020, '<p>ajouté par Symfony</p>', '2026-11-27 11:00:00', 3001, 3, NULL)");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.checklist_item (id, content, done, position, card_id)"
            + " VALUES (6120, 'ajouté par Symfony', 1, 4, 3001)");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.custom_field_value (id, value, card_id, field_id)"
            + " VALUES (2520, '\"écrit par Symfony\"', 3001, 2304)");
    JsonNode card = detail(owner(), 3001);
    assertThat(card.get("coverImage").asString()).isEqualTo("/uploads/t2/thumb/regeneree.webp");
    assertThat(card.get("attachments").get(3).get("thumbUrl").asString())
        .isEqualTo("/uploads/t2/thumb/regeneree.webp");
    assertThat(card.get("commentCount").asInt()).isEqualTo(4);
    assertThat(LotBCards.idsOf(card.get("comments")).getFirst()).isEqualTo(6020);
    assertThat(card.get("checklistTotal").asInt()).isEqualTo(5);
    assertThat(card.get("checklistDone").asInt()).isEqualTo(3);
    assertThat(card.get("customValues"))
        .isEqualTo(LotBCards.tree("{\"2304\":\"écrit par Symfony\"}"));
    BoardDatabase.rootExecute("UPDATE taskora.attachment SET thumb_key = NULL WHERE id = 5001");
    assertThat(detail(owner(), 3001).get("coverImage").asString())
        .as("sans miniature : l'original")
        .isEqualTo("/uploads/t2/photo-couverture.png");
    BoardDatabase.rootExecute("DELETE FROM taskora.attachment WHERE id = 5001");
    JsonNode withoutCover = detail(owner(), 3001);
    assertThat(withoutCover.get("coverImage").isNull()).isTrue();
    assertThat(withoutCover.get("coverAttachmentId").isNull()).isTrue();
  }

  // ------------------------------------------------------------------ B-ADR-8 : nombre de requêtes

  @Test
  @DisplayName(
      "SC-CARD-004 — nombre de requêtes SQL constant (≤ 11 avec la résolution du jeton), indépendant du nombre de commentaires, pièces jointes, éléments de checklist et assignés")
  void queryCountIsConstant() {
    SqlCounter.reset();
    assertStatus(t2.getCard(owner(), T2Fixture.CARD_DETAIL), 200);
    int small = SqlCounter.count();
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id, external_author)"
            + " WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < 60)"
            + " SELECT CONCAT('<p>c', k, '</p>'), TIMESTAMPADD(SECOND, k, '2026-11-22 08:00:00'), 3001,"
            + " 1 + (k MOD 4), NULL FROM s");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id, comment_id, thumb_key, preview_key)"
            + " WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < 60)"
            + " SELECT CONCAT('f', k, '.png'), CONCAT('t2/volume/', k, '.png'), 'image/png', 10,"
            + " TIMESTAMPADD(SECOND, k, '2026-11-22 08:00:00'), 3001, 1 + (k MOD 4), NULL,"
            + " CONCAT('t2/volume/thumb/', k, '.webp'), NULL FROM s");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.checklist_item (content, done, position, card_id)"
            + " WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < 60)"
            + " SELECT CONCAT('élément ', k), k MOD 2, 10 + k, 3001 FROM s");
    BoardDatabase.rootExecute(
        "INSERT IGNORE INTO taskora.card_assignee (card_id, user_id) VALUES (3001, 1), (3001, 2), (3001, 4)");
    SqlCounter.reset();
    Response big = t2.getCard(owner(), T2Fixture.CARD_DETAIL);
    assertStatus(big, 200);
    int large = SqlCounter.count();
    assertThat(json(big).get("comments")).hasSize(63);
    assertThat(json(big).get("attachments")).hasSize(64);
    assertThat(json(big).get("checklist")).hasSize(64);
    assertThat(large).as("même nombre de requêtes à 1 et à 60 de chaque").isEqualTo(small);
    assertThat(large).as("borne du contrat (x-sql-queries.total)").isLessThanOrEqualTo(11);
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — la fiche de deux cartes d'un même tableau n'expose rien d'une autre (aucun mélange de commentaires ni de pièces jointes)")
  void noCrossCardLeak() {
    JsonNode b = detail(owner(), T2Fixture.CARD_B);
    assertThat(LotBCards.idsOf(b.get("attachments"))).containsExactly(5005);
    assertThat(b.get("comments")).isEmpty();
    JsonNode c = detail(owner(), T2Fixture.CARD_C);
    // La fixture place la seule pièce jointe 5006 sur la carte C (sans miniature, donc sans
    // couverture).
    assertThat(LotBCards.idsOf(c.get("attachments")))
        .containsExactly(T2Fixture.ATT_IMAGE_NO_THUMB_CARD_C);
    assertThat(c.get("attachmentCount").asInt()).isEqualTo(1);
    assertThat(c.get("coverImage").isNull()).isTrue();
    assertThat(c.get("comments")).isEmpty();
    assertThat(c.get("commentCount").asInt()).isZero();
    assertThat(c.get("checklist")).isEmpty();
    assertThat(c.get("checklistTotal").asInt()).isZero();
    assertThat(c.get("assignees")).isEmpty();
    assertThat(c.get("labelIds")).isEmpty();
  }
}
