package com.taskora.board.application.port.out;

import java.time.Instant;
import java.util.UUID;

/**
 * Message d'outbox dû, verrouillé pour livraison.
 *
 * @param id identifiant technique
 * @param eventId identifiant d'événement
 * @param type type
 * @param destination destination ({@code symfony-notifications}, {@code symfony-storage})
 * @param payload charge JSON
 * @param attempts tentatives déjà faites
 * @param lease jeton de bail : {@code available_at} posé par la réservation (tronqué à la
 *     microseconde) ; {@code markDelivered}, {@code markFailed} et {@code reschedule} ne modifient
 *     la ligne que si ce jeton est toujours celui de la ligne (B-ADR-5 « À faire en T5 », m2)
 */
public record PendingMessage(
    long id,
    UUID eventId,
    String type,
    String destination,
    String payload,
    int attempts,
    Instant lease) {}
