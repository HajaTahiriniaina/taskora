package com.taskora.board.application.port.out;

import java.util.Set;
import java.util.function.Supplier;

/** Transaction locale MariaDB ; rejouée en cas d'interblocage (B-ADR-4 point 4). */
public interface UnitOfWorkPort {

  /**
   * Erreurs rejouables en plus de 1213, 1205 et 1020, pour les seuls cas d'utilisation qui les
   * déclarent (B-ADR-15 point 4).
   */
  enum ExtraRetry {
    /**
     * 1062 sur la contrainte unique {@code (card_id, field_id)} de {@code custom_field_value} :
     * insertion concurrente de Symfony, qui ne verrouille rien ({@code setCustomValue}).
     */
    CUSTOM_VALUE_DUPLICATE,
    /**
     * 1452 sur les seules clés étrangères {@code card_label.label_id} et {@code
     * custom_field_value.field_id} : étiquette ou champ supprimé par Symfony entre la lecture et
     * l'écriture ({@code setCustomValue}, {@code updateCard}). Toute autre 1452 est définitive.
     */
    FOREIGN_KEY,
    /**
     * 1062 sur l'index unique {@code UNIQ_795FD9BB111795A5 (storage_key)} de {@code attachment} :
     * clé insérée par un écrivain concurrent ({@code addComment}, B-ADR-16 point 4).
     */
    ATTACHMENT_STORAGE_KEY_DUPLICATE
  }

  /**
   * Exécute un travail dans une transaction.
   *
   * @param <T> résultat
   * @param work travail
   * @return résultat
   */
  <T> T inTransaction(Supplier<T> work);

  /**
   * Exécute un travail dans une transaction, rejouée aussi sur les erreurs désignées.
   *
   * @param <T> résultat
   * @param extra erreurs rejouables en plus des conflits de verrou
   * @param work travail
   * @return résultat
   */
  default <T> T inTransaction(Set<ExtraRetry> extra, Supplier<T> work) {
    return inTransaction(work);
  }
}
