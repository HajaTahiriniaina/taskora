package com.taskora.board.application.port.in;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Carte exposée (schéma {@code CardFields}, {@code Presenter::card} de Symfony). Les dates sont
 * celles du contrat : heure de Paris, sauf {@code dueDate} en UTC ({@code +00:00}, E31).
 *
 * @param id carte
 * @param listId liste
 * @param number numéro dans le tableau
 * @param title titre
 * @param description description nettoyée, ou {@code null}
 * @param position position dans la liste ({@code -1} si archivée ou dans la corbeille)
 * @param dueDate échéance (UTC), ou {@code null}
 * @param completed achevée
 * @param archivedAt archivage (Paris), ou {@code null}
 * @param cover couleur de couverture, ou {@code null}
 * @param coverImage {@code /uploads/} + miniature (sinon original) de la couverture, ou {@code
 *     null}
 * @param coverAttachmentId pièce jointe de couverture, ou {@code null}
 * @param priority priorité
 * @param labelIds étiquettes, triées par id
 * @param assignees assignés, triés par id
 * @param commentCount nombre de commentaires
 * @param attachmentCount nombre de pièces jointes
 * @param checklistTotal éléments de checklist
 * @param checklistDone éléments de checklist faits
 * @param customValues valeurs de champs personnalisés : id de champ → texte JSON stocké, relu tel
 *     quel ({@code null} si la valeur stockée est {@code NULL})
 * @param createdAt création (Paris)
 */
public record CardView(
    int id,
    int listId,
    int number,
    String title,
    @Nullable String description,
    int position,
    @Nullable OffsetDateTime dueDate,
    boolean completed,
    @Nullable OffsetDateTime archivedAt,
    @Nullable String cover,
    @Nullable String coverImage,
    @Nullable Integer coverAttachmentId,
    String priority,
    List<Integer> labelIds,
    List<UserView> assignees,
    int commentCount,
    int attachmentCount,
    int checklistTotal,
    int checklistDone,
    Map<Integer, @Nullable String> customValues,
    OffsetDateTime createdAt) {}
