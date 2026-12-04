import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import OAuth2CallbackPage from './OAuth2CallbackPage';

const loginWithTokenMock = vi.hoisted(() => vi.fn());
const useAuthMock = vi.hoisted(() => vi.fn());
vi.mock('../contexts/AuthContext', () => ({ useAuth: useAuthMock }));

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/oauth2/callback" element={<OAuth2CallbackPage />} />
        <Route path="/" element={<div>Dashboard Home</div>} />
        <Route path="/login" element={<div>Login Page</div>} />
      </Routes>
    </MemoryRouter>
  );
}

describe('OAuth2CallbackPage', () => {
  beforeEach(() => {
    loginWithTokenMock.mockReset();
    useAuthMock.mockReturnValue({ loginWithToken: loginWithTokenMock });
  });

  it('stores the token from the URL and navigates home', async () => {
    renderAt('/oauth2/callback?token=signed-jwt-token');

    expect(await screen.findByText('Dashboard Home')).toBeInTheDocument();
    expect(loginWithTokenMock).toHaveBeenCalledWith('signed-jwt-token');
  });

  it('redirects to the login page with an error when there is no token', async () => {
    renderAt('/oauth2/callback');

    expect(await screen.findByText('Login Page')).toBeInTheDocument();
    expect(loginWithTokenMock).not.toHaveBeenCalled();
  });

  it('redirects to the login page with an error when the token is rejected', async () => {
    loginWithTokenMock.mockImplementation(() => {
      throw new Error('Invalid token');
    });

    renderAt('/oauth2/callback?token=garbage');

    expect(await screen.findByText('Login Page')).toBeInTheDocument();
  });
});
