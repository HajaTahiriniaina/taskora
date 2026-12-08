package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.StorageInspectionStub;
import com.taskora.board.support.StorageInspectionStub.Obj;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-022 — compte MariaDB {@code board} SANS le droit {@code INSERT} sur {@code
 * taskora.attachment} ({@code BOARD_GRANT_COMMENT_FILES=off}, état par défaut de la base) : un
 * commentaire qui doit créer une pièce jointe → 503 {@code Service de fichiers indisponible,
 * réessayez.}, rien d'écrit (ni commentaire, ni activité, ni message), journal {@code ERROR} sans
 * contenu, nom ni clé ; sans fichier à créer → 201 (aucune insertion dans {@code attachment}).
 */
@ExtendWith(OutputCaptureExtension.class)
class CommentFilesGrantIT extends T4ApiTestBase {
  private static final String UNAVAILABLE = "Service de fichiers indisponible, réessayez.";
  private static final String NEW_KEY = T4Fixture.fileKey(31, "sans-droit.pdf");

  @Override
  protected boolean grantCommentFiles() {
    return false;
  }

  @BeforeEach
  void storage() {
    Map<String, Obj> t = StorageInspectionStub.table();
    t.put(NEW_KEY, new Obj("application/pdf", 31));
    StorageInspectionStub.objects(t);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-022 — précondition : le compte board n'a pas INSERT sur taskora.attachment (erreur 1142)")
  void precondition() {
    assertThat(attachmentInsertGranted()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-022 — sans droit INSERT, un fichier à créer → 503 exact, rien d'écrit, ERROR sans contenu, nom ni clé")
  void fileWithoutGrant(CapturedOutput output) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    assertError(
        t4.comment(
            carla(),
            T4Fixture.CARD,
            "<p>t4-secret-droit <a href=\"/uploads/" + NEW_KEY + "\">nom-secret.pdf</a></p>"),
        503,
        UNAVAILABLE);
    assertNothingWritten(before);
    String all = output.getAll();
    assertThat(all).contains("ERROR");
    assertThat(all)
        .as("aucun contenu, nom de fichier ni clé dans les journaux")
        .doesNotContain(T4Fixture.SECRET_MARK)
        .doesNotContain("nom-secret.pdf")
        .doesNotContain(NEW_KEY);
  }

  @Test
  @DisplayName("SC-COMMENT-022 — sans droit INSERT, commentaire sans fichier → 201")
  void noFileWithoutGrant() {
    JsonNode body = ok(t4.comment(carla(), T4Fixture.CARD, "<p>t4-secret-sans fichier</p>"), 201);
    assertThat(commentRow(body.get("id").asInt())).isNotNull();
    assertThat(StorageInspectionStub.calls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-022 — sans droit INSERT, seules des clés connues ou absentes du stockage → 201 (aucune insertion dans attachment)")
  void nothingToCreateWithoutGrant() {
    String absent = T4Fixture.fileKey(32, "absent.pdf");
    Map<String, Obj> t = StorageInspectionStub.table();
    t.put(absent, null);
    StorageInspectionStub.objects(t);
    long before = attachmentCount();
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p><a href=\"/uploads/"
                    + T4Fixture.KEY_KNOWN
                    + "\">k</a><a href=\"/uploads/"
                    + absent
                    + "\">a</a></p>"),
            201);
    assertThat(body.get("attachments")).isEmpty();
    assertThat(attachmentCount()).isEqualTo(before);
  }
}
