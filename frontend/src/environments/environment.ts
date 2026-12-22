/**
 * Development/test configuration. Auth is disabled so the app runs without a Cognito user pool;
 * the production build replaces this file with `environment.production.ts`.
 */
export const environment = {
  auth: {
    enabled: false,
    issuer: '',
    clientId: '',
    redirectUri: window.location.origin + '/',
    logoutUri: window.location.origin + '/',
    scope: 'openid email profile offline_access',
  },
};
