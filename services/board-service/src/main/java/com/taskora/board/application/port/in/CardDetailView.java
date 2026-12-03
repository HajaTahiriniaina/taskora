package com.taskora.board.application.port.in;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Fiche d'une carte (schéma {@code CardDetail}, {@code Presenter::cardDetail}).
 *
 * @param card champs de la carte ; les compteurs sont ceux des listes ci-dessous
 * @param listTitle titre de la liste de la carte
 * @param listArchived la liste est archivée
 * @param createdBy créateur, ou {@code null}
 * @param comments commentaires, {@code createdAt} décroissant puis {@code id} décroissant
 * @param checklist éléments, {@code position} puis {@code id}
 * @param attachments pièces jointes, {@code createdAt} décroissant puis {@code id} décroissant
 */
public record CardDetailView(
    CardView card,
    String listTitle,
    boolean listArchived,
    @Nullable UserView createdBy,
    List<CommentView> comments,
    List<ChecklistItemView> checklist,
    List<AttachmentView> attachments) {}
