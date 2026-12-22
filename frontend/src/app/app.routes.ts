import { Routes } from '@angular/router';

import { authGuard } from './core/auth/auth.guard';
import { AppShell } from './features/app-shell/app-shell';
import { Login } from './features/login/login';

export const routes: Routes = [
  { path: 'login', component: Login },
  { path: '', component: AppShell, canActivate: [authGuard] },
];
