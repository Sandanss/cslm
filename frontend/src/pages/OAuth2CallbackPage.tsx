import { useEffect, useRef } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Box, CircularProgress, Paper, Typography } from '@mui/material';
import { useAuth } from '../contexts/AuthContext';

/**
 * Where Google SSO lands the browser after a successful login - see
 * GoogleOAuth2LoginSuccessHandler on the backend, which redirects here with ?token=...
 * since the backend has no other way to hand a token to an SPA.
 */
export default function OAuth2CallbackPage() {
  const [searchParams] = useSearchParams();
  const { loginWithToken } = useAuth();
  const navigate = useNavigate();
  const handled = useRef(false);

  useEffect(() => {
    if (handled.current) return;
    handled.current = true;

    const token = searchParams.get('token');
    if (!token) {
      navigate('/login?ssoError=1', { replace: true });
      return;
    }
    try {
      loginWithToken(token);
      navigate('/', { replace: true });
    } catch {
      navigate('/login?ssoError=1', { replace: true });
    }
  }, [searchParams, loginWithToken, navigate]);

  return (
    <Box sx={{ height: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center', bgcolor: '#f4f6f8' }}>
      <Paper elevation={3} sx={{ p: 4, width: 380, textAlign: 'center' }}>
        <CircularProgress sx={{ mb: 2 }} />
        <Typography variant="body1">Completando el inicio de sesión con Google...</Typography>
        <Alert severity="info" sx={{ mt: 2 }}>
          Si esta pantalla no avanza, volvé a intentar desde la pantalla de inicio de sesión.
        </Alert>
      </Paper>
    </Box>
  );
}
