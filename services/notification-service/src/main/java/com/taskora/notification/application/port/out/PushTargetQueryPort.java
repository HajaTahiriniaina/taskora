package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.push.PushTarget;
import java.util.List;
import java.util.Optional;

/** Appareils visés par la file (lot B, proposition). */
public interface PushTargetQueryPort {
  List<PushTarget> targetsOf(long userId);

  /** Relecture par {@code id} ET {@code user_id} (N-ADR-13 point 6). */
  Optional<PushTarget> target(long subscriptionId, long userId);
}
