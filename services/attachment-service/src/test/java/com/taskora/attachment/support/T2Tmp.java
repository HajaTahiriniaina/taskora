package com.taskora.attachment.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fichiers temporaires de la requête (SC-ATTACH-052) : instantané des fichiers de {@code
 * java.io.tmpdir} qui portent la trace d'un envoi ({@code upload}, {@code multipart}, {@code
 * thumb}, {@code webp}), hors dossiers des tests ({@code att-}) et hors bibliothèques natives
 * extraites une fois pour toutes.
 */
public final class T2Tmp {
  private static final Pattern TRACE =
      Pattern.compile("(?i).*(upload|multipart|thumb|webp|part).*");
  private static final Pattern NATIVE = Pattern.compile("(?i).*\\.(so|dylib|dll|jnilib)(\\.\\d+)*");

  private T2Tmp() {}

  /** Chemins des fichiers temporaires d'envoi présents. */
  public static Set<String> snapshot() {
    Path root = Path.of(System.getProperty("java.io.tmpdir"));
    Set<String> out = new TreeSet<>();
    try (Stream<Path> walk = Files.walk(root, 6)) {
      walk.filter(
              p -> {
                try {
                  return Files.isRegularFile(p);
                } catch (SecurityException e) {
                  return false;
                }
              })
          .filter(p -> !p.toString().contains("att-"))
          .filter(p -> TRACE.matcher(p.getFileName().toString()).matches())
          .filter(p -> !NATIVE.matcher(p.getFileName().toString()).matches())
          .forEach(p -> out.add(p.toString()));
    } catch (IOException | java.io.UncheckedIOException e) {
      // dossiers illisibles du système : ignorés
    }
    return out;
  }
}
