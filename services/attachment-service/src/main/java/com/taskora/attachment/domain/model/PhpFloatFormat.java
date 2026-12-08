/*
 * Copie de services/board-service/src/main/java/com/taskora/board/domain/model/PhpFloatFormat.java
 * (board-service, commit b62a1b0ceafacf87e6e1a3993cde07491204c545), A-ATT-5 : copie plutôt que
 * module partagé tant que board-service est gelé (PR #30). Seule la ligne package diffère ;
 * toute correction est à reporter dans les deux copies (job attachment-quality).
 */

package com.taskora.attachment.domain.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Écriture d'un flottant comme PHP 8.4 ({@code php_gcvt} / {@code zend_gcvt}), B-ADR-15 :
 *
 * <ul>
 *   <li>{@link #json(double)} : {@code json_encode} avec {@code serialize_precision = -1} et {@code
 *       JSON_PRESERVE_ZERO_FRACTION} (type {@code json} de Doctrine) : chiffres les plus courts qui
 *       relisent le même {@code double}, exponentielle si l'exposant décimal {@code k} (valeur =
 *       0,d₁d₂… × 10^k) vérifie {@code k < -3} ou {@code k > 17}, {@code .0} ajouté si le texte n'a
 *       pas de point ;
 *   <li>{@link #display(double)} : {@code (string) $float} avec {@code precision = 14} : 14
 *       chiffres significatifs au plus (arrondi au plus proche), exponentielle si {@code k < -3} ou
 *       {@code k > 14}, {@code E} majuscule.
 * </ul>
 *
 * <p>Les chiffres les plus courts viennent de {@link Double#toString(double)} (JDK ≥ 19 : décimale
 * la plus courte, comme le mode 0 de {@code zend_dtoa}), relue en {@link BigDecimal} ; quand Java
 * écrit deux chiffres alors qu'un seul suffit (sa règle pour {@code 4.9E-324}), le chiffre unique
 * le plus proche est retenu s'il relit le même {@code double}. Aucune {@code String.format}.
 */
public final class PhpFloatFormat {
  private static final int MANTISSA_BITS = 52;
  private static final int EXPONENT_BIAS = 1023;
  private static final long EXPONENT_MASK = 0x7FF;

  /** Exposant au-delà duquel {@code json_encode} passe en exponentielle (mode 0 : 17). */
  private static final int JSON_DIGITS = 17;

  /** {@code precision} de PHP pour {@code (string) $float}. */
  private static final int DISPLAY_DIGITS = 14;

  private PhpFloatFormat() {}

  /**
   * Texte JSON d'un flottant (Doctrine : {@code JSON_PRESERVE_ZERO_FRACTION}).
   *
   * @param value flottant fini
   * @return texte ({@code 1000.0}, {@code 1.0e+20}, {@code 0.30000000000000004})
   * @throws IllegalArgumentException infini ou NaN ({@code json_encode} échoue)
   */
  public static String json(double value) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Flottant non encodable en JSON (infini ou NaN)");
    }
    String text = format(value, shortest(Math.abs(value)), JSON_DIGITS, 'e');
    return text.indexOf('.') < 0 ? text + ".0" : text;
  }

  /**
   * Texte d'affichage d'un flottant ({@code (string) $float}, {@code precision = 14}).
   *
   * @param value flottant fini
   * @return texte ({@code 1000}, {@code 1.0E+20}, {@code 0.3}, {@code -0})
   * @throws IllegalArgumentException infini ou NaN
   */
  public static String display(double value) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Flottant non affichable (infini ou NaN)");
    }
    BigDecimal digits =
        value == 0.0
            ? BigDecimal.ZERO
            : exact(Math.abs(value)).round(new MathContext(DISPLAY_DIGITS, RoundingMode.HALF_EVEN));
    return format(value, digits, DISPLAY_DIGITS, 'E');
  }

  /** Décimale la plus courte qui relit {@code abs} (positif ou nul). */
  private static BigDecimal shortest(double abs) {
    if (abs == 0.0) {
      return BigDecimal.ZERO;
    }
    BigDecimal java = new BigDecimal(Double.toString(abs)).stripTrailingZeros();
    if (java.precision() == 2) {
      BigDecimal one = exact(abs).round(new MathContext(1, RoundingMode.HALF_EVEN));
      if (Double.parseDouble(one.toString()) == abs) {
        return one;
      }
    }
    return java;
  }

  /**
   * Mise en forme de {@code zend_gcvt} : chiffres {@code d₁d₂…dₙ}, exposant {@code decpt}.
   *
   * @param value valeur (pour le signe, {@code -0.0} compris)
   * @param magnitude valeur absolue déjà arrondie
   * @param ndigit seuil de l'exponentielle (17 en JSON, 14 à l'affichage)
   * @param expChar {@code e} ou {@code E}
   */
  private static String format(double value, BigDecimal magnitude, int ndigit, char expChar) {
    StringBuilder out = new StringBuilder();
    if (value < 0.0 || (value == 0.0 && 1.0 / value < 0.0)) {
      out.append('-');
    }
    String digits;
    int decpt;
    if (magnitude.signum() == 0) {
      digits = "0";
      decpt = 1;
    } else {
      BigDecimal stripped = magnitude.stripTrailingZeros();
      digits = stripped.unscaledValue().toString();
      decpt = digits.length() - stripped.scale();
    }
    int n = digits.length();
    if (decpt < 0 ? decpt < -3 : decpt > ndigit) {
      int exponent = decpt - 1;
      out.append(digits.charAt(0)).append('.');
      out.append(n == 1 ? "0" : digits.substring(1));
      out.append(expChar).append(exponent < 0 ? '-' : '+').append(Math.abs(exponent));
    } else if (decpt < 0) {
      out.append("0.");
      out.append("0".repeat(-decpt));
      out.append(digits);
    } else {
      if (decpt == 0) {
        out.append('0');
      } else if (n >= decpt) {
        out.append(digits, 0, decpt);
      } else {
        out.append(digits).append("0".repeat(decpt - n));
      }
      if (n > decpt) {
        out.append('.').append(digits, decpt, n);
      }
    }
    return out.toString();
  }

  /**
   * Valeur binaire exacte d'un flottant fini positif (mantisse × 2^exposant), sans passer par la
   * décimale la plus courte : l'arrondi porte sur la valeur exacte, comme {@code zend_dtoa}.
   */
  private static BigDecimal exact(double abs) {
    long bits = Double.doubleToRawLongBits(abs);
    int biased = (int) ((bits >> MANTISSA_BITS) & EXPONENT_MASK);
    long mantissa = bits & ((1L << MANTISSA_BITS) - 1);
    int exponent;
    if (biased == 0) {
      exponent = 1 - EXPONENT_BIAS - MANTISSA_BITS;
    } else {
      mantissa |= 1L << MANTISSA_BITS;
      exponent = biased - EXPONENT_BIAS - MANTISSA_BITS;
    }
    BigDecimal m = BigDecimal.valueOf(mantissa);
    return exponent >= 0
        ? m.multiply(BigDecimal.TWO.pow(exponent))
        : m.divide(BigDecimal.TWO.pow(-exponent));
  }
}
