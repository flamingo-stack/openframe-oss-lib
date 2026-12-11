export type AuthStatus = 'loading' | 'authenticated' | 'unauthenticated';

export type SSOProvider = 'google' | 'slack' | 'microsoft';

export interface AuthUser {
  id: string;
  email: string;
  name: string;
  avatar_url?: string;
  provider: string;
}

export interface AuthContextType {
  user: AuthUser | null;
  status: AuthStatus;
  isLoading: boolean;
  signInWithSSO: (provider: SSOProvider) => Promise<void>;
  signOut: () => Promise<void>;
}

export interface JWTClaims {
  sub: string;
  email: string;
  aud: string;
  exp: number;
  iat: number;
  iss: string;
  /** Custom claims — narrow at the point of use. */
  [key: string]: unknown;
}
