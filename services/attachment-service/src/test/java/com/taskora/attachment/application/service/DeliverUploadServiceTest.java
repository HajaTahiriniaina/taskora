package com.taskora.attachment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.taskora.attachment.application.port.in.UploadDelivery;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.DownloadNameQueryPort;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.StorageKey;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-ATTACH-006, 034, 035, 041 — {@code DeliverUploadService} (cas d'utilisation de {@code GET|HEAD
 * /uploads/{clé}}, A-ATT-13 point 4) avec les ports sortants simulés : nom de téléchargement
 * (original, aperçu, miniature, casse différente, sans ligne), booléen {@code download} lu
 * <b>après</b> la requête du nom, {@code inline} effectif = règle ∧ ¬{@code download}, traduction
 * des erreurs du stockage. Une seule requête de nom par diffusion.
 */
class DeliverUploadServiceTest {
  private static final String HEX = "0123456789abcdef0123456789abcdef";
  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0);
  private static final URI PRESIGNED = URI.create("http://s3.exemple.test/b/k?X-Amz-Expires=3600");

  private DownloadNameQueryPort names;
  private ObjectStoragePort storage;
  private DeliverUploadService service;

  @BeforeEach
  void setUp() {
    names = mock(DownloadNameQueryPort.class);
    storage = mock(ObjectStoragePort.class);
    service = new DeliverUploadService(names, storage);
    when(storage.deliveryFor(any(), anyString(), anyBoolean(), anyString()))
        .thenReturn(new Delivery.Redirect(302, PRESIGNED, "private, max-age=600"));
  }

  private static StorageKey key(String tail) {
    return StorageKey.of("2026/12/" + HEX + tail);
  }

  private static AttachmentRow row(
      String name, String storageKey, String previewKey, String thumbKey) {
    return new AttachmentRow(
        1,
        1,
        null,
        null,
        name,
        storageKey,
        "application/octet-stream",
        10,
        thumbKey,
        previewKey,
        NOW,
        null);
  }

  @Test
  @DisplayName("SC-ATTACH-035 — original : nom de la ligne, affichage (inline) pour un PDF")
  void originalName() {
    StorageKey k = key("/Echeancier.pdf");
    when(names.findForDelivery(k))
        .thenReturn(Optional.of(row("Échéancier été.pdf", k.value(), null, null)));
    UploadDelivery out = service.deliver(k, null);
    assertThat(out).isEqualTo(new UploadDelivery.Redirect(302, PRESIGNED, "private, max-age=600"));
    verify(storage).deliveryFor(k, "Échéancier été.pdf", true, "application/pdf");
  }

  @Test
  @DisplayName("SC-ATTACH-006 — ?download=1 : inline faux, type de la règle conservé")
  void downloadForcesAttachment() {
    StorageKey k = key("/Rapport.pdf");
    when(names.findForDelivery(k))
        .thenReturn(Optional.of(row("Rapport.pdf", k.value(), null, null)));
    service.deliver(k, "download=1");
    verify(storage).deliveryFor(k, "Rapport.pdf", false, "application/pdf");
  }

  @ParameterizedTest(name = "?{0} → inline {1}")
  @CsvSource(
      value = {
        "download=0,true",
        "download=false,true",
        "download=,true",
        "download,true",
        "download=on,false",
        "download=yes,false",
        "download=true,false",
        "download=1&download=0,true",
        "download=0&download=1,false"
      })
  @DisplayName("SC-ATTACH-006 — inline effectif = règle ∧ ¬download, pour chaque forme du booléen")
  void inlineEffective(String rawQuery, boolean inline) {
    StorageKey k = key("/photo.png");
    when(names.findForDelivery(k)).thenReturn(Optional.of(row("photo.png", k.value(), null, null)));
    service.deliver(k, rawQuery);
    verify(storage).deliveryFor(k, "photo.png", inline, "image/png");
  }

  @ParameterizedTest(name = "{0} → {1} {2}")
  @CsvSource({
    "/logo.svg,false,application/octet-stream",
    "/page.html,false,application/octet-stream",
    "/donnees.csv,false,application/octet-stream",
    "/rapport.docx,false,application/octet-stream",
    "/film.mp4,true,video/mp4",
    "/son.mp3,true,audio/mpeg",
    "/image.webp,true,image/webp"
  })
  @DisplayName(
      "SC-ATTACH-006 — règle d'affichage : seuls images, PDF, audio et vidéo en inline, le reste"
          + " en pièce jointe octet-stream")
  void deliveryRule(String tail, boolean inline, String type) {
    StorageKey k = key(tail);
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    service.deliver(k, null);
    verify(storage).deliveryFor(eq(k), anyString(), eq(inline), eq(type));
  }

  @Test
  @DisplayName("SC-ATTACH-035 — aperçu : « <nom sans extension>.pdf »")
  void previewName() {
    StorageKey original = key("/Rapport.docx");
    StorageKey preview = key("/apercu.pdf");
    when(names.findForDelivery(preview))
        .thenReturn(Optional.of(row("Rapport.docx", original.value(), preview.value(), null)));
    service.deliver(preview, null);
    verify(storage).deliveryFor(preview, "Rapport.pdf", true, "application/pdf");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — miniature : « <nom sans extension>.webp »")
  void thumbnailName() {
    StorageKey original = key("/grande image.png".replace(' ', '-'));
    StorageKey thumb = key("/thumb.webp");
    when(names.findForDelivery(thumb))
        .thenReturn(Optional.of(row("grande image.png", original.value(), null, thumb.value())));
    service.deliver(thumb, null);
    verify(storage).deliveryFor(thumb, "grande image.webp", true, "image/webp");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — clé de casse différente de la clé en base (collation) : branche miniature"
          + " (C-AF17), type de l'extension de la clé demandée")
  void differentCaseFallsInThumbnailBranch() {
    StorageKey requested = key("/Echeancier.pdf");
    StorageKey stored = key("/echeancier.pdf");
    when(names.findForDelivery(requested))
        .thenReturn(Optional.of(row("Échéancier été.pdf", stored.value(), null, null)));
    service.deliver(requested, null);
    verify(storage).deliveryFor(requested, "Échéancier été.webp", true, "application/pdf");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — ancienne clé d'image (AAAA/MM/<hex>.png) : nom de la ligne")
  void legacyKey() {
    StorageKey k = StorageKey.of("2026/12/" + HEX + ".png");
    when(names.findForDelivery(k))
        .thenReturn(Optional.of(row("ancienne.png", k.value(), null, null)));
    service.deliver(k, null);
    verify(storage).deliveryFor(k, "ancienne.png", true, "image/png");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — aucune ligne : basename de la clé")
  void noRowUsesBasename() {
    StorageKey k = key("/orphelin.pdf");
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    service.deliver(k, null);
    verify(storage).deliveryFor(k, "orphelin.pdf", true, "application/pdf");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — une seule requête de nom par diffusion, une seule diffusion")
  void exactlyOneNameQuery() {
    StorageKey k = key("/photo.png");
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    service.deliver(k, "download=1");
    verify(names, times(1)).findForDelivery(any());
    verify(storage, times(1)).deliveryFor(any(), anyString(), anyBoolean(), anyString());
    verifyNoMoreInteractions(names);
  }

  @ParameterizedTest(name = "?{0}")
  @CsvSource({"download=abc", "download=2", "download[]=1", "download=1&download[]=0"})
  @DisplayName(
      "SC-ATTACH-006 — download invalide : 400, après la requête du nom (ordre de Symfony),"
          + " stockage jamais appelé")
  void invalidDownload(String rawQuery) {
    StorageKey k = key("/photo.png");
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    assertThat(service.deliver(k, rawQuery)).isInstanceOf(UploadDelivery.BadRequest.class);
    verify(names).findForDelivery(k);
    verify(storage, never()).deliveryFor(any(), anyString(), anyBoolean(), anyString());
  }

  @Test
  @DisplayName("SC-ATTACH-034 — fichier local : chemin, type, disposition et cache transmis")
  void localFile() {
    StorageKey k = key("/photo.png");
    Path path = Path.of("/srv/uploads/photo.png");
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    when(storage.deliveryFor(k, "photo.png", true, "image/png"))
        .thenReturn(
            new Delivery.LocalFile(
                path, "image/png", "inline; filename=photo.png", "private, max-age=2592000"));
    assertThat(service.deliver(k, null))
        .isEqualTo(
            new UploadDelivery.LocalFile(
                path, "image/png", "inline; filename=photo.png", "private, max-age=2592000"));
  }

  @Test
  @DisplayName("SC-ATTACH-006 — 301 public : la redirection du port est transmise telle quelle")
  void publicRedirect() {
    StorageKey k = key("/photo.png");
    URI cdn = URI.create("https://cdn.exemple.test/pfx/" + k.value());
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    when(storage.deliveryFor(k, "photo.png", true, "image/png"))
        .thenReturn(new Delivery.Redirect(301, cdn, "public, max-age=86400"));
    assertThat(service.deliver(k, null))
        .isEqualTo(new UploadDelivery.Redirect(301, cdn, "public, max-age=86400"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — fichier local absent (ObjectNotFoundException) : NotFound (404 HTML)")
  void objectNotFound() {
    StorageKey k = key("/photo.png");
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    when(storage.deliveryFor(any(), anyString(), anyBoolean(), anyString()))
        .thenThrow(new ObjectNotFoundException());
    assertThat(service.deliver(k, null)).isInstanceOf(UploadDelivery.NotFound.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — nom contenant / ou \\ (IllegalArgumentException de Content-Disposition,"
          + " AF31) : ServerError (500 HTML)")
  void slashInNameIsServerError() {
    StorageKey k = key("/ab.pdf");
    when(names.findForDelivery(k)).thenReturn(Optional.of(row("a/b.pdf", k.value(), null, null)));
    when(storage.deliveryFor(k, "a/b.pdf", true, "application/pdf"))
        .thenThrow(new IllegalArgumentException("The filename and the fallback cannot contain"));
    assertThat(service.deliver(k, null)).isInstanceOf(UploadDelivery.ServerError.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — autre erreur du stockage (StorageUnavailableException) : jamais avalée en"
          + " NotFound, elle remonte au gestionnaire d'erreurs (500 HTML, journal sans valeur)")
  void storageUnavailablePropagates() {
    StorageKey k = key("/photo.png");
    when(names.findForDelivery(k)).thenReturn(Optional.empty());
    when(storage.deliveryFor(any(), anyString(), anyBoolean(), anyString()))
        .thenThrow(new StorageUnavailableException("deliveryFor", 1, "InternalError", null));
    assertThatThrownBy(() -> service.deliver(k, null))
        .isInstanceOf(StorageUnavailableException.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — requête du nom en échec (base indisponible) : l'exception remonte, le"
          + " stockage n'est pas appelé")
  void nameQueryFailurePropagates() {
    StorageKey k = key("/photo.png");
    when(names.findForDelivery(k)).thenThrow(new IllegalStateException("base indisponible"));
    assertThatThrownBy(() -> service.deliver(k, null)).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(storage);
  }
}
