package com.taskora.board.adapter.in.cli;

import com.taskora.board.domain.model.UploadKey;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Serial;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Liste des fichiers du stockage, écrite par {@code --attachment.storage-list} : une clé par ligne,
 * puis {@code fin <nombre>} ({@code docs/contracts/fixtures/stored-files}). Une liste tronquée, au
 * compte faux ou qui contient autre chose est refusée en entier.
 */
final class StoredFilesList {
  private static final Pattern END = Pattern.compile("fin [0-9]+");

  private StoredFilesList() {}

  /** Liste refusée ; le message est un code, jamais une ligne de la liste. */
  static final class InvalidListException extends IOException {
    @Serial private static final long serialVersionUID = 1L;

    InvalidListException(String code) {
      super(code);
    }
  }

  /**
   * Lit la liste entière.
   *
   * @param in entrée, laissée ouverte
   * @return clés distinctes, conformes, dans l'ordre
   * @throws InvalidListException liste refusée
   * @throws IOException entrée illisible
   */
  static List<String> read(InputStream in) throws IOException {
    BufferedReader reader =
        new BufferedReader(new InputStreamReader(in, StandardCharsets.ISO_8859_1));
    Set<String> keys = new LinkedHashSet<>();
    String line = reader.readLine();
    while (line != null && !END.matcher(line).matches()) {
      if (UploadKey.objectId(line).isEmpty()) {
        throw new InvalidListException("ligne-non-conforme");
      }
      if (!keys.add(line)) {
        throw new InvalidListException("cle-repetee");
      }
      line = reader.readLine();
    }
    if (line == null) {
      throw new InvalidListException("liste-incomplete");
    }
    if (!line.equals("fin " + keys.size())) {
      throw new InvalidListException("compte-faux");
    }
    String rest = reader.readLine();
    if (rest != null) {
      throw new InvalidListException("ligne-non-conforme");
    }
    return List.copyOf(keys);
  }
}
