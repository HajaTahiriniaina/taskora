package com.taskora.identity.domain.event;

import com.taskora.identity.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Nom ou couleur modifiés ; le nouveau nom n'y figure pas, seulement dans changed (SC-IDENT-037).
 */
public record UserProfileUpdated(
    UUID eventId, Instant occurredAt, UserId userId, String avatarColor, List<String> changed)
    implements DomainEvent {}
