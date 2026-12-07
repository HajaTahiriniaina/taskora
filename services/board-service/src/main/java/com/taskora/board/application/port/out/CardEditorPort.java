package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardActivityDiff.CoverImage;
import com.taskora.board.domain.model.CardActivityDiff.LabelSnapshot;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Écritures d'une carte par {@code PATCH} et par assignation, dans la transaction courante. Les
 * lectures qui fondent une décision (état de la carte, étiquettes, assignation) sont verrouillantes
 * : elles voient la dernière version validée, jamais l'instantané de la transaction (B-ADR-4).
 */
public interface CardEditorPort {

  /** Colonnes modifiables de {@code card} par un {@code PATCH}. */
  enum CardColumn {
    /** Titre. */
    TITLE,
    /** Description nettoyée, ou {@code null}. */
    DESCRIPTION,
    /** Échéance ({@link Instant}), ou {@code null} ; écrite en heure murale UTC (E31). */
    DUE_DATE,
    /** Achèvement ({@link Boolean}). */
    COMPLETED,
    /** Couleur de couverture, ou {@code null}. */
    COVER,
    /** Pièce jointe de couverture ({@link Integer}), ou {@code null}. */
    COVER_ATTACHMENT_ID,
    /** Priorité. */
    PRIORITY
  }

  /**
   * État d'une carte au moment de la modification.
   *
   * @param id carte
   * @param board tableau
   * @param title titre
   * @param description description stockée
   * @param dueDate échéance (UTC)
   * @param completed achevée
   * @param cover couleur de couverture
   * @param priority priorité
   * @param coverImage pièce jointe de couverture, ou {@code null}
   */
  record CardState(
      CardId id,
      BoardId board,
      String title,
      @Nullable String description,
      @Nullable Instant dueDate,
      boolean completed,
      @Nullable String cover,
      String priority,
      @Nullable CoverImage coverImage) {}

  /**
   * Pièce jointe candidate à la couverture.
   *
   * @param id identifiant
   * @param card carte propriétaire
   * @param name nom du fichier
   * @param storageKey clé de stockage ({@code isImage} se juge sur son extension)
   */
  record AttachmentRef(int id, CardId card, String name, String storageKey) {

    /**
     * {@code Attachment::isImage} : la clé de stockage se termine par {@code .png}, {@code .jpg},
     * {@code .gif} ou {@code .webp}.
     *
     * @return vrai pour une image
     */
    public boolean isImage() {
      String key =
          storageKey.endsWith("\n") ? storageKey.substring(0, storageKey.length() - 1) : storageKey;
      return key.endsWith(".png")
          || key.endsWith(".jpg")
          || key.endsWith(".gif")
          || key.endsWith(".webp");
    }
  }

  /**
   * Lit et verrouille la carte ({@code SELECT … FOR UPDATE}).
   *
   * @param card carte
   * @return état, ou vide si elle a disparu
   */
  Optional<CardState> lock(CardId card);

  /**
   * Étiquettes portées par la carte, triées par identifiant (lecture verrouillante de {@code
   * card_label}).
   *
   * @param card carte
   * @return étiquettes avec nom et couleur actuels
   */
  List<LabelSnapshot> labelsOf(CardId card);

  /**
   * Pièce jointe par identifiant.
   *
   * @param id identifiant demandé (entier de PHP : peut sortir de la plage des entiers)
   * @return pièce jointe, ou vide
   */
  Optional<AttachmentRef> attachment(long id);

  /**
   * Étiquettes d'un tableau parmi des identifiants demandés ({@code (int)} de PHP) ; celles d'un
   * autre tableau et les identifiants inconnus sont ignorés. Lecture partagée verrouillante ({@code
   * LOCK IN SHARE MODE}, après le verrou de la carte) : une suppression concurrente de l'étiquette
   * attend la fin de la transaction (B-ADR-15 point 4, SC-CARD-045).
   *
   * @param board tableau de la carte
   * @param ids identifiants demandés, dans l'ordre de la requête (doublons permis)
   * @return étiquettes retenues, dans l'ordre de la requête, sans doublon
   */
  List<LabelSnapshot> labelsOfBoard(BoardId board, List<Long> ids);

  /**
   * {@code UPDATE card SET …} : seules les colonnes présentes dans {@code changes} sont écrites.
   *
   * @param card carte
   * @param changes nouvelles valeurs, non vides
   */
  void update(CardId card, Map<CardColumn, @Nullable Object> changes);

  /**
   * Remplace les étiquettes : retire {@code removed}, ajoute {@code added}.
   *
   * @param card carte
   * @param removed identifiants d'étiquettes retirées
   * @param added identifiants d'étiquettes ajoutées
   */
  void changeLabels(CardId card, List<Integer> removed, List<Integer> added);

  /**
   * Assignés de la carte, triés par identifiant.
   *
   * @param card carte
   * @return assignés
   */
  List<UserId> assigneesOf(CardId card);

  /**
   * Lit l'adhésion d'un utilisateur au tableau {@code LOCK IN SHARE MODE} : un retrait concurrent
   * (verrou exclusif) attend la fin de l'assignation (B-ADR-4 point 3, SC-BOARD-033).
   *
   * @param board tableau
   * @param user utilisateur demandé ({@code (int)} de PHP)
   * @return vrai s'il est membre du tableau
   */
  boolean lockMembership(BoardId board, long user);

  /**
   * Lit l'assignation {@code FOR UPDATE}.
   *
   * @param card carte
   * @param user assigné éventuel
   * @return vrai s'il est assigné
   */
  boolean isAssigned(CardId card, UserId user);

  /**
   * Assigne.
   *
   * @param card carte
   * @param user membre
   */
  void assign(CardId card, UserId user);

  /**
   * Désassigne.
   *
   * @param card carte
   * @param user membre
   */
  void unassign(CardId card, UserId user);
}
