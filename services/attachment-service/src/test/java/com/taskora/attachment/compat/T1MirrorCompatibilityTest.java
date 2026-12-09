package com.taskora.attachment.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.T1MirrorSeed.Case;
import io.restassured.response.Response;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-037 (critique) — miroir de T1 : Symfony ({@code api:80}) contre attachment-service
 * ({@code attachment:8080}), même base, même stockage, mêmes requêtes (corpus semé par l'API
 * Symfony), règles de comparaison de {@code x-tranches.T1.mirror}. Trois passes de stockage
 * ({@code local}, {@code s3}, {@code s3} avec {@code AWS_S3_PUBLIC_URL}) : {@code
 * -Dcompat.storage.driver}. Exécuté par Manuel (tag {@code compat}).
 */
@Tag("compat")
class T1MirrorCompatibilityTest {
  static final T1MirrorSeed seed = T1MirrorSeed.seed();

  static Stream<Case> compared() {
    return seed.cases().stream().filter(Case::compared);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("compared")
  @DisplayName("SC-ATTACH-037 — mêmes statut, en-têtes et corps que Symfony")
  void same(Case c) {
    Response[] r = seed.play(c);
    T1MirrorSeed.assertSame(c.label(), r[0], r[1]);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-037 — DV-12 : « abc », « 01 », « 0 » : Symfony répond autrement, attachment-service"
          + " 404 « Ressource introuvable. » (divergence nommée)")
  void identifierDivergence() {
    List<Case> named = seed.cases().stream().filter(c -> "DV-12".equals(c.divergence())).toList();
    assertThat(named).isNotEmpty();
    for (Case c : named) {
      Response[] r = seed.play(c);
      assertThat(r[1].statusCode()).as(c.label()).isEqualTo(404);
      assertThat(r[1].asString()).as(c.label()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
    }
  }
}
