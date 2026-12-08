/*
 * Table « latin-ascii » de Symfony String (constantes TRANSLIT_FROM et TRANSLIT_TO
 * d'AbstractUnicodeString, symfony/string v8.1.12, lues dans l'image api) : sous-ensemble de la
 * transformation CLDR Latin-ASCII absent de NFKD. Copiée à l'identique, sous la licence MIT de
 * Symfony reproduite ci-dessous (A-ATT-4 point 3).
 *
 * Copyright (c) 2019-present Fabien Potencier
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is furnished
 * to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package com.taskora.attachment.adapter.out.text;

import java.util.HashMap;
import java.util.Map;

/** Table {@code latin-ascii} de Symfony : un caractère latin → sa transcription ASCII. */
final class LatinAsciiTable {
  /** {@code TRANSLIT_FROM}, un caractère par entrée, dans l'ordre de Symfony. */
  private static final String FROM =
      "ÆÐØÞßæðøþĐđĦħıĸĿŀŁłŉŊŋŒœŦŧƀƁƂƃƇƈƉƊƋƌƐƑƒƓƕƖƗƘƙƚƝƞƢƣƤƥƫƬƭƮƲƳƴƵƶǄǅǆǤǥȡȤȥȴȵȶȷȸȹȺȻȼȽȾȿɀɃɄ"
          + "ɆɇɈɉɌɍɎɏɓɕɖɗɛɟɠɡɢɦɧɨɪɫɬɭɱɲɳɴɶɼɽɾʀʂʈʉʋʏʐʑʙʛʜʝʟʠʣʥʦʪʫᴀᴁᴃᴄᴅᴆᴇᴊᴋᴌᴍᴏᴘᴛᴜᴠᴡᴢᵫᵬᵭᵮᵯᵰᵱᵲᵳᵴᵵᵶᵺᵻᵽ"
          + "ᵾᶀᶁᶂᶃᶄᶅᶆᶇᶈᶉᶊᶌᶍᶎᶏᶑᶒᶓᶖᶙẚẜẝẞỺỻỼỽỾỿ©®₠₢₣₤₧₺₹ℌ℞㎧㎮㏆㏗㏞㏟¼½¾⅓⅔⅕⅖⅗⅘⅙⅚⅛⅜⅝⅞⅟〇‘’‚‛“”„‟′″〝〞«»‹›‐‑‒"
          + "–—―︱︲﹘‖⁄⁅⁆⁎、。〈〉《》〔〕〘〙〚〛︑︒︹︺︽︾︿﹀﹑﹝﹞｟｠｡､×÷−∕∖∣∥≪≫⦅⦆";

  /** {@code TRANSLIT_TO}, même ordre que {@link #FROM}. */
  private static final String[] TO = {
    "AE", "D", "O", "TH", "ss", "ae", "d", "o", "th", "D", "d", "H", "h", "i", "q", "L", "l", "L",
    "l", "'n", "N", "n", "OE", "oe", "T", "t", "b", "B", "B", "b", "C", "c", "D", "D", "D", "d",
    "E", "F", "f", "G", "hv", "I", "I", "K", "k", "l", "N", "n", "OI", "oi", "P", "p", "t", "T",
    "t", "T", "V", "Y", "y", "Z", "z", "DZ", "Dz", "dz", "G", "g", "d", "Z", "z", "l", "n", "t",
    "j", "db", "qp", "A", "C", "c", "L", "T", "s", "z", "B", "U", "E", "e", "J", "j", "R", "r", "Y",
    "y", "b", "c", "d", "d", "e", "j", "g", "g", "G", "h", "h", "i", "I", "l", "l", "l", "m", "n",
    "n", "N", "OE", "r", "r", "r", "R", "s", "t", "u", "v", "Y", "z", "z", "B", "G", "H", "j", "L",
    "q", "dz", "dz", "ts", "ls", "lz", "A", "AE", "B", "C", "D", "D", "E", "J", "K", "L", "M", "O",
    "P", "T", "U", "V", "W", "Z", "ue", "b", "d", "f", "m", "n", "p", "r", "r", "s", "t", "z", "th",
    "I", "p", "U", "b", "d", "f", "g", "k", "l", "m", "n", "p", "r", "s", "v", "x", "z", "a", "d",
    "e", "e", "i", "u", "a", "s", "s", "SS", "LL", "ll", "V", "v", "Y", "y", "(C)", "(R)", "CE",
    "Cr", "Fr.", "L.", "Pts", "TL", "Rs", "x", "Rx", "m/s", "rad/s", "C/kg", "pH", "V/m", "A/m",
    " 1/4", " 1/2", " 3/4", " 1/3", " 2/3", " 1/5", " 2/5", " 3/5", " 4/5", " 1/6", " 5/6", " 1/8",
    " 3/8", " 5/8", " 7/8", " 1/", "0", "'", "'", ",", "'", "\"", "\"", ",,", "\"", "'", "\"", "\"",
    "\"", "<<", ">>", "<", ">", "-", "-", "-", "-", "-", "-", "-", "-", "-", "||", "/", "[", "]",
    "*", ",", ".", "<", ">", "<<", ">>", "[", "]", "[", "]", "[", "]", ",", ".", "[", "]", "<<",
    ">>", "<", ">", ",", "[", "]", "((", "))", ".", ",", "*", "/", "-", "/", "\\", "|", "||", "<<",
    ">>", "((", "))"
  };

  private static final Map<Character, String> TABLE = table();

  private LatinAsciiTable() {}

  private static Map<Character, String> table() {
    Map<Character, String> out = new HashMap<>();
    for (int i = 0; i < TO.length; i++) {
      out.put(FROM.charAt(i), TO[i]);
    }
    return Map.copyOf(out);
  }

  /**
   * {@code str_replace(TRANSLIT_FROM, TRANSLIT_TO, $s)} : chaque caractère de la table est remplacé
   * par sa transcription (les sources sont des caractères uniques et les cibles de l'ASCII :
   * l'ordre des remplacements est sans effet).
   *
   * @param s texte
   * @return texte transcrit
   */
  static String apply(String s) {
    StringBuilder out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      String replacement = TABLE.get(c);
      out.append(replacement == null ? String.valueOf(c) : replacement);
    }
    return out.toString();
  }
}
