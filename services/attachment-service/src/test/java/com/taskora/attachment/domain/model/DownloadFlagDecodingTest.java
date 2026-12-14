package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-ATTACH-006 (download) — bornes de {@link DownloadFlag#parse(String)} : décodage {@code %xx}
 * ({@code urldecode} de PHP), espaces retirés par le filtre booléen, formes de la clé.
 */
class DownloadFlagDecodingTest {

  @ParameterizedTest(name = "[{index}] ?{0} → {1}")
  @CsvSource({
    // %xx en majuscules et minuscules, dans la clé et la valeur
    "download=%79es, TRUE",
    "download=%4Fn, TRUE",
    "download=%4fN, TRUE",
    "%64ownload=1, TRUE",
    "d%6Fwnload=1, TRUE",
    // %xx mal formé ou tronqué : conservé tel quel, donc valeur refusée
    "download=%, INVALID",
    "download=1%, INVALID",
    "download=%3, INVALID",
    "download=%zz1, INVALID",
    "download=%3z, INVALID",
    "download=%/1, INVALID",
    "download=%:1, INVALID",
    "download=%G1, INVALID",
    "download=%`1, INVALID",
    "download=%g1, INVALID",
    "download=%3/, INVALID",
    "download=%3:, INVALID",
    "download=%3G, INVALID",
    "download=%3`, INVALID",
    "download=%3g, INVALID",
    // Espaces de bord du filtre : espace, tabulation, CR, LF, VT ; pas le saut de page
    "download=%091%0D%0A, TRUE",
    "download=%0Byes%0B, TRUE",
    "download=%20%09, FALSE",
    "download=%0C1, INVALID",
    // Espaces de tête de la clé ignorés par parse_str
    "+download=1, TRUE",
    "%20%20download=1, TRUE",
    "+++=1, FALSE",
    // Tableau seulement si le crochet fermant existe
    "download[], INVALID",
    "download%5B%5D=1, INVALID",
    "download[=1, FALSE",
    "download[x=1, FALSE",
    "download]=1, FALSE",
    "downloads=1, FALSE",
    "downloa=1, FALSE",
    // Couples vides et « = » appartenant au couple suivant
    "download&x=1, FALSE",
    "download=1&, TRUE",
    "&&download=1&&, TRUE",
    "download=1=1, INVALID"
  })
  @DisplayName("SC-ATTACH-006 — download : décodage et formes limites de la chaîne de requête")
  void edges(String rawQuery, DownloadFlag expected) {
    assertThat(DownloadFlag.parse(rawQuery)).isEqualTo(expected);
  }
}
