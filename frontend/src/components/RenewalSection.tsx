import { useEffect, useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import {
  Autocomplete,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Paper,
  Stack,
  TextField,
  Typography,
} from '@mui/material';
import type { AssetRenewal, Certificate, RenewalStatus } from '../types';
import {
  completeRenewal,
  listCertificateRenewals,
  requestCertificateRenewal,
  searchCertificates,
  updateRenewalStatus,
} from '../api/endpoints';
import { errorMessage } from '../api/client';
import { renewalStatusLabel } from '../i18n';

const OPEN_STATUSES: RenewalStatus[] = ['REQUESTED', 'IN_PROGRESS'];

function CompleteRenewalDialog({
  open,
  onClose,
  onCompleted,
  renewalId,
  currentCertificateId,
}: {
  open: boolean;
  onClose: () => void;
  onCompleted: () => void;
  renewalId: number | null;
  currentCertificateId: number;
}) {
  const [options, setOptions] = useState<Certificate[]>([]);
  const [selected, setSelected] = useState<Certificate | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (open) {
      searchCertificates({ size: 500 }).then((page) =>
        setOptions(page.content.filter((c) => c.id !== currentCertificateId))
      );
      setSelected(null);
      setError(null);
    }
  }, [open, currentCertificateId]);

  async function handleComplete() {
    if (!renewalId || !selected) return;
    setSaving(true);
    setError(null);
    try {
      await completeRenewal(renewalId, selected.id);
      onCompleted();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Completar renovación</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Elegí el certificado nuevo que reemplaza a este. El certificado actual quedará marcado
          como "Reemplazado" y dejará de contar como próximo a vencer.
        </Typography>
        <Autocomplete
          options={options}
          value={selected}
          getOptionLabel={(o) => o.name}
          isOptionEqualToValue={(a, b) => a.id === b.id}
          onChange={(_, value) => setSelected(value)}
          renderInput={(params) => <TextField {...params} label="Certificado nuevo" autoFocus />}
        />
        {error && (
          <Typography variant="body2" color="error" sx={{ mt: 2 }}>
            {error}
          </Typography>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancelar</Button>
        <Button variant="contained" disabled={!selected || saving} onClick={handleComplete}>
          Completar
        </Button>
      </DialogActions>
    </Dialog>
  );
}

export default function RenewalSection({
  certificateId,
  canWrite,
  onChanged,
}: {
  certificateId: number;
  canWrite: boolean;
  // Notifies the parent page to refetch the certificate itself - completing a renewal
  // changes the certificate's own status to REPLACED, which this section doesn't own.
  onChanged?: () => void;
}) {
  const [renewals, setRenewals] = useState<AssetRenewal[]>([]);
  const [notes, setNotes] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [completeOpen, setCompleteOpen] = useState(false);

  function load() {
    listCertificateRenewals(certificateId).then(setRenewals);
  }

  useEffect(load, [certificateId]);

  const latest = renewals[0] ?? null;
  const hasOpenRenewal = latest ? OPEN_STATUSES.includes(latest.status) : false;

  async function handleRequest() {
    setBusy(true);
    setError(null);
    try {
      await requestCertificateRenewal(certificateId, notes || undefined);
      setNotes('');
      load();
      onChanged?.();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleTransition(renewalId: number, status: RenewalStatus) {
    setBusy(true);
    setError(null);
    try {
      await updateRenewalStatus(renewalId, status);
      load();
      onChanged?.();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  function actionsFor(renewal: AssetRenewal) {
    if (!canWrite) return null;
    const cancel = (
      <Button size="small" color="error" disabled={busy} onClick={() => handleTransition(renewal.id, 'CANCELLED')}>
        Cancelar
      </Button>
    );
    switch (renewal.status) {
      case 'REQUESTED':
        return (
          <Stack direction="row" spacing={1}>
            <Button size="small" variant="outlined" disabled={busy} onClick={() => handleTransition(renewal.id, 'IN_PROGRESS')}>
              Marcar en progreso
            </Button>
            {cancel}
          </Stack>
        );
      case 'IN_PROGRESS':
        return (
          <Stack direction="row" spacing={1}>
            <Button size="small" variant="contained" disabled={busy} onClick={() => setCompleteOpen(true)}>
              Completar
            </Button>
            {cancel}
          </Stack>
        );
      default:
        return null;
    }
  }

  return (
    <Paper variant="outlined" sx={{ p: 3, mb: 3 }}>
      <Typography variant="h6" gutterBottom>
        Renovación
      </Typography>

      {canWrite && !hasOpenRenewal && (
        <Stack direction="row" spacing={1} sx={{ mb: 2 }} alignItems="flex-start">
          <TextField
            size="small"
            label="Notas (ej. CHG-1234)"
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
            sx={{ flexGrow: 1 }}
          />
          <Button variant="contained" disabled={busy} onClick={handleRequest}>
            Solicitar renovación
          </Button>
        </Stack>
      )}

      {error && (
        <Typography variant="body2" color="error" sx={{ mb: 2 }}>
          {error}
        </Typography>
      )}

      {renewals.length === 0 && (
        <Typography variant="body2" color="text.secondary">
          Sin renovaciones registradas.
        </Typography>
      )}

      <Stack spacing={2}>
        {renewals.map((r) => (
          <Box
            key={r.id}
            sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', flexWrap: 'wrap', gap: 1 }}
          >
            <Box>
              <Stack direction="row" spacing={1} alignItems="center">
                <Chip size="small" label={renewalStatusLabel(r.status)} />
                <Typography variant="body2" color="text.secondary">
                  {r.requestedBy} · {new Date(r.requestedAt).toLocaleString()}
                </Typography>
              </Stack>
              {r.notes && (
                <Typography variant="body2" sx={{ mt: 0.5 }}>
                  {r.notes}
                </Typography>
              )}
              {r.status === 'COMPLETED' && r.newAssetId && (
                <Typography variant="body2" sx={{ mt: 0.5 }}>
                  Reemplazado por{' '}
                  <Chip
                    component={RouterLink}
                    to={`/certificates/${r.newAssetId}`}
                    clickable
                    size="small"
                    label={r.newAssetName}
                  />
                </Typography>
              )}
            </Box>
            {actionsFor(r)}
          </Box>
        ))}
      </Stack>

      <CompleteRenewalDialog
        open={completeOpen}
        onClose={() => setCompleteOpen(false)}
        onCompleted={() => {
          setCompleteOpen(false);
          load();
          onChanged?.();
        }}
        renewalId={latest?.id ?? null}
        currentCertificateId={certificateId}
      />
    </Paper>
  );
}
