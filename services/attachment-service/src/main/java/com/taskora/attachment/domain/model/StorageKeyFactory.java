package com.taskora.attachment.domain.model;

import java.time.YearMonth;

/**
 * Partie déterministe de {@code Uploads::storeLocal} (A-ATT-4 point 2) : nom affiché, extension,
 * drapeau {@code image} et clé {@code AAAA/MM/<hex>/<base>[.<ext>]}.
 */
public final class StorageKeyFactory {
  private StorageKeyFactory() {}

  /**
   * Calcule l'objet à écrire.
   *
   * @param originalName nom envoyé par le client
   * @param content type détecté et dimensions d'image
   * @param randomHex 32 caractères hexadécimaux minuscules (16 octets de {@code SecureRandom})
   * @param parisMonth mois courant en heure de Paris
   * @param slugger translittération ({@code AsciiSlugger})
   * @return nom, extension, image et clé
   */
  public static NewObject create(
      String originalName,
      DetectedContent content,
      String randomHex,
      YearMonth parisMonth,
      Slugger slugger) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Objet à écrire.
   *
   * @param name nom affiché (255 points de code au plus)
   * @param ext extension finale (vide si aucune)
   * @param image vrai pour une image reconnue
   * @param key clé de stockage
   */
  public record NewObject(String name, String ext, boolean image, String key) {}
}
