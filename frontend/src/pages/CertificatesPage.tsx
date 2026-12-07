import { useEffect, useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import {
  Box,
  Button,
  Chip,
  Grid,
  IconButton,
  Link,
  MenuItem,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TablePagination,
  TableRow,
  TextField,
  Tooltip,
  Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/Edit';
import DeleteIcon from '@mui/icons-material/Delete';
import AccountTreeIcon from '@mui/icons-material/AccountTree';
import FileDownloadIcon from '@mui/icons-material/FileDownload';
import FileUploadIcon from '@mui/icons-material/FileUpload';
import {
  deleteCertificate,
  exportCertificatesCsv,
  listAssetTypes,
  listEnvironments,
  listTeams,
  searchCertificates,
} from '../api/endpoints';
import type { AssetType, Certificate, Environment, Team } from '../types';
import SemaphoreChip from '../components/SemaphoreChip';
import CertificateFormDialog from '../components/CertificateFormDialog';
import CertificateImportDialog from '../components/CertificateImportDialog';
import { useAuth } from '../contexts/AuthContext';
import { canModifyAsset, useTeamScope } from '../hooks/useTeamScope';
import { statusLabel } from '../i18n';

export default function CertificatesPage() {
  const { hasRole } = useAuth();
  const canWrite = hasRole('ADMIN', 'OPERATOR');
  const canDelete = hasRole('ADMIN');
  const canExport = hasRole('ADMIN', 'AUDITOR');
  const isAdmin = hasRole('ADMIN');
  const { teamId: scopeTeamId, myTeam, showAll, setShowAll, canToggle, ready: scopeReady } = useTeamScope();

  const [rows, setRows] = useState<Certificate[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(10);
  const [search, setSearch] = useState('');
  const [environmentId, setEnvironmentId] = useState<string>('');
  const [envKind, setEnvKind] = useState<string>(''); // '' | 'PRODUCTIVE' | 'NON_PRODUCTIVE'
  const [status, setStatus] = useState<string>('');

  const [environments, setEnvironments] = useState<Environment[]>([]);
  const [certificateTypes, setCertificateTypes] = useState<AssetType[]>([]);
  const [teams, setTeams] = useState<Team[]>([]);

  const [dialogOpen, setDialogOpen] = useState(false);
  const [editing, setEditing] = useState<Certificate | null>(null);
  const [importDialogOpen, setImportDialogOpen] = useState(false);

  useEffect(() => {
    listEnvironments().then(setEnvironments);
    listAssetTypes('CERTIFICATE').then(setCertificateTypes);
    listTeams().then(setTeams);
  }, []);

  function load() {
    if (!scopeReady) return; // avoid a brief unscoped fetch racing the scoped one
    searchCertificates({
      page,
      size,
      search: search || undefined,
      environmentId: environmentId ? Number(environmentId) : undefined,
      production: envKind === '' ? undefined : envKind === 'PRODUCTIVE',
      status: status || undefined,
      teamId: scopeTeamId,
    }).then((p) => {
      setRows(p.content);
      setTotal(p.totalElements);
    });
  }

  useEffect(load, [page, size, search, environmentId, envKind, status, scopeTeamId, scopeReady]);

  const productiveEnvIds = new Set(environments.filter((e) => e.production).map((e) => e.id));

  async function handleDelete(id: number) {
    if (!window.confirm('¿Eliminar este certificado? Esta acción no se puede deshacer.')) return;
    await deleteCertificate(id);
    load();
  }

  function handleExport() {
    exportCertificatesCsv({
      search: search || undefined,
      environmentId: environmentId ? Number(environmentId) : undefined,
      production: envKind === '' ? undefined : envKind === 'PRODUCTIVE',
      status: status || undefined,
      teamId: scopeTeamId,
    });
  }

  return (
    <Box>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight={700}>
            Certificados
          </Typography>
          {canToggle && (
            <Typography variant="caption" color="text.secondary">
              {showAll ? 'Mostrando certificados de todos los equipos' : `Mostrando solo certificados de ${myTeam?.name}`}
            </Typography>
          )}
        </Box>
        <Box sx={{ display: 'flex', gap: 1, alignItems: 'center' }}>
          {canToggle && (
            <Button variant="text" size="small" onClick={() => setShowAll(!showAll)}>
              {showAll ? 'Ver solo mi equipo' : 'Ver todos los certificados'}
            </Button>
          )}
          {canExport && (
            <Button variant="outlined" startIcon={<FileDownloadIcon />} onClick={handleExport}>
              Exportar CSV
            </Button>
          )}
          {isAdmin && (
            <Button variant="outlined" startIcon={<FileUploadIcon />} onClick={() => setImportDialogOpen(true)}>
              Importar
            </Button>
          )}
          {canWrite && (
            <Button
              variant="contained"
              startIcon={<AddIcon />}
              onClick={() => {
                setEditing(null);
                setDialogOpen(true);
              }}
            >
              Nuevo certificado
            </Button>
          )}
        </Box>
      </Box>

      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Grid container spacing={2}>
          <Grid item xs={12} sm={5}>
            <TextField
              label="Buscar (nombre, CN, serial, correo de contacto...)"
              fullWidth
              size="small"
              value={search}
              onChange={(e) => {
                setPage(0);
                setSearch(e.target.value);
              }}
            />
          </Grid>
          <Grid item xs={6} sm={3}>
            <TextField
              select
              label="Ambiente"
              fullWidth
              size="small"
              value={environmentId}
              onChange={(e) => {
                setPage(0);
                setEnvironmentId(e.target.value);
              }}
            >
              <MenuItem value="">Todos</MenuItem>
              {environments.map((e) => (
                <MenuItem key={e.id} value={e.id}>
                  {e.name}
                </MenuItem>
              ))}
            </TextField>
          </Grid>
          <Grid item xs={6} sm={2}>
            <TextField
              select
              label="Tipo de ambiente"
              fullWidth
              size="small"
              value={envKind}
              onChange={(e) => {
                setPage(0);
                setEnvKind(e.target.value);
              }}
            >
              <MenuItem value="">Todos</MenuItem>
              <MenuItem value="PRODUCTIVE">Productivo</MenuItem>
              <MenuItem value="NON_PRODUCTIVE">No productivo</MenuItem>
            </TextField>
          </Grid>
          <Grid item xs={6} sm={2}>
            <TextField
              select
              label="Estado operativo"
              fullWidth
              size="small"
              value={status}
              onChange={(e) => {
                setPage(0);
                setStatus(e.target.value);
              }}
            >
              <MenuItem value="">Todos</MenuItem>
              {['ACTIVE', 'REVOKED'].map((s) => (
                <MenuItem key={s} value={s}>
                  {statusLabel(s)}
                </MenuItem>
              ))}
            </TextField>
          </Grid>
        </Grid>
      </Paper>

      <Paper variant="outlined">
        <TableContainer>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>Nombre</TableCell>
                <TableCell>Aplicación(es)</TableCell>
                <TableCell>Ambiente</TableCell>
                <TableCell>Equipo</TableCell>
                <TableCell>Vencimiento</TableCell>
                <TableCell>Días</TableCell>
                <TableCell>Estado</TableCell>
                <TableCell align="right">Acciones</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((c) => (
                <TableRow key={c.id} hover>
                  <TableCell>
                    <Link component={RouterLink} to={`/certificates/${c.id}`}>
                      {c.name}
                    </Link>
                    {c.alias && (
                      <Typography variant="caption" color="text.secondary" display="block">
                        {c.alias}
                      </Typography>
                    )}
                  </TableCell>
                  <TableCell>{c.applications.map((a) => a.name).join(', ') || '-'}</TableCell>
                  <TableCell>
                    {c.environmentName}
                    <Chip
                      size="small"
                      variant="outlined"
                      color={productiveEnvIds.has(c.environmentId) ? 'primary' : 'default'}
                      label={productiveEnvIds.has(c.environmentId) ? 'Productivo' : 'No productivo'}
                      sx={{ ml: 1 }}
                    />
                  </TableCell>
                  <TableCell>{c.teamName || '-'}</TableCell>
                  <TableCell>{c.expirationDate}</TableCell>
                  <TableCell>{c.daysRemaining}</TableCell>
                  <TableCell>
                    <SemaphoreChip status={c.semaphoreStatus} />
                  </TableCell>
                  <TableCell align="right">
                    <Tooltip title="Ver dependencias">
                      <IconButton size="small" component={RouterLink} to={`/graph/certificate/${c.id}`}>
                        <AccountTreeIcon fontSize="small" />
                      </IconButton>
                    </Tooltip>
                    {canWrite && canModifyAsset(isAdmin, myTeam?.id, c.teamId) && (
                      <Tooltip title="Editar">
                        <IconButton
                          size="small"
                          onClick={() => {
                            setEditing(c);
                            setDialogOpen(true);
                          }}
                        >
                          <EditIcon fontSize="small" />
                        </IconButton>
                      </Tooltip>
                    )}
                    {canDelete && (
                      <Tooltip title="Eliminar">
                        <IconButton size="small" onClick={() => handleDelete(c.id)}>
                          <DeleteIcon fontSize="small" />
                        </IconButton>
                      </Tooltip>
                    )}
                  </TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && (
                <TableRow>
                  <TableCell colSpan={8} align="center">
                    No se encontraron certificados.
                  </TableCell>
                </TableRow>
              )}
            </TableBody>
          </Table>
        </TableContainer>
        <TablePagination
          component="div"
          count={total}
          page={page}
          onPageChange={(_, p) => setPage(p)}
          rowsPerPage={size}
          onRowsPerPageChange={(e) => {
            setSize(Number(e.target.value));
            setPage(0);
          }}
        />
      </Paper>

      <CertificateFormDialog
        open={dialogOpen}
        onClose={() => setDialogOpen(false)}
        onSaved={() => {
          setDialogOpen(false);
          load();
        }}
        certificate={editing}
        environments={environments}
        certificateTypes={certificateTypes}
        teams={teams}
      />

      {isAdmin && (
        <CertificateImportDialog
          open={importDialogOpen}
          onClose={() => setImportDialogOpen(false)}
          onImported={load}
        />
      )}
    </Box>
  );
}
