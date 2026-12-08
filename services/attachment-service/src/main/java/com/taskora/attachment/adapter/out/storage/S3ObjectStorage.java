package com.taskora.attachment.adapter.out.storage;

import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.domain.model.Slugger;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;

/**
 * Stockage S3 ou compatible (A-ATT-2 point 3) : AWS SDK v2 synchrone, client {@code apache-client},
 * {@code S3Presigner} (60 min), préfixe {@code trim($prefix, '/').'/'}, lots de 1 000.
 */
public final class S3ObjectStorage implements ObjectStoragePort, AutoCloseable {

  /**
   * Construit les clients S3 (région, identifiants statiques seulement si les deux sont non vides,
   * point d'accès et adressage par chemin, sommes de contrôle {@code WHEN_REQUIRED}).
   *
   * @param settings réglages
   * @param slugger translittération du nom de repli
   */
  public S3ObjectStorage(S3StorageSettings settings, Slugger slugger) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void put(StorageKey key, Path source, String contentType) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public boolean exists(StorageKey key) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Optional<ObjectInfo> info(StorageKey key) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void delete(StorageKey key) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void deleteMany(Collection<StorageKey> keys) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void download(StorageKey key, Path target) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public InputStream openStream(StorageKey key) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Delivery deliveryFor(StorageKey key, String filename, boolean inline, String contentType) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public String describe() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void close() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
