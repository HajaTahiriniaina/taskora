package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.config.PreviewProperties;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T3Clock;
import com.taskora.attachment.support.T3Converter;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3WebTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

/**
 * SC-ATTACH-008 et SC-ATTACH-054 — conversion, clé, objet, ligne et réponse de {@code /preview},
 * avec le convertisseur enregistreur. Rejoué avec le pilote local et l'émulateur S3.
 */
@Import({T3Converter.class, T3Clock.class})
abstract class AttachmentPreviewContract extends T3WebTestBase {
  private static final List<String> OFFICE =
      List.of(
          "doc", "docx", "docm", "dot", "dotx", "odt", "ott", "rtf", "wpd", "pages", "ppt", "pptx",
          "pptm", "pps", "ppsx", "pot", "potx", "odp", "otp", "key", "xls", "xlsx", "xlsm", "xlsb",
          "ods", "ots", "numbers");
  private static final byte[] BYTES = T3Data.corpus("document.docx");

  @Autowired private ApplicationContext context;

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private T1Data.Store store() {
    return storage().store();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-008 budget.xlsx : premier appel, une conversion, objet apercu.pdf, preview_key posée, 200 exact")
  void firstCallConverts() {
    byte[] xlsx = T3Data.corpus("classeur.xlsx");
    Doc doc = T3Data.doc(store(), "budget.xlsx", xlsx);
    Set<String> before = storage().keys();
    String key = assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(T3Converter.calls()).hasSize(1);
    T3Converter.Call call = T3Converter.calls().getFirst();
    assertThat(call.extension()).isEqualTo("xlsx");
    assertThat(call.bytes()).isEqualTo(xlsx);
    Set<String> created = new TreeSet<>(storage().keys());
    created.removeAll(before);
    assertThat(created).containsExactly(key);
    assertThat(storage().read(key)).isEqualTo(call.produced());
    if ("s3".equals(storage().driver())) {
      assertThat(storage().s3Options(key).contentType()).isEqualTo("application/pdf");
      assertThat(storage().s3Options(key).cacheControl())
          .isEqualTo("public, max-age=31536000, immutable");
      assertThat(storage().s3Options(key).serverSideEncryption()).isEqualTo("AES256");
    } else {
      assertThat(storage().localPath(key)).isRegularFile().isReadable();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-008 second appel : même corps, aucun appel à Gotenberg, aucun appel au stockage")
  void secondCallUsesTheStoredKey() {
    Doc doc = T3Data.doc(store(), "budget.xlsx", T3Data.corpus("classeur.xlsx"));
    Resp first = preview(T2Data.ALICE, doc.id());
    assertConverted(first, doc);
    T3Converter.reset();
    T1Instrumentation.reset();
    Resp second = preview(T2Data.BOB, doc.id());
    assertThat(second.status()).isEqualTo(200);
    assertThat(second.body()).isEqualTo(first.body());
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-008 archive .zip : 422 exact, aucun appel, preview_key nulle")
  void zipIsUnsupported() {
    Doc doc = T3Data.doc(store(), "archive.zip", T3Data.corpus("archive.zip"));
    T1Instrumentation.reset();
    assertJsonError(preview(T2Data.ALICE, doc.id()), 422, T3Data.UNSUPPORTED);
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(T3Data.previewKey(doc.id())).isNull();
  }

  static Stream<String> officeExtensions() {
    return OFFICE.stream().flatMap(e -> Stream.of(e, e.toUpperCase(Locale.ROOT)));
  }

  @ParameterizedTest(name = ".{0}")
  @MethodSource("officeExtensions")
  @DisplayName(
      "SC-ATTACH-054 les 27 extensions bureautiques, minuscules et majuscules : conversion avec l'extension en minuscules")
  void officeExtensionConverts(String extension) {
    Doc doc = T3Data.doc(store(), T2Data.CARD, "fichier." + extension, "original.bin", null, BYTES);
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(T3Converter.calls())
        .extracting(T3Converter.Call::extension)
        .containsExactly(extension.toLowerCase(Locale.ROOT));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "a.pdf",
        "a.png",
        "a.txt",
        "a.csv",
        "a.html",
        "a.svg",
        "a.docx2",
        "a.xlt",
        "a.zip",
        "a.docx.exe"
      })
  @DisplayName("SC-ATTACH-054 toute extension hors des 27 : 422 exact, ni stockage ni Gotenberg")
  void otherExtensionIsRefused(String name) {
    Doc doc = T3Data.doc(store(), T2Data.CARD, name, "original.docx", null, BYTES);
    T1Instrumentation.reset();
    assertJsonError(preview(T2Data.ALICE, doc.id()), 422, T3Data.UNSUPPORTED);
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-054 ni le nom ni la clé n'ont d'extension : 422")
  void noExtensionAnywhere() {
    Doc doc = T3Data.doc(store(), T2Data.CARD, "notes", "original", null, BYTES);
    assertJsonError(preview(T2Data.ALICE, doc.id()), 422, T3Data.UNSUPPORTED);
    assertThat(T3Converter.calls()).isEmpty();
  }

  @ParameterizedTest(name = "{0} (clé {1}) -> {2}")
  @CsvSource({
    "Rapport.DOCX, original.bin, docx, document.docx",
    "notes, original.odt, odt, texte.odt",
    "photo.docx, original.png, docx, png.png"
  })
  @DisplayName(
      "SC-ATTACH-054 extension du nom, sinon de la clé, en minuscules ; octets de l'original transmis")
  void extensionFromNameThenKey(String name, String keyName, String expected, String corpus) {
    byte[] bytes = T3Data.corpus(corpus);
    Doc doc = T3Data.doc(store(), T2Data.CARD, name, keyName, null, bytes);
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(T3Converter.calls()).hasSize(1);
    assertThat(T3Converter.calls().getFirst().extension()).isEqualTo(expected);
    assertThat(T3Converter.calls().getFirst().bytes()).isEqualTo(bytes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-054 preview_key connue et nom archive.zip : 200 avec elle, sans contrôle d'extension ni appel")
  void knownKeyBypassesEverything() {
    String known = T1Data.key("apercu.pdf");
    Doc doc = T3Data.row(T2Data.CARD, "archive.zip", T1Data.key("absent.zip"), known);
    T1Instrumentation.reset();
    Resp r = preview(T2Data.ALICE, doc.id());
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(T3Data.body(known));
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-054 preview_key connue hors motif et non ASCII : renvoyée telle quelle, json_encode options 15")
  void knownKeyIsReturnedVerbatim() {
    Doc doc =
        T3Data.row(T2Data.CARD, "a.docx", T1Data.key("a.docx"), "legacy/ancien aperçu & co.pdf");
    T1Instrumentation.reset();
    Resp r = preview(T2Data.ALICE, doc.id());
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.text())
        .isEqualTo("{\"url\":\"\\/uploads\\/legacy\\/ancien aper\\u00e7u \\u0026 co.pdf\"}");
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @ParameterizedTest(name = "preview_key = [{0}]")
  @ValueSource(strings = {"", "0"})
  @DisplayName("SC-ATTACH-054 preview_key '' ou '0' : conversion et remplacement de la valeur")
  void phpFalsyKeyConverts(String stored) {
    Doc doc = T3Data.doc(store(), T2Data.CARD, "a.docx", "original.docx", stored, BYTES);
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(T3Converter.calls()).hasSize(1);
  }

  @Test
  @DisplayName("SC-ATTACH-054 pièce jointe de commentaire (comment_id posé) : convertie")
  void commentAttachment() {
    Doc doc = T3Data.doc(store(), "note.docx", BYTES);
    T2Data.commentOf(doc.id(), T2Data.CARD, T2Data.ALICE);
    assertConverted(preview(T2Data.CARLA, doc.id()), doc);
  }

  @Test
  @DisplayName("SC-ATTACH-054 pièce jointe créée par Symfony (clé d'un mois ancien) : convertie")
  void symfonyAttachment() {
    String key = "2024/03/" + T1Data.key("x").substring(8, 40) + "/ancien-budget.xlsx";
    store().put(key, T3Data.corpus("classeur.xlsx"));
    Doc doc = T3Data.row(T2Data.CARD, "Ancien budget.xlsx", key, null);
    assertConverted(preview(T2Data.BOB, doc.id()), doc);
  }

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource({
    "2026-11-30T22:59:59Z, 2026/11/",
    "2026-11-30T23:00:00Z, 2026/12/",
    "2026-06-30T22:00:00Z, 2026/07/",
    "2026-12-31T23:30:00Z, 2027/01/"
  })
  @DisplayName("SC-ATTACH-054 AAAA/MM de la clé = mois de Paris à la conversion (horloge fixée)")
  void monthOfConversion(String instant, String prefix) {
    T3Clock.set(Instant.parse(instant));
    Doc doc = T3Data.doc(store(), "mois.docx", BYTES);
    assertThat(assertConverted(preview(T2Data.ALICE, doc.id()), doc)).startsWith(prefix);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-054 seule la colonne preview_key change ; aucune activité, aucun événement d'outbox")
  void onlyPreviewKeyChanges() {
    Doc doc = T3Data.doc(store(), "empreinte.docx", BYTES);
    Map<String, Object> before = new HashMap<>(T2Data.row(doc.id()));
    long activities = T2Data.activityCount();
    int events = T2Data.outbox().size();
    long rows = T2Data.attachmentCount();
    String key = assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    Map<String, Object> expected = new HashMap<>(before);
    expected.put("preview_key", key);
    assertThat(T2Data.row(doc.id())).isEqualTo(expected);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(activities);
    assertThat(T2Data.outbox()).hasSize(events);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-054 écriture en base : un seul UPDATE, paramétré, de la seule colonne preview_key, conditionnel")
  void singleConditionalUpdate() {
    Doc doc = T3Data.doc(store(), "sql.docx", BYTES);
    T1Instrumentation.reset();
    Resp r = preview(T2Data.ALICE, doc.id());
    List<String> writes = new ArrayList<>();
    for (String sql : T1Instrumentation.statements()) {
      String q = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
      if (q.startsWith("update") || q.startsWith("insert") || q.startsWith("delete")) {
        writes.add(q);
      }
    }
    String key = assertConverted(r, doc);
    assertThat(writes).hasSize(1);
    String update = writes.getFirst();
    assertThat(update).contains("set preview_key = ").doesNotContain(key);
    assertThat(update.substring(0, update.indexOf(" where ")))
        .doesNotContain(",")
        .doesNotContain("name");
    assertThat(update.substring(update.indexOf(" where "))).contains("preview_key is null");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 valeurs par défaut : connexion 5 s, réponse 240 s, PDF de 104 857 600 octets au plus")
  void defaultTimeoutsAndBound() {
    PreviewProperties p = context.getBean(PreviewProperties.class);
    assertThat(p.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(p.timeout()).isEqualTo(Duration.ofSeconds(240));
    assertThat(p.maxPdfBytes()).isEqualTo(104_857_600L);
  }

  @Test
  @DisplayName("SC-ATTACH-057 valeurs par défaut : 2 places de conversion, attente de 120 s")
  void defaultSlots() {
    PreviewProperties p = context.getBean(PreviewProperties.class);
    assertThat(p.concurrency()).isEqualTo(2);
    assertThat(p.slotWait()).isEqualTo(Duration.ofSeconds(120));
  }
}
