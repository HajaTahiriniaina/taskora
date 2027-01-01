import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { ApiService } from '@taskora/core/api.service';
import { IconComponent } from '@taskora/core/icon.component';
import { Subscription } from 'rxjs';

import { fragmentToken } from '../../core/invite-token';
import { ToastService } from '../../core/toast.service';
import { LegalLinksComponent } from '../../shared/legal-links.component';
import { LogoComponent } from '../../shared/logo.component';

@Component({
  imports: [FormsModule, RouterLink, IconComponent, LegalLinksComponent, LogoComponent],
  selector: 'tk-reset-password',
  styleUrl: './auth.scss',
  template: `
    <div class="auth">
      <aside class="side">
        <tk-logo [light]="true" />
        <div>
          <h2>Retrouvez votre compte</h2>
          <p>Choisissez un nouveau mot de passe, puis connectez-vous.</p>
        </div>
        <div></div>
      </aside>
      <main class="main">
        @if (token()) {
          <form class="form-wrap" (ngSubmit)="submit()" #f="ngForm">
            <div class="mobile-logo"><tk-logo /></div>
            <h1>Nouveau mot de passe</h1>
            <p>Au moins 8 caractères.</p>
            @if (error()) {
              <div class="error" role="alert"><tk-icon name="x" [size]="16" />{{ error() }}</div>
            }
            <div class="field">
              <label for="new-password">Nouveau mot de passe</label>
              <div class="pw">
                <input
                  #passwordInput
                  id="new-password"
                  class="input"
                  [type]="show() ? 'text' : 'password'"
                  name="password"
                  [ngModel]="password()"
                  (ngModelChange)="password.set($event)"
                  required
                  minlength="8"
                  autocomplete="new-password"
                />
                <button
                  type="button"
                  class="icon-btn"
                  (click)="show.set(!show())"
                  [attr.aria-label]="show() ? 'Masquer' : 'Afficher'"
                >
                  <tk-icon name="eye" [size]="16" />
                </button>
              </div>
            </div>
            <button
              class="btn btn-primary btn-lg btn-block"
              [disabled]="loading() || f.invalid"
              aria-label="Changer le mot de passe"
              [attr.aria-busy]="loading()"
            >
              @if (loading()) {
                <span class="spinner" aria-hidden="true"></span>
              } @else {
                Changer le mot de passe
              }
            </button>
            <p class="switch"><a routerLink="/login">Retour à la connexion</a></p>
            <tk-legal-links />
          </form>
        } @else {
          <div class="form-wrap">
            <div class="mobile-logo"><tk-logo /></div>
            <h1>Nouveau mot de passe</h1>
            <p>Ce lien est incomplet. Demandez un nouveau lien à l’administrateur.</p>
            <p class="switch"><a routerLink="/login">Retour à la connexion</a></p>
            <tk-legal-links />
          </div>
        }
      </main>
    </div>
  `,
})
export class ResetPasswordComponent {
  error = signal('');
  loading = signal(false);
  password = signal('');
  show = signal(false);
  /** Jeton du lien : gardé seulement ici, en mémoire. */
  token = signal<null | string>(null);
  private api = inject(ApiService);
  private destroyRef = inject(DestroyRef);
  private passwordInput = viewChild<ElementRef<HTMLInputElement>>('passwordInput');
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private sending?: Subscription;
  private toast = inject(ToastService);

  constructor() {
    this.route.fragment.pipe(takeUntilDestroyed()).subscribe((fragment) => {
      const token = fragmentToken(fragment, 'token');
      if (!token) return; // dont le fragment vide qui suit le retrait
      // L'envoi de l'ancien lien est abandonné : ni erreur ni navigation.
      this.sending?.unsubscribe();
      this.loading.set(false);
      this.token.set(token);
      this.error.set('');
      this.router.navigate([], { relativeTo: this.route, replaceUrl: true });
    });
  }

  submit() {
    const token = this.token();
    if (!token) return;
    this.loading.set(true);
    this.error.set('');
    this.sending = this.api
      .resetPassword(token, this.password())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        error: (err) => {
          this.loading.set(false);
          this.error.set(
            err.error?.error ?? 'Impossible de changer le mot de passe pour le moment.',
          );
          this.passwordInput()?.nativeElement.focus();
        },
        next: () => {
          this.toast.success('Mot de passe changé.');
          this.router.navigateByUrl('/login');
        },
      });
  }
}
