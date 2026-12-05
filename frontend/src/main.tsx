/*
 * CSLM - Certificate & Secret Lifecycle Manager
 * Copyright (C) 2026  Daniel Saavedra <daniel.saavedra.fon@gmail.com>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
import 'reflect-metadata';
import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import CssBaseline from '@mui/material/CssBaseline';
import { ThemeProvider, createTheme } from '@mui/material/styles';
import { esES } from '@mui/material/locale';
import App from './App';
import { AuthProvider } from './contexts/AuthContext';

const theme = createTheme(
  {
    palette: {
      // Davivienda-style red
      primary: { main: '#E1251B', dark: '#B01710', light: '#F0554B', contrastText: '#ffffff' },
      secondary: { main: '#4A4A4A', dark: '#333333', light: '#6E6E6E', contrastText: '#ffffff' },
    },
    components: {
      // Links use a neutral dark tone instead of the red primary color
      MuiLink: {
        defaultProps: { color: '#1f3a5f', underline: 'hover' },
        styleOverrides: {
          root: {
            color: '#1f3a5f',
            textDecorationColor: 'rgba(31, 58, 95, 0.4)',
            '&:hover': { color: '#12253d' },
          },
        },
      },
      MuiCssBaseline: {
        styleOverrides: {
          'a:not([class])': {
            color: '#1f3a5f',
            textDecorationColor: 'rgba(31, 58, 95, 0.4)',
          },
        },
      },
    },
  },
  esES
);

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <ThemeProvider theme={theme}>
      <CssBaseline />
      <BrowserRouter>
        <AuthProvider>
          <App />
        </AuthProvider>
      </BrowserRouter>
    </ThemeProvider>
  </React.StrictMode>
);
