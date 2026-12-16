package com.taskora.attachment.support;

import com.taskora.attachment.application.port.out.DocumentConverterPort;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Convertisseur enregistreur des tests de T3 : remplace {@link DocumentConverterPort} dans le
 * contexte de test ({@code @Primary}). Par défaut il écrit un faux PDF distinct à chaque appel ; il
 * peut retenir les appels jusqu'à un signal ({@link #hold()}) ou lever une erreur ({@link
 * #failWith(RuntimeException)}). État statique, remis à zéro par {@link #reset()}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class T3Converter {
  private static final List<Call> CALLS = Collections.synchronizedList(new ArrayList<>());
  private static volatile Semaphore gate;
  private static volatile RuntimeException failure;
  private static volatile boolean captureBytes = true;
  private static volatile Runnable probe = () -> {};

  /** Appel reçu : extension, taille de la source, octets (vides si la capture est coupée). */
  public record Call(String extension, long size, byte[] bytes, byte[] produced) {}

  /** Remet le convertisseur dans son état par défaut et libère les appels retenus. */
  public static void reset() {
    release(1000);
    gate = null;
    failure = null;
    captureBytes = true;
    probe = () -> {};
    CALLS.clear();
  }

  /** Appels reçus depuis le dernier {@link #reset()} (enregistrés à l'entrée). */
  public static List<Call> calls() {
    synchronized (CALLS) {
      return List.copyOf(CALLS);
    }
  }

  /** Les appels suivants attendent {@link #release(int)}. */
  public static void hold() {
    gate = new Semaphore(0, true);
  }

  /** Laisse partir {@code n} appels retenus. */
  public static void release(int n) {
    Semaphore g = gate;
    if (g != null) {
      g.release(n);
    }
  }

  /** Les appels suivants lèvent cette erreur (nul : plus d'erreur). */
  public static void failWith(RuntimeException e) {
    failure = e;
  }

  /** Ne lit plus la source en mémoire (test de volume). */
  public static void withoutCapture() {
    captureBytes = false;
  }

  /** Action exécutée dans le fil du service, pendant la conversion. */
  public static void probe(Runnable action) {
    probe = action;
  }

  @Bean
  @Primary
  DocumentConverterPort recordingDocumentConverter() {
    return T3Converter::convert;
  }

  private static void convert(Path source, String extension, Path target) {
    try {
      byte[] bytes = captureBytes ? Files.readAllBytes(source) : new byte[0];
      byte[] pdf;
      synchronized (CALLS) {
        pdf =
            ("%PDF-1.4 apercu de test " + CALLS.size() + " " + System.nanoTime() + "\n%%EOF\n")
                .getBytes(StandardCharsets.US_ASCII);
        CALLS.add(new Call(extension, Files.size(source), bytes, pdf));
      }
      probe.run();
      Semaphore g = gate;
      if (g != null && !g.tryAcquire(60, TimeUnit.SECONDS)) {
        throw new IllegalStateException("appel retenu jamais libéré");
      }
      RuntimeException e = failure;
      if (e != null) {
        throw e;
      }
      Files.write(target, pdf);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
