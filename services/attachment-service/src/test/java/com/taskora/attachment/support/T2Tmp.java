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
  // Verrou que webp-imageio pose à côté de sa bibliothèque native extraite dans java.io.tmpdir, au
  // premier chargement de la JVM seulement (NativeLoader.extracted), et garde jusqu'à l'arrêt
  // (deleteOnExit). Si ce premier chargement tombe pendant le test, ce n'est pas un fichier de la
  // requête. Nom complet exigé : aucun autre ".lck" n'est ignoré.
  private static final Pattern WEBP_NATIVE_LOCK =
      Pattern.compile(
          "webp-imageio-\\d+(\\.\\d+)*-\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}"
              + "-(lib)?webp-imageio\\.(so|dylib|dll)\\.lck");

  private T2Tmp() {}

  /** Vrai si ce nom de fichier porte la trace d'un envoi. */
  static boolean isUploadTrace(String name) {
    return TRACE.matcher(name).matches()
        && !NATIVE.matcher(name).matches()
        && !WEBP_NATIVE_LOCK.matcher(name).matches();
  }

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
          .filter(p -> isUploadTrace(p.getFileName().toString()))
          .forEach(p -> out.add(p.toString()));
    } catch (IOException | java.io.UncheckedIOException e) {
      // dossiers illisibles du système : ignorés
    }
    return out;
  }
}
