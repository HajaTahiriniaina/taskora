package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.support.AttachmentContextTestBase;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1Data;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-028 (A-ATT-15) — {@code --attachment.verify} exécutée dans la JVM de test (contexte
 * verify réel, MariaDB, compte {@code attachment}) : mêmes cas que {@code VerifyCommandIT}, qui la
 * lance dans une JVM fille.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class VerifyCommandInProcessIT extends AttachmentContextTestBase {
  private static final String BASELINE = "--attachment.verify=baseline";
  private static final String CHECK = "--attachment.verify=check";
  private static final String HEX = "0123456789abcdef0123456789abcdef";

  @TempDir Path tmp;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> none = new LinkedHashMap<>();
    registerProperties(r, none);
  }

  @BeforeEach
  void cleanWorld() {
    T1Data.accessWorld();
    AttachmentDatabase.rootExecute(
        List.of("DELETE FROM taskora.attachment", "DELETE FROM attachment.outbox_message"));
  }

  private int verify(String mode, Path file) {
    return verify(AttachmentDatabase.jdbcUrl("taskora"), mode, file);
  }

  private int verify(String jdbcUrl, String mode, Path file) {
    Map<String, String> env = Sentinels.baseEnv(tmp.toString());
    env.put("ATTACHMENT_DB_URL", jdbcUrl);
    env.put("ATTACHMENT_DB_USER", AttachmentDatabase.ATTACHMENT_USER);
    env.put("ATTACHMENT_DB_PASSWORD", AttachmentDatabase.ATTACHMENT_PASSWORD);
    List<String> args = new ArrayList<>();
    args.add(mode);
    args.add("--attachment.verify.baseline-file=" + file);
    env.forEach((name, value) -> args.add("--" + name + "=" + value));
    return AttachmentServiceApplication.verify(args.toArray(String[]::new));
  }

  private Path cleanBaseline() {
    Path file = tmp.resolve("baseline.json");
    assertThat(verify(BASELINE, file)).isZero();
    return file;
  }

  /** Valeur du dernier affichage d'un compteur. */
  private static String counter(CapturedOutput output, String name) {
    return output
        .getOut()
        .lines()
        .filter(line -> line.startsWith(name + "="))
        .map(line -> line.substring(name.length() + 1))
        .reduce((first, last) -> last)
        .orElse(null);
  }

  private static void row(int id, String storageKey, String thumb, String preview) {
    T1Data.attachment(id, 9501, "ligne" + id + ".pdf", storageKey, 1, thumb, preview);
  }

  private static String key(String suffix) {
    return "2026/12/" + HEX.substring(0, 30) + suffix + "/ok.pdf";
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
      "SC-ATTACH-028 — base propre : baseline et check à 0, état de tous les compteurs à zéro,"
          + " aucune adresse ni mot de passe, structure de taskora inchangée")
  void baselineThenCheck(CapturedOutput output) throws IOException {
    String before = AttachmentDatabase.taskoraSchemaFingerprint();
    // La sortie capturée porte aussi le démarrage du contexte de test : seule la suite compte.
    int start = output.getAll().length();
    Path file = cleanBaseline();
    assertThat(verify(CHECK, file)).isZero();
    assertThat(Files.readString(file))
        .isEqualTo(
            "{\"version\":1,\"counters\":{"
                + "\"V-ATT1.storage_key_hors_motif\":0,"
                + "\"V-ATT1.thumb_key_hors_motif\":0,"
                + "\"V-ATT1.preview_key_hors_motif\":0,"
                + "\"V-ATT2.miniatures_partagees\":0,"
                + "\"V-ATT2.apercus_partages\":0,"
                + "\"V-ATT4.tailles_negatives\":0,"
                + "\"V-ATT5.outbox_pending_1min\":0,"
                + "\"V-ATT5.outbox_failed\":0}}");
    assertThat(output.getAll().substring(start))
        .contains("V-ATT3=non mesuré")
        .doesNotContain("jdbc:mariadb")
        .doesNotContain(AttachmentDatabase.ATTACHMENT_PASSWORD)
        .doesNotContain("Tomcat started");
    assertThat(AttachmentDatabase.taskoraSchemaFingerprint()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — chaque compteur de attachment en hausse (clés hors motif dont MAJUSCULES,"
          + " miniature et aperçu partagés, taille négative) : 2, sans clé dans la sortie")
  void eachCounter(CapturedOutput output) {
    Path file = cleanBaseline();
    String shared = "2026/12/" + HEX + ".webp";
    String preview = "2026/12/" + HEX + ".png";
    row(9930, "2026/12/" + HEX.toUpperCase() + "/majuscule.pdf", null, null);
    row(9931, key("aa"), "dossier-libre/t.webp", null);
    row(9932, key("bb"), shared, preview);
    row(9933, key("cc"), shared, preview);
    row(9934, key("dd"), null, "dossier-libre/p.pdf");
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.attachment SET size = -5 WHERE id = 9931"));
    long rows = AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment");

    assertThat(verify(CHECK, file)).isEqualTo(2);
    assertThat(counter(output, "V-ATT1.storage_key_hors_motif")).isEqualTo("1");
    assertThat(counter(output, "V-ATT1.thumb_key_hors_motif")).isEqualTo("1");
    assertThat(counter(output, "V-ATT1.preview_key_hors_motif")).isEqualTo("1");
    assertThat(counter(output, "V-ATT2.miniatures_partagees")).isEqualTo("1");
    assertThat(counter(output, "V-ATT2.apercus_partages")).isEqualTo("1");
    assertThat(counter(output, "V-ATT4.tailles_negatives")).isEqualTo("1");
    assertThat(output.getAll()).doesNotContain("majuscule.pdf").doesNotContain(HEX.toUpperCase());
    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment")).isEqualTo(rows);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — écart hérité toléré (0) tant qu'il n'augmente pas, puis 2")
  void inheritedGap() {
    row(9940, "2026/12/hors-motif.pdf", null, null);
    Path file = cleanBaseline();
    assertThat(verify(CHECK, file)).isZero();
    row(9941, "2026/12/autre-hors-motif.pdf", null, null);
    assertThat(verify(CHECK, file)).isEqualTo(2);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — outbox FAILED : 2 ; PENDING récent : 0 ; PENDING ancien : 2")
  void outboxInvariants(CapturedOutput output) {
    Path file = cleanBaseline();
    outbox("PENDING", "UTC_TIMESTAMP(6)");
    assertThat(verify(CHECK, file)).isZero();
    AttachmentDatabase.rootExecute(List.of("DELETE FROM attachment.outbox_message"));
    outbox("PENDING", "UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE");
    assertThat(verify(CHECK, file)).isEqualTo(2);
    assertThat(counter(output, "V-ATT5.outbox_pending_1min")).isEqualTo("1");
    AttachmentDatabase.rootExecute(List.of("DELETE FROM attachment.outbox_message"));
    outbox("FAILED", "UTC_TIMESTAMP(6)");
    assertThat(verify(CHECK, file)).isEqualTo(2);
    assertThat(counter(output, "V-ATT5.outbox_failed")).isEqualTo("1");
  }

  @Test
  @DisplayName("SC-ATTACH-028 — base injoignable : 1, sans mot de passe dans la sortie")
  void databaseDown(CapturedOutput output) {
    Path file = tmp.resolve("etat.json");
    int code = verify("jdbc:mariadb://127.0.0.1:9/taskora?connectTimeout=2000", BASELINE, file);
    assertThat(code).isEqualTo(1);
    assertThat(file).doesNotExist();
    assertThat(output.getAll())
        .contains("attachment.verify : erreur technique (")
        .doesNotContain(AttachmentDatabase.ATTACHMENT_PASSWORD);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — migration Flyway en attente : 1, la commande ne migre pas")
  void flywayPending() {
    Path file = cleanBaseline();
    String schema =
        (String)
            AttachmentDatabase.query(
                    "SELECT table_schema AS s FROM information_schema.tables WHERE table_name ="
                        + " 'flyway_schema_history' AND table_schema IN ('attachment', 'taskora')"
                        + " LIMIT 1")
                .getFirst()
                .get("s");
    String history = schema + ".flyway_schema_history";
    String backup = schema + ".fsh_bak_in_process";
    AttachmentDatabase.rootExecute(
        List.of(
            "DROP TABLE IF EXISTS " + backup,
            "CREATE TABLE " + backup + " AS SELECT * FROM " + history + " WHERE version = '3'",
            "DELETE FROM " + history + " WHERE version = '3'"));
    try {
      long before = AttachmentDatabase.count("SELECT COUNT(*) FROM " + history);
      assertThat(verify(CHECK, file)).isEqualTo(1);
      assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM " + history)).isEqualTo(before);
    } finally {
      AttachmentDatabase.rootExecute(
          List.of("INSERT INTO " + history + " SELECT * FROM " + backup, "DROP TABLE " + backup));
    }
  }

  @Test
  @DisplayName("SC-ATTACH-028 — check sans fichier d'état ou avec un état illisible : 1")
  void stateFileProblems() throws IOException {
    assertThat(verify(CHECK, tmp.resolve("absent.json"))).isEqualTo(1);
    Path garbage = Files.writeString(tmp.resolve("illisible.json"), "{ pas du json");
    assertThat(verify(CHECK, garbage)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — la source de données de la commande est en lecture seule : toute écriture est"
          + " refusée par la base")
  void readOnlyDataSource() {
    MockEnvironment environment = new MockEnvironment();
    Sentinels.baseEnv(tmp.toString()).forEach(environment::setProperty);
    environment.setProperty("ATTACHMENT_DB_URL", AttachmentDatabase.jdbcUrl("taskora"));
    environment.setProperty("ATTACHMENT_DB_PASSWORD", AttachmentDatabase.ATTACHMENT_PASSWORD);
    AttachmentProperties properties = new PropertiesConfig().attachmentProperties(environment);
    assertThat(properties.legacyZone()).isEqualTo(ZoneId.of("Europe/Paris"));
    try (HikariDataSource dataSource = new VerifyContext().verifyDataSource(properties)) {
      JdbcClient jdbc = JdbcClient.create(dataSource);
      assertThatThrownBy(
              () -> jdbc.sql("DELETE FROM attachment.outbox_message WHERE 1 = 0").update())
          .hasStackTraceContaining("READ ONLY");
    }
  }
}
