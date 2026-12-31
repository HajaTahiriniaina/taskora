package com.taskora.board.application.service;

import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.FileUsagePort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.domain.event.StorageKeysReleased;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CommentFiles;
import com.taskora.board.domain.model.StorageKeys;
import com.taskora.board.domain.model.UploadKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Libération des fichiers d'un contenu supprimé (SC-COMMENT-024, SC-TRASH-020), dans la transaction
 * de la suppression : {@link #candidates} avant le {@code DELETE}, {@link #release} après. Seules
 * les clés qui ne servent plus nulle part partent dans un message {@code StorageKeysReleased} ; le
 * relais de l'outbox les livre après validation.
 */
final class FileRelease {
  private final FileUsagePort usages;
  private final CommentHtmlPort html;
  private final OutboxPort outbox;

  /**
   * Résultat d'une libération.
   *
   * @param keys clés publiées
   * @param messages messages {@code StorageKeysReleased} écrits
   */
  record Released(int keys, int messages) {}

  FileRelease(FileUsagePort usages, CommentHtmlPort html, OutboxPort outbox) {
    this.usages = usages;
    this.html = html;
    this.outbox = outbox;
  }

  /**
   * Clés à libérer si elles ne servent plus, avec leur identifiant d'objet : pièces jointes, puis
   * fichiers cités par les textes (pièce jointe déjà supprimée, ou jamais créée). Une clé hors
   * motif est écartée : son usage ailleurs ne peut pas être vérifié.
   *
   * @param attachments pièces jointes emportées, par id croissant
   * @param texts textes riches emportés
   * @return identifiant d'objet par clé, dans l'ordre
   */
  Map<String, String> candidates(List<AttachmentFileKeys> attachments, List<String> texts) {
    Map<String, String> candidates = new LinkedHashMap<>();
    StorageKeys.collect(attachments).forEach(key -> add(candidates, key));
    for (String text : texts) {
      CommentFiles.found(html.links(text)).forEach(file -> add(candidates, file.key()));
    }
    return candidates;
  }

  private static void add(Map<String, String> candidates, String key) {
    UploadKey.objectId(key).ifPresent(id -> candidates.putIfAbsent(key, id));
  }

  /**
   * Après la suppression : publie les clés qui ne servent plus nulle part. Sans candidat, aucune
   * recherche.
   *
   * @param board tableau du message
   * @param candidates résultat de {@link #candidates}
   * @param now instant des messages
   * @return nombres de clés et de messages publiés
   */
  Released release(BoardId board, Map<String, String> candidates, Instant now) {
    if (candidates.isEmpty()) {
      return new Released(0, 0);
    }
    Set<String> used = usages.stillUsed(new LinkedHashSet<>(candidates.values()));
    List<String> unused = new ArrayList<>();
    candidates.forEach((key, id) -> {
      if (!used.contains(id)) {
        unused.add(key);
      }
    });
    List<List<String>> blocks = StorageKeys.split(unused);
    for (List<String> block : blocks) {
      outbox.append(new StorageKeysReleased(UUID.randomUUID(), now, board, block));
    }
    return new Released(unused.size(), blocks.size());
  }
}
