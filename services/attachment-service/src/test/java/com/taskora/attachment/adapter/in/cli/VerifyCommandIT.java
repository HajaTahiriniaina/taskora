package com.taskora.attachment.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentContextTestBase;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.ChildJvm;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1Data;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A-ATT-15 (SC-ATTACH-028 pour les sorties, recette de la bascule) — commande {@code
 * --attachment.verify=baseline|check} lancée dans une JVM fille (environnement vidé, sans serveur
 * web) contre la base de test : {@code baseline} écrit l'état initial (JSON de nombres), {@code
 * check} le relit ; 0 vert, 2 compteur en hausse ou invariant absolu violé (outbox {@code FAILED}
 * ou {@code PENDING} depuis plus d'une minute), 1 erreur technique (base injoignable, migration
 * Flyway en attente, fichier d'état absent, mode inconnu) ; V-ATT3 « non mesuré » ; clés en
 * hexadécimal majuscule comptées hors motif (collation binaire) ; lecture seule prouvée par
 * l'empreinte des tables avant et après ; sortie de nombres seulement.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class VerifyCommandIT extends AttachmentContextTestBase {
  private static final List<String> SYS =
      List.of("-Dserver.port=0", "-Dmanagement.server.port=0", "-Dlogging.level.root=INFO");
  private static final String BASELINE = "--attachment.verify=baseline";
  private static final String CHECK = "--attachment.verify=check";
  private static final String FILE_ARG = "--attachment.verify.baseline-file=";
  private static final String HEX = "0123456789abcdef0123456789abcdef";
  private static final long TIMEOUT_SECONDS = 60;
  private static Path cleanBaseline;

  @TempDir Path tmp;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> none = new LinkedHashMap<>();
    registerProperties(r, none);
  }

  @BeforeEach
  void cleanWorld() {
    T1Data.accessWorld();
    // Base de test jetable : aucune ligne héritée d'autres classes ne doit fausser les compteurs
    // absolus.
    AttachmentDatabase.rootExecute(
        List.of("DELETE FROM taskora.attachment", "DELETE FROM attachment.outbox_message"));
  }

  private Map<String, String> env(String jdbcUrl) {
    Map<String, String> env = Sentinels.baseEnv(tmp.toString());
    env.put("ATTACHMENT_DB_URL", jdbcUrl);
    env.put("ATTACHMENT_DB_USER", AttachmentDatabase.ATTACHMENT_USER);
    env.put("ATTACHMENT_DB_PASSWORD", AttachmentDatabase.ATTACHMENT_PASSWORD);
    return env;
  }

  /** Vrai dès qu'une exécution n'a pas pris fin seule (commande absente : le serveur démarre). */
  private static boolean stalled;

  private ChildJvm.Result run(String... args) {
    assertThat(stalled)
        .as("une exécution précédente n'a pas pris fin : commande absente")
        .isFalse();
    ChildJvm.Result r =
        ChildJvm.run(env(AttachmentDatabase.jdbcUrl("taskora")), SYS, TIMEOUT_SECONDS, args);
    stalled = r.timedOut();
    assertThat(r.timedOut()).as("la commande doit se terminer seule : %s", r.output()).isFalse();
    return r;
  }

  /**
   * Fichier d'état d'une base propre, produit par la commande (une seule exécution de baseline).
   */
  private Path cleanBaselineFile() throws IOException {
    if (cleanBaseline == null || !Files.exists(cleanBaseline)) {
      Path f = Files.createTempFile("att-baseline-", ".json");
      ChildJvm.Result r = run(BASELINE, FILE_ARG + f);
      assertThat(r.exitCode()).as(r.output()).isZero();
      cleanBaseline = f;
    }
    Path copy = tmp.resolve("baseline.json");
    Files.copy(cleanBaseline, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    return copy;
  }

  private static Map<String, String> lines(String output) {
    Map<String, String> m = new LinkedHashMap<>();
    for (String l : output.split("\\R")) {
      int eq = l.indexOf('=');
      if (l.startsWith("V-ATT") && eq > 0) {
        m.put(l.substring(0, eq), l.substring(eq + 1).trim());
      }
    }
    return m;
  }

  private static void insertRow(
      int id, String storageKey, String thumb, String preview, long size) {
    T1Data.attachment(id, 9501, "ligne" + id + ".pdf", storageKey, size, thumb, preview);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — baseline puis check sur une base propre : codes 0, état JSON de nombres"
          + " (version 1), une ligne par compteur, V-ATT3 « non mesuré », aucune clé ni nom ni adresse")
  void baselineThenCheck() throws Exception {
    Path file = tmp.resolve("etat.json");
    String before = AttachmentDatabase.taskoraSchemaFingerprint();
    ChildJvm.Result b = run(BASELINE, FILE_ARG + file);
    assertThat(b.exitCode()).as(b.output()).isZero();
    String json = Files.readString(file, StandardCharsets.UTF_8);
    assertThat(json).contains("\"version\"").contains("\"counters\"");
    assertThat(json).doesNotContain("jdbc:").doesNotContain(AttachmentDatabase.ATTACHMENT_PASSWORD);

    ChildJvm.Result c = run(CHECK, FILE_ARG + file);
    assertThat(c.exitCode()).as(c.output()).isZero();
    Map<String, String> out = lines(c.output());
    assertThat(out.keySet())
        .contains(
            "V-ATT1.storage_key_hors_motif",
            "V-ATT1.thumb_key_hors_motif",
            "V-ATT1.preview_key_hors_motif",
            "V-ATT2.miniatures_partagees",
            "V-ATT2.apercus_partages",
            "V-ATT3",
            "V-ATT4.tailles_negatives",
            "V-ATT5.outbox_pending_1min",
            "V-ATT5.outbox_failed");
    assertThat(out.get("V-ATT3")).isEqualTo("non mesuré");
    out.forEach((k, v) -> {
      if (!"V-ATT3".equals(k)) {
        assertThat(v).as(k).matches("[0-9]+");
      }
    });
    assertThat(c.output())
        .doesNotContain("jdbc:")
        .doesNotContain(AttachmentDatabase.ATTACHMENT_PASSWORD);
    assertThat(AttachmentDatabase.taskoraSchemaFingerprint()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — compteur en hausse (clé hors motif, dont l'hexadécimal en MAJUSCULES, miniature"
          + " partagée, taille négative) : check renvoie 2 et rapporte les nombres")
  void increaseIsExit2() throws Exception {
    Path file = cleanBaselineFile();
    insertRow(9930, "2026/12/" + HEX.toUpperCase() + "/majuscule.pdf", null, null, 1);
    insertRow(
        9931, "2026/12/" + HEX.substring(0, 31) + "a/ok.pdf", "dossier-libre/t.webp", null, 1);
    insertRow(
        9932, "2026/12/" + HEX.substring(0, 30) + "bb/ok.pdf", "2026/12/" + HEX + ".webp", null, 1);
    insertRow(
        9933, "2026/12/" + HEX.substring(0, 30) + "cc/ok.pdf", "2026/12/" + HEX + ".webp", null, 1);
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.attachment SET size = -5 WHERE id = 9931"));
    long rows = AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment");
    ChildJvm.Result r = run(CHECK, FILE_ARG + file);
    assertThat(r.exitCode()).as(r.output()).isEqualTo(2);
    Map<String, String> out = lines(r.output());
    assertThat(out.get("V-ATT1.storage_key_hors_motif")).isEqualTo("1");
    assertThat(out.get("V-ATT1.thumb_key_hors_motif")).isEqualTo("1");
    assertThat(out.get("V-ATT2.miniatures_partagees")).isEqualTo("1");
    assertThat(out.get("V-ATT4.tailles_negatives")).isEqualTo("1");
    assertThat(r.output()).doesNotContain("majuscule.pdf").doesNotContain(HEX.toUpperCase());
    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment"))
        .as("aucune écriture")
        .isEqualTo(rows);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — écarts hérités tolérés tant qu'ils n'augmentent pas : baseline avec une clé hors"
          + " motif, check inchangé : code 0 ; une de plus : code 2")
  void inheritedGapsTolerated() throws Exception {
    insertRow(9940, "2026/12/hors-motif.pdf", null, null, 1);
    Path file = tmp.resolve("herite.json");
    assertThat(run(BASELINE, FILE_ARG + file).exitCode()).isZero();
    ChildJvm.Result same = run(CHECK, FILE_ARG + file);
    assertThat(same.exitCode()).as(same.output()).isZero();
    assertThat(lines(same.output()).get("V-ATT1.storage_key_hors_motif")).isEqualTo("1");
    insertRow(9941, "2026/12/autre-hors-motif.pdf", null, null, 1);
    assertThat(run(CHECK, FILE_ARG + file).exitCode()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — outbox FAILED : invariant absolu, check renvoie 2 même sans hausse d'un autre compteur")
  void outboxFailedIsExit2() throws Exception {
    Path file = cleanBaselineFile();
    outbox("FAILED", "UTC_TIMESTAMP(6)");
    ChildJvm.Result r = run(CHECK, FILE_ARG + file);
    assertThat(r.exitCode()).as(r.output()).isEqualTo(2);
    assertThat(lines(r.output()).get("V-ATT5.outbox_failed")).isEqualTo("1");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — outbox PENDING depuis plus d'une minute : check renvoie 2 ; PENDING récent : 0")
  void outboxPendingIsExit2() throws Exception {
    Path file = cleanBaselineFile();
    outbox("PENDING", "UTC_TIMESTAMP(6)");
    ChildJvm.Result recent = run(CHECK, FILE_ARG + file);
    assertThat(recent.exitCode()).as(recent.output()).isZero();
    AttachmentDatabase.rootExecute(List.of("DELETE FROM attachment.outbox_message"));
    outbox("PENDING", "UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE");
    ChildJvm.Result old = run(CHECK, FILE_ARG + file);
    assertThat(old.exitCode()).as(old.output()).isEqualTo(2);
    assertThat(lines(old.output()).get("V-ATT5.outbox_pending_1min")).isEqualTo("1");
  }

  private static void outbox(String status, String availableAt) {
    AttachmentDatabase.rootExecute(
        List.of(
            "INSERT INTO attachment.outbox_message (event_id, type, destination, aggregate_id,"
                + " payload, occurred_at, available_at, status) VALUES (UUID(), 'TestEvent',"
                + " 'broker', 1, '{}', UTC_TIMESTAMP(6), "
                + availableAt
                + ", '"
                + status
                + "')"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — base injoignable : code 1 (erreur technique), sans adresse ni mot de passe dans la sortie")
  void databaseDown() throws Exception {
    Path file = cleanBaselineFile();
    ChildJvm.Result r =
        ChildJvm.run(
            env("jdbc:mariadb://127.0.0.1:9/taskora"),
            SYS,
            TIMEOUT_SECONDS,
            CHECK,
            FILE_ARG + file);
    assertThat(r.timedOut()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output()).doesNotContain(AttachmentDatabase.ATTACHMENT_PASSWORD);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — migration Flyway en attente : code 1, la commande ne migre pas")
  void flywayPending() throws Exception {
    Path file = cleanBaselineFile();
    List<Map<String, Object>> t =
        AttachmentDatabase.query(
            "SELECT table_schema AS s FROM information_schema.tables WHERE table_name ="
                + " 'flyway_schema_history' AND table_schema IN ('attachment', 'taskora') LIMIT 1");
    assertThat(t).isNotEmpty();
    String schema = (String) t.getFirst().get("s");
    String history = schema + ".flyway_schema_history";
    AttachmentDatabase.rootExecute(
        List.of(
            "DROP TABLE IF EXISTS " + schema + ".fsh_bak",
            "CREATE TABLE "
                + schema
                + ".fsh_bak AS SELECT * FROM "
                + history
                + " WHERE version = '3'",
            "DELETE FROM " + history + " WHERE version = '3'"));
    try {
      long before = AttachmentDatabase.count("SELECT COUNT(*) FROM " + history);
      ChildJvm.Result r = run(CHECK, FILE_ARG + file);
      assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
      assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM " + history))
          .as("aucune migration appliquée")
          .isEqualTo(before);
    } finally {
      AttachmentDatabase.rootExecute(
          List.of(
              "INSERT INTO " + history + " SELECT * FROM " + schema + ".fsh_bak",
              "DROP TABLE " + schema + ".fsh_bak"));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — fichier d'état absent ou illisible en check : code 1 ; sans --baseline-file : code 1")
  void stateFileProblems() throws Exception {
    ChildJvm.Result missing = run(CHECK, FILE_ARG + tmp.resolve("absent.json"));
    assertThat(missing.exitCode()).as(missing.output()).isEqualTo(1);
    Path garbage = tmp.resolve("illisible.json");
    Files.writeString(garbage, "{ pas du json");
    ChildJvm.Result bad = run(CHECK, FILE_ARG + garbage);
    assertThat(bad.exitCode()).as(bad.output()).isEqualTo(1);
    ChildJvm.Result none = run(CHECK);
    assertThat(none.exitCode()).as(none.output()).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — mode inconnu (--attachment.verify=autre) : code 1, aucune écriture")
  void unknownMode() {
    ChildJvm.Result r = run("--attachment.verify=autre", FILE_ARG + tmp.resolve("x.json"));
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(tmp.resolve("x.json")).doesNotExist();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — lecture seule : après baseline et check, les lignes de attachment et de"
          + " l'outbox et la structure de taskora sont inchangées ; le contexte ne démarre aucun"
          + " serveur web (aucune ligne « Tomcat started »)")
  void readOnlyAndNoWebServer() throws Exception {
    String key = T1Data.key("a.pdf");
    insertRow(9950, key, null, null, 1);
    long attachments = AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment");
    long outbox = AttachmentDatabase.count("SELECT COUNT(*) FROM attachment.outbox_message");
    String fingerprint = AttachmentDatabase.taskoraSchemaFingerprint();
    Path file = tmp.resolve("ro.json");
    ChildJvm.Result b = run(BASELINE, FILE_ARG + file);
    ChildJvm.Result c = run(CHECK, FILE_ARG + file);
    assertThat(b.exitCode()).as(b.output()).isZero();
    assertThat(c.exitCode()).as(c.output()).isZero();
    assertThat(b.output() + c.output()).doesNotContain("Tomcat started").doesNotContain(key);
    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment"))
        .isEqualTo(attachments);
    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM attachment.outbox_message"))
        .isEqualTo(outbox);
    assertThat(AttachmentDatabase.taskoraSchemaFingerprint()).isEqualTo(fingerprint);
  }
}
