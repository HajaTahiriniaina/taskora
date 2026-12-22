package com.taskora.imports.domain.trello;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** {@code TrelloImporter::norm} (I-ADR-1). */
public final class TrelloNameNormalizer {
  private static final Pattern SPACES = Pattern.compile("[ \\t\\n\\x0B\\f\\r]+");

  /** Relevé sur la libiconv de l'image {@code api} (voir l'en-tête du fichier). */
  private static final Map<Integer, String> TRANSLIT = load();

  private TrelloNameNormalizer() {}

  /**
   * Nom normalisé comme PHP : {@code mb_strtolower(trim)}, translittération {@code iconv
   * ASCII//TRANSLIT//IGNORE} de libiconv, espaces réduits.
   *
   * @param name nom
   * @return clé de rapprochement
   */
  public static String normalize(String name) {
    String lower = PhpString.trim(name).toLowerCase(Locale.ROOT);
    StringBuilder ascii = new StringBuilder();
    lower
        .codePoints()
        .forEach(c -> {
          if (c < 128) {
            ascii.append((char) c);
          } else {
            ascii.append(TRANSLIT.getOrDefault(c, ""));
          }
        });
    String result = ascii.toString();
    // « iconv(...) ?: $n » : un résultat vide (ou « 0 ») rend le nom d'origine.
    return SPACES.matcher(PhpString.truthy(result) ? result : lower).replaceAll(" ");
  }

  private static Map<Integer, String> load() {
    Map<Integer, String> table = new HashMap<>();
    InputStream in = TrelloNameNormalizer.class.getResourceAsStream("translit-libiconv.tsv");
    if (in == null) {
      throw new IllegalStateException("Table de translittération absente.");
    }
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII))) {
      reader
          .lines()
          .filter(line -> !line.startsWith("#"))
          .forEach(line -> {
            int tab = line.indexOf('\t');
            table.put(Integer.parseInt(line.substring(0, tab), 16), line.substring(tab + 1));
          });
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return Map.copyOf(table);
  }
}
