package com.taskora.notification.application.service;

import com.taskora.notification.application.port.in.DeviceView;
import com.taskora.notification.application.port.in.GetPushConfigQuery;
import com.taskora.notification.application.port.in.PushConfigView;
import com.taskora.notification.application.port.in.RemoveDeviceUseCase;
import com.taskora.notification.application.port.in.UnsubscribeUseCase;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.application.port.out.VapidConfigPort;
import com.taskora.notification.domain.model.DeviceRow;
import com.taskora.notification.domain.model.EndpointHash;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Appareils du compte courant (N-ADR-2 point 2, N-ADR-12) : liste, désabonnement et retrait ne
 * touchent que les lignes de l'appelant ; retrait d'un appareil inexistant ou d'un autre : même
 * résultat, même requête.
 */
public final class PushService
    implements GetPushConfigQuery, UnsubscribeUseCase, RemoveDeviceUseCase {
  /** {@code DateTimeInterface::ATOM}. */
  private static final DateTimeFormatter ATOM =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

  private final PushSubscriptionPort subscriptions;
  private final VapidConfigPort vapid;
  private final LegacyClockPort clock;

  /**
   * Crée le service.
   *
   * @param subscriptions abonnements
   * @param vapid configuration Web Push
   * @param clock heure murale de Paris
   */
  public PushService(
      PushSubscriptionPort subscriptions, VapidConfigPort vapid, LegacyClockPort clock) {
    this.subscriptions = subscriptions;
    this.vapid = vapid;
    this.clock = clock;
  }

  @Override
  public PushConfigView getPushConfig(long userId) {
    List<DeviceView> devices = subscriptions.devices(userId).stream().map(this::view).toList();
    return new PushConfigView(vapid.configured(), vapid.publicKey(), devices);
  }

  @Override
  public void unsubscribe(long userId, String endpoint) {
    if (endpoint.isEmpty()) {
      return;
    }
    subscriptions.deleteOwned(EndpointHash.of(endpoint), userId);
  }

  @Override
  public boolean removeDevice(long userId, int deviceId) {
    return subscriptions.deleteDevice(deviceId, userId);
  }

  private DeviceView view(DeviceRow row) {
    return new DeviceView(
        row.id(),
        row.kind(),
        row.device(),
        EndpointHash.of(row.endpoint()),
        atom(row.createdAt()),
        atomOrNull(row.lastSuccessAt()));
  }

  private String atom(LocalDateTime wall) {
    return clock.fromWall(wall).format(ATOM);
  }

  private @Nullable String atomOrNull(@Nullable LocalDateTime wall) {
    return wall == null ? null : atom(wall);
  }
}
