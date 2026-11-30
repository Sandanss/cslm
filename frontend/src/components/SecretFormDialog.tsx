import { useEffect, useState } from 'react';
import {
  Alert,
  Autocomplete,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Grid,
  MenuItem,
  TextField,
} from '@mui/material';
import type { Application, Environment, Secret } from '../types';
import { createSecret, searchApplications, updateSecret } from '../api/endpoints';
import { errorMessage } from '../api/client';

interface Props {
  open: boolean;
  onClose: () => void;
  onSaved: () => void;
  secret: Secret | null;
  environments: Environment[];
}

export default function SecretFormDialog({ open, onClose, onSaved, secret, environments }: Props) {
  const [form, setForm] = useState<Record<string, any>>({});
  const [applications, setApplications] = useState<Application[]>([]);
  const [selectedApps, setSelectedApps] = useState<Application[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (open) {
      searchApplications({ size: 200 }).then((page) => setApplications(page.content));
      setForm(secret ? { ...secret } : { environmentId: environments[0]?.id ?? '' });
      setSelectedApps(secret?.applications.map((a) => ({ id: a.id, name: a.name, code: a.code } as Application)) ?? []);
      setError(null);
    }
  }, [open, secret, environments]);

  function set(field: string, value: unknown) {
    setForm((f) => ({ ...f, [field]: value }));
  }

  async function handleSave() {
    setSaving(true);
    setError(null);
    const payload = {
      name: form.name,
      appServiceName: form.appServiceName || null,
      clientId: form.clientId || null,
      secret: form.secret || null,
      environmentId: form.environmentId,
      expirationDate: form.expirationDate || null,
      changeReference: form.changeReference || null,
      notes: form.notes || null,
      applicationIds: selectedApps.map((a) => a.id),
    };
    try {
      if (secret) {
        await updateSecret(secret.id, payload);
      } else {
        await createSecret(payload);
      }
      onSaved();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog open={open} onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{secret ? 'Editar secreto' : 'Nuevo secreto'}</DialogTitle>
      <DialogContent dividers>
        {error && (
          <Alert severity="error" sx={{ mb: 2 }}>
            {error}
          </Alert>
        )}
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid item xs={12} sm={6}>
            <TextField label="Name secret" fullWidth required value={form.name || ''} onChange={(e) => set('name', e.target.value)} />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="App services name" fullWidth value={form.appServiceName || ''} onChange={(e) => set('appServiceName', e.target.value)} />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="Client ID" fullWidth value={form.clientId || ''} onChange={(e) => set('clientId', e.target.value)} />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="Secret" fullWidth value={form.secret || ''} onChange={(e) => set('secret', e.target.value)} placeholder="ruta/id en el vault (nunca el valor real)" />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField select label="Ambiente" fullWidth required value={form.environmentId || ''} onChange={(e) => set('environmentId', e.target.value)}>
              {environments.map((e) => (
                <MenuItem key={e.id} value={e.id}>
                  {e.name}
                </MenuItem>
              ))}
            </TextField>
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField
              label="Fecha de vencimiento (opcional)"
              type="date"
              fullWidth
              InputLabelProps={{ shrink: true }}
              value={form.expirationDate || ''}
              onChange={(e) => set('expirationDate', e.target.value)}
            />
          </Grid>
          <Grid item xs={12} sm={6}>
            <TextField label="RITM o CHG" fullWidth value={form.changeReference || ''} onChange={(e) => set('changeReference', e.target.value)} placeholder="ej. RITM0012345 / CHG0012345" />
          </Grid>
          <Grid item xs={12}>
            <Autocomplete
              multiple
              options={applications}
              value={selectedApps}
              getOptionLabel={(o) => o.name}
              isOptionEqualToValue={(a, b) => a.id === b.id}
              onChange={(_, value) => setSelectedApps(value)}
              renderInput={(params) => <TextField {...params} label="Aplicaciones" />}
            />
          </Grid>
          <Grid item xs={12}>
            <TextField label="Observaciones" fullWidth multiline minRows={2} value={form.notes || ''} onChange={(e) => set('notes', e.target.value)} />
          </Grid>
        </Grid>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancelar</Button>
        <Button variant="contained" onClick={handleSave} disabled={saving || !form.name || !form.environmentId}>
          {saving ? 'Guardando...' : 'Guardar'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
