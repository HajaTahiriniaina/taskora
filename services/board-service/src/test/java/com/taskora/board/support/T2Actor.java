package com.taskora.board.support;

/**
 * Appelants de la matrice d'accès de T2 (SC-LIST-008, SC-CARD-030, SC-ACTIVITY-007, SC-TRASH-009)
 * sur le tableau {@link T2Fixture#BOARD} : owner, admin, member (jeton Symfony), second member,
 * non-membre connu, anonyme (sans jeton).
 */
public enum T2Actor {
  OWNER(Fixture.ALICE, "owner"),
  ADMIN(Fixture.BRUNO, "admin"),
  MEMBER(Fixture.CARLA, "member"),
  MEMBER_2(Fixture.MARC, "member"),
  NON_MEMBER(Fixture.NADIA, null),
  ANONYMOUS(0, null);

  private final int userId;
  private final String role;

  T2Actor(int userId, String role) {
    this.userId = userId;
    this.role = role;
  }

  /** Id du compte, 0 pour l'anonyme. */
  public int userId() {
    return userId;
  }

  /** Rôle sur le tableau T2 d'Alice, {@code null} pour un non-membre ou l'anonyme. */
  public String role() {
    return role;
  }

  public boolean isMember() {
    return role != null;
  }

  public boolean isAnonymous() {
    return this == ANONYMOUS;
  }
}
