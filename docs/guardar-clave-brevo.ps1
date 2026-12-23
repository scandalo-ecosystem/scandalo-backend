# Guarda en .env.secretos la clave de Brevo que esta copiada en el portapapeles (AN-3).
# No la muestra ni la manda a ningun lado, y al terminar vacia el portapapeles.
param(
    [string]$Archivo = (Join-Path $PSScriptRoot '..\.env.secretos'),
    [string]$Valor = (Get-Clipboard -Raw),
    [string]$Remitente
)
$ErrorActionPreference = 'Stop'
$clave = "$Valor".Trim()
if ($clave -notmatch '^xkeysib-[A-Za-z0-9-]{20,}$') {
    Write-Host 'Lo copiado no es una clave API de Brevo. Copiala de nuevo en Brevo y repeti el comando.' -ForegroundColor Yellow
    exit 1
}
if ((Test-Path $Archivo) -and (Select-String -Path $Archivo -Pattern '^\s*(BREVO_API_KEY|CORREO_REMITENTE)\s*=\s*\S' -Quiet)) {
    Write-Host 'El archivo ya tiene datos de Brevo. No se cambio nada.' -ForegroundColor Yellow
    exit 1
}
while ($Remitente -notmatch '^[^@\s]+@[^@\s]+\.[^@\s]+$') {
    $Remitente = (Read-Host 'Escribi el correo de tu cuenta de Brevo y apreta Enter').Trim()
}
$texto = "`r`nBREVO_API_KEY=$clave`r`nCORREO_REMITENTE=$Remitente`r`n"
[IO.File]::AppendAllText([IO.Path]::GetFullPath($Archivo), $texto, (New-Object Text.UTF8Encoding $false))
if (-not $PSBoundParameters.ContainsKey('Valor')) { Set-Clipboard -Value ' ' }
Write-Host 'Listo: la clave quedo guardada.' -ForegroundColor Green
