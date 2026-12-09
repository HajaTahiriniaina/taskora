package com.taskora.board.compat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Miroir de la tranche T5 (squelette, commit {@code test(board): tranche T5 (squelettes)}) :
 * constantes lues par les gardes de contrat ({@code MirrorScopeTest}, {@code T4MirrorScopeTest},
 * {@code T5MirrorScopeTest}). Les scénarios joués sur les deux amonts arrivent dans le commit
 * {@code test(board): tranche T5}.
 *
 * <p>Joué avec {@code -Dcompat.t5.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t5.enabled", matches = "true")
public class T5MirrorCompatibilityTest {

  /** Opérations T5 couvertes par le miroir (vérifié par MirrorScopeTest contre le contrat). */
  public static final Set<String> T5_MIRRORED_OPERATIONS =
      Set.of("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard");

  /**
   * Divergences voulues de T5 (ordre de travail T5 §1.6), une entrée par cas : clé → référence.
   * Celles de T1 à T4 restent dans leurs constantes, inchangées. Aucune autre exclusion sans
   * décision consignée dans decisions.md.
   */
  public static final Map<String, String> T5_INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          // E12 : identifiant de chemin non numérique → 404 Ressource introuvable.
          Map.entry("E12-T5-id-non-numerique", "E12"),
          // D-T5-2 = a : erreur du stockage rejouée par l'outbox (Symfony : erreur ignorée, objets
          // orphelins) ; effet visible seulement sur le stockage
          Map.entry("D-T5-2-erreurs-stockage-rejouees", "D-T5-2"),
          // B-ADR-17 point 4 : messages de 5 000 clés au plus ; invisible par l'API
          Map.entry("B-ADR-17-decoupage-5000-cles", "B-ADR-17"));
}
