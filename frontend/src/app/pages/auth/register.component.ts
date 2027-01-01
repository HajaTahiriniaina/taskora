import { Component, computed, ElementRef, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { IconComponent } from '@taskora/core/icon.component';
import { Subscription } from 'rxjs';

import { AuthService } from '../../core/auth.service';
import { fragmentToken, readInviteEmail } from '../../core/invite-token';
import { RegistrationConfigService } from '../../core/registration-config.service';
import { LegalLinksComponent } from '../../shared/legal-links.component';
import { LogoComponent } from '../../shared/logo.component';

@Component({
  selector: 'tk-register',
  imports: [FormsModule, RouterLink, IconComponent, LegalLinksComponent, LogoComponent],
  styleUrl: './auth.scss',
  template: `
    <div class="auth">
      <aside class="side">
        <tk-logo [light]="true" />
        <div>
          <h2>Organisez tout. Avec tout le monde.</h2>
          <p>
            Créez des tableaux, invitez votre équipe et adaptez chaque ticket avec des champs
            personnalisés. Gratuit, sans carte bancaire.
          </p>
        </div>
        <div class="quote">
          <p>
            ✓ Tableaux illimités<br />✓ Notifications d’équipe<br />✓ Champs personnalisés sur
            chaque carte
          </p>
        </div>
      </aside>
      <main class="main">
        @if (view() === 'form') {
          <form class="form-wrap" (ngSubmit)="submit()" #f="ngForm">
            <div class="mobile-logo"><tk-logo /></div>
            <h1>Créer un compte</h1>
            <p>Commencez à collaborer en quelques secondes.</p>
            @if (error()) {
              <div class="error" role="alert"><tk-icon name="x" [size]="16" />{{ error() }}</div>
            }
            <div class="field">
              <label for="name">Nom complet</label>
              <input
                id="name"
                class="input"
                name="name"
                [(ngModel)]="name"
                required
                autocomplete="name"
                placeholder="Camille Martin"
              />
            </div>
            <div class="field">
              <label for="email">Adresse e-mail</label>
              <input
                id="email"
                class="input"
                type="email"
                name="email"
                [ngModel]="email()"
                (ngModelChange)="email.set($event)"
                required
                [email]="invitedEmail() === null"
                [readOnly]="invitedEmail() !== null"
                [attr.aria-describedby]="invitedEmail() !== null ? 'email-hint' : null"
                autocomplete="email"
                placeholder="vous@entreprise.com"
              />
              @if (invitedEmail() !== null) {
                <small id="email-hint" class="hint">Adresse fixée par l’invitation.</small>
              }
            </div>
            <div class="field">
              <label for="password">Mot de passe</label>
              <div class="pw">
                <input
                  #passwordInput
                  id="password"
                  class="input"
                  [type]="show() ? 'text' : 'password'"
                  name="password"
                  [ngModel]="password()"
                  (ngModelChange)="password.set($event)"
                  required
                  minlength="8"
                  autocomplete="new-password"
                  placeholder="8 caractères minimum"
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
              <div class="strength">
                @for (i of [0, 1, 2, 3]; track i) {
                  <span [style.background]="i < strength() ? strengthColor() : null"></span>
                }
              </div>
            </div>
            <button class="btn btn-gradient btn-lg btn-block" [disabled]="loading() || f.invalid">
              @if (loading()) {
                <span
                  class="spinner"
                  style="width:18px;height:18px;border-width:2px;border-color:rgba(255,255,255,.3);border-top-color:#fff"
                ></span>
              } @else {
                Créer mon compte
              }
            </button>
            <p class="switch">Déjà inscrit ? <a routerLink="/login">Se connecter</a></p>
            <tk-legal-links />
          </form>
        } @else {
          <div class="form-wrap">
            <div class="mobile-logo"><tk-logo /></div>
            @switch (view()) {
              @case ('loading') {
                <div class="loading" role="status">
                  <span class="spinner" aria-hidden="true"></span> Chargement…
                </div>
              }
              @case ('closed') {
                <h1>Inscription sur invitation</h1>
                <p>
                  Demandez un lien d’inscription à la personne qui vous a invité, puis ouvrez le
                  lien complet.
                </p>
                <p class="switch">Déjà inscrit ? <a routerLink="/login">Se connecter</a></p>
              }
              @case ('connected') {
                <h1>Vous êtes déjà connecté</h1>
                <p>
                  Compte ouvert : <strong>{{ auth.user()?.email }}</strong>
                </p>
                @if (invitedEmail(); as invited) {
                  <p>
                    Invitation pour : <strong>{{ invited }}</strong>
                  </p>
                }
                <p>
                  Pour utiliser ce lien, déconnectez-vous puis rouvrez-le, ou ouvrez-le dans une
                  fenêtre privée.
                </p>
                <a routerLink="/boards" class="btn btn-gradient btn-lg btn-block"
                  >Aller à mes tableaux</a
                >
              }
            }
            <tk-legal-links />
          </div>
        }
      </main>
    </div>
  `,
})
export class RegisterComponent {
  auth = inject(AuthService);
  private connected = signal(false);
  /** Jeton d'invitation : gardé seulement ici, en mémoire. */
  private inviteToken = signal<null | string>(null);
  private registration = inject(RegistrationConfigService).state();
  private passwordInput = viewChild<ElementRef<HTMLInputElement>>('passwordInput');
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private sending?: Subscription;
  name = '';
  email = signal('');
  password = signal('');
  loading = signal(false);
  error = signal('');
  invitedEmail = signal<null | string>(null);
  show = signal(false);

  strength = computed(() => {
    const p = this.password();
    let s = 0;
    if (p.length >= 8) s++;
    if (/[A-Z]/.test(p) && /[a-z]/.test(p)) s++;
    if (/\d/.test(p)) s++;
    if (/[^A-Za-z0-9]/.test(p) || p.length >= 14) s++;
    return s;
  });
  strengthColor = computed(
    () => ['#ef4444', '#ef4444', '#f59e0b', '#22c55e', '#10b981'][this.strength()],
  );
  view = computed(() => {
    if (this.connected()) return 'connected';
    if (this.inviteToken()) return 'form';
    const mode = this.registration();
    if (mode === 'pending') return 'loading';
    return mode === 'invitation' ? 'closed' : 'form';
  });

  constructor() {
    // Lu en continu : un autre lien peut être collé sur la page déjà ouverte.
    this.route.fragment
      .pipe(takeUntilDestroyed())
      .subscribe((fragment) => this.readInvite(fragment));
  }

  submit() {
    this.loading.set(true);
    this.error.set('');
    this.sending = this.auth
      .register(this.name, this.email(), this.password(), this.inviteToken() ?? undefined)
      .subscribe({
        next: () => this.router.navigateByUrl('/boards'),
        error: (err) => {
          this.loading.set(false);
          this.error.set(err.error?.error ?? 'Inscription impossible pour le moment.');
          // Le bouton désactivé a fait perdre le focus.
          this.passwordInput()?.nativeElement.focus();
        },
      });
  }

  private readInvite(fragment: null | string) {
    const token = fragmentToken(fragment, 'invite');
    if (!token) return; // dont le fragment vide qui suit le retrait
    // L'envoi de l'ancien lien est abandonné : ni session, ni erreur, ni navigation.
    this.sending?.unsubscribe();
    this.loading.set(false);
    const email = readInviteEmail(token);
    this.connected.set(this.auth.isLoggedIn());
    this.inviteToken.set(token);
    this.invitedEmail.set(email);
    this.email.set(email ?? '');
    this.error.set('');
    // Par le routeur, pour que son état ne puisse pas remettre le jeton dans l'adresse.
    this.router.navigate([], { relativeTo: this.route, replaceUrl: true });
  }
}
