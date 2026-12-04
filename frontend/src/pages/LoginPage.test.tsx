import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import LoginPage from './LoginPage';

const loginMock = vi.hoisted(() => vi.fn());
const useAuthMock = vi.hoisted(() => vi.fn());
const getAuthConfigMock = vi.hoisted(() => vi.fn());
vi.mock('../contexts/AuthContext', () => ({ useAuth: useAuthMock }));
vi.mock('../api/endpoints', () => ({ getAuthConfig: getAuthConfigMock }));

function renderLoginPage() {
  return render(
    <MemoryRouter initialEntries={['/login']}>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/" element={<div>Dashboard Home</div>} />
      </Routes>
    </MemoryRouter>
  );
}

describe('LoginPage', () => {
  beforeEach(() => {
    loginMock.mockReset();
    useAuthMock.mockReset();
    getAuthConfigMock.mockReset();
    useAuthMock.mockReturnValue({ isAuthenticated: false, login: loginMock });
    getAuthConfigMock.mockResolvedValue({ googleSsoEnabled: false });
  });

  it('redirects to the dashboard when already authenticated', () => {
    useAuthMock.mockReturnValue({ isAuthenticated: true, login: loginMock });

    renderLoginPage();

    expect(screen.getByText('Dashboard Home')).toBeInTheDocument();
  });

  it('submits the typed credentials and navigates home on success', async () => {
    loginMock.mockResolvedValue(undefined);
    const user = userEvent.setup();
    renderLoginPage();

    await user.type(screen.getByLabelText('Usuario'), 'admin');
    await user.type(screen.getByLabelText('Contraseña'), 'Admin123!');
    await user.click(screen.getByRole('button', { name: /iniciar sesión/i }));

    expect(loginMock).toHaveBeenCalledWith('admin', 'Admin123!');
    await waitFor(() => expect(screen.getByText('Dashboard Home')).toBeInTheDocument());
  });

  it('shows the server error message and stays on the form when login fails', async () => {
    loginMock.mockRejectedValue({
      isAxiosError: true,
      message: 'Request failed with status code 401',
      response: { data: { error: 'Invalid username or password' } },
    });
    const user = userEvent.setup();
    renderLoginPage();

    await user.type(screen.getByLabelText('Usuario'), 'admin');
    await user.type(screen.getByLabelText('Contraseña'), 'wrong');
    await user.click(screen.getByRole('button', { name: /iniciar sesión/i }));

    expect(await screen.findByText('Invalid username or password')).toBeInTheDocument();
    expect(screen.getByLabelText('Usuario')).toBeInTheDocument();
  });

  it('disables the submit button while the login request is in flight', async () => {
    let resolveLogin = () => {};
    loginMock.mockImplementation(
      () =>
        new Promise<void>((resolve) => {
          resolveLogin = resolve;
        })
    );
    const user = userEvent.setup();
    renderLoginPage();

    await user.type(screen.getByLabelText('Usuario'), 'admin');
    await user.type(screen.getByLabelText('Contraseña'), 'Admin123!');
    await user.click(screen.getByRole('button', { name: /iniciar sesión/i }));

    expect(screen.getByRole('button', { name: /ingresando/i })).toBeDisabled();

    resolveLogin();
    await waitFor(() => expect(screen.getByText('Dashboard Home')).toBeInTheDocument());
  });

  it('does not show the Google sign-in option when SSO is disabled', async () => {
    renderLoginPage();

    await waitFor(() => expect(getAuthConfigMock).toHaveBeenCalled());
    expect(screen.queryByRole('link', { name: /iniciar sesión con google/i })).not.toBeInTheDocument();
  });

  it('shows the Google sign-in option when SSO is enabled', async () => {
    getAuthConfigMock.mockResolvedValue({ googleSsoEnabled: true });

    renderLoginPage();

    expect(await screen.findByRole('link', { name: /iniciar sesión con google/i })).toBeInTheDocument();
  });

  it('shows an error message when redirected back with ssoError', () => {
    render(
      <MemoryRouter initialEntries={['/login?ssoError=1']}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText(/no se pudo completar el inicio de sesión con google/i)).toBeInTheDocument();
  });
});
