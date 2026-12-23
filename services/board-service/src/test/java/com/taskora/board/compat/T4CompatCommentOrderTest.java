package com.taskora.board.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-COMMENT-001 / SC-COMMENT-002 (revue T4 boucle 2, §4.3) — vérificateur d'ordre et ordre
 * canonique de {@code comments[]} de la fiche ({@link T4Compat#canonicalComments}), joués dans le
 * build par défaut (sans pile) : la règle {@code createdAt DESC, id ASC} est prouvée sur le corps
 * brut de chaque jumeau, puis la comparaison porte sur l'ordre de création ({@code id ASC}),
 * indépendant de la seconde où tombent les commentaires.
 */
class T4CompatCommentOrderTest {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String T0 = "2026-12-08T10:00:00+01:00";
  private static final String T1 = "2026-12-08T10:00:01+01:00";
  private static final String T2 = "2026-12-08T10:00:02+01:00";

  /** Fiche minimale : paires {@code (id, createdAt)} dans l'ordre fourni. */
  private static JsonNode card(Object... idAndDate) {
    StringBuilder json = new StringBuilder("{\"title\":\"c\",\"comments\":[");
    for (int i = 0; i < idAndDate.length; i += 2) {
      if (i > 0) {
        json.append(',');
      }
      json.append("{\"id\":")
          .append(idAndDate[i])
          .append(",\"content\":\"x\",\"createdAt\":\"")
          .append(idAndDate[i + 1])
          .append("\"}");
    }
    return JSON.readTree(json.append("]}").toString());
  }

  private static String ids(JsonNode card) {
    StringBuilder out = new StringBuilder();
    card.get("comments").forEach(c -> out.append(c.get("id").asInt()).append(' '));
    return out.toString().trim();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — createdAt décroissant, égalités départagées par id croissant : accepté, ordre canonique id ASC")
  void acceptsTiesBrokenByAscendingId() {
    JsonNode raw = card(12, T2, 10, T1, 11, T1, 9, T0);

    JsonNode canonical = T4Compat.canonicalComments("board", "fiche", raw);

    assertThat(ids(canonical)).isEqualTo("9 10 11 12");
    assertThat(ids(raw)).as("le corps brut n'est pas modifié").isEqualTo("12 10 11 9");
  }

  @Test
  @DisplayName("SC-COMMENT-001 — toutes dates égales, id croissants : accepté")
  void acceptsAllTiedAscending() {
    assertThatCode(() -> T4Compat.canonicalComments("symfony", "fiche", card(5, T1, 6, T1, 7, T1)))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — createdAt croissant (le plus ancien d'abord) : rejeté, message explicite")
  void rejectsAscendingCreatedAt() {
    JsonNode raw = card(9, T0, 10, T1);

    assertThatThrownBy(() -> T4Compat.canonicalComments("symfony", "fiche", raw))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("symfony")
        .hasMessageContaining("fiche")
        .hasMessageContaining("id 9")
        .hasMessageContaining("id 10")
        .hasMessageContaining("10:00:00")
        .hasMessageContaining("10:00:01");
  }

  @Test
  @DisplayName("SC-COMMENT-001 — départage id DESC à instant égal : rejeté")
  void rejectsDescendingIdOnTie() {
    JsonNode raw = card(11, T1, 10, T1);

    assertThatThrownBy(() -> T4Compat.canonicalComments("board", "fiche", raw))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("board")
        .hasMessageContaining("id 11")
        .hasMessageContaining("id 10");
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — même id deux fois à instant égal : rejeté (id strictement croissant)")
  void rejectsEqualIdOnTie() {
    JsonNode raw = card(10, T1, 10, T1);

    assertThatThrownBy(() -> T4Compat.canonicalComments("board", "fiche", raw))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — deux jumeaux aux secondes différentes mais même règle : même corps canonique")
  void twinsOnDifferentSecondsGiveTheSameCanonicalBody() {
    // Symfony : les trois commentaires dans la même seconde (id ASC en pratique).
    JsonNode symfony = card(1, T1, 2, T1, 3, T1);
    // board : le troisième tombe une seconde plus tard, donc passe en tête.
    JsonNode board = card(3, T2, 1, T1, 2, T1);
    assertThat(ids(symfony)).isNotEqualTo(ids(board));

    JsonNode a = T4Compat.canonicalComments("symfony", "fiche", symfony);
    JsonNode b = T4Compat.canonicalComments("board", "fiche", board);

    assertThat(ids(a)).isEqualTo("1 2 3");
    assertThat(T2Compat.normalized(b)).isEqualTo(T2Compat.normalized(a));
  }

  @Test
  @DisplayName("SC-COMMENT-001 — le contenu des commentaires reste comparé après réordonnancement")
  void differentContentStillDiffers() {
    JsonNode one = card(1, T1, 2, T1);
    JsonNode other = one.deepCopy();
    ((ObjectNode) other.get("comments").get(1)).put("content", "y");

    assertThat(T2Compat.normalized(T4Compat.canonicalComments("board", "fiche", other)))
        .isNotEqualTo(T2Compat.normalized(T4Compat.canonicalComments("symfony", "fiche", one)));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — corps sans tableau comments (historique, création, null) : rendu tel quel")
  void bodiesWithoutCommentsAreUntouched() {
    JsonNode history = JSON.readTree("{\"items\":[{\"id\":2},{\"id\":1}]}");

    assertThat(T4Compat.canonicalComments("board", "historique", history)).isSameAs(history);
    assertThat(T4Compat.canonicalComments("board", "x", null)).isNull();
  }
}
