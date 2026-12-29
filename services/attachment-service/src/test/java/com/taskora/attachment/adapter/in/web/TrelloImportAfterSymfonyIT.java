package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImportTestBase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-023 (critique) — copie d'import sur un tableau où Symfony a déjà copié des fichiers
 * (couverture posée, liens réécrits, aucun reçu) : son travail reste intact et la nouvelle copie
 * donne le résultat de {@code TrelloFileTransfer}, dont le motif est lu dans le PHP.
 */
class TrelloImportAfterSymfonyIT extends TrelloImportTestBase {
  private static final Path SYMFONY =
      Path.of("src/test/resources/php-source/src/Service/TrelloFileTransfer.php");
  private static final String SYMFONY_KEY = "2026/11/symfony/plan.png";
  private static final String CARDS = "https://trello.com/1/cards/" + "a".repeat(24);

  private static String symfony() {
    try {
      return Files.readString(SYMFONY);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  /** Motif de {@code rewriteLinks} pour le fichier Trello {@code id}. */
  private static Pattern symfonyPattern(String id) {
    Matcher m =
        Pattern.compile("\\$pattern = '#(.*)'\\.preg_quote\\(\\$id, '#'\\)\\.'(.*)#';")
            .matcher(symfony());
    assertThat(m.find()).as("motif de rewriteLinks").isTrue();
    return Pattern.compile(unquote(m.group(1)) + Pattern.quote(id) + unquote(m.group(2)));
  }

  /** Chaîne PHP entre apostrophes : seuls {@code \'} et {@code \\} sont des échappements. */
  private static String unquote(String php) {
    return php.replaceAll("\\\\(['\\\\])", "$1");
  }

  private static void update(String sql, Object... args) {
    try (Connection c = AttachmentDatabase.rootConnection();
        PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      ps.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Map<String, Object> card() {
    return AttachmentDatabase.query(
            "SELECT description, cover, cover_attachment_id FROM taskora.card WHERE id = ?", CARD)
        .getFirst();
  }

  private static List<Map<String, Object>> comments() {
    return AttachmentDatabase.query(
        "SELECT content FROM taskora.comment WHERE card_id = ? ORDER BY id", CARD);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-023 couverture et liens posés par Symfony laissés intacts ; liens du nouveau"
          + " fichier réécrits comme par TrelloFileTransfer")
  void symfonyWorkLeftUntouched() {
    // La règle de couverture de Symfony : jamais par-dessus une couverture posée.
    assertThat(symfony())
        .contains("$file->isCover() && $stored['image'] && !$card->getCoverAttachment()");

    Copy copy = Copy.of(CARD);
    copy.set("name", "photo.png");
    copy.set("cover", "true");
    copy.file(T2Images.png(40, 40));
    String next = TrelloImport.trelloId(copy.fileId);
    String copied = TrelloImport.trelloId(TrelloImport.nextFileId());

    // Ce que TrelloFileTransfer::attach a laissé pour le fichier déjà copié.
    update(
        "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id) VALUES ('plan.png', ?, 'image/png', 7, '2026-05-04 12:34:56', ?, ?)",
        SYMFONY_KEY,
        CARD,
        T2Data.ALICE);
    long symfonyRow =
        AttachmentDatabase.count(
            "SELECT id FROM taskora.attachment WHERE storage_key = ?", SYMFONY_KEY);
    Map<String, Object> before = T2Data.row(symfonyRow);
    String text =
        "![plan](/uploads/"
            + SYMFONY_KEY
            + ") puis "
            + CARDS
            + "/attachments/"
            + next
            + "/download/photo.png) et \""
            + CARDS
            + "/attachments/"
            + next
            + "/previews/x\" mais "
            + CARDS
            + "/attachments/"
            + copied
            + "/autre";
    update(
        "UPDATE taskora.card SET description = ?, cover = NULL, cover_attachment_id = ?"
            + " WHERE id = ?",
        text,
        symfonyRow,
        CARD);
    update(
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id) VALUES (?,"
            + " '2026-12-01 10:00:00', ?, ?)",
        text,
        CARD,
        T2Data.ALICE);

    Imported result = copy(copy);

    String expected = symfonyPattern(next).matcher(text).replaceAll("/uploads/" + result.key());
    assertThat(expected).isNotEqualTo(text).contains("/uploads/" + SYMFONY_KEY);
    assertThat(card().get("description")).isEqualTo(expected);
    assertThat(comments()).extracting(r -> r.get("content")).containsExactly(expected);
    assertThat(((Number) card().get("cover_attachment_id")).longValue()).isEqualTo(symfonyRow);
    assertThat(card().get("cover")).isNull();
    assertThat(T2Data.row(symfonyRow)).isEqualTo(before);
    assertThat(T2Data.rows(CARD)).hasSize(2);
    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM attachment.import_file_receipt"))
        .as("aucun reçu pour le fichier de Symfony")
        .isEqualTo(1);
  }
}
