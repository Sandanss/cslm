import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import PendingApprovalPage from './PendingApprovalPage';

const logoutMock = vi.hoisted(() => vi.fn());
const useAuthMock = vi.hoisted(() => vi.fn());
vi.mock('../contexts/AuthContext', () => ({ useAuth: useAuthMock }));

describe('PendingApprovalPage', () => {
  beforeEach(() => {
    logoutMock.mockReset();
    useAuthMock.mockReturnValue({ username: 'new.user@example.com', logout: logoutMock });
  });

  it('shows the signed-in username', () => {
    render(<PendingApprovalPage />);

    expect(screen.getByText(/new\.user@example\.com/)).toBeInTheDocument();
  });

  it('logs the user out when they click "Cerrar sesión"', async () => {
    const user = userEvent.setup();
    render(<PendingApprovalPage />);

    await user.click(screen.getByRole('button', { name: /cerrar sesión/i }));

    expect(logoutMock).toHaveBeenCalled();
  });
});
