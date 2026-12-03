import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider, useAuth } from './AuthContext';

const loginMock = vi.hoisted(() => vi.fn());
vi.mock('../api/endpoints', () => ({ login: loginMock }));

describe('AuthContext', () => {
  beforeEach(() => {
    localStorage.clear();
    loginMock.mockReset();
  });

  afterEach(() => {
    localStorage.clear();
  });

  it('starts unauthenticated when nothing is stored', () => {
    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    expect(result.current.isAuthenticated).toBe(false);
    expect(result.current.username).toBeNull();
    expect(result.current.roles).toEqual([]);
  });

  it('restores the session from localStorage on mount', () => {
    localStorage.setItem('cslm_user', JSON.stringify({ username: 'jsmith', roles: ['OPERATOR'] }));

    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    expect(result.current.isAuthenticated).toBe(true);
    expect(result.current.username).toBe('jsmith');
    expect(result.current.roles).toEqual(['OPERATOR']);
  });

  it('ignores corrupted localStorage content instead of throwing', () => {
    localStorage.setItem('cslm_user', '{not-valid-json');

    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    expect(result.current.isAuthenticated).toBe(false);
  });

  it('login() stores the token/user and updates the context', async () => {
    loginMock.mockResolvedValue({
      token: 'signed-jwt-token',
      username: 'admin',
      roles: ['ADMIN'],
      expiresAt: '2027-01-01T00:00:00',
    });

    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    await act(async () => {
      await result.current.login('admin', 'Admin123!');
    });

    expect(loginMock).toHaveBeenCalledWith('admin', 'Admin123!');
    await waitFor(() => expect(result.current.isAuthenticated).toBe(true));
    expect(result.current.username).toBe('admin');
    expect(result.current.roles).toEqual(['ADMIN']);
    expect(localStorage.getItem('cslm_token')).toBe('signed-jwt-token');
    expect(JSON.parse(localStorage.getItem('cslm_user')!)).toEqual({ username: 'admin', roles: ['ADMIN'] });
  });

  it('login() propagates the error and leaves state unauthenticated on failure', async () => {
    loginMock.mockRejectedValue(new Error('Invalid username or password'));

    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    await expect(
      act(async () => {
        await result.current.login('admin', 'wrong-password');
      })
    ).rejects.toThrow('Invalid username or password');

    expect(result.current.isAuthenticated).toBe(false);
    expect(localStorage.getItem('cslm_token')).toBeNull();
  });

  it('logout() clears storage and context state', async () => {
    localStorage.setItem('cslm_token', 'signed-jwt-token');
    localStorage.setItem('cslm_user', JSON.stringify({ username: 'admin', roles: ['ADMIN'] }));

    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });
    expect(result.current.isAuthenticated).toBe(true);

    act(() => {
      result.current.logout();
    });

    expect(result.current.isAuthenticated).toBe(false);
    expect(result.current.username).toBeNull();
    expect(localStorage.getItem('cslm_token')).toBeNull();
    expect(localStorage.getItem('cslm_user')).toBeNull();
  });

  it('hasRole() matches if the user holds any of the requested roles', () => {
    localStorage.setItem('cslm_user', JSON.stringify({ username: 'jsmith', roles: ['OPERATOR'] }));
    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    expect(result.current.hasRole('ADMIN', 'OPERATOR')).toBe(true);
    expect(result.current.hasRole('ADMIN')).toBe(false);
  });

  it('hasRole() is always false for an unauthenticated user', () => {
    const { result } = renderHook(() => useAuth(), { wrapper: AuthProvider });

    expect(result.current.hasRole('VIEWER')).toBe(false);
  });

  it('useAuth() throws when used outside an AuthProvider', () => {
    expect(() => renderHook(() => useAuth())).toThrow('useAuth must be used within AuthProvider');
  });
});
