package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.CustomFieldOptions;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Valeurs des champs personnalisés ({@code taskora.custom_field_value}, T3, B-ADR-15 point 5) :
 * écriture atomique sous le verrou de la carte, comparaison avec le texte stocké (E26).
 */
public interface CustomValuePort {

  /**
   * Définition d'un champ, relue à chaque requête (aucun cache, R9).
   *
   * @param id champ
   * @param board tableau du champ
   * @param name nom (historique)
   * @param type code stocké ({@code text}, {@code number}…)
   * @param options options qui portent un {@code id} chaîne, dans l'ordre stocké
   */
  record FieldDefinition(
      CustomFieldId id,
      BoardId board,
      String name,
      String type,
      List<CustomFieldOptions.Option> options) {}

  /**
   * Valeur stockée.
   *
   * @param json texte de {@code custom_field_value.value} ({@code null} si la colonne est nulle)
   */
  record StoredValue(@Nullable String json) {}

  /**
   * Définition d'un champ (lecture simple, avant la transaction).
   *
   * @param field champ
   * @return définition, ou vide si le champ n'existe pas
   */
  Optional<FieldDefinition> field(CustomFieldId field);

  /**
   * Verrouille la carte ({@code FOR UPDATE}).
   *
   * @param card carte
   * @return vrai si la carte existe encore
   */
  boolean lockCard(CardId card);

  /**
   * Relit le champ en lecture partagée verrouillante ({@code LOCK IN SHARE MODE}).
   *
   * @param field champ
   * @return définition, ou vide si le champ a disparu
   */
  Optional<FieldDefinition> lockField(CustomFieldId field);

  /**
   * Verrouille la valeur du couple ({@code FOR UPDATE}, verrou d'intervalle si elle est absente).
   *
   * @param card carte
   * @param field champ
   * @return valeur stockée, ou vide sans ligne
   */
  Optional<StoredValue> lockValue(CardId card, CustomFieldId field);

  /**
   * Insère la valeur du couple.
   *
   * @param card carte
   * @param field champ
   * @param json texte JSON (R5)
   */
  void insert(CardId card, CustomFieldId field, String json);

  /**
   * Remplace la valeur du couple.
   *
   * @param card carte
   * @param field champ
   * @param json texte JSON (R5)
   */
  void update(CardId card, CustomFieldId field, String json);

  /**
   * Supprime la ligne du couple.
   *
   * @param card carte
   * @param field champ
   */
  void delete(CardId card, CustomFieldId field);
}
