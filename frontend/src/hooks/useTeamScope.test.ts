import { renderHook, waitFor, act } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useTeamScope } from './useTeamScope';

const getMyTeamMock = vi.hoisted(() => vi.fn());
vi.mock('../api/endpoints', () => ({ getMyTeam: getMyTeamMock }));

const useAuthMock = vi.hoisted(() => vi.fn());
vi.mock('../contexts/AuthContext', () => ({ useAuth: useAuthMock }));

const MY_TEAM = { id: 7, name: 'Core Banking', description: null, active: true, createdAt: '', updatedAt: '' };

describe('useTeamScope', () => {
  beforeEach(() => {
    getMyTeamMock.mockReset();
  });

  it('never scopes an ADMIN, and never calls getMyTeam for one - ready immediately', async () => {
    useAuthMock.mockReturnValue({ hasRole: (...roles: string[]) => roles.includes('ADMIN') });

    const { result } = renderHook(() => useTeamScope());

    expect(result.current.teamId).toBeUndefined();
    expect(result.current.canToggle).toBe(false);
    expect(result.current.ready).toBe(true);
    expect(getMyTeamMock).not.toHaveBeenCalled();
  });

  it('is not ready until the non-admin\'s own team resolves, then defaults to that team', async () => {
    useAuthMock.mockReturnValue({ hasRole: () => false });
    getMyTeamMock.mockResolvedValue(MY_TEAM);

    const { result } = renderHook(() => useTeamScope());

    // Not ready yet - callers must not fetch their own data with this transient state,
    // since it would race the request made once the real team resolves below.
    expect(result.current.ready).toBe(false);
    expect(result.current.teamId).toBeUndefined();

    await waitFor(() => expect(result.current.ready).toBe(true));
    expect(result.current.myTeam).toEqual(MY_TEAM);
    expect(result.current.teamId).toBe(7);
    expect(result.current.canToggle).toBe(true);
    expect(result.current.showAll).toBe(false);

    act(() => result.current.setShowAll(true));
    expect(result.current.teamId).toBeUndefined();
  });

  it('never scopes a non-admin with no team assigned, and hides the toggle', async () => {
    useAuthMock.mockReturnValue({ hasRole: () => false });
    getMyTeamMock.mockResolvedValue(null);

    const { result } = renderHook(() => useTeamScope());

    await waitFor(() => expect(result.current.ready).toBe(true));
    expect(result.current.teamId).toBeUndefined();
    expect(result.current.canToggle).toBe(false);
  });
});
