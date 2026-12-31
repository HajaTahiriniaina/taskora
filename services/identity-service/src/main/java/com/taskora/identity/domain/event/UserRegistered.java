package com.taskora.identity.domain.event;

import com.taskora.identity.domain.model.UserId;
import java.time.Instant;
import java.util.UUID;

/** Compte créé ; ni nom ni e-mail, un consommateur lit le profil par userId (SC-IDENT-037). */
public record UserRegistered(UUID eventId, Instant occurredAt, UserId userId, String avatarColor)
    implements DomainEvent {}
