package com.taskora.attachment.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.ChildJvm;
import com.taskora.attachment.support.S3Mock;
import com.taskora.attachment.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * SC-ATTACH-070 — {@code --attachment.storage-list} dans un processus séparé, base injoignable :
 * sortie standard = la liste seule, même avec des journaux {@code DEBUG} ; ni serveur web, ni base.
 */
class StorageListCommandIT {
  private static final String HEX = "0123456789abcdef0123456789abcde";
  private static final List<String> SYS =
      List.of(
          "-Dserver.port=0",
          "-Dmanagement.server.port=0",
          "-Dlogging.level.org.springframework=DEBUG");

  @TempDir Path local;

  private void write(String key, Duration age) throws IOException {
    Path file = local.resolve(key);
    Files.createDirectories(file.getParent());
    Files.writeString(file, "x");
    Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
  }

  private static void assertClean(ChildJvm.SplitResult r) {
    for (String secret : Sentinels.secrets()) {
      assertThat(r.stdout() + r.stderr()).doesNotContain(secret);
    }
    assertThat(r.stderr())
        .as("journaux sur l'erreur standard")
        .contains("DEBUG")
        .doesNotContain("Tomcat")
        .doesNotContain("HikariPool")
        .doesNotContain(HEX);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 — local : la liste seule sur la sortie standard, journaux ailleurs, fichiers intacts")
  void local() throws IOException {
    write("2026/06/" + HEX + "1.png", Duration.ofDays(8));
    write("2026/06/" + HEX + "2/devis.pdf", Duration.ofDays(6));
    write("autre/2026/06/" + HEX + "3.png", Duration.ofDays(80));
    ChildJvm.SplitResult r =
        ChildJvm.runSplit(
            Sentinels.baseEnv(local.toString()), SYS, 120, "--attachment.storage-list");
    assertThat(r.exitCode()).as(r.stderr()).isZero();
    assertThat(r.stdout()).isEqualTo("2026/06/" + HEX + "1.png\nfin 1\n");
    assertClean(r);
    assertThat(local.resolve("2026/06/" + HEX + "1.png")).exists();
  }

  private Map<String, String> s3Env(String endpoint) {
    Map<String, String> env = Sentinels.baseEnv(local.toString());
    env.put("STORAGE_DRIVER", "s3");
    env.put("AWS_S3_BUCKET", Sentinels.BUCKET);
    env.put("AWS_S3_REGION", S3Mock.REGION);
    env.put("AWS_ACCESS_KEY_ID", Sentinels.AWS_KEY_ID);
    env.put("AWS_SECRET_ACCESS_KEY", Sentinels.AWS_SECRET);
    env.put("AWS_S3_ENDPOINT", endpoint);
    env.put("AWS_S3_PREFIX", "liste/");
    return env;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 — S3 : un objet du jour est un brouillon possible, il n'est pas listé")
  void s3() {
    S3Mock.bucket(Sentinels.BUCKET);
    try (S3Client s3 = S3Mock.client()) {
      s3.putObject(
          b -> b.bucket(Sentinels.BUCKET).key("liste/2026/12/" + HEX + "4.png"),
          RequestBody.fromString("x"));
    }
    ChildJvm.SplitResult r =
        ChildJvm.runSplit(s3Env(S3Mock.endpoint()), SYS, 120, "--attachment.storage-list");
    assertThat(r.exitCode()).as(r.stderr()).isZero();
    assertThat(r.stdout()).isEqualTo("fin 0\n");
    assertClean(r);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 — S3 injoignable : code 1, sortie standard vide (pas de ligne de fin)")
  void s3Unreachable() {
    ChildJvm.SplitResult r =
        ChildJvm.runSplit(s3Env("http://127.0.0.1:9"), SYS, 180, "--attachment.storage-list");
    assertThat(r.exitCode()).isEqualTo(1);
    assertThat(r.stdout()).isEmpty();
    assertThat(r.stderr()).contains("Échec : ");
  }

  @Test
  @DisplayName("SC-ATTACH-070 — configuration refusée : code 1, sortie standard vide")
  void configurationRefused() {
    Map<String, String> env = s3Env(S3Mock.endpoint());
    env.remove("AWS_S3_BUCKET");
    ChildJvm.SplitResult r = ChildJvm.runSplit(env, SYS, 120, "--attachment.storage-list");
    assertThat(r.exitCode()).isEqualTo(1);
    assertThat(r.stdout()).isEmpty();
  }
}
