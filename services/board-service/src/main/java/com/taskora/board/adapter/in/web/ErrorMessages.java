package com.taskora.board.adapter.in.web;

import com.taskora.board.domain.exception.BoardInTrashException;
import com.taskora.board.domain.exception.BoardNotFoundException;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.NotInTrashException;
import com.taskora.board.domain.exception.ResourceNotFoundException;

/**
 * Messages exacts du contrat T1 (board-service.yaml, board-service.internal.yaml), testés un par un
 * (A4). Corps {@code {"error": <message>}}, sauf les 401 Lexik ({@code {"code":401,"message"}}).
 */
public final class ErrorMessages {
  /** 413 : commande d'import de plus de 64 Mio. */
  public static final String IMPORT_TOO_LARGE = "Commande trop volumineuse.";

  /** 503 : un autre import occupe la place. */
  public static final String IMPORT_BUSY = "Un autre import est en cours.";

  /** 400 : corps non JSON ou JSON non objet (U13). */
  public static final String INVALID_JSON = DomainMessages.INVALID_JSON;

  /** 400 : rôle hors {@code admin}/{@code member}. */
  public static final String INVALID_ROLE = DomainMessages.INVALID_ROLE;

  /** 400 : e-mail refusé par {@code FILTER_VALIDATE_EMAIL}. */
  public static final String INVALID_EMAIL = DomainMessages.INVALID_EMAIL;

  /** 404 : tableau inexistant ou non-membre. */
  public static final String BOARD_NOT_FOUND = BoardNotFoundException.MESSAGE;

  /** 404 : membre d'un tableau dans la corbeille. */
  public static final String BOARD_IN_TRASH = BoardInTrashException.MESSAGE;

  /** 404 : routes {@code /api/trash/boards/{id}/**}. */
  public static final String BOARD_NOT_IN_TRASH = NotInTrashException.MESSAGE;

  /** 404 : identifiant non entier positif (E12), invitation introuvable (E28). */
  public static final String RESOURCE_NOT_FOUND = ResourceNotFoundException.MESSAGE;

  /** 404 : membre visé inexistant ou non membre (E28). */
  public static final String MEMBER_NOT_FOUND = DomainMessages.MEMBER_NOT_FOUND;

  /** 403 : action de gestion par un simple membre. */
  public static final String MANAGER_ONLY = DomainMessages.MANAGER_ONLY;

  /** 403 : mise à la corbeille par un autre que le propriétaire. */
  public static final String OWNER_ONLY_DELETE = DomainMessages.OWNER_ONLY_DELETE;

  /** 403 : restauration par un autre que le propriétaire. */
  public static final String OWNER_ONLY_RESTORE = DomainMessages.OWNER_ONLY_RESTORE;

  /** 403 : rôle du propriétaire visé. */
  public static final String OWNER_ROLE_LOCKED = DomainMessages.OWNER_ROLE_LOCKED;

  /** 403 : retrait ou départ du propriétaire. */
  public static final String OWNER_CANNOT_LEAVE = DomainMessages.OWNER_CANNOT_LEAVE;

  /** 409 : compte déjà membre. */
  public static final String ALREADY_MEMBER = DomainMessages.ALREADY_MEMBER;

  /** 409 : invitation déjà en attente. */
  public static final String ALREADY_INVITED = DomainMessages.ALREADY_INVITED;

  /** 401 interne : secret absent ou d'un autre appelant (U12). */
  public static final String INTERNAL_DENIED = "Accès interne refusé.";

  /** 404 interne : utilisateur pas encore visible. */
  public static final String UNKNOWN_USER = DomainMessages.UNKNOWN_USER;

  /** 409 interne : e-mail différent de celui du compte. */
  public static final String EMAIL_MISMATCH = DomainMessages.EMAIL_MISMATCH;

  /** 5xx. */
  public static final String INTERNAL_ERROR = "Erreur interne du serveur.";

  /** 400 : couleur de plus de 20 caractères (E22). */
  public static final String INVALID_COLOR = DomainMessages.INVALID_COLOR;

  /** 400 : échéance qui n'est pas une date (E8). */
  public static final String INVALID_DATE = DomainMessages.INVALID_DATE;

  /** 400 : priorité inconnue. */
  public static final String INVALID_PRIORITY = DomainMessages.INVALID_PRIORITY;

  /** 404 : ressource enfant dans la corbeille (directement, par sa liste ou son tableau). */
  public static final String ELEMENT_IN_TRASH = DomainMessages.ELEMENT_IN_TRASH;

  /** 404 : élément absent de la corbeille (apostrophe typographique U+2019). */
  public static final String ELEMENT_NOT_IN_TRASH = DomainMessages.ELEMENT_NOT_IN_TRASH;

  /** 400 : assignation d'un utilisateur inexistant ou non membre (E28). */
  public static final String ASSIGNEE_NOT_MEMBER = DomainMessages.ASSIGNEE_NOT_MEMBER;

  /** 400 : déplacement d'une carte archivée. */
  public static final String RESTORE_CARD_FIRST = DomainMessages.RESTORE_CARD_FIRST;

  /** 400 : déplacement vers une liste archivée. */
  public static final String MOVE_TO_ARCHIVED_LIST = DomainMessages.MOVE_TO_ARCHIVED_LIST;

  /** 400 : couverture par une pièce jointe qui n'est pas une image de la carte. */
  public static final String COVER_MUST_BE_IMAGE = DomainMessages.COVER_MUST_BE_IMAGE;

  private ErrorMessages() {}

  /**
   * 400 : champ qui doit être un tableau (E22).
   *
   * @param field nom du champ
   * @return message
   */
  public static String notArray(String field) {
    return DomainMessages.notArray(field);
  }

  /**
   * 400 : restauration d'une carte dont la liste est archivée.
   *
   * @param listTitle titre de la liste
   * @return message
   */
  public static String listArchived(String listTitle) {
    return DomainMessages.listArchived(listTitle);
  }

  /**
   * 400 : restauration d'une carte dont la liste est dans la corbeille.
   *
   * @param listTitle titre de la liste
   * @return message
   */
  public static String listInTrash(String listTitle) {
    return DomainMessages.listInTrash(listTitle);
  }

  /**
   * 400 : champ obligatoire vide après trim.
   *
   * @param field nom du champ
   * @return message
   */
  public static String required(String field) {
    return DomainMessages.required(field);
  }

  /**
   * 400 : champ texte non chaîne (E22).
   *
   * @param field nom du champ
   * @return message
   */
  public static String notString(String field) {
    return DomainMessages.notString(field);
  }

  /**
   * 400 : champ booléen non booléen (E23).
   *
   * @param field nom du champ
   * @return message
   */
  public static String notBoolean(String field) {
    return DomainMessages.notBoolean(field);
  }

  /**
   * 400 interne : champ du claim invalide.
   *
   * @param field nom du champ
   * @return message
   */
  public static String invalidField(String field) {
    return DomainMessages.invalidField(field);
  }

  /**
   * 202 : invitation enregistrée.
   *
   * @param email e-mail normalisé
   * @return message
   */
  public static String invited(String email) {
    return "Invitation enregistrée : " + email + " rejoindra le tableau à son inscription.";
  }
}
