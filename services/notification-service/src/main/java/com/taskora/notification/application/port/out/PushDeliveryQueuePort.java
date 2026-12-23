package com.taskora.notification.application.port.out;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * File {@code notification.push_delivery} (N-ADR-13 points 4, 5 et 9). Toute finalisation est
 * conditionnée par le jeton de bail : {@code status = 'PENDING'} et {@code available_at = jeton}.
 * Le passage à {@code DONE} ou {@code FAILED} date l'état final dans {@code available_at}.
 */
public interface PushDeliveryQueuePort {

  /**
   * Ligne réservée.
   *
   * @param id identifiant
   * @param userId destinataire
   * @param subscriptionId appareil visé, nul pour tous les appareils du destinataire
   * @param payloadJson charge utile exacte
   * @param attempts nombre de nouveaux essais déjà faits
   * @param expiresAt fin de validité
   */
  record Delivery(
      long id,
      long userId,
      @Nullable Long subscriptionId,
      String payloadJson,
      int attempts,
      Instant expiresAt) {

    @Override
    public String toString() {
      return "Delivery[masqué]";
    }
  }

  /**
   * Lot réservé.
   *
   * @param token valeur d'{@code available_at} posée
   * @param deliveries lignes réservées
   */
  record Claim(Instant token, List<Delivery> deliveries) {}

  /** État d'une ligne fille. */
  enum ChildStatus {
    PENDING,
    FAILED
  }

  /**
   * Ligne fille, ciblée sur un appareil.
   *
   * @param subscriptionId appareil visé
   * @param status état
   * @param attempts nombre de nouveaux essais
   * @param createdAt création
   * @param availableAt prochain essai
   * @param lastError code et hôte, ou nul
   */
  record Child(
      long subscriptionId,
      ChildStatus status,
      int attempts,
      Instant createdAt,
      Instant availableAt,
      @Nullable String lastError) {}

  /**
   * Réserve les lignes dues ({@code FOR UPDATE SKIP LOCKED}) ; à appeler dans une transaction.
   *
   * @param now instant courant, à la microseconde
   * @param lease durée du bail
   * @param limit taille maximale du lot
   * @return lot et jeton
   */
  Claim claim(Instant now, Duration lease, int limit);

  /**
   * Passe la ligne à {@code DONE}.
   *
   * @param id ligne
   * @param token jeton
   * @return faux si le jeton est périmé (aucune écriture)
   */
  boolean complete(long id, Instant token);

  /**
   * Replanifie la ligne sur place.
   *
   * @param id ligne
   * @param token jeton
   * @param attempts nombre de nouveaux essais
   * @param availableAt prochain essai
   * @param lastError code et hôte, ou nul
   * @return faux si le jeton est périmé
   */
  boolean reschedule(
      long id, Instant token, int attempts, Instant availableAt, @Nullable String lastError);

  /**
   * Passe la ligne à {@code FAILED}.
   *
   * @param id ligne
   * @param token jeton
   * @param lastError code et hôte, ou motif
   * @return faux si le jeton est périmé
   */
  boolean fail(long id, Instant token, String lastError);

  /**
   * Ajoute une fille ; destinataire, charge et expiration sont ceux de la mère.
   *
   * @param parent mère
   * @param child fille
   */
  void addChild(Delivery parent, Child child);

  /**
   * Passe toutes les {@code PENDING} à {@code FAILED} ({@code abandoned}).
   *
   * @return nombre de lignes
   */
  int abandonPending();

  /**
   * Nombre de lignes {@code PENDING}, dues ou non.
   *
   * @return nombre
   */
  long countPending();

  /**
   * Supprime les lignes {@code DONE} et {@code FAILED} dont l'état final précède la limite.
   *
   * @param limit limite
   * @return nombre de lignes
   */
  int deleteFinishedBefore(Instant limit);
}
