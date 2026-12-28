package com.taskora.gateway.compat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-GW-002, SC-GW-029 (revue B1) — la normalisation du miroir masque les identifiants de liste
 * utilisés comme clés d'objet, là seulement : tout autre écart reste vu.
 */
class MirrorNormalizerTest {

  /** Réponse de {@code /api/boards/{id}/cards} : une entrée par liste. */
  private static String cards(String listKey, String title, int total) {
    return "{\""
        + listKey
        + "\":{\"items\":[{\"id\":7,\"listId\":"
        + listKey
        + ",\"title\":\""
        + title
        + "\"}],\"total\":"
        + total
        + ",\"offset\":0}}";
  }

  private static String normalized(String body) {
    return MirrorNormalizer.normalize(body, "passe");
  }

  @Test
  @DisplayName("SC-GW-002 SC-GW-029 — clé d'identifiant de liste masquée, une ou plusieurs listes")
  void listIdKeysAreMasked() {
    assertThat(normalized(cards("1", "Carte", 1))).isEqualTo(normalized(cards("5", "Carte", 1)));
    assertThat(normalized("{\"1\":{\"items\":[],\"total\":0},\"2\":{\"items\":[],\"total\":0}}"))
        .isEqualTo(
            normalized("{\"15\":{\"items\":[],\"total\":0},\"16\":{\"items\":[],\"total\":0}}"));
  }

  @ParameterizedTest(name = "titre {0}, total {1}")
  @CsvSource({"Autre, 1", "Carte, 2"})
  @DisplayName("SC-GW-002 SC-GW-029 — un autre champ différent reste vu")
  void anotherDifferentFieldIsStillSeen(String title, int total) {
    assertThat(normalized(cards("5", title, total)))
        .isNotEqualTo(normalized(cards("1", "Carte", 1)));
  }

  @Test
  @DisplayName("SC-GW-002 SC-GW-029 — une liste en plus ou en moins reste vue")
  void listCountIsStillSeen() {
    assertThat(normalized("{\"1\":{\"items\":[],\"total\":0},\"2\":{\"items\":[],\"total\":0}}"))
        .isNotEqualTo(normalized("{\"5\":{\"items\":[],\"total\":0}}"));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = ';',
      value = {
        "{\"1\":{\"name\":\"a\"}};{\"5\":{\"name\":\"a\"}}",
        "{\"1\":\"a\"};{\"5\":\"a\"}",
        "{\"1\":[1]};{\"5\":[1]}",
        "{\"total\":1};{\"total\":5}",
        "{\"1\":{\"total\":0,\"items\":[]}};{\"5\":{\"total\":0,\"items\":[]}}"
      })
  @DisplayName("SC-GW-002 SC-GW-029 — clé numérique d'un autre objet : non masquée")
  void otherNumericKeysAreStillSeen(String before, String after) {
    assertThat(normalized(after)).isNotEqualTo(normalized(before));
  }
}
