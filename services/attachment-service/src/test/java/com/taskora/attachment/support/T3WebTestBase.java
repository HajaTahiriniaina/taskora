package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T3Data.Doc;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base des tests web de T3 : {@link T2WebTestBase} et les appels de {@code GET|HEAD
 * /api/attachments/{id}/preview}. Chaque classe concrète déclare son {@code @DynamicPropertySource}
 * et, selon le besoin, {@code @Import} de {@link T3Converter}, {@link T3Storage}, {@link T3Clock}.
 */
public abstract class T3WebTestBase extends T2WebTestBase {
  @BeforeEach
  void resetT3Doubles() {
    T3Converter.reset();
    T3Storage.reset();
    T3Clock.reset();
  }

  /** {@code GET} de l'aperçu par un utilisateur (nul : sans jeton). */
  protected Resp preview(Integer user, Object id) {
    return call("GET", user, id);
  }

  /** Appel de l'aperçu avec une méthode. */
  protected Resp call(String method, Integer user, Object id) {
    return T2Http.body(
        port, method, T3Data.path(id), user == null ? null : T2Data.token(user), null, new byte[0]);
  }

  /**
   * Contrôle une conversion réussie : 200 aux octets exacts, clé neuve posée en base.
   *
   * @return clé de l'aperçu
   */
  protected String assertConverted(Resp r, Doc doc) {
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    String key = T3Data.previewKey(doc.id());
    assertThat(key).matches(T3Data.KEY_REGEX);
    assertThat(r.text()).isEqualTo(T3Data.body(key));
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    return key;
  }
}
