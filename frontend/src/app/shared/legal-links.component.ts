import { Component, input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

/** Liens vers les pages légales (SC-PROD-601). `light` : sur fond sombre. */
@Component({
  imports: [RouterLink, RouterLinkActive],
  selector: 'tk-legal-links',
  styles: [
    `
      :host {
        display: block;
        margin-top: 16px;
        font-size: 13px;
      }
      nav {
        display: flex;
        flex-wrap: wrap;
        justify-content: center;
        gap: 4px 20px;
      }
      a {
        color: var(--text-2);
        text-decoration: underline;
        text-underline-offset: 3px;
        border-radius: 4px;
      }
      a:hover {
        color: var(--text);
      }
      a:focus-visible {
        outline: 2px solid currentColor;
        outline-offset: 2px;
      }
      .light a {
        color: rgba(226, 232, 240, 0.75);
      }
      .light a:hover {
        color: #fff;
      }
    `,
  ],
  template: `
    <nav aria-label="Informations légales" [class.light]="light()">
      <a routerLink="/mentions-legales" routerLinkActive ariaCurrentWhenActive="page"
        >Mentions légales</a
      >
      <a routerLink="/confidentialite" routerLinkActive ariaCurrentWhenActive="page"
        >Confidentialité</a
      >
    </nav>
  `,
})
export class LegalLinksComponent {
  light = input(false);
}
