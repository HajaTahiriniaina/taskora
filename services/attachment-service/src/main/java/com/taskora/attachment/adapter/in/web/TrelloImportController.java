package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.ImportTrelloFileUseCase;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.ImportedFile;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /internal/imports/files}. Ordre : secret (filtre), en-têtes, reçu, taille annoncée,
 * place, champs et références, fichier, stockage, transaction.
 */
@RestController
public class TrelloImportController {
  private static final Pattern KEY = Pattern.compile("trello-file-([1-9][0-9]{0,9})");
  private static final Pattern TARGET =
      Pattern.compile("([1-9][0-9]{0,9})/([1-9][0-9]{0,9})/([a-f0-9]{24})");

  private final ImportTrelloFileUseCase imports;
  // Une seule copie à la fois : 100 Mio de plus au pire dans le dossier temporaire (I-ADR-15).
  private final UploadSlots slots = new UploadSlots(1, Duration.ofSeconds(3));

  /**
   * Crée le contrôleur.
   *
   * @param imports copie d'un fichier Trello
   */
  public TrelloImportController(ImportTrelloFileUseCase imports) {
    this.imports = imports;
  }

  /**
   * Copie un fichier.
   *
   * @param request requête
   * @param response réponse
   * @throws IOException écriture de la réponse impossible
   */
  @PostMapping("/internal/imports/files")
  public void importFile(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    ImportTarget target = target(request);
    Optional<ImportedFile> replay = imports.replay(target);
    if (replay.isPresent()) {
      write(response, 200, replay.get());
      return;
    }
    if (request.getContentLengthLong() > TrelloImportForm.MAX_BODY) {
      throw new TrelloImportForm.TooLarge();
    }
    String boundary = MultipartFileReceiver.boundary(request.getContentType());
    if (boundary == null) {
      throw TrelloImportForm.invalidBody();
    }
    ImportTrelloFileUseCase.Result result;
    try (UploadSlots.Slot slot = slots.open();
        TrelloImportForm form = new TrelloImportForm()) {
      slot.take();
      // Un envoi simultané de la même clé a pu aboutir pendant l'attente.
      replay = imports.replay(target);
      if (replay.isPresent()) {
        result = new ImportTrelloFileUseCase.Result(replay.get(), false);
      } else {
        result =
            imports.importFile(
                target,
                form.read(request, boundary, target, uploader -> imports.check(target, uploader)));
      }
    }
    write(response, result.created() ? 201 : 200, result.file());
  }

  private static ImportTarget target(HttpServletRequest request) {
    Matcher key = match(KEY, request.getHeader("Idempotency-Key"), "Idempotency-Key");
    Matcher target = match(TARGET, request.getHeader("X-Import-Target"), "X-Import-Target");
    return new ImportTarget(
        id(key, 1, "Idempotency-Key"),
        id(target, 1, "X-Import-Target"),
        id(target, 2, "X-Import-Target"),
        group(target, 3, "X-Import-Target"));
  }

  private static Matcher match(Pattern pattern, @Nullable String value, String header) {
    Matcher matcher = pattern.matcher(value == null ? "" : value);
    if (!matcher.matches()) {
      throw invalidHeader(header);
    }
    return matcher;
  }

  private static String group(Matcher matcher, int group, String header) {
    String value = matcher.group(group);
    if (value == null) {
      throw invalidHeader(header);
    }
    return value;
  }

  private static int id(Matcher matcher, int group, String header) {
    String digits = group(matcher, group, header);
    if (!TrelloImportForm.isId(digits)) {
      throw invalidHeader(header);
    }
    return Integer.parseInt(digits);
  }

  private static InvalidRequestException invalidHeader(String header) {
    return new InvalidRequestException("Le champ \"" + header + "\" est invalide.");
  }

  private static void write(HttpServletResponse response, int status, ImportedFile file)
      throws IOException {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put("attachmentId", file.attachmentId());
    json.put("key", file.key());
    json.put("image", file.image());
    JsonResponses.write(response, status, JsonResponses.encode(json));
  }
}
