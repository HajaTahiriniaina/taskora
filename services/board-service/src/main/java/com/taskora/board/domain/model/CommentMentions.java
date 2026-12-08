package com.taskora.board.domain.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mentions d'un commentaire (B-ADR-16 point 2) : puces ({@code data-type="mention"} et {@code
 * data-id} dans une même balise du contenu stocké, expression de {@code CardController::comment})
 * et texte {@code @Nom} ({@code mb_stripos} sur le texte brut). Seuls les membres du tableau
 * comptent.
 */
public final class CommentMentions {
  /**
   * {@code /data-type="mention"[^>]*data-id="(\d+)"|data-id="(\d+)"[^>]*data-type="mention"/} de
   * PHP (sans {@code /u} : {@code \d} ASCII).
   */
  private static final Pattern CHIP =
      Pattern.compile(
          "data-type=\"mention\"[^>]*data-id=\"([0-9]+)\""
              + "|data-id=\"([0-9]+)\"[^>]*data-type=\"mention\"");

  private CommentMentions() {}

  /**
   * Membre du tableau.
   *
   * @param id utilisateur
   * @param name nom ({@code user.name}, peut être vide)
   */
  public record Member(UserId id, String name) {}

  /**
   * Identifiants des puces, dans l'ordre de PHP (captures du premier groupe, puis du second),
   * doublons compris, {@code "0"} retiré ({@code array_filter}), {@code intval} (saturé à {@code
   * Long.MAX_VALUE}).
   *
   * @param storedContent contenu stocké
   * @return identifiants
   */
  public static List<Long> chipIds(String storedContent) {
    List<String> first = new ArrayList<>();
    List<String> second = new ArrayList<>();
    Matcher m = CHIP.matcher(storedContent);
    while (m.find()) {
      String a = m.group(1);
      String b = m.group(2);
      first.add(a == null ? "" : a);
      second.add(b == null ? "" : b);
    }
    List<Long> out = new ArrayList<>();
    for (List<String> group : List.of(first, second)) {
      for (String digits : group) {
        if (!digits.isEmpty() && !"0".equals(digits)) {
          out.add(intval(digits));
        }
      }
    }
    return out;
  }

  /** {@code intval} d'une suite de chiffres décimaux : saturé à {@code PHP_INT_MAX}. */
  private static long intval(String digits) {
    long value = 0;
    for (int i = 0; i < digits.length(); i++) {
      int d = digits.charAt(i) - '0';
      if (value > (Long.MAX_VALUE - d) / 10) {
        return Long.MAX_VALUE;
      }
      value = value * 10 + d;
    }
    return value;
  }

  /**
   * Membres dont {@code '@' + nom} apparaît dans le texte brut, sans casse ({@link PhpCaseFold}),
   * dans l'ordre de la liste reçue.
   *
   * @param plainText texte brut
   * @param members membres du tableau
   * @return membres trouvés
   */
  public static List<UserId> textMatched(String plainText, List<Member> members) {
    String folded = PhpCaseFold.fold(plainText);
    List<UserId> out = new ArrayList<>();
    for (Member member : members) {
      String needle = PhpCaseFold.fold("@" + member.name());
      if (folded.contains(needle)) {
        out.add(member.id());
      }
    }
    return out;
  }

  /**
   * Membres mentionnés par puce ou par texte, sans doublon, par id croissant.
   *
   * @param storedContent contenu stocké
   * @param plainText texte brut
   * @param members membres du tableau
   * @return membres mentionnés
   */
  public static List<UserId> mentioned(
      String storedContent, String plainText, List<Member> members) {
    Set<Long> chips = new HashSet<>(chipIds(storedContent));
    Set<UserId> byText = new HashSet<>(textMatched(plainText, members));
    TreeSet<Integer> ids = new TreeSet<>();
    for (Member member : members) {
      if (chips.contains((long) member.id().value()) || byText.contains(member.id())) {
        ids.add(member.id().value());
      }
    }
    return ids.stream().map(UserId::new).toList();
  }
}
