import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Board, CardFilters, EMPTY_FILTERS } from '@taskora/core/models';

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

/** Simule la page : reprend chaque émission et peut remettre les filtres à zéro de l'extérieur. */
@Component({
  imports: [FilterPanelComponent],
  template: `<tk-filter-panel
    [board]="board"
    [filters]="filters()"
    (filtersChange)="onChange($event)"
  />`,
})
class PageHostComponent {
  board = board();
  emitted: CardFilters[] = [];
  filters = signal<CardFilters>(EMPTY_FILTERS);

  /** Comme « Effacer » du bandeau de la page. */
  clearFromPage() {
    this.filters.set(EMPTY_FILTERS);
  }

  onChange(filters: CardFilters) {
    this.emitted.push(filters);
    this.filters.set(filters);
  }
}

describe('FilterPanelComponent — filtres remis à zéro par la page', () => {
  let fixture: ComponentFixture<PageHostComponent>;
  let host: PageHostComponent;

  const field = () =>
    (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>('#board-search')!;
  const type = (value: string) => {
    field().value = value;
    field().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  };
  const clearFromPage = () => {
    host.clearFromPage();
    fixture.detectChanges();
  };
  const toggleMine = () => {
    const label = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('label')).find(
      (l) => l.textContent?.includes('Cartes qui me sont attribuées'),
    )!;
    label.querySelector<HTMLInputElement>('input[type="checkbox"]')!.click();
    fixture.detectChanges();
  };
  const applyAbc = () => {
    type('abc');
    vi.advanceTimersByTime(DEBOUNCE_MS);
    fixture.detectChanges();
    expect(host.filters()).toEqual({ ...EMPTY_FILTERS, q: 'abc' });
    host.emitted.length = 0;
  };

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [PageHostComponent] });
    fixture = TestBed.createComponent(PageHostComponent);
    host = fixture.componentInstance;
    fixture.detectChanges();
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('SC-CARD-023 — frappe en attente puis remise à zéro par la page avant 300 ms : rien n’est réappliqué, champ vide', () => {
    applyAbc();
    type('abcd');
    vi.advanceTimersByTime(DEBOUNCE_MS - 200);

    clearFromPage();
    vi.advanceTimersByTime(DEBOUNCE_MS * 3);
    fixture.detectChanges();

    expect(host.filters()).toEqual(EMPTY_FILTERS);
    expect(
      host.emitted.every((f) => f.q === ''),
      JSON.stringify(host.emitted),
    ).toBe(true);
    expect(field().value).toBe('');
  });

  it('SC-CARD-023 — mot-clé appliqué puis remise à zéro par la page : champ vide, « Mes cartes » émis avec q vide', () => {
    applyAbc();

    clearFromPage();
    expect(field().value).toBe('');

    toggleMine();
    expect(host.emitted.at(-1)).toEqual({ ...EMPTY_FILTERS, mine: true });
    vi.advanceTimersByTime(DEBOUNCE_MS * 3);
    expect(
      host.emitted.every((f) => f.q === ''),
      JSON.stringify(host.emitted),
    ).toBe(true);
  });

  it('SC-CARD-023 — après la remise à zéro par la page, nouvelle frappe « xyz » : seul « xyz » est émis, 300 ms plus tard', () => {
    applyAbc();
    type('abcd');
    vi.advanceTimersByTime(DEBOUNCE_MS - 200);
    clearFromPage();

    type('xyz');
    vi.advanceTimersByTime(DEBOUNCE_MS - 1);
    expect(host.emitted).toEqual([]);

    vi.advanceTimersByTime(1);
    expect(host.emitted).toEqual([{ ...EMPTY_FILTERS, q: 'xyz' }]);
    vi.advanceTimersByTime(DEBOUNCE_MS * 3);
    fixture.detectChanges();
    expect(host.emitted).toEqual([{ ...EMPTY_FILTERS, q: 'xyz' }]);
    expect(field().value).toBe('xyz');
  });

  it('SC-CARD-023 — frappe « abc » puis « Mes cartes » 100 ms plus tard : l’écho de la page n’abandonne pas la frappe, « abc » émis à 300 ms', () => {
    type('abc');
    vi.advanceTimersByTime(DEBOUNCE_MS - 200);

    toggleMine();
    expect(host.emitted).toEqual([{ ...EMPTY_FILTERS, mine: true }]);
    expect(field().value, 'frappe conservée après l’écho').toBe('abc');

    vi.advanceTimersByTime(200);
    fixture.detectChanges();

    expect(host.emitted.at(-1)).toEqual({ ...EMPTY_FILTERS, mine: true, q: 'abc' });
    expect(host.filters()).toEqual({ ...EMPTY_FILTERS, mine: true, q: 'abc' });
    expect(field().value).toBe('abc');

    vi.advanceTimersByTime(DEBOUNCE_MS * 3);
    fixture.detectChanges();
    expect(host.emitted).toEqual([
      { ...EMPTY_FILTERS, mine: true },
      { ...EMPTY_FILTERS, mine: true, q: 'abc' },
    ]);
    expect(field().value).toBe('abc');
  });
});
