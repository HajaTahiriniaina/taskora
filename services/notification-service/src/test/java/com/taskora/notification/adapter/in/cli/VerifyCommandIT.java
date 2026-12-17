package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ChildJvm;
import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.VerifyJvm;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * SC-NOTIF-030 (important) — {@code --notification.verify=baseline|check} lancée dans une JVM fille
 * (environnement vidé, sans serveur web) contre la base de test : {@code baseline} écrit l'état
 * initial (JSON de nombres), {@code check} le relit ; 0 sans hausse, 2 si un compteur augmente
 * (V-N1 à V-N5, chacun), 1 erreur technique (base injoignable, migration en attente, fichier d'état
 * absent ou illisible, mode inconnu) ; sortie de nombres seulement ; aucune écriture. Rouge tant
 * que la commande n'existe pas : le serveur démarre au lieu de rendre la main.
 */
class VerifyCommandIT {
  private static final String BASELINE = "--notification.verify=baseline";
  private static final String CHECK = "--notification.verify=check";
  private static final String FILE_ARG = "--notification.verify.baseline-file=";
  private static final long TIMEOUT_SECONDS = 60;
  private static final String PERMITTED_ENDPOINT =
      "https://fcm.googleapis.com/fcm/send/synthetique";
  private static final String P256DH = "A".repeat(87);
  private static final String AUTH = "B".repeat(22);
  private static Path cleanBaseline;

  /** Vrai dès qu'une exécution n'a pas pris fin seule (commande absente : le serveur démarre). */
  private static boolean stalled;

  @TempDir Path tmp;

  /**
   * Le schéma technique est migré comme le fait le service au démarrage (la commande, elle, valide
   * seulement).
   */
  @BeforeAll
  static void migrated() {
    NotificationDatabase.container();
    Flyway.configure()
        .dataSource(
            NotificationDatabase.jdbcUrl("taskora"),
            NotificationDatabase.NOTIFICATION_USER,
            NotificationDatabase.NOTIFICATION_PASSWORD)
        .schemas("notification")
        .defaultSchema("notification")
        .createSchemas(false)
        .cleanDisabled(true)
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @BeforeEach
  void cleanWorld() {
    NotifData.world();
    NotifData.exec(
        "DELETE FROM taskora.notification",
        "DELETE FROM taskora.push_subscription",
        "DELETE FROM notification.push_delivery");
  }

  private Map<String, String> env(String jdbcUrl) {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("NOTIFICATION_DB_URL", jdbcUrl);
    env.put("NOTIFICATION_DB_USER", NotificationDatabase.NOTIFICATION_USER);
    env.put("NOTIFICATION_DB_PASSWORD", NotificationDatabase.NOTIFICATION_PASSWORD);
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    return env;
  }

  private ChildJvm.Result run(String... args) {
    return runAgainst(NotificationDatabase.jdbcUrl("taskora"), args);
  }

  private ChildJvm.Result runAgainst(String jdbcUrl, String... args) {
    assertThat(stalled)
        .as("une exécution précédente n'a pas pris fin : commande absente")
        .isFalse();
    ChildJvm.Result r = VerifyJvm.run(env(jdbcUrl), TIMEOUT_SECONDS, args);
    stalled = r.timedOut();
    assertThat(r.timedOut()).as("la commande doit se terminer seule : %s", r.output()).isFalse();
    return r;
  }

  /** État d'une base propre, produit par la commande (une seule exécution de baseline). */
  private Path cleanBaselineFile() throws IOException {
    if (cleanBaseline == null || !Files.exists(cleanBaseline)) {
      Path f = Files.createTempFile("notif-baseline-", ".json");
      ChildJvm.Result r = run(BASELINE, FILE_ARG + f);
      assertThat(r.exitCode()).as(r.output()).isZero();
      cleanBaseline = f;
    }
    Path copy = tmp.resolve("baseline.json");
    Files.copy(cleanBaseline, copy, StandardCopyOption.REPLACE_EXISTING);
    return copy;
  }

  private static Map<String, String> lines(String output) {
    Map<String, String> m = new LinkedHashMap<>();
    for (String l : output.split("\\R")) {
      int eq = l.indexOf('=');
      if (l.startsWith("V-N") && eq > 0) {
        m.put(l.substring(0, eq), l.substring(eq + 1).trim());
      }
    }
    return m;
  }

  private static void subscription(
      int id, String endpoint, String hashSql, String p256dh, String auth) {
    NotifData.exec(
        "INSERT INTO taskora.push_subscription (id, kind, endpoint, endpoint_hash, p256dh, auth,"
            + " device, created_at, last_success_at, user_id) VALUES ("
            + id
            + ", 'web', "
            + NotifData.lit(endpoint)
            + ", "
            + hashSql
            + ", "
            + NotifData.lit(p256dh)
            + ", "
            + NotifData.lit(auth)
            + ", NULL, '2026-12-01 10:00:00', NULL, "
            + NotifData.BOB
            + ")");
  }

  private static String sha(String endpoint) {
    return "SHA2(" + NotifData.lit(endpoint) + ", 256)";
  }

  /**
   * Un écart de chaque famille V-N1 à V-N5 (7 compteurs) : ce qu'il faut semer et ce qui doit être
   * compté.
   */
  enum Gap {
    TYPE_INCONNU("V-N1.type_inconnu", 2) {
      @Override
      void seed() {
        // « inconnu » et un type valide écrit en majuscules (comparaison BINARY)
        NotifData.notification(
            90101, "inconnu", "x", false, NotifData.STAMP, NotifData.BOB, null, null, null);
        NotifData.notification(
            90102, "CARD_DUE", "x", false, NotifData.STAMP, NotifData.BOB, null, null, null);
        NotifData.notification(
            90103, "card_due", "x", false, NotifData.STAMP, NotifData.BOB, null, null, null);
      }
    },
    CARTE_SANS_TABLEAU("V-N2.carte_sans_tableau", 1) {
      @Override
      void seed() {
        NotifData.notification(
            90111,
            "card_comment",
            "x",
            false,
            NotifData.STAMP,
            NotifData.BOB,
            null,
            null,
            NotifData.CARD);
        NotifData.notification(
            90112,
            "card_comment",
            "y",
            false,
            NotifData.STAMP,
            NotifData.BOB,
            null,
            NotifData.BOARD,
            NotifData.CARD);
      }
    },
    CARTE_AUTRE_TABLEAU("V-N2.carte_autre_tableau", 1) {
      @Override
      void seed() {
        NotifData.notification(
            90121,
            "card_comment",
            "x",
            false,
            NotifData.STAMP,
            NotifData.BOB,
            null,
            NotifData.TRASHED_BOARD,
            NotifData.CARD);
      }
    },
    HACHAGE_FAUX("V-N3.hachage_faux", 2) {
      @Override
      void seed() {
        subscription(9801, PERMITTED_ENDPOINT + "/1", sha("autre chose"), P256DH, AUTH);
        // hexadécimal en MAJUSCULES : différent en comparaison BINARY
        subscription(
            9802,
            PERMITTED_ENDPOINT + "/2",
            "UPPER(" + sha(PERMITTED_ENDPOINT + "/2") + ")",
            P256DH,
            AUTH);
        subscription(9803, PERMITTED_ENDPOINT + "/3", sha(PERMITTED_ENDPOINT + "/3"), P256DH, AUTH);
      }
    },
    ENDPOINT_HORS_LISTE("V-N4.endpoint_hors_liste", 2) {
      @Override
      void seed() {
        String foreign = "https://evil.test/" + Sentinels.ENDPOINT_PATH;
        subscription(9811, foreign, sha(foreign), P256DH, AUTH);
        String http = "http://fcm.googleapis.com/fcm/send/clair";
        subscription(9812, http, sha(http), P256DH, AUTH);
        subscription(
            9813, PERMITTED_ENDPOINT + "/ok", sha(PERMITTED_ENDPOINT + "/ok"), P256DH, AUTH);
      }
    },
    CLES_HORS_MOTIF("V-N4.cles_hors_motif", 3) {
      @Override
      void seed() {
        String a = PERMITTED_ENDPOINT + "/a";
        String b = PERMITTED_ENDPOINT + "/b";
        String c = PERMITTED_ENDPOINT + "/c";
        String d = PERMITTED_ENDPOINT + "/d";
        subscription(9821, a, sha(a), "court", AUTH);
        subscription(9822, b, sha(b), P256DH, "1234567");
        // 20 caractères valides suivis d'un saut de ligne : refusé par l'ancrage strict \z
        subscription(9823, c, sha(c), "A".repeat(19) + "\n", AUTH);
        subscription(9824, d, sha(d), "A".repeat(20), "B".repeat(8));
      }
    },
    DOUBLONS("V-N5.doublons_5s", 2) {
      @Override
      void seed() {
        int b = NotifData.BOB;
        // paire à 4 s : la seconde (id supérieur) est un doublon
        NotifData.notification(
            90131,
            "card_moved",
            "doublon",
            false,
            "2026-12-01 10:00:00",
            b,
            null,
            NotifData.BOARD,
            NotifData.CARD);
        NotifData.notification(
            90132,
            "card_moved",
            "doublon",
            false,
            "2026-12-01 10:00:04",
            b,
            null,
            NotifData.BOARD,
            NotifData.CARD);
        // paire à 5 s : pas un doublon
        NotifData.notification(
            90133,
            "card_moved",
            "cinq",
            false,
            "2026-12-01 11:00:00",
            b,
            null,
            NotifData.BOARD,
            NotifData.CARD);
        NotifData.notification(
            90134,
            "card_moved",
            "cinq",
            false,
            "2026-12-01 11:00:05",
            b,
            null,
            NotifData.BOARD,
            NotifData.CARD);
        // sans tableau ni carte (<=> compare NULL à NULL) à 1 s : un doublon
        NotifData.notification(
            90135, "member_removed", "nul", false, "2026-12-01 12:00:00", b, null, null, null);
        NotifData.notification(
            90136, "member_removed", "nul", false, "2026-12-01 12:00:01", b, null, null, null);
        // message ou destinataire différent : aucun doublon
        NotifData.notification(
            90137, "card_moved", "a", false, "2026-12-01 13:00:00", b, null, null, null);
        NotifData.notification(
            90138, "card_moved", "b", false, "2026-12-01 13:00:01", b, null, null, null);
        NotifData.notification(
            90139, "card_moved", "c", false, "2026-12-01 14:00:00", b, null, null, null);
        NotifData.notification(
            90140,
            "card_moved",
            "c",
            false,
            "2026-12-01 14:00:01",
            NotifData.CARLA,
            null,
            null,
            null);
      }
    };

    final String counter;
    final long expected;

    Gap(String counter, long expected) {
      this.counter = counter;
      this.expected = expected;
    }

    abstract void seed();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 baseline puis check sur une base propre : codes 0, état JSON de nombres (version"
          + " 1), une ligne « V-Nn.nom=nombre » par compteur, aucune adresse ni mot de passe")
  void baselineThenCheck() throws Exception {
    Path file = tmp.resolve("etat.json");
    String before = NotificationDatabase.taskoraSchemaFingerprint();
    ChildJvm.Result b = run(BASELINE, FILE_ARG + file);
    assertThat(b.exitCode()).as(b.output()).isZero();
    String json = Files.readString(file);
    assertThat(json).contains("\"version\"").contains("\"counters\"");
    assertThat(json)
        .doesNotContain("jdbc:")
        .doesNotContain(NotificationDatabase.NOTIFICATION_PASSWORD);

    ChildJvm.Result c = run(CHECK, FILE_ARG + file);
    assertThat(c.exitCode()).as(c.output()).isZero();
    Map<String, String> out = lines(c.output());
    assertThat(out.keySet())
        .contains(
            "V-N1.type_inconnu",
            "V-N2.carte_sans_tableau",
            "V-N2.carte_autre_tableau",
            "V-N3.hachage_faux",
            "V-N4.endpoint_hors_liste",
            "V-N4.cles_hors_motif",
            "V-N5.doublons_5s");
    out.forEach((k, v) -> assertThat(v).as(k).isEqualTo("0"));
    assertThat(c.output())
        .doesNotContain("jdbc:")
        .doesNotContain(NotificationDatabase.NOTIFICATION_PASSWORD);
    assertThat(NotificationDatabase.taskoraSchemaFingerprint()).isEqualTo(before);
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(Gap.class)
  @DisplayName(
      "SC-NOTIF-030 un écart de plus (V-N1 à V-N5, chacun des 7 compteurs) : check renvoie 2 et"
          + " rapporte le nombre exact ; les autres compteurs restent à 0")
  void increaseIsExit2(Gap gap) throws Exception {
    Path file = cleanBaselineFile();
    gap.seed();
    ChildJvm.Result r = run(CHECK, FILE_ARG + file);
    assertThat(r.exitCode()).as(r.output()).isEqualTo(2);
    Map<String, String> out = lines(r.output());
    assertThat(out.get(gap.counter)).as(gap.counter).isEqualTo(Long.toString(gap.expected));
    out.forEach((k, v) -> {
      if (!k.equals(gap.counter)) {
        assertThat(v).as(k).isEqualTo("0");
      }
    });
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 écarts hérités tolérés tant qu'ils n'augmentent pas : baseline avec un écart,"
          + " check inchangé : 0 ; un de plus : 2")
  void inheritedGapsTolerated() throws Exception {
    NotifData.notification(
        90150, "inconnu", "x", false, NotifData.STAMP, NotifData.BOB, null, null, null);
    Path file = tmp.resolve("herite.json");
    assertThat(run(BASELINE, FILE_ARG + file).exitCode()).isZero();
    ChildJvm.Result same = run(CHECK, FILE_ARG + file);
    assertThat(same.exitCode()).as(same.output()).isZero();
    assertThat(lines(same.output()).get("V-N1.type_inconnu")).isEqualTo("1");
    NotifData.notification(
        90151, "autre-inconnu", "x", false, NotifData.STAMP, NotifData.BOB, null, null, null);
    assertThat(run(CHECK, FILE_ARG + file).exitCode()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 sortie de nombres seulement : ni message, ni endpoint, ni adresse, ni mot de"
          + " passe, ni jeton, dans la sortie et dans le fichier d'état")
  void outputIsNumbersOnly() throws Exception {
    NotifData.notification(
        90160,
        "inconnu",
        Sentinels.MESSAGE,
        false,
        NotifData.STAMP,
        NotifData.BOB,
        null,
        null,
        null);
    String foreign = "https://evil.test/" + Sentinels.ENDPOINT_PATH;
    subscription(9830, foreign, sha(foreign), P256DH, AUTH);
    Path file = tmp.resolve("etat.json");
    ChildJvm.Result b = run(BASELINE, FILE_ARG + file);
    ChildJvm.Result c = run(CHECK, FILE_ARG + file);
    assertThat(b.exitCode()).as(b.output()).isZero();
    assertThat(c.exitCode()).as(c.output()).isZero();
    String all = b.output() + c.output() + Files.readString(file);
    assertThat(all)
        .doesNotContain(Sentinels.MESSAGE)
        .doesNotContain(Sentinels.ENDPOINT_PATH)
        .doesNotContain("evil.test")
        .doesNotContain(P256DH)
        .doesNotContain("jdbc:")
        .doesNotContain(NotificationDatabase.NOTIFICATION_PASSWORD)
        .doesNotContain(NotifData.email(NotifData.BOB));
    lines(c.output()).values().forEach(v -> assertThat(v).matches("[0-9]+"));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 base injoignable : code 1 (erreur technique), sans adresse ni mot de passe dans"
          + " la sortie")
  void databaseDown() throws Exception {
    Path file = cleanBaselineFile();
    ChildJvm.Result r = runAgainst("jdbc:mariadb://127.0.0.1:9/taskora", CHECK, FILE_ARG + file);
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output())
        .doesNotContain(NotificationDatabase.NOTIFICATION_PASSWORD)
        .doesNotContain("127.0.0.1:9");
  }

  @Test
  @DisplayName("SC-NOTIF-030 migration Flyway en attente : code 1, la commande ne migre pas")
  void flywayPending() throws Exception {
    Path file = cleanBaselineFile();
    long before =
        NotificationDatabase.count("SELECT COUNT(*) FROM notification.flyway_schema_history");
    NotifData.exec(
        "DROP TABLE IF EXISTS notification.fsh_bak",
        "CREATE TABLE notification.fsh_bak AS SELECT * FROM notification.flyway_schema_history"
            + " WHERE version = '2'",
        "DELETE FROM notification.flyway_schema_history WHERE version = '2'");
    try {
      ChildJvm.Result r = run(CHECK, FILE_ARG + file);
      assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
      assertThat(
              NotificationDatabase.count("SELECT COUNT(*) FROM notification.flyway_schema_history"))
          .as("aucune migration appliquée")
          .isEqualTo(before - 1);
    } finally {
      NotifData.exec(
          "INSERT INTO notification.flyway_schema_history SELECT * FROM notification.fsh_bak",
          "DROP TABLE notification.fsh_bak");
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 fichier d'état absent ou illisible en check : code 1 ; sans --baseline-file : code 1")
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
  @DisplayName("SC-NOTIF-030 mode inconnu (--notification.verify=autre) : code 1, aucune écriture")
  void unknownMode() {
    ChildJvm.Result r = run("--notification.verify=autre", FILE_ARG + tmp.resolve("x.json"));
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(tmp.resolve("x.json")).doesNotExist();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 lecture seule : après baseline et check, les lignes des tables partagées et"
          + " techniques et la structure de taskora sont inchangées (empreintes) ; aucun serveur web"
          + " ne démarre")
  void readOnlyAndNoWebServer() throws Exception {
    NotifData.simple(90170, NotifData.BOB, false, NotifData.STAMP);
    NotifData.exec(
        "INSERT INTO notification.scheduler_lock (name, lock_until, locked_at, locked_by) VALUES"
            + " ('t1', '2026-12-01 10:00:00', '2026-12-01 10:00:00', 'test')"
            + " ON DUPLICATE KEY UPDATE name = name");
    String fingerprint = NotificationDatabase.taskoraSchemaFingerprint();
    List<String> tables =
        List.of(
            "taskora.notification",
            "taskora.push_subscription",
            "taskora.internal_event_receipt",
            "notification.push_delivery",
            "notification.scheduler_lock",
            "notification.flyway_schema_history");
    String before = checksums(tables);
    Path file = tmp.resolve("ro.json");
    ChildJvm.Result b = run(BASELINE, FILE_ARG + file);
    ChildJvm.Result c = run(CHECK, FILE_ARG + file);
    assertThat(b.exitCode()).as(b.output()).isZero();
    assertThat(c.exitCode()).as(c.output()).isZero();
    assertThat(b.output() + c.output())
        .doesNotContain("Tomcat started")
        .doesNotContain("Netty started");
    assertThat(checksums(tables)).isEqualTo(before);
    assertThat(NotificationDatabase.taskoraSchemaFingerprint()).isEqualTo(fingerprint);
  }

  private static String checksums(List<String> tables) {
    return NotificationDatabase.query("CHECKSUM TABLE " + String.join(", ", tables)).toString();
  }
}
