# Detiene los servidores de prueba que levanto iniciar.ps1 y borra los
# certificados generados.
$dir = Join-Path $env:TEMP 'cslm-prueba-descubrimiento'
$pidFile = Join-Path $dir 'pids.txt'
if (Test-Path $pidFile) {
    Get-Content $pidFile | ForEach-Object { Stop-Process -Id ([int]$_) -Force -ErrorAction SilentlyContinue }
}
Start-Sleep -Milliseconds 500
if (Test-Path $dir) { Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue }
'Servidores de prueba detenidos.'
