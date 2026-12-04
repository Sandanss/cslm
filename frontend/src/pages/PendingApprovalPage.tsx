import { Box, Button, Paper, Typography } from '@mui/material';
import { useAuth } from '../contexts/AuthContext';

/**
 * Shown instead of the app shell for a user who's authenticated (via Google SSO) but has
 * no role yet - see AuthContext.isPendingApproval and App.tsx's ProtectedLayout. The
 * backend already refuses every API call for such a token (JwtAuthFilter), this is just
 * telling the person why, instead of silently failing or bouncing them back to /login.
 */
export default function PendingApprovalPage() {
  const { username, logout } = useAuth();

  return (
    <Box sx={{ height: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center', bgcolor: '#f4f6f8' }}>
      <Paper elevation={3} sx={{ p: 4, width: 420, textAlign: 'center' }}>
        <Typography variant="h5" fontWeight={700} color="primary" gutterBottom>
          Cuenta pendiente de aprobación
        </Typography>
        <Typography variant="body1" sx={{ mb: 2 }}>
          Tu cuenta ({username}) ya fue creada con tu cuenta de Google, pero todavía no tenés
          un rol asignado.
        </Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
          Pedile a un administrador de CSLM que te asigne un rol desde Administración →
          Usuarios. Una vez asignado, volvé a iniciar sesión para que tome efecto.
        </Typography>
        <Button variant="contained" onClick={logout}>
          Cerrar sesión
        </Button>
      </Paper>
    </Box>
  );
}
