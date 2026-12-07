import { useEffect, useState } from 'react';
import { getMyTeam } from '../api/endpoints';
import { useAuth } from '../contexts/AuthContext';
import type { Team } from '../types';

// Defaults OPERATOR/VIEWER lists and dashboards to "my team only" so they aren't drowned
// in thousands of certificates/secrets belonging to other teams, with a "ver todos" escape
// hatch. This is a noise-reduction default, not an access boundary - the backend's teamId
// filter is open to any authenticated role, same as its other filter parameters, so there's
// nothing stopping someone from asking for a different team's id directly; this hook is
// just what decides the page's own default. ADMIN and AUDITOR are never scoped (an auditor's
// whole point is seeing every team, not just their own), and a user with no team assigned
// has nothing to default to, so canToggle is false and teamId stays undefined (same as "ver
// todos") in both of those cases. Resets to "my team" on every mount, by design - it never
// persists across visits.
export interface TeamScope {
  // undefined means "no team filter" (show every team's assets).
  teamId: number | undefined;
  myTeam: Team | null;
  showAll: boolean;
  setShowAll: (showAll: boolean) => void;
  canToggle: boolean;
  // False only for the brief moment a non-admin's own team is still being fetched. Callers
  // must hold off fetching their own data until this is true - otherwise an initial
  // unscoped request and the later correctly-scoped one race, and whichever response lands
  // second (not necessarily the later request) silently wins.
  ready: boolean;
}

export function useTeamScope(): TeamScope {
  const { hasRole } = useAuth();
  const unscoped = hasRole('ADMIN', 'AUDITOR');
  const [myTeam, setMyTeam] = useState<Team | null>(null);
  const [showAll, setShowAll] = useState(false);
  const [ready, setReady] = useState(unscoped);

  useEffect(() => {
    if (unscoped) {
      setReady(true);
      return;
    }
    let cancelled = false;
    getMyTeam().then((team) => {
      if (cancelled) return;
      setMyTeam(team);
      setReady(true);
    });
    return () => {
      cancelled = true;
    };
  }, [unscoped]);

  const canToggle = !unscoped && myTeam != null;
  const teamId = canToggle && !showAll ? myTeam!.id : undefined;

  return { teamId, myTeam, showAll, setShowAll, canToggle, ready };
}

// Mirrors the backend's CertificateService/SecretService.assertCanModify(): ADMIN can edit
// anything; anyone else can only edit an asset that belongs to their own team, or one with
// no team assigned (nobody's, so no conflict). Used to hide/disable "Editar" for an asset a
// non-admin couldn't actually save a change to - the backend still enforces this for real,
// this is just to avoid an unhelpful dead click that ends in a 403.
export function canModifyAsset(isAdmin: boolean, myTeamId: number | null | undefined, assetTeamId: number | null): boolean {
  if (isAdmin) return true;
  if (assetTeamId == null) return true;
  return assetTeamId === myTeamId;
}
