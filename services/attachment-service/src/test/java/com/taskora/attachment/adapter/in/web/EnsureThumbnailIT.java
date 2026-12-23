package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Data.Pic;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-064 — miniature, pilote local. */
class EnsureThumbnailIT extends EnsureThumbnailContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 ligne image/png dont l'objet est un JPEG assez grand : thumbKey null, ligne"
          + " inchangée")
  void declaredTypeDiffersFromContent() {
    byte[] jpeg = T2Images.jpeg(1200, 900);
    // Témoin : déclarés image/jpeg, ces mêmes octets donnent bien une miniature.
    Pic matching = T4Data.pic(storage().store(), "j.jpg", "image/jpeg", jpeg, null);
    Resp witness = ensure(matching.id());
    assertThat(witness.status()).as("corps %s", witness.text()).isEqualTo(200);
    assertThat(T4Data.thumbKey(matching.id())).isNotNull().matches(T4Data.THUMB_KEY);

    Pic pic = T4Data.pic(storage().store(), "p.png", "image/png", jpeg, null);
    Map<String, Object> row = new HashMap<>(T2Data.row(pic.id()));
    Set<String> before = storage().keys();

    Resp r = ensure(pic.id());

    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo("{\"thumbKey\":null}");
    assertThat(T2Data.row(pic.id())).isEqualTo(row);
    assertThat(storage().keys()).isEqualTo(before);
  }
}
