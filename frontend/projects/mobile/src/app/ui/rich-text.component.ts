import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  input,
} from '@angular/core';
import { Attachment } from '@taskora/core/models';
import { renderRich } from '@taskora/core/rich-text';

import { ExternalLinks, LinkAddresses } from '../core/external-links';
import { FilesService } from '../core/files.service';

/**
 * Texte riche en lecture. Assaini par core, puis : aucune image distante (copie du téléphone, ou lien),
 * et chaque lien s'ouvre hors de l'application.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(click)': 'follow($event)', class: 'rich' },
  selector: 'tk-rich-text',
  styles: ':host { display: block; }',
  template: '',
})
export class RichTextComponent {
  /** Pièces jointes de la carte : une image du texte y a souvent sa miniature. */
  readonly attachments = input<Attachment[]>([]);
  readonly content = input.required<null | string>();
  private readonly addresses = inject(LinkAddresses);
  private readonly files = inject(FilesService);
  private readonly links = inject(ExternalLinks);
  private readonly thumbnails = computed(
    () => new Map(this.attachments().map((a) => [a.url, a.thumbUrl])),
  );

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    effect(() => {
      // Un document à part ne charge rien. Ses nœuds sont déplacés tels quels, sans repasser par du texte.
      const body = new DOMParser().parseFromString(renderRich(this.content()), 'text/html').body;
      for (const link of body.querySelectorAll('a')) {
        const address = this.addresses.resolve(link.getAttribute('href'));
        if (address) {
          link.setAttribute('href', address);
        } else {
          link.removeAttribute('href');
        }
      }
      for (const image of body.querySelectorAll('img')) {
        this.localize(image);
      }
      host.replaceChildren(...body.childNodes);
    });
  }

  protected follow(event: Event): void {
    const link = (event.target as Element).closest('a');
    if (link) {
      event.preventDefault();
      void this.links.open(link.getAttribute('href') ?? '').catch(() => undefined);
    }
  }

  private localize(image: HTMLImageElement): void {
    const source = image.getAttribute('src') ?? '';
    const local = source.startsWith('/uploads/')
      ? (this.files.image(source) ?? this.files.image(this.thumbnails().get(source) ?? null))
      : null;
    if (local) {
      image.setAttribute('src', local);
      return;
    }
    const address = this.addresses.resolve(source);
    const replacement = document.createElement(address && !image.closest('a') ? 'a' : 'span');
    if (replacement instanceof HTMLAnchorElement) {
      replacement.setAttribute('href', address!);
    }
    replacement.textContent = `Image absente du téléphone${image.alt ? ` : ${image.alt}` : ''}`;
    image.replaceWith(replacement);
  }
}
