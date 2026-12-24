package com.taskora.board.domain.exception;

/**
 * Messages exacts du contrat T1 produits par le domaine et l'application (A4). L'adapter web les
 * expose tels quels ({@code ErrorMessages}).
 */
public final class DomainMessages {
  /** 409 : import Trello, même clé d'idempotence pour une autre commande. */
  public static final String IMPORT_KEY_REUSED =
      "Clé d'idempotence déjà utilisée pour une autre commande.";

  /** 400 : corps non JSON ou JSON non objet (U13). */
  public static final String INVALID_JSON = "JSON invalide.";

  /** 400 : rôle hors {@code admin}/{@code member}. */
  public static final String INVALID_ROLE = "Rôle invalide.";

  /** 400 : e-mail refusé par {@code FILTER_VALIDATE_EMAIL}. */
  public static final String INVALID_EMAIL = "Adresse e-mail invalide.";

  /** 404 : membre visé inexistant ou non membre (E28). */
  public static final String MEMBER_NOT_FOUND = "Membre introuvable.";

  /** 403 : action de gestion par un simple membre. */
  public static final String MANAGER_ONLY = "Action réservée aux administrateurs du tableau.";

  /** 403 : mise à la corbeille par un autre que le propriétaire. */
  public static final String OWNER_ONLY_DELETE = "Seul le propriétaire peut supprimer le tableau.";

  /** 403 : restauration par un autre que le propriétaire. */
  public static final String OWNER_ONLY_RESTORE =
      "Seul le propriétaire du tableau peut le restaurer ou le supprimer.";

  /** 403 : rôle du propriétaire visé. */
  public static final String OWNER_ROLE_LOCKED =
      "Le rôle du propriétaire ne peut pas être modifié.";

  /** 403 : retrait ou départ du propriétaire. */
  public static final String OWNER_CANNOT_LEAVE =
      "Le propriétaire ne peut pas quitter son tableau.";

  /** 409 : compte déjà membre. */
  public static final String ALREADY_MEMBER = "Cet utilisateur est déjà membre du tableau.";

  /** 409 : invitation déjà en attente. */
  public static final String ALREADY_INVITED =
      "Une invitation est déjà en attente pour cette adresse.";

  /** 404 interne : utilisateur pas encore visible. */
  public static final String UNKNOWN_USER = "Utilisateur introuvable.";

  /** 409 interne : e-mail différent de celui du compte. */
  public static final String EMAIL_MISMATCH = "L'e-mail ne correspond pas à l'utilisateur.";

  // ------------------------------------------------------------------ T2 (listes, cartes)

  /**
   * 400 : repli {@code Paramètre invalide.}, réservé au cas sans équivalent Symfony : chaîne de
   * requête que Tomcat ne sait pas décoder (pourcentage mal formé, UTF-8 invalide), que PHP lirait
   * sans erreur. Les autres paramètres mal formés portent le message exact de Symfony 8.1 ({@link
   * #queryNotInt}, {@link #queryNotBool}, {@link #queryArrayGiven}, {@link #queryNonScalar}, {@link
   * #QUERY_CF_NOT_ARRAY}).
   */
  public static final String INVALID_PARAMETER = "Paramètre invalide.";

  /** 400 : {@code cf} n'est pas un tableau ({@code ParameterBag::all}). */
  public static final String QUERY_CF_NOT_ARRAY =
      "Unexpected value for parameter \"cf\": expecting \"array\", got \"string\".";

  /**
   * 400 {@code InputBag::getInt} : valeur non convertible.
   *
   * @param name nom du paramètre
   * @return message de Symfony
   */
  public static String queryNotInt(String name) {
    return "Input value \"" + name + "\" cannot be converted to \"int\".";
  }

  /**
   * 400 {@code InputBag::getBoolean} : valeur non booléenne.
   *
   * @param name nom du paramètre
   * @return message de Symfony
   */
  public static String queryNotBool(String name) {
    return "Input value \"" + name + "\" cannot be converted to \"bool\".";
  }

  /**
   * 400 {@code getInt} ou {@code getBoolean} reçoivent un tableau.
   *
   * @param name nom du paramètre
   * @return message de Symfony
   */
  public static String queryArrayGiven(String name) {
    return "Input value \""
        + name
        + "\" contains an array, but \"FILTER_REQUIRE_ARRAY\" or \"FILTER_FORCE_ARRAY\" flags were"
        + " not set.";
  }

  /**
   * 400 {@code InputBag::get} reçoit un tableau.
   *
   * @param name nom du paramètre
   * @return message de Symfony
   */
  public static String queryNonScalar(String name) {
    return "Input value \"" + name + "\" contains a non-scalar value.";
  }

  /** 400 : commentaire vide après nettoyage ({@code RichText::clean} → {@code null}, T4). */
  public static final String COMMENT_EMPTY = "Le commentaire est vide.";

  /** 403 : suppression d'un commentaire par un membre ni auteur ni gestionnaire (E2, T4). */
  public static final String COMMENT_DELETE_FORBIDDEN =
      "Vous ne pouvez supprimer que vos propres commentaires.";

  /** 400 : couleur de plus de 20 caractères (E22). */
  public static final String INVALID_COLOR = "Couleur invalide.";

  /** 400 : échéance qui n'est pas une date (E8). */
  public static final String INVALID_DATE = "Date invalide.";

  /**
   * 400 : priorité hors {@code none}, {@code low}, {@code medium}, {@code high}, {@code urgent}.
   */
  public static final String INVALID_PRIORITY = "Priorité invalide.";

  /**
   * 404 : membre d'un tableau, ressource enfant dans la corbeille (directement ou par son parent).
   */
  public static final String ELEMENT_IN_TRASH = "Cet élément est dans la corbeille.";

  /**
   * 404 : élément absent de la corbeille, inexistant ou appelant non membre (apostrophe U+2019).
   */
  public static final String ELEMENT_NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";

  /**
   * 403 : suppression définitive d'une carte ou d'une liste par un simple membre (T5,
   * SC-TRASH-016).
   */
  public static final String ADMIN_ONLY_PURGE =
      "Seuls les administrateurs du tableau peuvent supprimer définitivement.";

  /** 400 : assignation d'un utilisateur inexistant ou non membre (E28). */
  public static final String ASSIGNEE_NOT_MEMBER = "Cet utilisateur n'est pas membre du tableau.";

  /** 400 : déplacement d'une carte archivée. */
  public static final String RESTORE_CARD_FIRST = "Restaurez la carte avant de la déplacer.";

  /** 400 : déplacement vers une liste archivée du même tableau. */
  public static final String MOVE_TO_ARCHIVED_LIST =
      "Impossible de déplacer une carte vers une liste archivée.";

  /** 400 : couverture par une pièce jointe étrangère à la carte ou qui n'est pas une image. */
  public static final String COVER_MUST_BE_IMAGE =
      "Seule une image jointe à cette carte peut servir de couverture.";

  private DomainMessages() {}

  /**
   * 400 : champ qui doit être un tableau (E22).
   *
   * @param field nom du champ
   * @return message
   */
  public static String notArray(String field) {
    return "Le champ \"" + field + "\" doit être un tableau.";
  }

  /**
   * 400 : restauration d'une carte dont la liste est archivée.
   *
   * @param listTitle titre de la liste
   * @return message
   */
  public static String listArchived(String listTitle) {
    return "La liste « " + listTitle + " » est archivée : restaurez-la d’abord.";
  }

  /**
   * 400 : restauration d'une carte dont la liste est dans la corbeille.
   *
   * @param listTitle titre de la liste
   * @return message
   */
  public static String listInTrash(String listTitle) {
    return "La liste « " + listTitle + " » est dans la corbeille : restaurez-la d’abord.";
  }

  /**
   * 400 : champ obligatoire vide après trim.
   *
   * @param field nom du champ
   * @return message
   */
  public static String required(String field) {
    return "Le champ \"" + field + "\" est obligatoire.";
  }

  /**
   * 400 : champ texte non chaîne (E22).
   *
   * @param field nom du champ
   * @return message
   */
  public static String notString(String field) {
    return "Le champ \"" + field + "\" doit être une chaîne de caractères.";
  }

  /**
   * 400 : champ booléen non booléen (E23).
   *
   * @param field nom du champ
   * @return message
   */
  public static String notBoolean(String field) {
    return "Le champ \"" + field + "\" doit être un booléen.";
  }

  /**
   * 400 interne : champ du claim invalide.
   *
   * @param field nom du champ
   * @return message
   */
  public static String invalidField(String field) {
    return "Le champ \"" + field + "\" est invalide.";
  }
}
