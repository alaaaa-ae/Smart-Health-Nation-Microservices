$ErrorActionPreference = "Stop"
$portalDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = (Resolve-Path (Join-Path $portalDir "..\..")).Path
$envFile = Join-Path $portalDir "g5.env.local"
$baseCompose = Join-Path $portalDir "docker-compose.g5-local.yml"
$fhirCompose = Join-Path $portalDir "docker-compose.g5-fhir-local.yml"

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Create g5.env.local from g5.env.example first."
}
$mysqlPasswordLine = Get-Content -LiteralPath $envFile | Where-Object { $_ -match '^G5_MYSQL_ROOT_PASSWORD=' } | Select-Object -First 1
if (-not $mysqlPasswordLine) {
    throw "G5_MYSQL_ROOT_PASSWORD is missing from g5.env.local."
}
$env:DATABASE_PASSWORD = $mysqlPasswordLine.Substring("G5_MYSQL_ROOT_PASSWORD=".Length)

Push-Location $portalDir
try {
    & (Join-Path $repoRoot "ms-medical-scribe\frontend-integration\build-portal.ps1")
    if ($LASTEXITCODE -ne 0) { throw "Could not build the Medical Scribe portal resources (exit code $LASTEXITCODE)." }
    Set-Location $portalDir

    # PowerShell can promote Docker's stderr warnings (for example Compose's harmless
    # orphan-container warning) to terminating errors when ErrorActionPreference is Stop.
    # Merge stderr into captured output, then decide from Docker's actual exit code.
    $savedErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $composeOutput = & docker compose --env-file $envFile -f $baseCompose -f $fhirCompose up -d mysql mailpit 2>&1
        $composeExitCode = $LASTEXITCODE
    }
    finally { $ErrorActionPreference = $savedErrorActionPreference }
    $composeOutput | ForEach-Object { Write-Host $_ }
    if ($composeExitCode -ne 0) { throw "Could not start the isolated G5 MySQL and Mailpit services (docker compose exit code $composeExitCode)." }

    $savedErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $composeOutput = & docker compose --env-file $envFile -f $baseCompose -f $fhirCompose stop portal 2>&1
        $composeExitCode = $LASTEXITCODE
    }
    finally { $ErrorActionPreference = $savedErrorActionPreference }
    $composeOutput | ForEach-Object { Write-Host $_ }
    if ($composeExitCode -ne 0) { throw "Could not stop the G5 portal container (docker compose exit code $composeExitCode)." }

    $env:SPRING_PROFILES_ACTIVE = "local"
    $env:APP_AUTH_MODE = "oidc"
    $env:APP_G4_MODE = "fhir"
    $env:APP_EXCHANGE_CONSENT_ENABLED = "true"
    if (-not $env:APP_EXCHANGE_EMERGENCY_ENABLED) { $env:APP_EXCHANGE_EMERGENCY_ENABLED = "true" }
    if (-not $env:APP_G4_EMERGENCY_SUPPORTED) { $env:APP_G4_EMERGENCY_SUPPORTED = "true" }
    $env:G1_ISSUER_URI = "http://localhost:8001"
    $env:G1_JWKS_URI = "http://localhost:8001/oauth2/jwks"
    $env:G1_AUDIENCE = "platform-api"
    $env:G1_AUTHORIZATION_ENDPOINT = "http://localhost:8001/oauth2/authorize"
    $env:G1_TOKEN_ENDPOINT = "http://localhost:8001/oauth2/token"
    $env:G1_REVOCATION_ENDPOINT = "http://localhost:8001/oauth2/revoke"
    $env:G1_CLIENT_ID = "g1-portal"
    $env:G1_REDIRECT_URI = "http://localhost:8013/oauth2/callback"
    # G5 runs on the Windows host while G4 is published by Docker; use IPv4 explicitly
    # to avoid localhost resolving to ::1 on Windows installations with mixed bindings.
    $env:G4_BASE_URL = "http://127.0.0.1:8012/fhir/v1/mdp"
    # Both demo hospitals are listed; the portal hides the doctor's active hospital, so Amine
    # (active at CHU-RAB-01) is offered HOP-RAB-02 as source without changing establishment.
    if (-not $env:G5_FHIR_SOURCE_HOSPITAL_IDS) { $env:G5_FHIR_SOURCE_HOSPITAL_IDS = "CHU-RAB-01,HOP-RAB-02" }
    $env:APP_EXCHANGE_HOSPITAL_IDS = $env:G5_FHIR_SOURCE_HOSPITAL_IDS
    $env:APP_EXCHANGE_DOCUMENT_CATEGORIES = "lab_report,imaging,ordonnance_pdf,compte_rendu_pdf,other"
    $env:APP_EXCHANGE_PUBLIC_BASE_URL = "http://localhost:8013"
    $env:APP_EXCHANGE_MAIL_FROM = "no-reply@smart-health.test"
    $env:SMTP_HOST = "localhost"
    $env:SMTP_PORT = "1025"
    $env:SMTP_AUTH = "false"
    $env:SMTP_STARTTLS = "false"
    $env:DATABASE_URL = "jdbc:mysql://localhost:3308/exchange_db?useUnicode=true&serverTimezone=UTC"
    $env:DATABASE_USERNAME = "root"

    Set-Location $repoRoot
    $savedErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        & .\api-gateway\mvnw.cmd -f ms-health-data-exchange\p1-portal\pom.xml spring-boot:run
        $mavenExitCode = $LASTEXITCODE
    }
    finally { $ErrorActionPreference = $savedErrorActionPreference }
    if ($mavenExitCode -ne 0) { throw "G5 stopped with an error (Maven exit code $mavenExitCode)." }
}
finally {
    Pop-Location
}
