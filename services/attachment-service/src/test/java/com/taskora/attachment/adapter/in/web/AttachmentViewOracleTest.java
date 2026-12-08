package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.domain.model.AttachmentNaming;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.AttachmentView;
import com.taskora.attachment.domain.model.OfficePreview;
import com.taskora.attachment.domain.model.UserSummaryRow;
import com.taskora.attachment.support.PhpOracle;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-029 — représentation d'une pièce jointe : O8 ({@code Attachment::getExtension}, {@code
 * isImage}), O9 ({@code DocumentPreview::supports}) et O12 ({@code new
 * JsonResponse(Presenter::attachment($a))}), égalité d'<b>arbre</b> JSON (jeu P).
 */
class AttachmentViewOracleTest {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final DateTimeFormatter SQL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  static Stream<Arguments> naming() {
    return PhpOracle.results("t0-attachment-naming.json").stream()
        .filter(r -> !PhpOracle.isBinary(r.get("name")) && !PhpOracle.isBinary(r.get("storageKey")))
        .map(
            r -> Arguments.of(PhpOracle.str(r.get("name")), PhpOracle.str(r.get("storageKey")), r));
  }

  static Stream<Arguments> presenter() {
    return PhpOracle.results("t0-presenter.json").stream()
        .map(r -> Arguments.of(r.get("row").get("id").asLong(), r));
  }

  static AttachmentRow row(JsonNode r) {
    JsonNode u = r.get("uploader");
    UserSummaryRow uploader =
        u == null || u.isNull()
            ? null
            : new UserSummaryRow(
                u.get("id").asLong(),
                u.get("email").asString(),
                u.get("name").asString(),
                u.get("avatarColor").asString());
    return new AttachmentRow(
        r.get("id").asLong(),
        100L,
        uploader == null ? null : uploader.id(),
        r.get("commentId").isNull() ? null : r.get("commentId").asLong(),
        r.get("name").asString(),
        r.get("storageKey").asString(),
        r.get("mimeType").asString(),
        r.get("size").asLong(),
        r.get("thumbKey").isNull() ? null : r.get("thumbKey").asString(),
        r.get("previewKey").isNull() ? null : r.get("previewKey").asString(),
        LocalDateTime.parse(r.get("createdAt").asString(), SQL),
        uploader);
  }

  private static String createdAt(String wall) {
    JsonNode r =
        PhpOracle.results("t0-presenter.json").stream()
            .filter(x -> x.get("row").get("createdAt").asString().equals(wall))
            .findFirst()
            .orElseThrow();
    return AttachmentView.of(row(r.get("row")), PARIS).createdAt();
  }

  @ParameterizedTest(name = "[{index}] « {0} » / {1}")
  @MethodSource("naming")
  @DisplayName(
      "SC-ATTACH-029 — O8 et O9 : extension (nom puis clé, minuscules), image (clé) et aperçu"
          + " Office identiques à Attachment et DocumentPreview")
  void namingLikeEntity(String name, String key, JsonNode oracle) {
    String ext = AttachmentNaming.extension(name, key);
    assertThat(ext).as("getExtension").isEqualTo(oracle.get("extension").get("value").asString());
    assertThat(AttachmentNaming.isImage(key))
        .as("isImage")
        .isEqualTo(oracle.get("isImage").get("value").asBoolean());
    assertThat(OfficePreview.supports(ext))
        .as("DocumentPreview::supports")
        .isEqualTo(oracle.get("supports").get("value").asBoolean());
  }

  @ParameterizedTest(name = "ligne {0}")
  @MethodSource("presenter")
  @DisplayName(
      "SC-ATTACH-029 — O12 : arbre JSON identique à Presenter::attachment (11 champs, uploader nul"
          + " si absent, createdAt ATOM de Paris)")
  void jsonTreeLikePresenter(long id, JsonNode oracle) {
    String json = AttachmentJson.write(AttachmentView.of(row(oracle.get("row")), PARIS));
    JsonNode actual = PhpOracle.JSON.readTree(json);
    JsonNode expected = PhpOracle.JSON.readTree(PhpOracle.str(PhpOracle.value(oracle)));
    assertThat(actual).isEqualTo(expected);
    assertThat(actual.propertyNames()).containsExactlyElementsOf(expected.propertyNames());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-029 — heures inexistante (mars : 02:30 → 03:30+02:00) et ambiguë (octobre :"
          + " 02:30 → +01:00, Doctrine) de Paris, comme l'oracle")
  void dstEdges() {
    assertThat(createdAt("2026-03-29 02:30:00")).isEqualTo("2026-03-29T03:30:00+02:00");
    assertThat(createdAt("2026-10-25 02:30:00")).isEqualTo("2026-10-25T02:30:00+01:00");
    JsonNode ambiguous =
        PhpOracle.results("t0-presenter.json").stream()
            .filter(r -> "2026-10-25 02:30:00".equals(r.get("row").get("createdAt").asString()))
            .findFirst()
            .orElseThrow();
    String json = AttachmentJson.write(AttachmentView.of(row(ambiguous.get("row")), PARIS));
    assertThat(PhpOracle.JSON.readTree(json).get("createdAt"))
        .isEqualTo(
            PhpOracle.JSON.readTree(PhpOracle.str(PhpOracle.value(ambiguous))).get("createdAt"));
    assertThat(
            PhpOracle.results("t0-presenter.json").stream()
                .map(r -> r.get("row").get("createdAt").asString()))
        .as("le jeu P couvre l'heure inexistante de mars et l'heure ambiguë d'octobre")
        .anyMatch(s -> s.startsWith("2026-03-29 02:"))
        .anyMatch(s -> s.startsWith("2026-10-25 02:"));
  }
}
