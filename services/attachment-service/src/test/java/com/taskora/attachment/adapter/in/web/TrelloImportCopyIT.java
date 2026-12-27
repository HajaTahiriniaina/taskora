package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImportTestBase;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-013 et SC-IMPORT-059 — la pièce jointe copiée est celle que Symfony aurait écrite. */
class TrelloImportCopyIT extends TrelloImportTestBase {
  private static final Pattern KEY = Pattern.compile("^\\d{4}/\\d{2}/[0-9a-f]{32}/(?<tail>[^/]+)$");

  private static byte[] text() {
    return "du texte, pas une image".getBytes(StandardCharsets.UTF_8);
  }

  private static String suffix(String key) {
    var m = KEY.matcher(key);
    assertThat(m.matches()).as("clé %s", key).isTrue();
    return m.group("tail");
  }

  private Map<String, Object> row(long id) {
    return AttachmentDatabase.query(
            "SELECT name, storage_key, mime_type, size, card_id, uploader_id, comment_id,"
                + " thumb_key, preview_key, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS at"
                + " FROM taskora.attachment WHERE id = ?",
            id)
        .getFirst();
  }

  /** (nom brut de la ligne Trello, même nom sans NUL, {@code /} ni {@code \}, contenu). */
  static Stream<Arguments> names() {
    return Stream.of(
        Arguments.of("a/b.png", "ab.png", T2Images.png(20, 20)),
        Arguments.of("..\\..\\etc\\passwd", "....etcpasswd", text()),
        Arguments.of("no\0nul.txt", "nonul.txt", text()),
        Arguments.of("sans extension", "sans extension", text()),
        Arguments.of("é".repeat(251) + ".jpg", "é".repeat(251) + ".jpg", T2Images.jpeg(30, 30)),
        Arguments.of("faux.png", "faux.png", text()),
        Arguments.of("faux.pdf", "faux.pdf", text()),
        Arguments.of("Relevé de chantier n°2.JPG", "Relevé de chantier n°2.JPG", text()),
        Arguments.of(
            "photo.jpg", "photo.jpg", T2Images.withOrientation(T2Images.jpeg(1200, 800), 6)),
        Arguments.of("grande.png", "grande.png", T2Images.noisePng(700, 700)),
        Arguments.of("   ", "   ", text()));
  }

  @ParameterizedTest(name = "{index} — {1}")
  @MethodSource("names")
  @DisplayName(
      "SC-IMPORT-059 nom brut, clé, type, taille et miniature : ceux d'un envoi de T2 du même fichier")
  void sameAsT2Upload(String rawName, String reducedName, byte[] content) {
    // Référence : l'envoi public de T2 (déjà comparé à Uploads::storeLocal), nom déjà réduit.
    Resp upload = postFile(ALICE, CARD, reducedName, "application/octet-stream", content);
    assertThat(upload.status()).as(upload.text()).isEqualTo(201);
    Map<String, Object> reference = row(upload.json().get("id").asLong());

    Copy copy = Copy.of(CARD);
    copy.set("name", rawName);
    copy.file(content);
    Imported result = copy(copy);

    Map<String, Object> written = row(result.attachmentId());
    assertThat(written.get("name")).isEqualTo(rawName);
    assertThat(written.get("storage_key")).isEqualTo(result.key());
    assertThat(suffix(result.key())).isEqualTo(suffix((String) reference.get("storage_key")));
    assertThat(written.get("mime_type")).isEqualTo(reference.get("mime_type"));
    assertThat(((Number) written.get("size")).longValue()).isEqualTo(content.length);
    assertThat(written.get("comment_id")).isNull();
    assertThat(written.get("preview_key")).isNull();
    assertThat(storage().read(result.key())).isEqualTo(content);
    if (reference.get("thumb_key") == null) {
      assertThat(written.get("thumb_key")).isNull();
    } else {
      String thumb = (String) written.get("thumb_key");
      assertThat(thumb).endsWith("/thumb.webp");
      assertThat(storage().read(thumb))
          .isEqualTo(storage().read((String) reference.get("thumb_key")));
    }
    assertThat(result.image()).isEqualTo(upload.json().get("image").asBoolean());
  }

  @Test
  @DisplayName("SC-IMPORT-059 le nom de la partie file est ignoré")
  void partFilenameIgnored() {
    Copy copy = Copy.of(CARD);
    copy.filename("../../intrus.html");
    Imported result = copy(copy);
    assertThat(row(result.attachmentId()).get("name")).isEqualTo("note.txt");
    assertThat(suffix(result.key())).isEqualTo("note.txt");
  }

  @ParameterizedTest
  @ValueSource(strings = {"2026-05-04 12:34:56", "2026-03-29 02:30:00", "2026-10-25 02:30:00"})
  @DisplayName("SC-IMPORT-059 date Trello écrite telle quelle, même hors de l'heure d'été")
  void dateWrittenAsIs(String date) {
    Copy copy = Copy.of(CARD);
    copy.set("date", date);
    assertThat(row(copy(copy).attachmentId()).get("at")).isEqualTo(date);
  }

  @Test
  @DisplayName("SC-IMPORT-059 auteur donné ou nul ; ni historique, ni notification, ni événement")
  void uploaderAndNoSideEffect() {
    long activities = T2Data.activityCount();
    long notifications = AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.notification");

    Imported withAuthor = copy(Copy.of(CARD));
    Copy anonymous = Copy.of(CARD);
    anonymous.remove("uploaderId");
    Imported without = copy(anonymous);

    assertThat(((Number) row(withAuthor.attachmentId()).get("uploader_id")).intValue())
        .isEqualTo(ALICE);
    assertThat(row(without.attachmentId()).get("uploader_id")).isNull();
    assertThat(T2Data.activityCount()).isEqualTo(activities);
    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.notification"))
        .isEqualTo(notifications);
    assertThat(T2Data.outbox()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(ints = {T2Data.CARD_ARCHIVED, T2Data.CARD_TRASHED})
  @DisplayName("SC-IMPORT-059 carte archivée ou à la corbeille : acceptée (EI8)")
  void archivedOrTrashedCardAccepted(int card) {
    assertThat(row(copy(Copy.of(card)).attachmentId()).get("card_id")).isEqualTo(card);
  }

  private Map<String, Object> cardCover() {
    return AttachmentDatabase.query(
            "SELECT cover, cover_attachment_id FROM taskora.card WHERE id = ?", CARD)
        .getFirst();
  }

  private void color() {
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.card SET cover = 'blue' WHERE id = " + CARD));
  }

  private Imported cover(boolean cover, byte[] content, String name) {
    Copy copy = Copy.of(CARD);
    copy.set("cover", String.valueOf(cover));
    copy.set("name", name);
    copy.file(content);
    return copy(copy);
  }

  @Test
  @DisplayName("SC-IMPORT-013 image de couverture, carte sans couverture : posée, couleur retirée")
  void coverSet() {
    color();
    Imported result = cover(true, T2Images.png(40, 40), "c.png");
    assertThat(((Number) cardCover().get("cover_attachment_id")).longValue())
        .isEqualTo(result.attachmentId());
    assertThat(cardCover().get("cover")).isNull();
  }

  @Test
  @DisplayName("SC-IMPORT-013 couverture déjà posée : inchangée")
  void existingCoverKept() {
    Imported first = cover(true, T2Images.png(40, 40), "un.png");
    cover(true, T2Images.png(50, 50), "deux.png");
    assertThat(((Number) cardCover().get("cover_attachment_id")).longValue())
        .isEqualTo(first.attachmentId());
  }

  @Test
  @DisplayName("SC-IMPORT-013 cover faux, ou fichier qui n'est pas une image : carte inchangée")
  void noCover() {
    color();
    cover(false, T2Images.png(40, 40), "c.png");
    cover(true, text(), "c.txt");
    assertThat(cardCover().get("cover_attachment_id")).isNull();
    assertThat(cardCover().get("cover")).isEqualTo("blue");
  }

  @Test
  @DisplayName("SC-IMPORT-059 sans les droits du §4 : 500, rien d'écrit, objets supprimés")
  void withoutGrantsNothingIsWritten() {
    State before = state();
    TrelloImport.revoke();
    try {
      Copy copy = Copy.of(CARD);
      copy.set("cover", "true");
      copy.file(T2Images.png(40, 40));
      var answer = copy.send(port);
      assertThat(answer.status()).as(answer.body()).isEqualTo(500);
    } finally {
      TrelloImport.grant();
    }
    assertThat(state()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-058 reçu V4 : une ligne par fichier copié, avec sa cible et son résultat")
  void receiptWritten() {
    Copy copy = Copy.of(CARD);
    Imported result = copy(copy);
    Map<String, Object> receipt =
        AttachmentDatabase.query(
                "SELECT board_id, card_id, trello_id, attachment_id, storage_key, image,"
                    + " ABS(TIMESTAMPDIFF(SECOND, created_at, UTC_TIMESTAMP(6))) AS age"
                    + " FROM attachment.import_file_receipt WHERE file_id = ?",
                copy.fileId)
            .getFirst();
    assertThat(((Number) receipt.get("board_id")).intValue()).isEqualTo(BOARD);
    assertThat(((Number) receipt.get("card_id")).intValue()).isEqualTo(CARD);
    assertThat(receipt.get("trello_id")).isEqualTo(TrelloImport.trelloId(copy.fileId));
    assertThat(((Number) receipt.get("attachment_id")).longValue())
        .isEqualTo(result.attachmentId());
    assertThat(receipt.get("storage_key")).isEqualTo(result.key());
    assertThat(((Number) receipt.get("age")).longValue()).isLessThan(300);
  }
}
