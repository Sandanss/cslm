import { useEffect, useState, type FormEvent } from 'react';
import { Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Box, Button, Divider, Paper, TextField, Typography } from '@mui/material';
import { useAuth } from '../contexts/AuthContext';
import { API_BASE_URL, errorMessage } from '../api/client';
import { getAuthConfig } from '../api/endpoints';
import logo from '../assets/logo.png'

// The browser must navigate to the backend's own OAuth2 endpoint (a real page load,
// not an axios call) - API_BASE_URL is normally just "/api" (proxied), so strip that
// suffix to get the backend's origin/prefix on its own.
const BACKEND_BASE_URL = API_BASE_URL.replace(/\/api\/?$/, '');

export default function LoginPage() {
  const { isAuthenticated, login } = useAuth();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [googleSsoEnabled, setGoogleSsoEnabled] = useState(false);

  useEffect(() => {
    getAuthConfig()
      .then((config) => setGoogleSsoEnabled(config.googleSsoEnabled))
      .catch(() => setGoogleSsoEnabled(false));
    if (searchParams.get('ssoError')) {
      setError('No se pudo completar el inicio de sesión con Google. Intentá de nuevo.');
    }
  }, [searchParams]);

  if (isAuthenticated) {
    return <Navigate to="/" replace />;
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setLoading(true);
    try {
      await login(username, password);
      navigate('/');
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }

  return (
    <Box
      sx={{
        height: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        bgcolor: '#f4f6f8',
      }}
    >
      <Paper elevation={3} sx={{ p: 4, width: 380 }}>
        <Typography variant="h5" fontWeight={700} color="primary" gutterBottom>
          CSLM
        </Typography>
        <Box
            component="img"
            src={logo}
            alt="Logo"
            sx={{
              height: 40,
              mr: 2,
              display: 'block'
            }}
        />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
          Gestor del Ciclo de Vida de Certificados y Secretos
        </Typography>
        <form onSubmit={handleSubmit}>
          <TextField
            label="Usuario"
            fullWidth
            margin="normal"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            autoFocus
          />
          <TextField
            label="Contraseña"
            type="password"
            fullWidth
            margin="normal"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
          {error && (
            <Alert severity="error" sx={{ mt: 2 }}>
              {error}
            </Alert>
          )}
          <Button type="submit" variant="contained" fullWidth size="large" sx={{ mt: 3 }} disabled={loading}>
            {loading ? 'Ingresando...' : 'Iniciar sesión'}
          </Button>
        </form>
        {googleSsoEnabled && (
          <>
            <Divider sx={{ my: 2 }}>o</Divider>
            <Button
              variant="outlined"
              fullWidth
              size="large"
              component="a"
              href={`${BACKEND_BASE_URL}/oauth2/authorization/google`}
            >
              Iniciar sesión con Google
            </Button>
          </>
        )}
        <Typography variant="caption" color="text.secondary" sx={{ mt: 2, display: 'block' }}>
          Usuarios de prueba: admin / Admin123!, operator / Operator123!, viewer / Viewer123!
        </Typography>
      </Paper>
    </Box>
  );
}
