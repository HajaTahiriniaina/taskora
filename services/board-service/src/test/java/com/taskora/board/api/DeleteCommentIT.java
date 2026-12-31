package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.SymfonyStub;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-COMMENT-008, SC-COMMENT-009, SC-COMMENT-016 — {@code DELETE /api/comments/{id}} : auteur,
 * admin, owner → 204 ; autre membre → 403 (E2 corrigé, Symfony : 400), rien supprimé ; cascades
 * InnoDB (pièces jointes du commentaire supprimées, couverture et fichier Trello à {@code NULL}) ;
 * aucune activité, aucun appel à un autre service ; aucun message d'outbox sans fichier, un seul
 * ({@code StorageKeysReleased}, E11 corrigé, voir {@code CommentFileReleaseIT}) avec des fichiers ;
 * suppressions simultanées → 204 + 404.
 */
class DeleteCommentIT extends T4ApiTestBase {
  private static final String FORBIDDEN = "Vous ne pouvez supprimer que vos propres commentaires.";
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String IN_TRASH = "Cet élément est dans la corbeille.";

  private static boolean exists(int commentId) {
    return commentRow(commentId) != null;
  }

  private void assertDeletedWithoutSideEffects(String token, int commentId) {
    assertDeleted(token, commentId, 0);
  }

  private void assertDeleted(String token, int commentId, int expectedMessages) {
    long activities = activityCount();
    long messages = BoardDatabase.outboxCount();
    assertStatus(t4.deleteComment(token, commentId), 204);
    assertThat(exists(commentId)).isFalse();
    assertThat(activityCount()).as("aucune activité").isEqualTo(activities);
    assertThat(BoardDatabase.outboxCount())
        .as("messages d'outbox")
        .isEqualTo(messages + expectedMessages);
    assertThat(SymfonyStub.server().getAllServeEvents()).as("aucun appel à Symfony").isEmpty();
  }

  private static long activityCount() {
    return BoardDatabase.count("SELECT COUNT(*) FROM taskora.activity");
  }

  // ------------------------------------------------------------------ droits

  @Test
  @DisplayName(
      "SC-COMMENT-008 — l'auteur (membre) supprime son commentaire : 204, sans effet de bord")
  void authorDeletes() {
    assertDeletedWithoutSideEffects(carla(), T4Fixture.COMMENT_CARLA);
  }

  @Test
  @DisplayName("SC-COMMENT-008 — un admin supprime le commentaire d'un membre : 204")
  void adminDeletes() {
    assertDeletedWithoutSideEffects(admin(), T4Fixture.COMMENT_CARLA);
  }

  @Test
  @DisplayName("SC-COMMENT-008 — l'owner supprime le commentaire d'un membre : 204")
  void ownerDeletes() {
    assertDeletedWithoutSideEffects(owner(), T4Fixture.COMMENT_DAN);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-008 — un membre supprime son propre commentaire (Dan, nouveau membre) : 204")
  void memberDeletesOwn() {
    assertDeletedWithoutSideEffects(dan(), T4Fixture.COMMENT_DAN);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-016 — un membre qui n'est ni l'auteur ni gestionnaire → 403 exact (E2 corrigé), rien supprimé")
  void otherMemberForbidden() {
    assertNoWrites(
        () -> assertError(t4.deleteComment(member2(), T4Fixture.COMMENT_CARLA), 403, FORBIDDEN));
    assertNoWrites(
        () -> assertError(t4.deleteComment(danMartin(), T4Fixture.COMMENT_DAN), 403, FORBIDDEN));
    assertThat(exists(T4Fixture.COMMENT_CARLA)).isTrue();
    assertThat(exists(T4Fixture.COMMENT_DAN)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-016 — commentaire importé de Trello : son auteur = l'importateur (Alice) le supprime ; un membre non auteur → 403")
  void importedComment() {
    assertError(t4.deleteComment(member(), T4Fixture.COMMENT_EXTERNAL), 403, FORBIDDEN);
    assertDeletedWithoutSideEffects(owner(), T4Fixture.COMMENT_EXTERNAL);
  }

  @Test
  @DisplayName("SC-COMMENT-008 — carte archivée : la suppression reste permise (auteur Bruno), 204")
  void archivedCard() {
    assertDeletedWithoutSideEffects(admin(), T4Fixture.COMMENT_ON_ARCHIVED);
  }

  // ------------------------------------------------------------------ accès (404)

  @Test
  @DisplayName(
      "SC-COMMENT-016 — carte, liste ou tableau dans la corbeille : 404 Cet élément est dans la corbeille. pour un membre, rien supprimé")
  void trashed() {
    for (int id :
        List.of(
            T4Fixture.COMMENT_ON_TRASHED_CARD,
            T4Fixture.COMMENT_IN_TRASHED_LIST,
            T4Fixture.COMMENT_IN_TRASHED_BOARD)) {
      assertNoWrites(() -> assertError(t4.deleteComment(carla(), id), 404, IN_TRASH));
    }
  }

  @Test
  @DisplayName(
      "SC-COMMENT-016 — non-membre, inexistant : 404 Ressource introuvable., indiscernables (U8-a)")
  void notMemberOrMissing() {
    assertNoWrites(
        () -> assertError(t4.deleteComment(nonMember(), T4Fixture.COMMENT_CARLA), 404, NOT_FOUND));
    assertNoWrites(
        () -> assertError(t4.deleteComment(owner(), T4Fixture.COMMENT_BOARD_B), 404, NOT_FOUND));
    assertNoWrites(() ->
        assertError(
            t4.deleteComment(nonMember(), T4Fixture.COMMENT_IN_TRASHED_BOARD), 404, NOT_FOUND));
    assertIndistinguishable(
        t4.deleteComment(nonMember(), T4Fixture.COMMENT_CARLA),
        t4.deleteComment(nonMember(), 999_999),
        "non-membre / inexistant");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"abc", "0", "-1", "1.5", "99999999999", "%20"})
  @DisplayName("SC-COMMENT-016 — identifiant non entier positif → 404 Ressource introuvable. (E12)")
  void nonNumericId(String id) {
    assertNoWrites(() -> assertError(t4.deleteComment(owner(), id), 404, NOT_FOUND));
  }

  @Test
  @DisplayName("SC-COMMENT-016 — sans jeton → 401, rien supprimé")
  void anonymous() {
    assertNoWrites(() -> assertStatus(t4.deleteComment(null, T4Fixture.COMMENT_CARLA), 401));
  }

  // ------------------------------------------------------------------ cascades (SC-COMMENT-009)

  @Test
  @DisplayName(
      "SC-COMMENT-009 — commentaire à deux pièces jointes : les deux supprimées par cascade, couverture et fichier Trello à NULL, activités héritées conservées, un message de libération, aucune requête au stockage")
  void cascades() {
    long otherAttachments =
        BoardDatabase.count(
            "SELECT COUNT(*) FROM taskora.attachment WHERE comment_id IS NULL OR comment_id <> ?",
            T4Fixture.COMMENT_FILES);
    assertThat(attachmentsOfComment(T4Fixture.COMMENT_FILES)).hasSize(2);

    assertDeleted(carla(), T4Fixture.COMMENT_FILES, 1);

    assertThat(attachmentsOfComment(T4Fixture.COMMENT_FILES)).isEmpty();
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.attachment WHERE id IN (?, ?)",
                T4Fixture.ATT_PHOTO,
                T4Fixture.ATT_PLAN))
        .isZero();
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.attachment"))
        .as("autres pièces jointes intactes")
        .isEqualTo(otherAttachments);
    assertThat(
            BoardDatabase.scalar(
                "SELECT cover_attachment_id FROM taskora.card WHERE id = ?", T4Fixture.CARD_LEGACY))
        .as("couverture à NULL")
        .isNull();
    assertThat(
            BoardDatabase.scalar(
                "SELECT attachment_id FROM taskora.trello_import_file WHERE id = ?",
                T4Fixture.TRELLO_FILE))
        .as("fichier Trello conservé, lien à NULL")
        .isNull();
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.trello_import_file WHERE id = ?",
                T4Fixture.TRELLO_FILE))
        .isEqualTo(1);
    assertThat(
            BoardDatabase.count("SELECT COUNT(*) FROM taskora.activity WHERE id IN (42701, 42702)"))
        .as("historique des pièces jointes conservé")
        .isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-008 — corps de requête ignoré ; les autres commentaires de la carte sont intacts")
  void bodyIgnoredOthersIntact() {
    List<Map<String, Object>> before = comments(T4Fixture.CARD);
    RawResponse r =
        raw("DELETE", carla(), "/api/comments/" + T4Fixture.COMMENT_CARLA, "{\"id\":42411}");
    assertThat(r.status()).isEqualTo(204);
    List<Map<String, Object>> after = comments(T4Fixture.CARD);
    assertThat(after).hasSize(before.size() - 1);
    assertThat(exists(T4Fixture.COMMENT_DAN)).isTrue();
  }

  // ------------------------------------------------------------------ concurrence

  @Test
  @DisplayName(
      "SC-COMMENT-008 — deux suppressions simultanées du même commentaire : une 204, une 404 Ressource introuvable., jamais 5xx")
  void concurrentDeletes() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    List<RawResponse> responses = new ArrayList<>();
    try {
      List<Future<RawResponse>> futures = new ArrayList<>();
      for (String token : List.of(carla(), owner())) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return raw("DELETE", token, "/api/comments/" + T4Fixture.COMMENT_CARLA, null);
            }));
      }
      start.countDown();
      for (Future<RawResponse> f : futures) {
        responses.add(f.get());
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(responses.stream().map(RawResponse::status).sorted().toList())
        .containsExactly(204, 404);
    RawResponse notFound =
        responses.stream().filter(r -> r.status() == 404).findFirst().orElseThrow();
    assertThat(json(notFound.body()).get("error").asString()).isEqualTo(NOT_FOUND);
    assertThat(exists(T4Fixture.COMMENT_CARLA)).isFalse();
  }
}
