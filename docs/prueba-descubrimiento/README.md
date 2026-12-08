# Prueba del descubrimiento con varios certificados

Levanta 5 servidores TLS en tu PC, cada uno con un certificado que vence en
una fecha distinta, para comprobar que un solo escaneo los registra todos con
el color correcto del semáforo.

| Puerto | Certificado | Vence en | Semáforo esperado |
|---|---|---|---|
| 8451 | `lote-verde.prueba.local` | 200 días | Verde |
| 8452 | `lote-amarillo.prueba.local` | 60 días | Amarillo |
| 8453 | `lote-naranja.prueba.local` | 15 días | Naranja |
| 8454 | `lote-rojo.prueba.local` | 3 días | Rojo |
| 8455 | `lote-vencido.prueba.local` | hace 10 días | Vencido |

Requiere Windows PowerShell y OpenSSL 3.4 o superior (incluido en Git para Windows).

## Pasos

1. Con CSLM corriendo, desde la raíz del repo:
   ```powershell
   .\docs\prueba-descubrimiento\iniciar.ps1
   ```
2. En CSLM → **Descubrimiento** → **Nuevo objetivo**:
   - Hosts: `127.0.0.1`
   - Puertos: `8451, 8452, 8453, 8454, 8455`
   - Modo: **Automático**, con cualquier ambiente, equipo y aplicación.
3. Pulsa **Escanear ahora**. Debe decir *5 registrados, 0 errores*.
4. En **Certificados**, busca `lote`: aparecen los 5, cada uno con su color.
5. Escanea otra vez: debe decir *0 registrados, 5 ya en inventario* (no duplica).
6. Al terminar:
   ```powershell
   .\docs\prueba-descubrimiento\detener.ps1
   ```

Para probar la **bandeja** usa un objetivo en modo **Revisión**: los 5 quedan
pendientes y se aprueban en lote. Si ya estaban registrados, ejecuta
`detener.ps1` e `iniciar.ps1` para generar certificados nuevos.
