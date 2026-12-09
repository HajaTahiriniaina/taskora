package com.taskora.attachment.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-035 (important) — nom de téléchargement servi (A-ATT-13 point 2), lu dans {@code
 * response-content-disposition} de la redirection présignée (pilote S3, sans contrôle d'existence) :
 * original → {@code name}, aperçu → {@code <nom sans extension>.pdf}, miniature → {@code <nom sans
 * extension>.webp}, ancienne clé, clé sans ligne → {@code basename}, casse différente → branche
 * miniature (collation de la colonne, C-AF17), miniature partagée par deux lignes → nom de l'une
 * d'elles. <b>Exactement une requête SQL</b>, paramétrée, sans {@code ORDER BY}, sans cache.
 */
class DownloadNameQueryIT extends T1WebTestBase {
  private static final AtomicInteger IDS = new AtomicInteger(9400 + 600);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    T1Data.s3();
  }

  private static int nextId() {
    return IDS.incrementAndGet();
  }

  private String disposition(String key) {
    Response r = get(upload(key));
    assertThat(r.status()).as(key).isEqualTo(302);
    return T1Assert.query(URI.create(r.header("Location"))).get("response-content-disposition");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — original : le nom de la ligne, repli ASCII et filename*")
  void original() {
    String key = T1Data.key("Echeancier-ete.pdf");
    T1Data.attachment(nextId(), 9501, "Échéancier été.pdf", key, 1);
    assertThat(disposition(key))
        .isEqualTo(
            "inline; filename=Echeancier-ete.pdf;"
                + " filename*=utf-8''%C3%89ch%C3%A9ancier%20%C3%A9t%C3%A9.pdf");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — aperçu : « <nom sans extension>.pdf »")
  void preview() {
    String original = T1Data.key("Rapport.docx");
    String preview = T1Data.key("apercu.pdf");
    T1Data.attachment(nextId(), 9501, "Rapport.docx", original, 1, null, preview);
    assertThat(disposition(preview)).isEqualTo("inline; filename=Rapport.pdf");
    assertThat(disposition(original)).isEqualTo("attachment; filename=Rapport.docx");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — miniature : « <nom sans extension>.webp » avec repli ASCII")
  void thumbnail() {
    String original = T1Data.key("grande-image.png");
    String thumb = T1Data.key("thumb.webp");
    T1Data.attachment(nextId(), 9501, "grande image.png", original, 1, thumb, null);
    assertThat(disposition(thumb))
        .isEqualTo("inline; filename=grande-image.webp; filename*=utf-8''grande%20image.webp");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — ancienne clé d'image : nom de la ligne")
  void legacy() {
    String key = T1Data.legacyKey("png");
    T1Data.attachment(nextId(), 9501, "ancienne.png", key, 1);
    assertThat(disposition(key)).isEqualTo("inline; filename=ancienne.png");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — clé sans ligne : basename de la clé")
  void withoutRow() {
    String key = T1Data.key("orpheline.pdf");
    assertThat(disposition(key)).isEqualTo("inline; filename=orpheline.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — clé demandée de casse différente de la clé en base : la requête retrouve la"
          + " ligne (collation), le nom tombe dans la branche miniature (« .webp »), le type reste"
          + " celui de l'extension de la clé demandée")
  void differentCaseFallsIntoThumbnailBranch() {
    String stored = T1Data.key("echeancier.pdf");
    String requested = stored.replace("echeancier.pdf", "Echeancier.pdf");
    T1Data.attachment(nextId(), 9501, "Échéancier été.pdf", stored, 1);
    Response r = get(upload(requested));
    assertThat(r.status()).isEqualTo(302);
    var q = T1Assert.query(URI.create(r.header("Location")));
    assertThat(q.get("response-content-disposition"))
        .isEqualTo(
            "inline; filename=Echeancier-ete.webp;"
                + " filename*=utf-8''%C3%89ch%C3%A9ancier%20%C3%A9t%C3%A9.webp");
    assertThat(q).containsEntry("response-content-type", "application/pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — miniature partagée par deux lignes (C-AF17) : le nom est celui de l'une des"
          + " deux lignes, jamais un autre")
  void sharedThumbnail() {
    String a = T1Data.key("a.png");
    String b = T1Data.key("b.png");
    String shared = T1Data.key("thumb.webp");
    T1Data.attachment(nextId(), 9501, "alpha.png", a, 1, shared, null);
    T1Data.attachment(nextId(), 9501, "beta.png", b, 1, shared, null);
    assertThat(disposition(shared))
        .isIn("inline; filename=alpha.webp", "inline; filename=beta.webp");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — nom contenant « \\ » : 500 HTML (parité AF31), comme « / »")
  void backslashInName() {
    String key = T1Data.key("x.pdf");
    T1Data.attachment(nextId(), 9501, "a\\b.pdf", key, 1);
    T1Assert.assertErrorPage(get(upload(key)), 500, "error-500.html", false);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — une seule requête SQL par diffusion, paramétrée (aucune clé dans le texte),"
          + " sans ORDER BY, couvrant storage_key, preview_key et thumb_key, LIMIT 1")
  void exactlyOneParameterizedQuery() {
    String key = T1Data.key("photo.png");
    T1Data.attachment(nextId(), 9501, "photo.png", key, 1);
    T1Instrumentation.reset();
    assertThat(get(upload(key)).status()).isEqualTo(302);
    assertThat(T1Instrumentation.statements()).hasSize(1);
    String sql = T1Instrumentation.statements().getFirst().toLowerCase(Locale.ROOT);
    assertThat(sql)
        .contains("storage_key", "preview_key", "thumb_key", " or ", "limit 1", "?")
        .doesNotContain("order by")
        .doesNotContain(key.toLowerCase(Locale.ROOT));
    assertThat(sql).contains("name");
    for (String forbidden : Set.of("insert", "update", "delete")) {
      assertThat(sql).doesNotContain(forbidden);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — aucun cache : renommer la ligne entre deux requêtes change le nom servi à la"
          + " requête suivante (R-ATT6) ; chaque diffusion refait sa requête")
  void noCache() {
    String key = T1Data.key("photo.png");
    int id = nextId();
    T1Data.attachment(id, 9501, "avant.png", key, 1);
    assertThat(disposition(key)).isEqualTo("inline; filename=avant.png");
    com.taskora.attachment.support.AttachmentDatabase.rootExecute(
        java.util.List.of("UPDATE taskora.attachment SET name = 'apres.png' WHERE id = " + id));
    T1Instrumentation.reset();
    assertThat(disposition(key)).isEqualTo("inline; filename=apres.png");
    assertThat(T1Instrumentation.sqlCount()).isEqualTo(1);
  }
}
