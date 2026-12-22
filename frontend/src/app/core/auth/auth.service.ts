import { Injectable, inject, signal } from '@angular/core';
import { OAuthService } from 'angular-oauth2-oidc';

import { environment } from '../../../environments/environment';

/**
 * Cognito authentication (docs/API.md §1.3). The production build enables it with the user pool
 * issuer + public app client id; the development/test build disables it so the app runs without a
 * Cognito user pool. The access token is attached to every `/api` request by `authInterceptor` and
 * to the SSE stream as the `access_token` query parameter (EventSource cannot send headers).
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly oauth = inject(OAuthService, { optional: true });

  readonly enabled = environment.auth.enabled;

  private readonly _ready = signal(!this.enabled);
  readonly ready = this._ready.asReadonly();

  /** Loads the OIDC discovery document and completes a pending authorization-code callback. */
  async init(): Promise<void> {
    if (!this.enabled || !this.oauth) {
      this._ready.set(true);
      return;
    }
    this.oauth.configure({
      issuer: environment.auth.issuer,
      clientId: environment.auth.clientId,
      redirectUri: environment.auth.redirectUri,
      postLogoutRedirectUri: environment.auth.logoutUri,
      responseType: 'code',
      scope: environment.auth.scope,
      showDebugInformation: false,
      useSilentRefresh: false,
      sessionChecksEnabled: false,
      clearHashAfterLogin: true,
    });
    await this.oauth.loadDiscoveryDocumentAndTryLogin();
    this._ready.set(true);
  }

  isAuthenticated(): boolean {
    return this.enabled ? !!this.oauth?.hasValidAccessToken() : true;
  }

  accessToken(): string | null {
    return this.enabled ? (this.oauth?.getAccessToken() ?? null) : null;
  }

  userName(): string {
    if (!this.enabled) return 'Local user';
    const claims = this.oauth?.getIdentityClaims() as Record<string, unknown> | null;
    return (claims?.['email'] as string) || (claims?.['name'] as string) || 'Signed in';
  }

  login(): void {
    if (this.enabled) this.oauth?.initCodeFlow();
  }

  logout(): void {
    if (this.enabled) this.oauth?.logOut();
  }
}
