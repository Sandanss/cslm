import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import {
  Alert,
  Box,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  Grid,
  IconButton,
  Link,
  MenuItem,
  Paper,
  Switch,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TablePagination,
  TableRow,
  Tabs,
  TextField,
  Tooltip,
  Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/Edit';
import DeleteIcon from '@mui/icons-material/Delete';
import RadarIcon from '@mui/icons-material/Radar';
import RefreshIcon from '@mui/icons-material/Refresh';
import {
  approveDiscovered,
  createScanTarget,
  deleteScanTarget,
  ignoreDiscovered,
  listDiscoveredCertificates,
  listEnvironments,
  listLocationTypes,
  listScanRuns,
  listScanTargets,
  listTeams,
  searchApplications,
  startScan,
  updateScanTarget,
} from '../api/endpoints';
import { errorMessage } from '../api/client';
import { useAuth } from '../contexts/AuthContext';
import SemaphoreChip from '../components/SemaphoreChip';
import type {
  Application,
  DiscoveredCertificate,
  DiscoveryStatus,
  Environment,
  LocationType,
  ScanMode,
  ScanRun,
  ScanRunStatus,
  ScanTarget,
  Team,
} from '../types';

function TabPanel({ value, index, children }: { value: number; index: number; children: ReactNode }) {
  return value === index ? <Box sx={{ pt: 2 }}>{children}</Box> : null;
}

const MODE_LABELS: Record<ScanMode, string> = { AUTOMATICO: 'Automático', REVISION: 'Revisión' };
const RUN_STATUS: Record<ScanRunStatus, { label: string; color: 'info' | 'success' | 'error' }> = {
  EN_CURSO: { label: 'En curso', color: 'info' },
  COMPLETADO: { label: 'Completado', color: 'success' },
  FALLIDO: { label: 'Fallido', color: 'error' },
};
const FINDING_STATUS: Record<DiscoveryStatus, { label: string; color: 'warning' | 'success' | 'default' | 'info' }> = {
  PENDIENTE: { label: 'Pendiente', color: 'warning' },
  REGISTRADO: { label: 'Registrado', color: 'success' },
  CONOCIDO: { label: 'Ya en inventario', color: 'info' },
  IGNORADO: { label: 'Ignorado', color: 'default' },
};

const fmt = (value: string | null | undefined) => (value ? new Date(value).toLocaleString('es') : '-');

interface Catalogs {
  environments: Environment[];
  teams: Team[];
  applications: Application[];
  locationTypes: LocationType[];
}

/** Optional catalog selects shared by the target form and the bulk-approve dialog. */
function ClassificationFields({
  catalogs,
  value,
  onChange,
  environmentRequired,
}: {
  catalogs: Catalogs;
  value: { environmentId: string; teamId: string; applicationId: string; locationTypeId: string };
  onChange: (field: 'environmentId' | 'teamId' | 'applicationId' | 'locationTypeId', v: string) => void;
  environmentRequired: boolean;
}) {
  const none = <MenuItem value="">(ninguno)</MenuItem>;
  return (
    <Grid container spacing={2}>
      <Grid item xs={12} sm={6}>
        <TextField select fullWidth label="Ambiente" required={environmentRequired} value={value.environmentId}
          onChange={(e) => onChange('environmentId', e.target.value)}>
          {none}
          {catalogs.environments.map((env) => (
            <MenuItem key={env.id} value={String(env.id)}>{env.name}</MenuItem>
          ))}
        </TextField>
      </Grid>
      <Grid item xs={12} sm={6}>
        <TextField select fullWidth label="Equipo responsable" value={value.teamId}
          onChange={(e) => onChange('teamId', e.target.value)}>
          {none}
          {catalogs.teams.map((t) => (
            <MenuItem key={t.id} value={String(t.id)}>{t.name}</MenuItem>
          ))}
        </TextField>
      </Grid>
      <Grid item xs={12} sm={6}>
        <TextField select fullWidth label="Aplicación" value={value.applicationId}
          onChange={(e) => onChange('applicationId', e.target.value)}>
          {none}
          {catalogs.applications.map((a) => (
            <MenuItem key={a.id} value={String(a.id)}>{a.name}</MenuItem>
          ))}
        </TextField>
      </Grid>
      <Grid item xs={12} sm={6}>
        <TextField select fullWidth label="Tipo de ubicación" value={value.locationTypeId}
          disabled={!value.applicationId}
          helperText={!value.applicationId ? 'Se guarda en el vínculo con la aplicación' : undefined}
          onChange={(e) => onChange('locationTypeId', e.target.value)}>
          {none}
          {catalogs.locationTypes.map((l) => (
            <MenuItem key={l.id} value={String(l.id)}>{l.name}</MenuItem>
          ))}
        </TextField>
      </Grid>
    </Grid>
  );
}

const idOrNull = (v: string) => (v ? Number(v) : null);

// ---------------------------------------------------------------- target form

interface TargetForm {
  name: string;
  hosts: string;
  ports: string;
  mode: ScanMode;
  environmentId: string;
  teamId: string;
  applicationId: string;
  locationTypeId: string;
  enabled: boolean;
}

const emptyTarget: TargetForm = {
  name: '', hosts: '', ports: '443', mode: 'AUTOMATICO',
  environmentId: '', teamId: '', applicationId: '', locationTypeId: '', enabled: true,
};

function TargetDialog({ open, target, catalogs, onClose, onSaved }: {
  open: boolean;
  target: ScanTarget | null;
  catalogs: Catalogs;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [form, setForm] = useState<TargetForm>(emptyTarget);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open) return;
    setError(null);
    setForm(target ? {
      name: target.name, hosts: target.hosts, ports: target.ports, mode: target.mode,
      environmentId: target.environmentId ? String(target.environmentId) : '',
      teamId: target.teamId ? String(target.teamId) : '',
      applicationId: target.applicationId ? String(target.applicationId) : '',
      locationTypeId: target.locationTypeId ? String(target.locationTypeId) : '',
      enabled: target.enabled,
    } : emptyTarget);
  }, [open, target]);

  const save = async () => {
    setSaving(true);
    setError(null);
    const payload = {
      name: form.name, hosts: form.hosts, ports: form.ports, mode: form.mode, enabled: form.enabled,
      environmentId: idOrNull(form.environmentId), teamId: idOrNull(form.teamId),
      applicationId: idOrNull(form.applicationId),
      locationTypeId: form.applicationId ? idOrNull(form.locationTypeId) : null,
    };
    try {
      if (target) await updateScanTarget(target.id, payload);
      else await createScanTarget(payload);
      onSaved();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Dialog open={open} onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{target ? 'Editar objetivo de escaneo' : 'Nuevo objetivo de escaneo'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Grid container spacing={2} sx={{ mt: 0 }}>
          <Grid item xs={12} sm={8}>
            <TextField fullWidth required label="Nombre" placeholder="DMZ Producción" value={form.name}
              onChange={(e) => setForm({ ...form, name: e.target.value })} />
          </Grid>
          <Grid item xs={12} sm={4}>
            <TextField select fullWidth label="Modo" value={form.mode}
              onChange={(e) => setForm({ ...form, mode: e.target.value as ScanMode })}
              helperText={form.mode === 'AUTOMATICO' ? 'Registra directo en el inventario' : 'Todo va a la bandeja'}>
              <MenuItem value="AUTOMATICO">Automático</MenuItem>
              <MenuItem value="REVISION">Revisión</MenuItem>
            </TextField>
          </Grid>
          <Grid item xs={12} sm={8}>
            <TextField fullWidth required multiline minRows={3} label="Hosts, IPs o rangos CIDR"
              placeholder={'api.miempresa.com\n10.0.5.20\n10.0.6.0/24'} value={form.hosts}
              onChange={(e) => setForm({ ...form, hosts: e.target.value })}
              helperText="Uno por línea. Rangos solo IPv4, máximo un /24 por objetivo." />
          </Grid>
          <Grid item xs={12} sm={4}>
            <TextField fullWidth label="Puertos" value={form.ports} placeholder="443, 8443"
              onChange={(e) => setForm({ ...form, ports: e.target.value })} helperText="Separados por coma" />
            <FormControlLabel sx={{ mt: 1 }} label="Activo"
              control={<Switch checked={form.enabled} onChange={(e) => setForm({ ...form, enabled: e.target.checked })} />} />
          </Grid>
          <Grid item xs={12}>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              Clasificación que recibirán los certificados encontrados en esta red
            </Typography>
            <ClassificationFields catalogs={catalogs} value={form} environmentRequired={form.mode === 'AUTOMATICO'}
              onChange={(field, v) => setForm({ ...form, [field]: v, ...(field === 'applicationId' && !v ? { locationTypeId: '' } : {}) })} />
          </Grid>
        </Grid>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancelar</Button>
        <Button variant="contained" onClick={save} disabled={saving || !form.name.trim() || !form.hosts.trim()}>
          Guardar
        </Button>
      </DialogActions>
    </Dialog>
  );
}

// ---------------------------------------------------------------- page

export default function DiscoveryPage() {
  const { hasRole } = useAuth();
  const isAdmin = hasRole('ADMIN');
  const canDecide = hasRole('ADMIN', 'OPERATOR');

  const [tab, setTab] = useState(0);
  const [message, setMessage] = useState<{ severity: 'success' | 'error' | 'info'; text: string } | null>(null);
  // Run launched from this screen: its "Escaneando…" notice is replaced by the result once it ends.
  const [watchedRunId, setWatchedRunId] = useState<number | null>(null);
  const [catalogs, setCatalogs] = useState<Catalogs>({ environments: [], teams: [], applications: [], locationTypes: [] });

  // targets
  const [targets, setTargets] = useState<ScanTarget[]>([]);
  const [targetDialog, setTargetDialog] = useState<{ open: boolean; target: ScanTarget | null }>({ open: false, target: null });
  const [toDelete, setToDelete] = useState<ScanTarget | null>(null);

  // runs
  const [runs, setRuns] = useState<ScanRun[]>([]);
  const [runsTotal, setRunsTotal] = useState(0);
  const [runsPage, setRunsPage] = useState(0);

  // queue
  const [findings, setFindings] = useState<DiscoveredCertificate[]>([]);
  const [findingsTotal, setFindingsTotal] = useState(0);
  const [findingsPage, setFindingsPage] = useState(0);
  const [findingsSize, setFindingsSize] = useState(25);
  const [statusFilter, setStatusFilter] = useState<DiscoveryStatus | ''>('PENDIENTE');
  const [targetFilter, setTargetFilter] = useState('');
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<number[]>([]);
  const [approveOpen, setApproveOpen] = useState(false);
  const [approveForm, setApproveForm] = useState({ environmentId: '', teamId: '', applicationId: '', locationTypeId: '' });
  const [ignoreOpen, setIgnoreOpen] = useState(false);
  const [ignoreReason, setIgnoreReason] = useState('');

  useEffect(() => {
    Promise.all([listEnvironments(true), listTeams(), searchApplications({ size: 500 }), listLocationTypes()])
      .then(([environments, teams, apps, locationTypes]) =>
        setCatalogs({ environments, teams, applications: apps.content, locationTypes }))
      .catch((err) => setMessage({ severity: 'error', text: errorMessage(err) }));
  }, []);

  const loadTargets = useCallback(() => listScanTargets().then(setTargets), []);
  const loadRuns = useCallback(
    () => listScanRuns({ page: runsPage, size: 20 }).then((p) => { setRuns(p.content); setRunsTotal(p.totalElements); }),
    [runsPage],
  );
  const loadFindings = useCallback(
    () => listDiscoveredCertificates({
      status: statusFilter || undefined,
      targetId: targetFilter ? Number(targetFilter) : undefined,
      q: query || undefined,
      page: findingsPage,
      size: findingsSize,
    }).then((p) => { setFindings(p.content); setFindingsTotal(p.totalElements); setSelected([]); }),
    [statusFilter, targetFilter, query, findingsPage, findingsSize],
  );

  useEffect(() => { loadTargets(); }, [loadTargets]);
  useEffect(() => { loadRuns(); }, [loadRuns]);
  useEffect(() => { loadFindings(); }, [loadFindings]);

  // While a scan is running, refresh every 2 s; refresh everything once when it ends.
  const running = runs.some((r) => r.status === 'EN_CURSO') || targets.some((t) => t.lastRun?.status === 'EN_CURSO');
  useEffect(() => {
    if (!running) return undefined;
    const timer = window.setInterval(() => { loadRuns(); loadTargets(); }, 2000);
    return () => { window.clearInterval(timer); loadFindings(); };
  }, [running, loadRuns, loadTargets, loadFindings]);

  useEffect(() => {
    if (watchedRunId === null) return;
    const run = runs.find((r) => r.id === watchedRunId);
    if (!run || run.status === 'EN_CURSO') return;
    setWatchedRunId(null);
    if (run.status === 'FALLIDO') {
      setMessage({ severity: 'error', text: `El escaneo de "${run.targetName}" falló${run.errorSummary ? `: ${run.errorSummary}` : '.'}` });
    } else {
      setMessage({
        severity: run.errorsCount > 0 ? 'info' : 'success',
        text: `Escaneo de "${run.targetName}" terminado: ${run.foundRegistered} registrados, ${run.foundPending} pendientes, `
          + `${run.foundKnown} ya en inventario, ${run.errorsCount} errores.`,
      });
    }
  }, [runs, watchedRunId]);

  const scan = async (target: ScanTarget) => {
    try {
      const run = await startScan(target.id);
      setWatchedRunId(run.id);
      setMessage({ severity: 'info', text: `Escaneando "${target.name}"…` });
      setTab(1);
      loadRuns();
      loadTargets();
    } catch (err) {
      setMessage({ severity: 'error', text: errorMessage(err) });
    }
  };

  const removeTarget = async () => {
    if (!toDelete) return;
    try {
      await deleteScanTarget(toDelete.id);
      setToDelete(null);
      loadTargets();
      loadRuns();
      loadFindings();
    } catch (err) {
      setMessage({ severity: 'error', text: errorMessage(err) });
      setToDelete(null);
    }
  };

  const pendingOnPage = useMemo(() => findings.filter((f) => f.status === 'PENDIENTE').map((f) => f.id), [findings]);
  const allSelected = pendingOnPage.length > 0 && pendingOnPage.every((id) => selected.includes(id));
  const toggle = (id: number) => setSelected((s) => (s.includes(id) ? s.filter((x) => x !== id) : [...s, id]));

  const approve = async () => {
    try {
      const result = await approveDiscovered({
        ids: selected,
        environmentId: Number(approveForm.environmentId),
        teamId: idOrNull(approveForm.teamId),
        applicationId: idOrNull(approveForm.applicationId),
        locationTypeId: approveForm.applicationId ? idOrNull(approveForm.locationTypeId) : null,
      });
      setApproveOpen(false);
      setMessage({
        severity: result.errors.length ? 'error' : 'success',
        text: `${result.registered} registrado(s) en el inventario` +
          (result.known ? `, ${result.known} ya existían` : '') +
          (result.errors.length ? `. Errores: ${result.errors.join(' | ')}` : '.'),
      });
      loadFindings();
    } catch (err) {
      setMessage({ severity: 'error', text: errorMessage(err) });
    }
  };

  const ignore = async () => {
    try {
      const result = await ignoreDiscovered(selected, ignoreReason || undefined);
      setIgnoreOpen(false);
      setIgnoreReason('');
      setMessage({
        severity: result.errors.length ? 'error' : 'success',
        text: `${result.ignored} ignorado(s)` + (result.errors.length ? `. Errores: ${result.errors.join(' | ')}` : '.'),
      });
      loadFindings();
    } catch (err) {
      setMessage({ severity: 'error', text: errorMessage(err) });
    }
  };

  return (
    <Box>
      <Typography variant="h4" fontWeight={700} gutterBottom>
        Descubrimiento
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Escanea redes (hosts, IPs y puertos), lee el certificado TLS que presenta cada servicio y lo registra
        en el inventario con el equipo, la aplicación y el ambiente definidos para cada red. Lo que no se pueda
        clasificar queda en la bandeja para aprobarlo en masa.
      </Typography>
      <Alert severity="warning" sx={{ mb: 2 }}>
        Escanee solo redes propias o con autorización. Solo se lee el certificado público; no se envían datos ni credenciales.
      </Alert>
      {message && (
        <Alert severity={message.severity} sx={{ mb: 2 }} onClose={() => setMessage(null)}>
          {message.text}
        </Alert>
      )}

      <Tabs value={tab} onChange={(_, v) => setTab(v)}>
        <Tab label="Objetivos" />
        <Tab label="Ejecuciones" />
        <Tab label={`Bandeja${statusFilter === 'PENDIENTE' && findingsTotal ? ` (${findingsTotal})` : ''}`} />
      </Tabs>

      {/* ---------------- Objetivos ---------------- */}
      <TabPanel value={tab} index={0}>
        {isAdmin && (
          <Box sx={{ mb: 2 }}>
            <Button variant="contained" startIcon={<AddIcon />} onClick={() => setTargetDialog({ open: true, target: null })}>
              Nuevo objetivo
            </Button>
          </Box>
        )}
        <Paper variant="outlined">
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Nombre</TableCell>
                  <TableCell>Hosts</TableCell>
                  <TableCell>Puertos</TableCell>
                  <TableCell>Modo</TableCell>
                  <TableCell>Clasificación</TableCell>
                  <TableCell>Último escaneo</TableCell>
                  <TableCell align="right">Acciones</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {targets.map((t) => (
                  <TableRow key={t.id} hover sx={{ opacity: t.enabled ? 1 : 0.5 }}>
                    <TableCell>
                      {t.name}
                      {!t.enabled && <Chip size="small" label="Inactivo" sx={{ ml: 1 }} />}
                    </TableCell>
                    <TableCell sx={{ maxWidth: 260 }}>
                      <Tooltip title={<span style={{ whiteSpace: 'pre-line' }}>{t.hosts}</span>}>
                        <Typography variant="body2" noWrap>{t.hosts.split(/\s+/).join(', ')}</Typography>
                      </Tooltip>
                      <Typography variant="caption" color="text.secondary">{t.endpointCount} host:puerto</Typography>
                    </TableCell>
                    <TableCell>{t.ports}</TableCell>
                    <TableCell>
                      <Chip size="small" label={MODE_LABELS[t.mode]} color={t.mode === 'AUTOMATICO' ? 'primary' : 'default'} />
                    </TableCell>
                    <TableCell>
                      <Typography variant="body2">{t.environmentName || 'Sin ambiente'}</Typography>
                      <Typography variant="caption" color="text.secondary">
                        {[t.teamName, t.applicationName, t.locationTypeName].filter(Boolean).join(' · ') || '-'}
                      </Typography>
                    </TableCell>
                    <TableCell>
                      {t.lastRun ? (
                        <>
                          <Chip size="small" label={RUN_STATUS[t.lastRun.status].label} color={RUN_STATUS[t.lastRun.status].color} />
                          <Typography variant="caption" display="block" color="text.secondary">{fmt(t.lastRun.startedAt)}</Typography>
                        </>
                      ) : '-'}
                    </TableCell>
                    <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                      {isAdmin && (
                        <>
                          <Button size="small" startIcon={<RadarIcon />} onClick={() => scan(t)}
                            disabled={!t.enabled || t.lastRun?.status === 'EN_CURSO'}>
                            Escanear ahora
                          </Button>
                          <IconButton size="small" onClick={() => setTargetDialog({ open: true, target: t })}><EditIcon fontSize="small" /></IconButton>
                          <IconButton size="small" onClick={() => setToDelete(t)}><DeleteIcon fontSize="small" /></IconButton>
                        </>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
                {targets.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={7} align="center">
                      No hay objetivos de escaneo. {isAdmin ? 'Cree uno con "Nuevo objetivo".' : ''}
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
        </Paper>
      </TabPanel>

      {/* ---------------- Ejecuciones ---------------- */}
      <TabPanel value={tab} index={1}>
        <Box sx={{ mb: 1, display: 'flex', justifyContent: 'flex-end' }}>
          <Button size="small" startIcon={<RefreshIcon />} onClick={() => { loadRuns(); loadTargets(); }}>Actualizar</Button>
        </Box>
        <Paper variant="outlined">
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>#</TableCell>
                  <TableCell>Objetivo</TableCell>
                  <TableCell>Estado</TableCell>
                  <TableCell>Inicio</TableCell>
                  <TableCell>Lanzado por</TableCell>
                  <TableCell align="right">Revisados</TableCell>
                  <TableCell align="right">Con TLS</TableCell>
                  <TableCell align="right">Registrados</TableCell>
                  <TableCell align="right">Pendientes</TableCell>
                  <TableCell align="right">Ya en inventario</TableCell>
                  <TableCell align="right">Ignorados</TableCell>
                  <TableCell align="right">Errores</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {runs.map((r) => (
                  <TableRow key={r.id} hover>
                    <TableCell>{r.id}</TableCell>
                    <TableCell>{r.targetName}</TableCell>
                    <TableCell><Chip size="small" label={RUN_STATUS[r.status].label} color={RUN_STATUS[r.status].color} /></TableCell>
                    <TableCell>{fmt(r.startedAt)}</TableCell>
                    <TableCell>{r.triggeredBy || '-'}</TableCell>
                    <TableCell align="right">{r.endpointsScanned} / {r.endpointsTotal}</TableCell>
                    <TableCell align="right">{r.endpointsTls}</TableCell>
                    <TableCell align="right">{r.foundRegistered}</TableCell>
                    <TableCell align="right">{r.foundPending}</TableCell>
                    <TableCell align="right">{r.foundKnown}</TableCell>
                    <TableCell align="right">{r.foundIgnored}</TableCell>
                    <TableCell align="right">
                      {r.errorsCount > 0 && r.errorSummary ? (
                        <Tooltip title={<span style={{ whiteSpace: 'pre-line' }}>{r.errorSummary}</span>}>
                          <Chip size="small" label={r.errorsCount} variant="outlined" />
                        </Tooltip>
                      ) : r.errorsCount}
                    </TableCell>
                  </TableRow>
                ))}
                {runs.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={12} align="center">Todavía no se ha ejecutado ningún escaneo.</TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
          <TablePagination component="div" count={runsTotal} page={runsPage} rowsPerPage={20} rowsPerPageOptions={[20]}
            onPageChange={(_, p) => setRunsPage(p)} />
        </Paper>
      </TabPanel>

      {/* ---------------- Bandeja ---------------- */}
      <TabPanel value={tab} index={2}>
        <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
          <Grid container spacing={2} alignItems="center">
            <Grid item xs={12} sm={3}>
              <TextField select fullWidth size="small" label="Estado" value={statusFilter}
                onChange={(e) => { setFindingsPage(0); setStatusFilter(e.target.value as DiscoveryStatus | ''); }}>
                <MenuItem value="">Todos</MenuItem>
                {(Object.keys(FINDING_STATUS) as DiscoveryStatus[]).map((s) => (
                  <MenuItem key={s} value={s}>{FINDING_STATUS[s].label}</MenuItem>
                ))}
              </TextField>
            </Grid>
            <Grid item xs={12} sm={3}>
              <TextField select fullWidth size="small" label="Objetivo" value={targetFilter}
                onChange={(e) => { setFindingsPage(0); setTargetFilter(e.target.value); }}>
                <MenuItem value="">Todos</MenuItem>
                {targets.map((t) => <MenuItem key={t.id} value={String(t.id)}>{t.name}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid item xs={12} sm={3}>
              <TextField fullWidth size="small" label="Buscar (CN, host, emisor)" value={query}
                onChange={(e) => { setFindingsPage(0); setQuery(e.target.value); }} />
            </Grid>
            {canDecide && (
              <Grid item xs={12} sm={3} sx={{ display: 'flex', gap: 1, justifyContent: 'flex-end' }}>
                <Button variant="contained" disabled={selected.length === 0} onClick={() => setApproveOpen(true)}>
                  Aprobar ({selected.length})
                </Button>
                <Button variant="outlined" disabled={selected.length === 0} onClick={() => setIgnoreOpen(true)}>
                  Ignorar
                </Button>
              </Grid>
            )}
          </Grid>
        </Paper>
        <Paper variant="outlined">
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  {canDecide && (
                    <TableCell padding="checkbox">
                      <Checkbox checked={allSelected} indeterminate={!allSelected && selected.length > 0}
                        disabled={pendingOnPage.length === 0}
                        onChange={() => setSelected(allSelected ? [] : pendingOnPage)} />
                    </TableCell>
                  )}
                  <TableCell>Common Name</TableCell>
                  <TableCell>Visto en</TableCell>
                  <TableCell>Emisor</TableCell>
                  <TableCell>Vence</TableCell>
                  <TableCell>Semáforo</TableCell>
                  <TableCell>Objetivo</TableCell>
                  <TableCell>Estado</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {findings.map((f) => (
                  <TableRow key={f.id} hover selected={selected.includes(f.id)}>
                    {canDecide && (
                      <TableCell padding="checkbox">
                        <Checkbox checked={selected.includes(f.id)} disabled={f.status !== 'PENDIENTE'} onChange={() => toggle(f.id)} />
                      </TableCell>
                    )}
                    <TableCell>
                      {f.commonName || '(sin CN)'}
                      {f.subjectAltNames && (
                        <Typography variant="caption" display="block" color="text.secondary" noWrap sx={{ maxWidth: 260 }}>
                          {f.subjectAltNames}
                        </Typography>
                      )}
                    </TableCell>
                    <TableCell>
                      {f.endpoints.slice(0, 3).map((e) => <Typography key={e} variant="body2">{e}</Typography>)}
                      {f.endpoints.length > 3 && (
                        <Tooltip title={f.endpoints.join(', ')}>
                          <Typography variant="caption" color="text.secondary">y {f.endpoints.length - 3} más</Typography>
                        </Tooltip>
                      )}
                    </TableCell>
                    <TableCell sx={{ maxWidth: 240 }}>
                      <Tooltip title={f.issuer || ''}><Typography variant="body2" noWrap>{f.issuer}</Typography></Tooltip>
                    </TableCell>
                    <TableCell>{f.notAfter}</TableCell>
                    <TableCell><SemaphoreChip status={f.semaphoreStatus} days={f.daysRemaining} /></TableCell>
                    <TableCell>{f.targetName}</TableCell>
                    <TableCell>
                      <Tooltip title={f.ignoreReason || (f.decidedBy ? `por ${f.decidedBy} · ${fmt(f.decidedAt)}` : '')}>
                        <Chip size="small" label={FINDING_STATUS[f.status].label} color={FINDING_STATUS[f.status].color} />
                      </Tooltip>
                      {f.certificateId && (
                        <Link component={RouterLink} to={`/certificates/${f.certificateId}`} variant="caption" display="block">
                          Ver certificado
                        </Link>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
                {findings.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={canDecide ? 8 : 7} align="center">
                      {statusFilter === 'PENDIENTE' ? 'No hay certificados pendientes de aprobación.' : 'No hay resultados.'}
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
          <TablePagination component="div" count={findingsTotal} page={findingsPage} rowsPerPage={findingsSize}
            onPageChange={(_, p) => setFindingsPage(p)}
            onRowsPerPageChange={(e) => { setFindingsSize(Number(e.target.value)); setFindingsPage(0); }} />
        </Paper>
      </TabPanel>

      <TargetDialog open={targetDialog.open} target={targetDialog.target} catalogs={catalogs}
        onClose={() => setTargetDialog({ open: false, target: null })}
        onSaved={() => { setTargetDialog({ open: false, target: null }); loadTargets(); }} />

      <Dialog open={!!toDelete} onClose={() => setToDelete(null)}>
        <DialogTitle>Eliminar objetivo</DialogTitle>
        <DialogContent>
          Se eliminará "{toDelete?.name}" con su historial de escaneos y su bandeja. Los certificados ya registrados
          en el inventario no se tocan.
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setToDelete(null)}>Cancelar</Button>
          <Button color="error" variant="contained" onClick={removeTarget}>Eliminar</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={approveOpen} onClose={() => setApproveOpen(false)} maxWidth="md" fullWidth>
        <DialogTitle>Aprobar {selected.length} certificado(s)</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Se registrarán en el inventario con esta clasificación. Los que ya existan (mismo serial e issuer) no se duplican.
          </Typography>
          <ClassificationFields catalogs={catalogs} value={approveForm} environmentRequired
            onChange={(field, v) => setApproveForm({ ...approveForm, [field]: v, ...(field === 'applicationId' && !v ? { locationTypeId: '' } : {}) })} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setApproveOpen(false)}>Cancelar</Button>
          <Button variant="contained" disabled={!approveForm.environmentId} onClick={approve}>Registrar</Button>
        </DialogActions>
      </Dialog>

      <Dialog open={ignoreOpen} onClose={() => setIgnoreOpen(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Ignorar {selected.length} certificado(s)</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            No volverán a aparecer en la bandeja en los próximos escaneos.
          </Typography>
          <TextField fullWidth label="Motivo (opcional)" value={ignoreReason} onChange={(e) => setIgnoreReason(e.target.value)} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setIgnoreOpen(false)}>Cancelar</Button>
          <Button variant="contained" onClick={ignore}>Ignorar</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
