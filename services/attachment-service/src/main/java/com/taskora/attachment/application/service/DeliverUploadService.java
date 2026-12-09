package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.DeliverUploadUseCase;
import com.taskora.attachment.application.port.in.UploadDelivery;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.DownloadNameQueryPort;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.domain.model.DeliveryRule;
import com.taskora.attachment.domain.model.DeliveryRules;
import com.taskora.attachment.domain.model.DownloadFlag;
import com.taskora.attachment.domain.model.DownloadName;
import com.taskora.attachment.domain.model.StorageKey;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Diffusion d'un fichier public (A-ATT-13 point 4), dans l'ordre de Symfony : nom de téléchargement
 * (une requête), booléen {@code download}, règle d'affichage, puis diffusion par le stockage.
 */
public final class DeliverUploadService implements DeliverUploadUseCase {
  private final DownloadNameQueryPort names;
  private final ObjectStoragePort storage;

  /**
   * Crée le service.
   *
   * @param names requête du nom de téléchargement
   * @param storage stockage
   */
  public DeliverUploadService(DownloadNameQueryPort names, ObjectStoragePort storage) {
    this.names = names;
    this.storage = storage;
  }

  @Override
  public UploadDelivery deliver(StorageKey key, @Nullable String rawQuery) {
    String name = DownloadName.of(names.findForDelivery(key).orElse(null), key.value());
    DownloadFlag flag = DownloadFlag.parse(rawQuery);
    if (flag == DownloadFlag.INVALID) {
      return new UploadDelivery.BadRequest();
    }
    DeliveryRule rule = DeliveryRules.of(key.value());
    boolean inline = rule.inline() && flag == DownloadFlag.FALSE;
    try {
      return switch (storage.deliveryFor(key, name, inline, rule.type())) {
        case Delivery.Redirect r ->
            new UploadDelivery.Redirect(r.status(), r.location(), r.cacheControl());
        case Delivery.LocalFile f ->
            new UploadDelivery.LocalFile(
                f.path(), f.contentType(), f.contentDisposition(), f.cacheControl());
      };
    } catch (ObjectNotFoundException e) {
      return new UploadDelivery.NotFound();
    } catch (IllegalArgumentException e) {
      // Content-Disposition refuse un nom contenant « / » ou « \ » (AF31) : 500 comme Symfony.
      return new UploadDelivery.ServerError();
    }
  }
}
