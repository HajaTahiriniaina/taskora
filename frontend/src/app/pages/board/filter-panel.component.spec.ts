import { ComponentFixture, TestBed } from '@angular/core/testing';

import { Board, CardFilters, EMPTY_FILTERS } from '../../core/models';
import { FilterPanelComponent } from './filter-panel.component';

// Panneau Filtre, mot-clé (docs/specs/cards.md, SC-CARD-023 ; pages.md, panneau Filtre) : la
// saisie est différée de 300 ms avant d'être émise. « Effacer » doit annuler une saisie encore
// en attente (docs/reviews/2026-12-03-board-t2-livraison-paul.md §9.5, point 2).

const DEBOUNCE_MS = 300;

function board(): Board {
  return {
    background: 'ocean',
    cardCount: 0,
    createdAt: '2026-12-01T10:00:00+01:00',
    customFields: [],
    description: null,
    favorite: false,
    id: 1,
    invitations: [],
    labels: [],
    listCount: 0,
    lists: [],
    members: [],
    role: 'owner',
    showCardNumbers: true,
    title: 'Tableau de test',
    trelloFiles: 0,
  };
}

interface Setup {
  component: FilterPanelComponent;
  emitted: CardFilters[];
  fixture: ComponentFixture<FilterPanelComponent>;
}

function setup(): Setup {
  TestBed.configureTestingModule({ imports: [FilterPanelComponent] });
  const fixture = TestBed.createComponent(FilterPanelComponent);
  fixture.componentRef.setInput('board', board());
  fixture.componentRef.setInput('filters', EMPTY_FILTERS);
  fixture.detectChanges();
  const component = fixture.componentInstance;
  const emitted: CardFilters[] = [];
  component.filtersChange.subscribe((f) => emitted.push(f));
  return { component, emitted, fixture };
}

describe('FilterPanelComponent — mot-clé différé et « Effacer »', () => {
  let s: Setup;

  beforeEach(() => {
    s = setup();
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('SC-CARD-023 — « Effacer » dans les 300 ms suivant une frappe : le mot-clé n’est pas réappliqué', () => {
    s.component.onKeyword('abc');
    vi.advanceTimersByTime(DEBOUNCE_MS - 100);
    s.component.clear();

    expect(s.emitted).toEqual([EMPTY_FILTERS]);

    vi.advanceTimersByTime(DEBOUNCE_MS * 2);

    expect(s.emitted).toEqual([EMPTY_FILTERS]);
    expect(s.emitted.at(-1)).toBe(EMPTY_FILTERS);
    expect(s.emitted.at(-1)?.q).toBe('');
    expect(s.component.current().q).toBe('');
    expect(s.component.keyword()).toBe('');
  });

  it('SC-CARD-023 — frappe : une seule émission, avec q, 300 ms plus tard', () => {
    s.component.onKeyword('abc');
    expect(s.component.keyword()).toBe('abc');

    vi.advanceTimersByTime(DEBOUNCE_MS - 1);
    expect(s.emitted).toEqual([]);

    vi.advanceTimersByTime(1);
    expect(s.emitted).toEqual([{ ...EMPTY_FILTERS, q: 'abc' }]);
    expect(s.component.current().q).toBe('abc');

    vi.advanceTimersByTime(DEBOUNCE_MS * 2);
    expect(s.emitted).toHaveLength(1);
  });

  it('SC-CARD-023 — deux frappes rapprochées : une seule émission, avec la dernière valeur', () => {
    s.component.onKeyword('ab');
    vi.advanceTimersByTime(DEBOUNCE_MS - 50);
    s.component.onKeyword('abc');

    vi.advanceTimersByTime(DEBOUNCE_MS - 1);
    expect(s.emitted).toEqual([]);

    vi.advanceTimersByTime(DEBOUNCE_MS * 2);
    expect(s.emitted).toEqual([{ ...EMPTY_FILTERS, q: 'abc' }]);
  });

  it('SC-CARD-023 — « Effacer » sans frappe : une émission des filtres vides, rien ensuite', () => {
    s.component.clear();
    expect(s.emitted).toEqual([EMPTY_FILTERS]);

    vi.advanceTimersByTime(DEBOUNCE_MS * 2);
    expect(s.emitted).toEqual([EMPTY_FILTERS]);
    expect(s.component.current()).toEqual(EMPTY_FILTERS);
    expect(s.component.keyword()).toBe('');
  });

  it('SC-CARD-023 — panneau fermé moins de 300 ms après une frappe : aucune émission', () => {
    s.component.onKeyword('abc');
    vi.advanceTimersByTime(DEBOUNCE_MS - 100);
    s.fixture.destroy();

    vi.advanceTimersByTime(DEBOUNCE_MS * 2);
    expect(s.emitted).toEqual([]);
  });

  it('SC-CARD-023 — frappe, « Effacer », nouvelle frappe : seul le nouveau mot-clé est émis', () => {
    s.component.onKeyword('abc');
    vi.advanceTimersByTime(DEBOUNCE_MS - 100);
    s.component.clear();
    s.component.onKeyword('xy');

    vi.advanceTimersByTime(DEBOUNCE_MS * 2);
    expect(s.emitted).toEqual([EMPTY_FILTERS, { ...EMPTY_FILTERS, q: 'xy' }]);
    expect(s.component.current().q).toBe('xy');
    expect(s.component.keyword()).toBe('xy');
  });
});
