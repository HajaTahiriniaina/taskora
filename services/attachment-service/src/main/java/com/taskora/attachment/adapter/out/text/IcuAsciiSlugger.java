package com.taskora.attachment.adapter.out.text;

import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.text.Normalizer2;
import com.ibm.icu.text.Transliterator;
import com.taskora.attachment.domain.model.PhpString;
import com.taskora.attachment.domain.model.Slugger;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * {@code AsciiSlugger::slug} sans locale (Symfony String 8.1, A-ATT-4 point 3) : NFD, table {@code
 * latin-ascii} de Symfony, ICU4J {@code Any-Latin/BGN}, NFKD, retrait de {@code \\p{Mn}}, {@code ?}
 * pour le reste, puis {@code [^A-Za-z0-9]++} → {@code -} et rognage des {@code -}.
 *
 * <p>Comme {@code UnicodeString::ascii()}, chaque règle n'est appliquée que s'il reste un caractère
 * non ASCII ; les règles sont des transformations qui laissent l'ASCII inchangé.
 */
public final class IcuAsciiSlugger implements Slugger {
  private static final Pattern SEPARATORS = Pattern.compile("[^A-Za-z0-9]+");

  /** {@code Transliterator::create('any-latin/bgn')}, partagé et protégé par un verrou. */
  private static final Transliterator ANY_LATIN = Transliterator.getInstance("Any-Latin/BGN");

  private static final List<UnaryOperator<String>> RULES =
      List.of(
          s -> Normalizer2.getNFDInstance().normalize(s),
          LatinAsciiTable::apply,
          IcuAsciiSlugger::anyLatin,
          s -> Normalizer2.getNFKDInstance().normalize(s),
          IcuAsciiSlugger::withoutNonSpacingMarks,
          IcuAsciiSlugger::questionMarks);

  @Override
  public String slug(String input) {
    String s = input;
    for (UnaryOperator<String> rule : RULES) {
      if (isAscii(s)) {
        break;
      }
      s = rule.apply(s);
    }
    return PhpString.trim(SEPARATORS.matcher(s).replaceAll("-"), "-");
  }

  private static String anyLatin(String s) {
    synchronized (ANY_LATIN) {
      return ANY_LATIN.transliterate(s);
    }
  }

  /** {@code preg_replace('/\p{Mn}++/u', '', $s)}. */
  private static String withoutNonSpacingMarks(String s) {
    StringBuilder out = new StringBuilder(s.length());
    s.codePoints()
        .filter(c -> UCharacter.getType(c) != UCharacter.NON_SPACING_MARK)
        .forEach(out::appendCodePoint);
    return out.toString();
  }

  /**
   * Dernière étape d'{@code ascii()} : tout caractère encore non ASCII devient {@code ?} (puis
   * {@code -} par le séparateur).
   */
  private static String questionMarks(String s) {
    StringBuilder out = new StringBuilder(s.length());
    s.codePoints().forEach(c -> out.appendCodePoint(c < 0x80 ? c : '?'));
    return out.toString();
  }

  private static boolean isAscii(String s) {
    for (int i = 0; i < s.length(); i++) {
      if (s.charAt(i) >= 0x80) {
        return false;
      }
    }
    return true;
  }
}
