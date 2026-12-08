import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import type { InternalAxiosRequestConfig } from 'axios';
import { apiClient, errorMessage } from './client';

describe('errorMessage', () => {
  it('prefers the server "error" field when present', () => {
    const err = {
      isAxiosError: true,
      message: 'Request failed with status code 400',
      response: { data: { error: 'This asset is already linked to the application' } },
    };
    expect(errorMessage(err)).toBe('This asset is already linked to the application');
  });

  it('falls back to the server "message" field when "error" is absent', () => {
    const err = {
      isAxiosError: true,
      message: 'Request failed with status code 500',
      response: { data: { message: 'Unexpected failure' } },
    };
    expect(errorMessage(err)).toBe('Unexpected failure');
  });

  it('falls back to the Axios message when the response has no body', () => {
    const err = {
      isAxiosError: true,
      message: 'Network Error',
      response: undefined,
    };
    expect(errorMessage(err)).toBe('Network Error');
  });

  it('stringifies a non-Axios error', () => {
    expect(errorMessage(new Error('boom'))).toBe('Error: boom');
  });

  it('stringifies a thrown primitive', () => {
    expect(errorMessage('plain string failure')).toBe('plain string failure');
  });
});

describe('apiClient request interceptor', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('attaches a bearer token from localStorage when present', async () => {
    localStorage.setItem('cslm_token', 'abc123');
    let seenConfig: InternalAxiosRequestConfig | undefined;
    apiClient.defaults.adapter = async (config) => {
      seenConfig = config;
      return { data: {}, status: 200, statusText: 'OK', headers: {}, config };
    };

    await apiClient.get('/certificates');

    expect(seenConfig?.headers.Authorization).toBe('Bearer abc123');
  });

  it('does not attach an Authorization header when there is no stored token', async () => {
    let seenConfig: InternalAxiosRequestConfig | undefined;
    apiClient.defaults.adapter = async (config) => {
      seenConfig = config;
      return { data: {}, status: 200, statusText: 'OK', headers: {}, config };
    };

    await apiClient.get('/certificates');

    expect(seenConfig?.headers.Authorization).toBeUndefined();
  });
});

describe('apiClient response interceptor', () => {
  const originalLocation = window.location;

  beforeEach(() => {
    localStorage.setItem('cslm_token', 'abc123');
    localStorage.setItem('cslm_user', JSON.stringify({ username: 'admin', roles: ['ADMIN'] }));
  });

  afterEach(() => {
    Object.defineProperty(window, 'location', { value: originalLocation, writable: true, configurable: true });
  });

  function mockUnauthorizedResponse() {
    apiClient.defaults.adapter = async (config) => {
      const error = Object.assign(new Error('Unauthorized'), {
        isAxiosError: true,
        config,
        response: { status: 401, data: {}, headers: {}, config, statusText: 'Unauthorized' },
      });
      throw error;
    };
  }

  it('clears stored auth and redirects to /login on a 401 outside the login page', async () => {
    Object.defineProperty(window, 'location', {
      value: { ...originalLocation, pathname: '/dashboard', href: '' },
      writable: true,
      configurable: true,
    });
    mockUnauthorizedResponse();

    await expect(apiClient.get('/certificates')).rejects.toBeTruthy();

    expect(localStorage.getItem('cslm_token')).toBeNull();
    expect(localStorage.getItem('cslm_user')).toBeNull();
    expect(window.location.href).toBe('/login');
  });

  it('clears stored auth but does not redirect again when already on /login', async () => {
    Object.defineProperty(window, 'location', {
      value: { ...originalLocation, pathname: '/login', href: '' },
      writable: true,
      configurable: true,
    });
    mockUnauthorizedResponse();

    await expect(apiClient.get('/certificates')).rejects.toBeTruthy();

    expect(localStorage.getItem('cslm_token')).toBeNull();
    expect(window.location.href).toBe('');
  });

  it('keeps the session on a 403 (role not allowed), which is not an expired login', async () => {
    Object.defineProperty(window, 'location', {
      value: { ...originalLocation, pathname: '/dashboard', href: '' },
      writable: true,
      configurable: true,
    });
    apiClient.defaults.adapter = async (config) => {
      const error = Object.assign(new Error('Forbidden'), {
        isAxiosError: true,
        config,
        response: { status: 403, data: {}, headers: {}, config, statusText: 'Forbidden' },
      });
      throw error;
    };

    await expect(apiClient.get('/admin/users')).rejects.toBeTruthy();

    expect(localStorage.getItem('cslm_token')).toBe('abc123');
    expect(window.location.href).toBe('');
  });

  it('leaves stored auth untouched on a non-401 error', async () => {
    apiClient.defaults.adapter = async (config) => {
      const error = Object.assign(new Error('Server error'), {
        isAxiosError: true,
        config,
        response: { status: 500, data: {}, headers: {}, config, statusText: 'Internal Server Error' },
      });
      throw error;
    };

    await expect(apiClient.get('/certificates')).rejects.toBeTruthy();

    expect(localStorage.getItem('cslm_token')).toBe('abc123');
    expect(localStorage.getItem('cslm_user')).not.toBeNull();
  });
});
