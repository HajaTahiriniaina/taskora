package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3WebTestBase;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * SC-ATTACH-054 — conversion réelle : service complet contre l'image Gotenberg de compose, épinglée
 * par la même empreinte.
 */
class GotenbergRealConversionIT extends T3WebTestBase {
  private static final String IMAGE =
      "gotenberg/gotenberg@sha256:53073e798c8ef39ea2187e44cb67bab77894ea2509100b94c4fe3b461f7b2996";
  private static GenericContainer<?> gotenberg;

  @SuppressWarnings("resource")
  private static synchronized String url() {
    if (gotenberg == null) {
      gotenberg =
          new GenericContainer<>(
                  DockerImageName.parse(IMAGE).asCompatibleSubstituteFor("gotenberg/gotenberg"))
              .withExposedPorts(3000)
              .waitingFor(
                  Wait.forHttp("/health").forPort(3000).withStartupTimeout(Duration.ofMinutes(5)));
      gotenberg.start();
    }
    return "http://" + gotenberg.getHost() + ":" + gotenberg.getMappedPort(3000);
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("GOTENBERG_URL", GotenbergRealConversionIT::url);
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @AfterAll
  static synchronized void stop() {
    if (gotenberg != null) {
      gotenberg.stop();
      gotenberg = null;
    }
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  static Stream<Arguments> documents() {
    return Stream.of(
        Arguments.of("lettre.docx", T3Data.corpus("document.docx")),
        Arguments.of("budget.xlsx", T3Data.corpus("classeur.xlsx")),
        Arguments.of("texte.odt", T3Data.odt()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("documents")
  @DisplayName(
      "SC-ATTACH-054 conversion réelle par Gotenberg 8 (image de compose) : l'objet apercu.pdf commence par %PDF-")
  void realConversion(String name, byte[] bytes) {
    Doc doc = T3Data.doc(storage().store(), name, bytes);
    String key = assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(new String(storage().read(key), 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
  }
}
