import { Activity } from '../../core/models';
import { describeActivity } from './activity-text';

// Textes d'activité (docs/specs/activity.md, SC-ACTIVITY-006) : un cas par type du tableau § 1.

const ACTOR = { avatarColor: '#0079bf', email: 'alice@exemple.test', id: 1, name: 'Alice' };

function sentence(type: string, data: Record<string, unknown> = {}) {
  const activity: Activity = {
    actor: ACTOR,
    createdAt: '2026-12-01T10:00:00+01:00',
    data,
    id: 1,
    type,
  };
  const segments = describeActivity(activity);
  return {
    bold: segments.filter((s) => s.b).map((s) => s.t),
    text: segments.map((s) => s.t).join(''),
  };
}

const CASES: [string, Record<string, unknown>, string, string[]][] = [
  ['created', { list: 'À faire' }, 'a ajouté cette carte à À faire', ['À faire']],
  ['renamed', { from: 'A', to: 'B' }, 'a renommé cette carte en « B »', ['« B »']],
  ['description', {}, 'a modifié la description', []],
  [
    'moved',
    { from: 'A', to: 'B' },
    'a déplacé cette carte de « A » vers « B »',
    ['« A »', '« B »'],
  ],
  ['completed', {}, 'a marqué cette carte comme terminée', []],
  ['reopened', {}, 'a marqué cette carte comme non terminée', []],
  ['due_removed', {}, 'a retiré la date limite', []],
  ['priority', { to: 'high' }, 'a défini la priorité sur Haute', ['Haute']],
  ['cover_set', { color: '#16a34a' }, 'a changé la couverture', []],
  ['cover_removed', {}, 'a retiré la couverture', []],
  ['member_added', { name: 'Bob' }, 'a ajouté Bob à cette carte', ['Bob']],
  ['member_added', { name: 'Alice' }, 'a rejoint cette carte', []],
  ['member_removed', { name: 'Bob' }, 'a retiré Bob de cette carte', ['Bob']],
  ['member_removed', { name: 'Alice' }, 'a quitté cette carte', []],
  ['checklist_added', { item: 'Devis' }, 'a ajouté Devis à la checklist', ['Devis']],
  ['checklist_done', { item: 'Devis' }, 'a terminé Devis', ['Devis']],
  ['checklist_undone', { item: 'Devis' }, 'a marqué Devis comme non terminé', ['Devis']],
  ['checklist_removed', { item: 'Devis' }, 'a supprimé Devis de la checklist', ['Devis']],
  ['field_set', { field: 'Budget', value: '12' }, 'a défini Budget sur 12', ['Budget', '12']],
  ['field_cleared', { field: 'Budget', value: null }, 'a vidé le champ Budget', ['Budget']],
  ['attachment', { name: 'plan.pdf' }, 'a joint plan.pdf à cette carte', ['plan.pdf']],
  ['attachment_removed', { name: 'plan.pdf' }, 'a retiré la pièce jointe plan.pdf', ['plan.pdf']],
  ['archived', {}, 'a archivé cette carte', []],
  ['unarchived', { list: 'À faire' }, 'a restauré cette carte dans À faire', ['À faire']],
  ['restored', { list: 'À faire' }, 'a restauré cette carte depuis la corbeille', []],
];

describe('describeActivity — texte français par type', () => {
  it.each(CASES)('SC-ACTIVITY-006 — %s %j', (type, data, text, bold) => {
    expect(sentence(type, data)).toEqual({ bold, text });
  });

  it('SC-ACTIVITY-006 — moved : un nom de liste contenant du HTML ressort tel quel, en texte', () => {
    const from = '<img src=x onerror=alert(1)>';
    const to = '<b>Fait</b> &amp; « archivé »';

    expect(sentence('moved', { from, to })).toEqual({
      bold: [`« ${from} »`, `« ${to} »`],
      text: `a déplacé cette carte de « ${from} » vers « ${to} »`,
    });
  });

  it('SC-ACTIVITY-006 — due_set : date et heure en français, en gras', () => {
    // Heure locale (sans décalage) : le texte attendu ne dépend pas du fuseau de la machine.
    const { bold, text } = sentence('due_set', { due: '2026-12-01T14:30:00' });

    expect(text).toBe('a fixé la date limite au 1 déc. 2026, 14:30');
    expect(bold).toEqual(['1 déc. 2026, 14:30']);
  });

  it.each([
    ['label_added', 'a ajouté l’étiquette Urgent'],
    ['label_removed', 'a retiré l’étiquette Urgent'],
  ])('SC-ACTIVITY-006 — %s : nom de l’étiquette dans sa couleur', (type, text) => {
    const data = { color: '#dc2626', name: 'Urgent' };

    expect(sentence(type, data).text).toBe(text);
    expect(
      describeActivity({
        actor: ACTOR,
        createdAt: '2026-12-01T10:00:00+01:00',
        data,
        id: 1,
        type,
      }).at(-1),
    ).toEqual({ color: '#dc2626', t: 'Urgent' });
  });
});
