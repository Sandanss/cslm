import { useEffect, useState } from 'react';
import {
  Box,
  Grid,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TablePagination,
  TableRow,
  TextField,
  Typography,
} from '@mui/material';
import { listAuditLog } from '../api/endpoints';
import type { AuditLogEntry } from '../types';

export default function AuditLogPage() {
  const [rows, setRows] = useState<AuditLogEntry[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  const [entityName, setEntityName] = useState('');
  const [entityId, setEntityId] = useState('');

  // The API only filters when BOTH entityName and entityId are given - with just one of
  // them it returns the unfiltered log, so only pass them together.
  const filterActive = entityName.trim() !== '' && entityId.trim() !== '';

  useEffect(() => {
    listAuditLog({
      entityName: filterActive ? entityName.trim() : undefined,
      entityId: filterActive ? entityId.trim() : undefined,
      page,
      size,
    }).then((p) => {
      setRows(p.content);
      setTotal(p.totalElements);
    });
  }, [page, size, filterActive, entityName, entityId]);

  return (
    <Box>
      <Typography variant="h4" fontWeight={700} gutterBottom>
        Auditoría
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Registro de quién creó, modificó o eliminó cada certificado, secreto, aplicación o
        usuario, y cuándo.
      </Typography>

      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Grid container spacing={2}>
          <Grid item xs={12} sm={4}>
            <TextField
              label="Entidad (ej: Certificate, Secret, User)"
              fullWidth
              size="small"
              value={entityName}
              onChange={(e) => {
                setPage(0);
                setEntityName(e.target.value);
              }}
            />
          </Grid>
          <Grid item xs={12} sm={4}>
            <TextField
              label="ID de la entidad"
              fullWidth
              size="small"
              value={entityId}
              onChange={(e) => {
                setPage(0);
                setEntityId(e.target.value);
              }}
            />
          </Grid>
          <Grid item xs={12} sm={4}>
            <Typography variant="caption" color="text.secondary">
              Complete ambos campos para filtrar por un registro puntual; déjelos vacíos para
              ver todo el histórico.
            </Typography>
          </Grid>
        </Grid>
      </Paper>

      <Paper variant="outlined">
        <TableContainer>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>Fecha</TableCell>
                <TableCell>Usuario</TableCell>
                <TableCell>Acción</TableCell>
                <TableCell>Entidad</TableCell>
                <TableCell>ID</TableCell>
                <TableCell>Campo</TableCell>
                <TableCell>Valor anterior</TableCell>
                <TableCell>Valor nuevo</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((a) => (
                <TableRow key={a.id} hover>
                  <TableCell>{new Date(a.timestamp).toLocaleString('es')}</TableCell>
                  <TableCell>{a.username}</TableCell>
                  <TableCell>{a.action}</TableCell>
                  <TableCell>{a.entityName}</TableCell>
                  <TableCell>{a.entityId || '-'}</TableCell>
                  <TableCell>{a.fieldName || '-'}</TableCell>
                  <TableCell>{a.oldValue ?? '-'}</TableCell>
                  <TableCell>{a.newValue ?? '-'}</TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && (
                <TableRow>
                  <TableCell colSpan={8} align="center">
                    No hay registros de auditoría para mostrar.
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
    </Box>
  );
}
