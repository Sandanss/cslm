import { useState, type ChangeEvent } from 'react';
import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import { importCertificates } from '../api/endpoints';
import { errorMessage } from '../api/client';
import type { BulkImportResult } from '../types';

interface Props {
  open: boolean;
  onClose: () => void;
  onImported: () => void;
}

export default function CertificateImportDialog({ open, onClose, onImported }: Props) {
  const [file, setFile] = useState<File | null>(null);
  const [importing, setImporting] = useState(false);
  const [result, setResult] = useState<BulkImportResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  function reset() {
    setFile(null);
    setResult(null);
    setError(null);
  }

  function handleClose() {
    reset();
    onClose();
  }

  function handleFileSelected(e: ChangeEvent<HTMLInputElement>) {
    setResult(null);
    setError(null);
    setFile(e.target.files?.[0] ?? null);
  }

  async function handleImport() {
    if (!file) return;
    setImporting(true);
    setError(null);
    try {
      const response = await importCertificates(file);
      setResult(response);
      if (response.success) {
        onImported();
      }
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setImporting(false);
    }
  }

  return (
    <Dialog open={open} onClose={handleClose} maxWidth="md" fullWidth>
      <DialogTitle>Importar certificados desde Excel</DialogTitle>
      <DialogContent dividers>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Use la plantilla CSLM_Plantilla_Carga_Certificados.xlsx (hojas "Certificados" y
          "Certificados_Aplicaciones"). O todo el archivo se importa, o nada se importa: si hay algún
          error, corríjalo en el Excel y vuelva a subirlo.
        </Typography>

        {error && (
          <Alert severity="error" sx={{ mb: 2 }}>
            {error}
          </Alert>
        )}

        <Button variant="outlined" component="label" startIcon={<UploadFileIcon />} disabled={importing}>
          {file ? file.name : 'Elegir archivo .xlsx'}
          <input
            type="file"
            hidden
            accept=".xlsx"
            onChange={handleFileSelected}
          />
        </Button>

        {result && !result.success && (
          <Alert severity="error" sx={{ mt: 2 }}>
            El archivo tiene {result.errors.length} error(es). No se importó ningún certificado.
          </Alert>
        )}
        {result && !result.success && (
          <Box sx={{ mt: 2, maxHeight: 320, overflow: 'auto' }}>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Hoja</TableCell>
                  <TableCell>Fila</TableCell>
                  <TableCell>Problema</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {result.errors.map((e, i) => (
                  <TableRow key={i}>
                    <TableCell>{e.sheet}</TableCell>
                    <TableCell>{e.rowNumber}</TableCell>
                    <TableCell>{e.message}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        )}
        {result && result.success && (
          <Alert severity="success" sx={{ mt: 2 }}>
            Importación exitosa: {result.certificatesCreated} certificado(s) y{' '}
            {result.applicationLinksCreated} vínculo(s) a aplicaciones creados.
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={handleClose}>{result?.success ? 'Cerrar' : 'Cancelar'}</Button>
        {!result?.success && (
          <Button variant="contained" onClick={handleImport} disabled={!file || importing}>
            {importing ? 'Importando...' : 'Importar'}
          </Button>
        )}
      </DialogActions>
    </Dialog>
  );
}
