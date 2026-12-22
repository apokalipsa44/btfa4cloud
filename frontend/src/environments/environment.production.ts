/**
 * Production configuration. Fill in the Cognito user pool values before building the image:
 * `issuer` is `https://cognito-idp.<region>.amazonaws.com/<userPoolId>` and `clientId` is the
 * public app client id (no client secret). The callback/logout URLs must be registered on the
 * app client exactly as they appear here.
 */
export const environment = {
  auth: {
    enabled: true,
    issuer: 'https://cognito-idp.<region>.amazonaws.com/<userPoolId>',
    clientId: '<appClientId>',
    redirectUri: window.location.origin + '/',
    logoutUri: window.location.origin + '/',
    scope: 'openid email profile offline_access',
  },
};
