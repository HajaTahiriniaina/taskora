package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.Role;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Ce que la politique d'accès de T5 doit savoir (hors transaction).
 *
 * @param present l'élément existe
 * @param itselfInTrash l'élément est lui-même dans la corbeille
 * @param board son tableau, ou {@code null} s'il n'existe pas
 * @param boardInTrash le tableau est dans la corbeille
 * @param role rôle de l'appelant sur le tableau, ou {@code null} s'il n'est pas membre
 */
public record TrashAccessView(
    boolean present,
    boolean itselfInTrash,
    @Nullable BoardId board,
    boolean boardInTrash,
    @Nullable Role role) {}
