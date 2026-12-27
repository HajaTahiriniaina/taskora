package com.taskora.attachment.application.port.in;

import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.ImportedFile;
import java.time.LocalDateTime;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** {@code POST /internal/imports/files} (I-ADR-15). */
public interface ImportTrelloFileUseCase {
  /**
   * Résultat déjà enregistré pour cette copie.
   *
   * @param target cible annoncée
   * @return résultat du reçu, ou vide
   * @throws com.taskora.attachment.domain.exception.ImportKeyConflictException autre cible
   */
  Optional<ImportedFile> replay(ImportTarget target);

  /**
   * Contrôle la carte et l'auteur, avant la lecture du fichier.
   *
   * @param target cible
   * @param uploaderId auteur ou nul
   * @throws com.taskora.attachment.domain.exception.InvalidRequestException carte d'un autre
   *     tableau ou auteur inconnu
   */
  void check(ImportTarget target, @Nullable Long uploaderId);

  /**
   * Stocke le fichier et le rattache à sa carte.
   *
   * @param target cible contrôlée
   * @param file fichier
   * @return résultat
   */
  Result importFile(ImportTarget target, NewFile file);

  /**
   * Fichier à copier.
   *
   * @param name nom brut de la ligne Trello
   * @param date heure murale, écrite sans conversion
   * @param cover couverture demandée
   * @param uploaderId auteur ou nul
   * @param content fichier reçu
   */
  record NewFile(
      String name,
      LocalDateTime date,
      boolean cover,
      @Nullable Long uploaderId,
      UploadedFile content) {}

  /**
   * Résultat.
   *
   * @param file pièce jointe
   * @param created faux pour le résultat d'une copie concurrente
   */
  record Result(ImportedFile file, boolean created) {}
}
