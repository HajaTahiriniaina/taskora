package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImport.Part;
import com.taskora.attachment.support.TrelloImportTestBase;
import com.taskora.attachment.support.Wire;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-IMPORT-053 (critique) et SC-IMPORT-063 — chaque source d'{@code /internal/imports/files} à la
 * borne et au-delà. « Au-delà » : la suite du corps annoncé est retenue ; la réponse arrive quand
 * même, donc elle n'a pas été lue.
 */
class TrelloImportBoundsIT extends TrelloImportTestBase {
  private static final long MIB = 1024L * 1024;
  private static final long MAX_FILE = 100 * MIB;
  private static final long MAX_BODY = 101 * MIB;

  /** Marge de lecture d'un analyseur de flux (tampon et recherche de la frontière). */
  private static final int LOOKAHEAD = 1024;

  private static final Duration SOON = Duration.ofSeconds(15);

  private static Path zeros(Path dir, long size) throws IOException {
    Path file = dir.resolve("att-zeros-" + size);
    try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "rw")) {
      f.setLength(size);
    }
    return file;
  }

  private static byte[] filled(int n) {
    byte[] b = new byte[n];
    Arrays.fill(b, (byte) 'a');
    return b;
  }

  /** Envoie {@code sent}, retient le reste, et exige le refus. */
  private void refusedWithRestWithheld(Copy copy, int status, byte[]... sent) {
    State before = state();
    try (Wire wire = copy.open(port, 50 * MIB)) {
      for (byte[] chunk : sent) {
        wire.send(chunk);
      }
      Wire.Answer answer = wire.answer(SOON);
      assertThat(answer.status())
          .as("refus attendu après %d octets : %s", wire.sent(), answer.body())
          .isEqualTo(status);
    }
    assertThat(state()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-053 fichier de 100 Mio exactement : copié en entier")
  void fileAtBound(@TempDir Path dir) throws IOException {
    Copy copy = Copy.of(CARD);
    copy.file(zeros(dir, MAX_FILE));
    Imported result = copy(copy);
    assertThat(((Number) T2Data.row(result.attachmentId()).get("size")).longValue())
        .isEqualTo(MAX_FILE);
    assertThat(Files.size(storage().localPath(result.key()))).isEqualTo(MAX_FILE);
    Files.delete(storage().localPath(result.key()));
  }

  @Test
  @DisplayName("SC-IMPORT-053 fichier de 100 Mio et 1 Kio : 413, la suite n'est pas lue")
  void fileBeyondBound(@TempDir Path dir) throws IOException {
    Copy copy = Copy.of(CARD);
    copy.file(zeros(dir, 1));
    State before = state();
    try (Wire wire = copy.open(port, -1)) {
      wire.send(copy.prefix(copy.index("file")));
      wire.send(copy.parts.get(copy.index("file")).head());
      byte[] block = new byte[64 * 1024];
      long remaining = MAX_FILE + LOOKAHEAD;
      var writer =
          CompletableFuture.runAsync(() -> {
            for (long left = remaining; left > 0; left -= block.length) {
              if (!wire.send(block, 0, (int) Math.min(left, block.length))) {
                return;
              }
            }
          });
      // Ni frontière finale, ni fin de corps : le refus ne peut pas les avoir attendus.
      Wire.Answer answer = wire.answer(Duration.ofSeconds(90));
      writer.join();
      assertThat(answer.status()).as(answer.body()).isEqualTo(413);
      assertThat(answer.json().get("error").asString()).isEqualTo("Fichier trop volumineux.");
    }
    assertThat(state()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-053 corps annoncé à 101 Mio et un octet : 413 sans aucun octet lu")
  void announcedBodyBeyondBound() {
    Copy copy = Copy.of(CARD);
    try (Wire wire = copy.open(port, MAX_BODY + 1)) {
      Wire.Answer answer = wire.answer(SOON);
      assertThat(answer.status()).as(answer.body()).isEqualTo(413);
      assertThat(answer.json().get("error").asString()).isEqualTo("Fichier trop volumineux.");
    }
  }

  @Test
  @DisplayName("SC-IMPORT-053 corps annoncé à 101 Mio exactement : attendu, pas refusé")
  void announcedBodyAtBound() {
    Copy copy = Copy.of(CARD);
    try (Wire wire = copy.open(port, MAX_BODY)) {
      assertThat(wire.answer(Duration.ofSeconds(3)).status()).isEqualTo(-1);
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-053 plus de 1 Mio hors du fichier (préambule) : refusé sans lire la suite")
  void preambleBeyondBound() {
    Copy copy = Copy.of(CARD);
    State before = state();
    try (Wire wire = copy.open(port, -1)) {
      byte[] line =
          (new String(filled(1022), StandardCharsets.US_ASCII) + "\r\n")
              .getBytes(StandardCharsets.US_ASCII);
      for (int i = 0; i < 1100 && wire.send(line); i++) {
        // 1,07 Mio sans aucune frontière
      }
      Wire.Answer answer = wire.answer(SOON);
      assertThat(answer.status()).as(answer.body()).isIn(400, 413);
    }
    assertThat(state()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-053 nom de 255 caractères : accepté ; champ de plus de 4 Kio : 400")
  void fieldBound() {
    Copy atBound = Copy.of(CARD);
    atBound.set("name", "n".repeat(255));
    copy(atBound);

    Copy copy = Copy.of(CARD);
    Part name = copy.parts.get(copy.index("name"));
    refusedWithRestWithheld(
        copy, 400, copy.prefix(copy.index("name")), name.head(), filled(4096 + LOOKAHEAD));
  }

  @Test
  @DisplayName("SC-IMPORT-053 8 parties : acceptées ; une neuvième : 400 sans lire la suite")
  void partCountBound() {
    Copy eight = Copy.of(CARD);
    assertThat(eight.parts).hasSize(8);
    copy(eight);

    Copy copy = Copy.of(CARD);
    Part ninth = new Part("name", null, filled(LOOKAHEAD), null);
    copy.add(7, ninth);
    refusedWithRestWithheld(copy, 400, copy.prefix(8), ninth.head(), filled(16));
  }

  /**
   * Nom de fichier qui porte le bloc d'en-têtes de la partie {@code file} à {@code size} octets.
   */
  private static String filenameFor(int size) {
    Part empty = new Part("file", "", new byte[0], null);
    int boundaryLine = ("--" + TrelloImport.BOUNDARY + "\r\n").length();
    return "f".repeat(size - (empty.head().length - boundaryLine));
  }

  @Test
  @DisplayName("SC-IMPORT-053 en-têtes de partie de 8 Kio : acceptés")
  void partHeadersAtBound() {
    Copy copy = Copy.of(CARD);
    copy.filename(filenameFor(8192));
    Imported accepted = copy(copy);
    assertThat(accepted.attachmentId()).as("copie acceptée").isPositive();
  }

  @Test
  @DisplayName("SC-IMPORT-053 en-têtes de partie au-delà de 8 Kio : 400 sans lire la suite")
  void partHeadersBeyondBound() {
    Copy copy = Copy.of(CARD);
    // 8 193 octets avant la ligne vide, quelle que soit la façon de la compter.
    copy.filename(filenameFor(8192 + 3));
    refusedWithRestWithheld(
        copy,
        400,
        copy.prefix(copy.index("file")),
        copy.parts.get(copy.index("file")).head(),
        filled(16));
  }

  @Test
  @DisplayName("SC-IMPORT-053 file avant les champs : 400 sans lire le fichier")
  void fileFirstIsNotRead() {
    Copy copy = Copy.of(CARD);
    Part file = copy.parts.removeLast();
    refusedWithRestWithheld(copy, 400, file.head(), filled(LOOKAHEAD));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-063 une copie à la fois : la seconde attend 3 s puis 503 ; le rejeu passe")
  void oneCopyAtATime() {
    Copy done = Copy.of(CARD);
    Imported first = copy(done);

    Copy held = Copy.of(CARD);
    held.file(filled(32 * 1024));
    try (Wire holder = held.open(port, held.length())) {
      holder.send(held.prefix(held.index("file")));
      Part file = held.parts.get(held.index("file"));
      holder.send(file.head());
      holder.send(file.content(), 0, 1024);
      // La place est prise dès les champs lus : la seconde copie doit finir en 503.
      awaitSlotTaken();

      Copy second = Copy.of(CARD);
      State before = state();
      long start = System.nanoTime();
      Wire.Answer refused = second.send(port);
      Duration waited = Duration.ofNanos(System.nanoTime() - start);

      assertThat(refused.status()).as(refused.body()).isEqualTo(503);
      assertThat(refused.json().get("error").asString()).isEqualTo("Une autre copie est en cours.");
      assertThat(waited).isBetween(Duration.ofMillis(2_500), Duration.ofSeconds(15));
      assertThat(state()).isEqualTo(before);
      assertThat(imported(done.send(port), 200)).isEqualTo(first);

      holder.send(file.content(), 1024, file.content().length - 1024);
      holder.send(
          ("\r\n--" + TrelloImport.BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
      imported(holder.answer(SOON), 201);
      copy(second);
    }
  }

  private static void awaitSlotTaken() {
    // La requête retenue n'a pas d'effet observable avant la fin du fichier : courte attente
    // bornée.
    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(700));
  }
}
