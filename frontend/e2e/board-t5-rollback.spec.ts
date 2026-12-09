import { boardConfig, test } from './support/cards';
import {
  expectInTrash,
  expectPurged,
  purgeOnScreen,
  readT5State,
  reloginT5,
  requireT5Dataset,
  requireT5Passes,
  T5State,
  writeT5Dataset,
  writeT5State,
} from './support/t5-rollback';

// SC-BOARD-023, volet T5 — suppression définitive croisée entre les deux backends (ordre de travail
// T5 §7, frontend.md §12.1 et §12.5). Un seul test, dont le corps dépend de la configuration, joué
// dans l'ordre C1 → C5 → C4 → C3 → C2 → C0 sur la même pile :
//
// - C1 (T2 et T5 sur Symfony) : met « s » à la corbeille ;
// - C5 (T2 et T5 sur board-service) : relit « s », le purge à l'écran, puis met « b » à la corbeille ;
// - C4 (T2 sur board-service, T5 sur Symfony) : relit « s » purgé, relit « b », le purge à l'écran ;
// - C3 : relit « s » et « b » purgés ;
// - C2 (T2 sur board-service, T5 sur Symfony) : relit « s » et « b » purgés, met « c » à la corbeille ;
// - C0 (tout sur Symfony) : relit « s » et « b » purgés, relit « c », le purge à l'écran.
//
// C5 → C4 est le retour de T5 seule (LIFO). Le volet de l'ordre de travail « mis à la corbeille en
// C2, purgé en C5 » est remplacé par ce plan (décision de Paul, frontend.md §12.8 point 1) : en
// C1 → C5 → C4 → C3 → C2 → C0, C2 vient après C5.

// Le titre est lu à la collecte, sans échouer : les autres suites tournent sans cette variable.
const label = process.env['E2E_BOARD_CONFIG'] ?? 'configuration non définie';

test.describe('Suppression définitive croisée entre les deux backends', () => {
  test(
    `SC-BOARD-023 — volet T5 : éléments mis à la corbeille par un backend, relus puis purgés par l'autre, absents et introuvables à chaque passe suivante [${label}]`,
    { tag: '@board' },
    async ({ page, request }) => {
      const config = boardConfig();
      if (config === 'C1') {
        // Ouverture du cycle : l'état d'une exécution antérieure est effacé.
        writeT5State({ passes: ['C1'] });
        const s = await writeT5Dataset(request, config);
        writeT5State({ passes: ['C1'], s });
        return;
      }

      const state = readT5State();
      if (config === 'C5') {
        // board-service purge « s » (écrit par Symfony), puis met « b » à la corbeille.
        requireT5Passes(state, ['C1'], config);
        const s = requireT5Dataset(state, 's', config);
        // « b » sera réécrit : celui d'une exécution antérieure ne doit jamais être relu.
        const next: T5State = { passes: [...state.passes, 'C5'], s };
        writeT5State(next);
        const alice = await reloginT5(request, s, config);
        await expectInTrash(request, alice, s, config);
        await purgeOnScreen(page, alice, s);
        await expectPurged(request, alice, s, config);
        next.b = await writeT5Dataset(request, config);
        writeT5State(next);
        return;
      }

      if (config === 'C4') {
        // Retour de T5 seule : Symfony relit « s » purgé, purge « b » (écrit par board-service).
        requireT5Passes(state, ['C1', 'C5'], config);
        const s = requireT5Dataset(state, 's', config);
        const b = requireT5Dataset(state, 'b', config);
        writeT5State({ ...state, passes: [...state.passes, 'C4'] });
        const old = await reloginT5(request, s, config);
        await expectPurged(request, old, s, config);
        const bea = await reloginT5(request, b, config);
        await expectInTrash(request, bea, b, config);
        await purgeOnScreen(page, bea, b);
        await expectPurged(request, bea, b, config);
        return;
      }

      if (config === 'C3' || config === 'C2') {
        requireT5Passes(
          state,
          config === 'C3' ? ['C1', 'C5', 'C4'] : ['C1', 'C5', 'C4', 'C3'],
          config,
        );
        const s = requireT5Dataset(state, 's', config);
        const b = requireT5Dataset(state, 'b', config);
        const next: T5State = { ...state, passes: [...state.passes, config] };
        delete next.c;
        writeT5State(next);
        await expectPurged(request, await reloginT5(request, s, config), s, config);
        await expectPurged(request, await reloginT5(request, b, config), b, config);
        if (config === 'C2') {
          // T2 sur board-service, T5 sur Symfony : « c » est mis à la corbeille, purgé en C0.
          next.c = await writeT5Dataset(request, config);
          writeT5State(next);
        }
        return;
      }

      // C0 : tout sur Symfony ; « s » et « b » relus purgés, « c » relu puis purgé à l'écran.
      requireT5Passes(state, ['C1', 'C5', 'C4', 'C3', 'C2'], config);
      const s = requireT5Dataset(state, 's', config);
      const b = requireT5Dataset(state, 'b', config);
      const c = requireT5Dataset(state, 'c', config);
      writeT5State({ ...state, passes: [...state.passes, 'C0'] });
      await expectPurged(request, await reloginT5(request, s, config), s, config);
      await expectPurged(request, await reloginT5(request, b, config), b, config);
      const carol = await reloginT5(request, c, config);
      await expectInTrash(request, carol, c, config);
      await purgeOnScreen(page, carol, c);
      await expectPurged(request, carol, c, config);
    },
  );
});
