import axios from 'axios';

export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '/api';

export const apiClient = axios.create({
  baseURL: API_BASE_URL,
});

apiClient.interceptors.request.use((config) => {
  const token = localStorage.getItem('cslm_token');
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

apiClient.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response?.status === 401) {
      localStorage.removeItem('cslm_token');
      localStorage.removeItem('cslm_user');
      if (!window.location.pathname.startsWith('/login')) {
        window.location.href = '/login';
      }
    }
    return Promise.reject(error);
  }
);

export function errorMessage(err: unknown): string {
  if (axios.isAxiosError(err)) {
    const data = err.response?.data as { error?: string; message?: string } | undefined;
    return data?.error || data?.message || err.message;
  }
  return String(err);
}

export interface JwtPayload {
  sub: string;
  roles: string[];
}

/**
 * Reads the username/roles straight out of the JWT the backend issues - used for the
 * Google SSO callback, which only gets a bare token in the redirect URL (no JSON body
 * the way the regular username/password login response has). This does NOT verify the
 * signature: that's irrelevant here, since the token only ever came from our own backend
 * over HTTPS and every actual API call still re-validates it server-side regardless of
 * what the frontend decodes for display purposes.
 */
export function decodeJwtPayload(token: string): JwtPayload | null {
  try {
    const [, payload] = token.split('.');
    const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/'));
    const parsed = JSON.parse(json);
    return { sub: parsed.sub, roles: parsed.roles ?? [] };
  } catch {
    return null;
  }
}
