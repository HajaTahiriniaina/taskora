import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

import { LogoComponent } from '../../shared/logo.component';

/** Adresse inconnue de l'application (route `**`). */
@Component({
  imports: [RouterLink, LogoComponent],
  selector: 'tk-not-found',
  styles: `
    main {
      max-width: 520px;
      margin: 0 auto;
      padding: 72px 20px;
      text-align: center;
    }
    h1 {
      margin: 40px 0 12px;
      font-size: 30px;
      font-weight: 800;
    }
    p {
      margin: 0 0 24px;
      line-height: 1.65;
    }
    a {
      font-weight: 600;
      text-decoration: underline;
      text-underline-offset: 3px;
    }
  `,
  template: `
    <main>
      <tk-logo />
      <h1>Page introuvable</h1>
      <p>Cette adresse n’existe pas, ou n’existe plus.</p>
      <a routerLink="/">Retour à l’accueil</a>
    </main>
  `,
})
export class NotFoundComponent {}
