package com.taskora.imports.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Source PHP réelle de Symfony : requêtes, clés et messages en sont tirés, jamais recopiés. */
public final class SymfonySource {
  private static final Path ROOT = Path.of("src/test/resources/php-source/src");

  private SymfonySource() {}

  public static String read(String file) {
    try {
      return Files.readString(ROOT.resolve(file));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Premier groupe de {@code regex} dans {@code source} ; l'absence du motif est un échec. */
  public static String extract(String source, String regex) {
    Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(source);
    if (!m.find()) {
      throw new AssertionError("motif absent du PHP : " + regex);
    }
    return m.group(1);
  }
}
