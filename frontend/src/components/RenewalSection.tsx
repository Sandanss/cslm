import { useEffect, useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import {
  Alert,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Grid,
  MenuItem,
  Paper,
  Stack,
  TextField,
  Typography,
} from '@mui/material';
import KeyIcon from '@mui/icons-material/Key';
import DownloadIcon from '@mui/icons-material/Download';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import type { AssetRenewal, Certificate, RenewalStatus } from '../types';
import {
  attachRenewalCsr,
  completeRenewalWithCertificate,
  listCertificateRenewals,
  requestCertificateRenewal,
  updateRenewalStatus,
} from '../api/endpoints';
import { errorMessage } from '../api/client';
import { downloadTextFile, generateKeyPairAndCsr, type GenerateCsrResult, type KeyAlgorithmChoice } from '../crypto/generateCsr';
import { renewalStatusLabel } from '../i18n';

const OPEN_STATUSES: RenewalStatus[] = ['REQUESTED', 'IN_PROGRESS'];

const ALGORITHM_OPTIONS: { value: KeyAlgorithmChoice; label: string }[] = [
  { value: 'RSA-2048', label: 'RSA 2048' },
  { value: 'RSA-4096', label: 'RSA 4096' },
  { value: 'ECDSA-P256', label: 'ECDSA P-256' },
  { value: 'ECDSA-P384', label: 'ECDSA P-384' },
  { value: 'ML-DSA-44', label: 'ML-DSA-44 (post-cuántico)' },
  { value: 'ML-DSA-65', label: 'ML-DSA-65 (post-cuántico)' },
  { value: 'ML-DSA-87', label: 'ML-DSA-87 (post-cuántico)' },
];

function GenerateCsrDialog({
  open,
  onClose,
  onSaved,
  renewalId,
  certificate,
}: {
  open: boolean;
  onClose: () => void;
  onSaved: () => void;
  renewalId: number | null;
  certificate: Certificate;
}) {
  const [commonName, setCommonName] = useState('');
  const [organization, setOrganization] = useState('');
  const [organizationalUnit, setOrganizationalUnit] = useState('');
  const [locality, setLocality] = useState('');
  const [state, setState] = useState('');
  const [country, setCountry] = useState('');
  const [sanInput, setSanInput] = useState('');
  const [keyAlgorithm, setKeyAlgorithm] = useState<KeyAlgorithmChoice>('RSA-2048');

  const [generating, setGenerating] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<GenerateCsrResult | null>(null);
  const [privateKeyDownloaded, setPrivateKeyDownloaded] = useState(false);

  useEffect(() => {
    if (open) {
      setCommonName(certificate.commonName || certificate.name);
      setOrganization('');
      setOrganizationalUnit('');
      setLocality('');
      setState('');
      setCountry('');
      setSanInput('');
      setKeyAlgorithm('RSA-2048');
      setError(null);
      setResult(null);
      setPrivateKeyDownloaded(false);
    }
  }, [open, certificate]);

  async function handleGenerate() {
    setError(null);
    setGenerating(true);
    try {
      const sanDnsNames = sanInput.split(',').map((s) => s.trim()).filter((s) => s.length > 0);
      const generated = await generateKeyPairAndCsr({
        subject: {
          commonName,
          organization: organization || undefined,
          organizationalUnit: organizationalUnit || undefined,
          locality: locality || undefined,
          state: state || undefined,
          country: country || undefined,
        },
        sanDnsNames,
        keyAlgorithm,
      });
      setResult(generated);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setGenerating(false);
    }
  }

  function handleDownloadPrivateKey() {
    if (!result) return;
    downloadTextFile(`${commonName || 'clave'}-private-key.pem`, result.privateKeyPem);
    setPrivateKeyDownloaded(true);
  }

  async function handleSave() {
    if (!renewalId || !result) return;
    setSaving(true);
    setError(null);
    try {
      await attachRenewalCsr(renewalId, result.csrPem);
      onSaved();
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Generar par de llaves y CSR</DialogTitle>
      <DialogContent>
        {!result && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              La llave privada se genera en su navegador y nunca se envía a CSLM ni se almacena en ningún
              lugar. El CSR sí se guarda en esta renovación (solo contiene la llave pública) para poder
              descargarlo las veces que necesite y validar luego el certificado firmado.
            </Typography>
            <Grid container spacing={2}>
              <Grid item xs={12} sm={6}>
                <TextField
                  label="Nombre común (CN)"
                  required
                  fullWidth
                  size="small"
                  value={commonName}
                  onChange={(e) => setCommonName(e.target.value)}
                />
              </Grid>
              <Grid item xs={12} sm={6}>
                <TextField
                  select
                  label="Algoritmo de llave"
                  fullWidth
                  size="small"
                  value={keyAlgorithm}
                  onChange={(e) => setKeyAlgorithm(e.target.value as KeyAlgorithmChoice)}
                >
                  {ALGORITHM_OPTIONS.map((opt) => (
                    <MenuItem key={opt.value} value={opt.value}>
                      {opt.label}
                    </MenuItem>
                  ))}
                </TextField>
              </Grid>
              <Grid item xs={12} sm={6}>
                <TextField
                  label="Organización (O)"
                  fullWidth
                  size="small"
                  value={organization}
                  onChange={(e) => setOrganization(e.target.value)}
                />
              </Grid>
              <Grid item xs={12} sm={6}>
                <TextField
                  label="Unidad organizacional (OU)"
                  fullWidth
                  size="small"
                  value={organizationalUnit}
                  onChange={(e) => setOrganizationalUnit(e.target.value)}
                />
              </Grid>
              <Grid item xs={12} sm={4}>
                <TextField
                  label="Localidad (L)"
                  fullWidth
                  size="small"
                  value={locality}
                  onChange={(e) => setLocality(e.target.value)}
                />
              </Grid>
              <Grid item xs={12} sm={4}>
                <TextField
                  label="Departamento/Estado (ST)"
                  fullWidth
                  size="small"
                  value={state}
                  onChange={(e) => setState(e.target.value)}
                />
              </Grid>
              <Grid item xs={12} sm={4}>
                <TextField
                  label="País (C)"
                  fullWidth
                  size="small"
                  value={country}
                  onChange={(e) => setCountry(e.target.value)}
                  placeholder="CO"
                />
              </Grid>
              <Grid item xs={12}>
                <TextField
                  label="Nombres alternativos (SAN), separados por coma"
                  fullWidth
                  size="small"
                  value={sanInput}
                  onChange={(e) => setSanInput(e.target.value)}
                  placeholder="api.example.com, www.example.com"
                />
              </Grid>
            </Grid>
          </>
        )}

        {result && (
          <Stack spacing={2}>
            <Alert severity="warning">
              Descargue la llave privada ahora. Por seguridad, CSLM no la almacena y no podrá volver a
              descargarla luego de cerrar esta ventana.
            </Alert>
            <Stack direction="row" spacing={2} alignItems="center">
              <Button variant="contained" startIcon={<DownloadIcon />} onClick={handleDownloadPrivateKey}>
                Descargar llave privada
              </Button>
              {privateKeyDownloaded && <Chip size="small" color="success" label="Descargada" />}
            </Stack>
          </Stack>
        )}

        {error && (
          <Alert severity="error" sx={{ mt: 2 }}>
            {error}
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancelar</Button>
        {!result && (
          <Button variant="contained" disabled={!commonName || generating} onClick={handleGenerate}>
            {generating ? 'Generando...' : 'Generar llaves y CSR'}
          </Button>
        )}
        {result && (
          <Button variant="contained" disabled={!privateKeyDownloaded || saving} onClick={handleSave}>
            Guardar CSR y continuar
          </Button>
        )}
      </DialogActions>
    </Dialog>
  );
}

function UploadSignedCertificateDialog({
  open,
  onClose,
  onCompleted,
  renewalId,
}: {
  open: boolean;
  onClose: () => void;
  onCompleted: () => void;
  renewalId: number | null;
}) {
  const [file, setFile] = useState<File | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (open) {
      setFile(null);
      setError(null);
    }
  }, [open]);

  async function handleUpload() {
    if (!renewalId || !file) return;
    setSaving(true);
    setError(null);
    try {
      await completeRenewalWithCertificate(renewalId, file);
      onCompleted();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Subir certificado firmado</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Suba el certificado firmado por la autoridad certificadora para el CSR de esta renovación. CSLM
          valida que la llave pública del certificado corresponda a ese CSR antes de completar la renovación.
        </Typography>
        <Button component="label" variant="outlined" startIcon={<UploadFileIcon />}>
          {file ? file.name : 'Seleccionar archivo (.crt, .pem, .cer, .der)'}
          <input
            type="file"
            hidden
            data-testid="signed-certificate-file-input"
            onChange={(e) => setFile(e.target.files?.[0] ?? null)}
          />
        </Button>
        {error && (
          <Alert severity="error" sx={{ mt: 2 }}>
            {error}
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancelar</Button>
        <Button variant="contained" disabled={!file || saving} onClick={handleUpload}>
          Subir y completar renovación
        </Button>
      </DialogActions>
    </Dialog>
  );
}

export default function RenewalSection({
  certificate,
  canWrite,
  onChanged,
}: {
  certificate: Certificate;
  canWrite: boolean;
  // Notifies the parent page to refetch the certificate itself - completing a renewal
  // changes the certificate's own status to REPLACED, which this section doesn't own.
  onChanged?: () => void;
}) {
  const certificateId = certificate.id;
  const [renewals, setRenewals] = useState<AssetRenewal[]>([]);
  const [notes, setNotes] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [generateCsrOpen, setGenerateCsrOpen] = useState(false);
  const [uploadCertOpen, setUploadCertOpen] = useState(false);
  const [activeRenewalId, setActiveRenewalId] = useState<number | null>(null);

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

  function handleDownloadCsr(renewal: AssetRenewal) {
    if (!renewal.csrPem) return;
    downloadTextFile(`${certificate.name}.csr`, renewal.csrPem);
  }

  function actionsFor(renewal: AssetRenewal) {
    if (!canWrite || !OPEN_STATUSES.includes(renewal.status)) return null;
    const cancel = (
      <Button size="small" color="error" disabled={busy} onClick={() => handleTransition(renewal.id, 'CANCELLED')}>
        Cancelar
      </Button>
    );
    const generateOrRegenerate = (
      <Button
        size="small"
        variant={renewal.csrPem ? 'text' : 'outlined'}
        startIcon={<KeyIcon />}
        disabled={busy}
        onClick={() => {
          setActiveRenewalId(renewal.id);
          setGenerateCsrOpen(true);
        }}
      >
        {renewal.csrPem ? 'Generar un nuevo par de llaves' : 'Generar llaves y CSR'}
      </Button>
    );

    if (!renewal.csrPem) {
      return (
        <Stack direction="row" spacing={1} flexWrap="wrap">
          {renewal.status === 'REQUESTED' && (
            <Button size="small" variant="outlined" disabled={busy} onClick={() => handleTransition(renewal.id, 'IN_PROGRESS')}>
              Marcar en progreso
            </Button>
          )}
          {generateOrRegenerate}
          {cancel}
        </Stack>
      );
    }

    return (
      <Stack direction="row" spacing={1} flexWrap="wrap">
        <Button size="small" variant="outlined" startIcon={<DownloadIcon />} disabled={busy} onClick={() => handleDownloadCsr(renewal)}>
          Descargar CSR
        </Button>
        <Button
          size="small"
          variant="contained"
          startIcon={<UploadFileIcon />}
          disabled={busy}
          onClick={() => {
            setActiveRenewalId(renewal.id);
            setUploadCertOpen(true);
          }}
        >
          Subir certificado firmado
        </Button>
        {generateOrRegenerate}
        {cancel}
      </Stack>
    );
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
              {r.csrPem && r.status !== 'COMPLETED' && (
                <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 0.5 }}>
                  CSR generado el {r.csrGeneratedAt ? new Date(r.csrGeneratedAt).toLocaleString() : ''}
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

      <GenerateCsrDialog
        open={generateCsrOpen}
        onClose={() => setGenerateCsrOpen(false)}
        onSaved={() => {
          setGenerateCsrOpen(false);
          load();
          onChanged?.();
        }}
        renewalId={activeRenewalId}
        certificate={certificate}
      />

      <UploadSignedCertificateDialog
        open={uploadCertOpen}
        onClose={() => setUploadCertOpen(false)}
        onCompleted={() => {
          setUploadCertOpen(false);
          load();
          onChanged?.();
        }}
        renewalId={activeRenewalId}
      />
    </Paper>
  );
}
