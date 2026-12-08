# Prueba del descubrimiento por red con varios certificados a la vez.
#
# Crea 5 certificados autofirmados (uno por color del semaforo) y levanta un
# servidor TLS por cada uno en 127.0.0.1, puertos 8451 a 8455. Los archivos
# generados quedan en %TEMP%\cslm-prueba-descubrimiento (no en el repo).
# Detener con detener.ps1. Requiere OpenSSL (viene con Git para Windows).
$ErrorActionPreference = 'Continue'

$openssl = (Get-Command openssl -ErrorAction SilentlyContinue).Source
if (-not $openssl) { $openssl = 'C:\Program Files\Git\mingw64\bin\openssl.exe' }
if (-not (Test-Path $openssl)) { throw 'No se encontro OpenSSL. Instale Git para Windows o agregue openssl al PATH.' }

$dir = Join-Path $env:TEMP 'cslm-prueba-descubrimiento'
New-Item -ItemType Directory -Force $dir | Out-Null
$pidFile = Join-Path $dir 'pids.txt'
if (Test-Path $pidFile) { throw 'Ya hay servidores de prueba corriendo. Ejecute detener.ps1 primero.' }

$hoy = Get-Date
$certs = @(
    @{ Port = 8451; Name = 'lote-verde.prueba.local';    Days = 200 },
    @{ Port = 8452; Name = 'lote-amarillo.prueba.local'; Days = 60 },
    @{ Port = 8453; Name = 'lote-naranja.prueba.local';  Days = 15 },
    @{ Port = 8454; Name = 'lote-rojo.prueba.local';     Days = 3 },
    @{ Port = 8455; Name = 'lote-vencido.prueba.local';  Days = -10 }
)

$pids = @()
foreach ($c in $certs) {
    $key = Join-Path $dir "$($c.Port).key"
    $crt = Join-Path $dir "$($c.Port).crt"
    $notBefore = $hoy.AddDays(-30).ToUniversalTime().ToString('yyyyMMddHHmmss') + 'Z'
    $notAfter = $hoy.AddDays($c.Days).ToUniversalTime().ToString('yyyyMMddHHmmss') + 'Z'
    & $openssl req -quiet -x509 -newkey rsa:2048 -nodes -keyout $key -out $crt `
        -subj "/CN=$($c.Name)" -not_before $notBefore -not_after $notAfter 2>$null
    if ($LASTEXITCODE -ne 0) { throw "No se pudo crear el certificado $($c.Name) (se requiere OpenSSL 3.4 o superior)." }
    $p = Start-Process -FilePath $openssl -WorkingDirectory $dir -WindowStyle Hidden -PassThru `
        -ArgumentList @('s_server', '-accept', "$($c.Port)", '-cert', $crt, '-key', $key, '-www', '-quiet')
    $pids += $p.Id
    "{0,-28} puerto {1}  vence {2:yyyy-MM-dd} ({3} dias)" -f $c.Name, $c.Port, $hoy.AddDays($c.Days), $c.Days
}
$pids | Set-Content $pidFile
''
'Listo. En CSLM cree un objetivo con hosts 127.0.0.1 y puertos 8451, 8452, 8453, 8454, 8455.'
