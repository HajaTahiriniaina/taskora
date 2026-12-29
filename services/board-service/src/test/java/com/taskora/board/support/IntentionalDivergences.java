package com.taskora.board.support;

import java.util.Map;

/**
 * Écarts assumés avec Symfony (tranches T3 et T4), chacun avec sa référence de décision. Repris des
 * miroirs contre Symfony, retirés avec lui : les oracles ordinaires les relisent.
 */
public final class IntentionalDivergences {

  public static final Map<String, String> T3_INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          // U13 : corps JSON valide qui n'est pas un objet → 400 JSON invalide.
          Map.entry("U13-T3-corps-non-objet", "U13"),
          // E12 : identifiant de chemin non numérique (fieldId compris) → 404 Ressource
          // introuvable.
          Map.entry("E12-T3-id-non-numerique", "E12"),
          // E22 : name (étiquette, champ) non chaîne
          Map.entry("E22-T3-name", "E22"),
          // E22 : content (checklist) non chaîne
          Map.entry("E22-T3-content", "E22"),
          // E22 : color d'étiquette non chaîne ou de plus de 20 points de code (Symfony : 500)
          Map.entry("E22-T3-label-color", "E22"),
          // E22 / H3 : options non tableau, élément non objet, id/label/color non chaîne
          Map.entry("E22-T3-options", "E22"),
          // E23 : showOnCard non booléen (null compris)
          Map.entry("E23-T3-showOnCard", "E23"),
          // E23 : done non booléen (Symfony décoche sur null)
          Map.entry("E23-T3-done", "E23"),
          // E25 : position max + 1 après une suppression (Symfony : nombre d'éléments)
          Map.entry("E25-T3-position-apres-suppression", "E25"),
          // E26 : valeur normalisée identique → ni écriture ni historique
          Map.entry("E26-T3-valeur-identique", "E26"),
          // E26 : effacement d'une valeur absente → aucune entrée
          Map.entry("E26-T3-effacement-sans-valeur", "E26"),
          // §1.4 point 7 : « 1e400 » → 400 Valeur numérique attendue. (Symfony : 500)
          Map.entry("PHP500-T3-nombre-infini", "SYMFONY-500-EN-400"),
          // §1.4 point 7 : date illisible → 400 Date invalide. (Symfony : 500)
          Map.entry("PHP500-T3-date-illisible", "SYMFONY-500-EN-400"),
          // H1 : types JSON de value (text, url : chaîne ; checkbox : booléen ; date : chaîne)
          Map.entry("H1-T3-value-types", "H1"),
          // H2 : dates hors AAAA-MM-JJ et RFC 3339 → 400 Date invalide.
          Map.entry("H2-T3-dates-hors-iso", "H2"));

  public static final Map<String, String> T4_INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          // E2 corrigé : suppression par un membre ni auteur ni gestionnaire → 403 (Symfony : 400)
          Map.entry("E2-T4-suppression-refusee", "E2"),
          // E12 : identifiant de chemin non numérique → 404 Ressource introuvable.
          Map.entry("E12-T4-id-non-numerique", "E12"),
          // U13 : corps JSON valide qui n'est pas un objet → 400 JSON invalide.
          Map.entry("U13-T4-corps-non-objet", "U13"),
          // E22 : content présent, non null et non chaîne → 400 (Symfony : transtypé)
          Map.entry("E22-T4-content", "E22"),
          // U10 : inspection impossible → 503 (Symfony : 500 sur une erreur S3,
          // S3FileStorage.php l. 49-59)
          Map.entry("U10-T4-stockage-indisponible", "U10"),
          // §1.4 point 6 : deux commentaires simultanés, même clé nouvelle → reprise, jamais 500
          Map.entry("COURSE-T4-storage-key", "SYMFONY-500-EN-NON-5XX"),
          // §1.4 point 6 : clé égale à une clé connue (ou du même commentaire) selon la collation
          // → ignorée (Symfony : 500 sur l'index unique) ; oracle fil-026, fil-027
          Map.entry("CASSE-DE-CLE-T4", "SYMFONY-500-EN-NON-5XX"),
          // H1-T4 : nom > 255 et type > 120 tronqués (constat de l'oracle : l'entité Attachment
          // de Symfony tronque aussi, fil-015 et fil-033, parité) ; taille > INT ignorée
          // (Symfony : 500 sur attachment.size), oracle fil-033
          Map.entry("H1-T4-nom-type-taille", "H1-T4"));

  private IntentionalDivergences() {}
}
