import { CanActivateFn } from '@angular/router';
import { inject } from '@angular/core';

import { AuthService } from './auth.service';

/** Sends unauthenticated visitors through the Cognito managed login (docs/API.md §1.3). */
export const authGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  if (auth.isAuthenticated()) return true;
  auth.login();
  return false;
};
