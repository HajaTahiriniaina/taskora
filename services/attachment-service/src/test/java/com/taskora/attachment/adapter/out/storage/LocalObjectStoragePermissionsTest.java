package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-ATTACH-051 / T2 rollback — {@link LocalObjectStorage#put} crée l'objet comme PHP : mode 0666
 * filtré par l'umask du processus (ou par l'ACL par défaut du dossier), sans imposer de mode ni
 * reprendre celui de la source. Référence : un fichier créé normalement ({@link Files#createFile})
 * dans le même dossier. Le second test rejoue le scénario dans un processus à umask 077, seul moyen
 * de distinguer un mode imposé d'un mode hérité quel que soit l'umask de la machine d'exécution.
 */
class LocalObjectStoragePermissionsTest {
  private static final String DIR = "2026/12/0123456789abcdef0123456789abcdef";

  @TempDir Path root;

  @BeforeEach
  void posixOnly() {
    assumeTrue(root.getFileSystem().supportedFileAttributeViews().contains("posix"));
  }

  /** Joue put, écrasement et référence ; renvoie les trois modes (rwx). */
  static Map<String, String> run(Path root) throws IOException {
    LocalObjectStorage storage =
        new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
    Path source = Files.createTempFile("src", ".bin");
    try {
      Files.writeString(source, "contenu", StandardCharsets.UTF_8);
      Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("rw-------"));
      StorageKey key = StorageKey.of(DIR + "/objet.bin");
      storage.put(key, source, "application/octet-stream");
      Path target = root.resolve(DIR).resolve("objet.bin");
      Path reference = Files.createFile(root.resolve(DIR).resolve("reference.bin"));
      Map<String, String> modes = new HashMap<>();
      modes.put("put", PosixFilePermissions.toString(Files.getPosixFilePermissions(target)));
      storage.put(key, source, "application/octet-stream");
      modes.put("overwrite", PosixFilePermissions.toString(Files.getPosixFilePermissions(target)));
      modes.put(
          "reference", PosixFilePermissions.toString(Files.getPosixFilePermissions(reference)));
      return modes;
    } finally {
      Files.deleteIfExists(source);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — put depuis une source 0600 : mode de l'objet identique à celui d'un fichier créé normalement dans le"
          + " dossier ; l'écrasement d'une clé existante aussi")
  void putCreatesObjectLikeAnOrdinaryFile() throws IOException {
    Map<String, String> m = run(root);
    assertThat(m.get("put")).as("put").isEqualTo(m.get("reference"));
    assertThat(m.get("overwrite")).as("écrasement").isEqualTo(m.get("reference"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — sous umask 077, put et écrasement donnent le mode d'un fichier ordinaire (0600), pas un mode imposé")
  void putFollowsTheProcessUmask() throws Exception {
    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    String cp = System.getProperty("java.class.path");
    ProcessBuilder pb =
        new ProcessBuilder(
            "/bin/sh",
            "-c",
            "umask 077 && exec \"$0\" -cp \"$1\" \"$2\" \"$3\"",
            java,
            cp,
            Child.class.getName(),
            root.toString());
    pb.redirectErrorStream(true);
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(60, TimeUnit.SECONDS)).as(out).isTrue();
    assertThat(p.exitValue()).as(out).isZero();
    Map<String, String> m = new HashMap<>();
    for (String line : out.split("\n")) {
      if (line.startsWith("MODE ")) {
        String[] kv = line.substring(5).trim().split("=");
        m.put(kv[0], kv[1]);
      }
    }
    assertThat(m.get("reference")).as(out).isEqualTo("rw-------");
    assertThat(m.get("put")).as("put : " + out).isEqualTo(m.get("reference"));
    assertThat(m.get("overwrite")).as("écrasement : " + out).isEqualTo(m.get("reference"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — put sur une clé qui est un lien symbolique n'écrit jamais à travers le lien : le fichier hors"
          + " racine reste intact ; put échoue (StorageUnavailableException) ou remplace le lien par un fichier ordinaire")
  void putNeverWritesThroughSymlink() throws IOException {
    Path outside = Files.createTempDirectory("outside");
    Path victim = outside.resolve("victime.txt");
    Path source = Files.createTempFile("src", ".bin");
    try {
      Files.writeString(victim, "ORIGINAL", StandardCharsets.UTF_8);
      Files.writeString(source, "NOUVEAU", StandardCharsets.UTF_8);
      Files.createDirectories(root.resolve(DIR));
      Path target = root.resolve(DIR).resolve("objet.bin");
      Files.createSymbolicLink(target, victim);
      LocalObjectStorage storage =
          new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
      boolean failed = false;
      try {
        storage.put(StorageKey.of(DIR + "/objet.bin"), source, "application/octet-stream");
      } catch (StorageUnavailableException e) {
        failed = true;
      }
      assertThat(Files.readString(victim, StandardCharsets.UTF_8))
          .as("fichier hors racine")
          .isEqualTo("ORIGINAL");
      if (!failed) {
        assertThat(Files.isSymbolicLink(target)).as("la clé n'est plus un lien").isFalse();
        assertThat(Files.readString(target, StandardCharsets.UTF_8)).isEqualTo("NOUVEAU");
      }
    } finally {
      Files.deleteIfExists(source);
      Files.deleteIfExists(victim);
      Files.deleteIfExists(outside);
    }
  }

  /** Processus fils (umask 077). */
  public static final class Child {
    public static void main(String[] args) throws IOException {
      for (Map.Entry<String, String> e : run(Path.of(args[0])).entrySet()) {
        System.out.println("MODE " + e.getKey() + "=" + e.getValue());
      }
    }
  }
}
