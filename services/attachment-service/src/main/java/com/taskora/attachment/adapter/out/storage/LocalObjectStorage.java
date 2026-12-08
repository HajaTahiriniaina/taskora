package com.taskora.attachment.adapter.out.storage;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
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
 * Stockage local (A-ATT-2 point 4) : {@code <racine>/<clé>}, dossiers créés ({@code rwxrwxr-x}
 * demandé), type par le détecteur, diffusion {@code private, max-age=2592000}.
 */
public final class LocalObjectStorage implements ObjectStoragePort {
  private final Path root;
  private final ContentTypeDetectorPort detector;
  private final Slugger slugger;

  /**
   * Crée le stockage.
   *
   * @param root racine ({@code ATTACHMENT_LOCAL_DIR})
   * @param detector détection du type ({@code mime_content_type})
   * @param slugger translittération du nom de repli
   */
  public LocalObjectStorage(Path root, ContentTypeDetectorPort detector, Slugger slugger) {
    this.root = root;
    this.detector = detector;
    this.slugger = slugger;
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
}
