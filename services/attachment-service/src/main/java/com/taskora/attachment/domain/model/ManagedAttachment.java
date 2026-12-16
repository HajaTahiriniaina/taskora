package com.taskora.attachment.domain.model;

/**
 * Pièce jointe lue avec les éléments de son contrôle d'accès (A-ATT-19 point 5).
 *
 * @param access corbeille et rôle de l'appelant
 * @param row ligne complète, auteur joint
 */
public record ManagedAttachment(AttachmentAccess access, AttachmentRow row) {}
