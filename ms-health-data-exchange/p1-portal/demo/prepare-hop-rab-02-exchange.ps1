<#
.SYNOPSIS
  Prepares the fictitious Health Data Exchange source data for Salma Alaoui (INS-0000000001) at HOP-RAB-02,
  through G4's official FHIR API and real G1 logins (authorization code + PKCE, CIN + one-time code).

.DESCRIPTION
  Each step checks G4 first and creates only what is missing, so it can be re-run safely. A creation whose
  answer is lost (network error) is never retried automatically: re-run the same step, it will find it.
  Tokens stay in memory: they are never printed or written to disk.

  -Step Status        any MEDECIN or RECEPTIONNISTE token: shows what exists at HOP-RAB-02 (read only)
  -Step Encounter     RECEPTIONNISTE active at HOP-RAB-02: creates the stay if missing, then assigns the doctor
  -Step Document      the assigned MEDECIN active at HOP-RAB-02: uploads the demo PDF and its DocumentReference

  Use a private browser window for each login, so an existing G1 session (Amine) is not reused.
#>
param(
    [Parameter(Mandatory)] [ValidateSet("Status", "Encounter", "Document", "NewStay")] [string] $Step,
    [string] $StayHospital = "CHU-RAB-01",
    [ValidateRange(1, 3)] [int] $Count = 1,
    [string] $DoctorInpe,
    [string] $DoctorNom,
    [string] $DoctorPrenom,
    [string] $G1 = "http://localhost:8001",
    [string] $G4 = "http://127.0.0.1:8012/fhir/v1/mdp",
    [string] $ClientId = "platform-dev-client",
    [string] $RedirectUri = "http://localhost:3000/callback"
)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Net.Http, System.Web

$Hospital = "HOP-RAB-02"
$PatientId = "pat-001"
$PatientIns = "INS-0000000001"
$FileName = "bilan-demo-fictif-salma-hop-rab-02.pdf"
$DocDescription = "Bilan biologique FICTIF - demonstration Health Data Exchange"

function ConvertTo-Base64Url([byte[]] $bytes) { [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_') }

function Get-JwtClaims([string] $jwt) {
    $p = $jwt.Split('.')[1].Replace('-', '+').Replace('_', '/')
    switch ($p.Length % 4) { 2 { $p += '==' } 3 { $p += '=' } }
    [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($p)) | ConvertFrom-Json
}

function Get-G1Token([string] $expectedRole, [string] $hospital = $Hospital) {
    $secret = $env:G1_DEV_CLIENT_SECRET
    if (-not $secret) {
        $secure = Read-Host "Secret du client $ClientId (non affiche)" -AsSecureString
        $secret = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
    }
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $buf = New-Object byte[] 32; $rng.GetBytes($buf); $verifier = ConvertTo-Base64Url $buf
    $rng.GetBytes($buf); $state = ConvertTo-Base64Url $buf
    $challenge = ConvertTo-Base64Url ([Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::ASCII.GetBytes($verifier)))
    $url = "$G1/oauth2/authorize?response_type=code&client_id=$ClientId&scope=openid%20profile" +
        "&redirect_uri=$([Uri]::EscapeDataString($RedirectUri))&code_challenge=$challenge&code_challenge_method=S256" +
        "&state=$state&etablissement_id=$hospital"
    $listener = New-Object Net.HttpListener
    $listener.Prefixes.Add("http://localhost:3000/")
    $listener.Start()
    try {
        Write-Host "`nConnectez-vous comme $expectedRole affecte a $hospital, dans une fenetre PRIVEE :`n$url`n"
        $ctx = $listener.GetContext()
        $q = [Web.HttpUtility]::ParseQueryString($ctx.Request.Url.Query)
        $html = [Text.Encoding]::UTF8.GetBytes("<html><body>Connexion recue, vous pouvez fermer cet onglet.</body></html>")
        $ctx.Response.ContentType = "text/html; charset=utf-8"; $ctx.Response.OutputStream.Write($html, 0, $html.Length); $ctx.Response.Close()
    } finally { $listener.Stop() }
    if ($q["state"] -ne $state) { throw "Etat OAuth inattendu : connexion abandonnee." }
    if (-not $q["code"]) { throw "G1 n'a pas renvoye de code : $($q['error'])" }
    $basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${ClientId}:$secret"))
    $resp = Invoke-RestMethod -Method Post -Uri "$G1/oauth2/token" -Headers @{ Authorization = "Basic $basic" } -Body @{
        grant_type = "authorization_code"; code = $q["code"]; redirect_uri = $RedirectUri; code_verifier = $verifier }
    $token = $resp.access_token
    $c = Get-JwtClaims $token
    Write-Host "Connecte : roles=$($c.roles -join ',') etablissement_actif=$($c.etablissement_actif) inpe=$($c.inpe)"
    if ($c.roles -notcontains $expectedRole) { throw "Ce compte n'a pas le role $expectedRole." }
    if ($c.etablissement_actif -ne $hospital) { throw "Etablissement actif $($c.etablissement_actif), $hospital attendu : verifiez l'affectation G1." }
    [pscustomobject]@{ Token = $token; Claims = $c }
}

$http = New-Object Net.Http.HttpClient
$http.Timeout = [TimeSpan]::FromSeconds(30)

function Invoke-G4([string] $method, [string] $path, $token, [Net.Http.HttpContent] $content = $null, [switch] $Write) {
    $req = New-Object Net.Http.HttpRequestMessage([Net.Http.HttpMethod]::new($method), "$G4$path")
    $req.Headers.Authorization = New-Object Net.Http.Headers.AuthenticationHeaderValue("Bearer", $token)
    $req.Headers.Accept.ParseAdd("application/fhir+json")
    if ($content) { $req.Content = $content }
    try { $res = $http.SendAsync($req).GetAwaiter().GetResult() }
    catch {
        if ($Write) { throw "Reponse incertaine de G4 pour $method $path. Ne rien recreer : relancez -Step Status puis la meme etape." }
        throw
    }
    $body = $res.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    [pscustomobject]@{ Status = [int]$res.StatusCode; Json = $(if ($body -and $body.TrimStart().StartsWith('{')) { $body | ConvertFrom-Json } else { $null }); Raw = $body }
}

function New-FhirJson($obj) {
    $c = New-Object Net.Http.StringContent(($obj | ConvertTo-Json -Depth 10), [Text.Encoding]::UTF8)
    $c.Headers.ContentType = [Net.Http.Headers.MediaTypeHeaderValue]::Parse("application/fhir+json")
    $c
}

function Get-HopEncounters($token) {
    $r = Invoke-G4 GET "/Encounter?patient=$PatientId" $token
    if ($r.Status -ne 200) { throw "Lecture des sejours refusee ($($r.Status)) : $($r.Raw)" }
    @($r.Json.entry | ForEach-Object { $_.resource } | Where-Object {
        $_.serviceProvider.reference -eq "Organization/$Hospital" -and $_.status -ne "cancelled" })
}

function Get-HopDocuments($token, [string] $encounterId) {
    $r = Invoke-G4 GET "/DocumentReference?patient=$PatientId&type=lab_report" $token
    if ($r.Status -ne 200) { throw "Lecture des documents refusee ($($r.Status)) : $($r.Raw)" }
    @($r.Json.entry | ForEach-Object { $_.resource } | Where-Object {
        @($_.context.encounter | ForEach-Object { $_.reference }) -contains "Encounter/$encounterId" })
}

function Assert-Patient($token) {
    $r = Invoke-G4 GET "/Patient/$PatientId" $token
    if ($r.Status -ne 200 -or $r.Raw -notmatch [regex]::Escape($PatientIns)) { throw "Patient $PatientId / $PatientIns introuvable dans G4 ($($r.Status))." }
}

function New-DemoPdf {
    # A small but valid PDF 1.4 (one page, Helvetica), clearly marked as fictitious.
    $lines = @("DOCUMENT FICTIF - DEMONSTRATION UNIQUEMENT", "Hopital Avicenne Rabat (HOP-RAB-02)",
        "Patiente fictive : Salma Alaoui - INS-0000000001", "Bilan biologique (lab_report)",
        "Hemoglobine : 13.2 g/dL   Glycemie a jeun : 0.92 g/L", "Creatinine : 7.8 mg/L   Kaliemie : 4.1 mmol/L",
        "Aucune donnee medicale reelle.")
    $text = "BT /F1 12 Tf 60 780 Td 16 TL " + (($lines | ForEach-Object { "(" + $_ + ") Tj T*" }) -join " ") + " ET"
    $objs = @("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
        "<< /Length $($text.Length) >>`nstream`n$text`nendstream", "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    $sb = New-Object Text.StringBuilder; [void]$sb.Append("%PDF-1.4`n"); $offsets = @()
    for ($i = 0; $i -lt $objs.Count; $i++) { $offsets += $sb.Length; [void]$sb.Append("$($i + 1) 0 obj`n$($objs[$i])`nendobj`n") }
    $xref = $sb.Length
    [void]$sb.Append("xref`n0 $($objs.Count + 1)`n0000000000 65535 f `n")
    $offsets | ForEach-Object { [void]$sb.Append(("{0:D10} 00000 n `n" -f $_)) }
    [void]$sb.Append("trailer`n<< /Size $($objs.Count + 1) /Root 1 0 R >>`nstartxref`n$xref`n%%EOF`n")
    [Text.Encoding]::ASCII.GetBytes($sb.ToString())
}

switch ($Step) {
    "NewStay" {
        # Always creates NEW stays (one per -Count) for the discharge demo; never touches existing ones.
        if ($DoctorInpe -notmatch '^INPE\d{9}$' -or -not $DoctorNom -or -not $DoctorPrenom) {
            throw "Indiquez -DoctorInpe -DoctorNom -DoctorPrenom du medecin affecte a $StayHospital." }
        $s = Get-G1Token "RECEPTIONNISTE" $StayHospital
        Assert-Patient $s.Token
        for ($i = 1; $i -le $Count; $i++) {
            $r = Invoke-G4 POST "/Encounter" $s.Token (New-FhirJson @{
                resourceType = "Encounter"; status = "in-progress"; class = @{ code = "IMP" }
                subject = @{ reference = "Patient/$PatientId" }
                period = @{ start = (Get-Date).ToString("yyyy-MM-ddTHH:mm:sszzz") }
                serviceProvider = @{ reference = "Organization/$StayHospital" } }) -Write
            if ($r.Status -ne 201) { throw "Creation du sejour refusee ($($r.Status)) : $($r.Raw)" }
            $id = $r.Json.id
            $r = Invoke-G4 PATCH "/Encounter/$id" $s.Token (New-FhirJson @{ resourceType = "Encounter"
                participant = @(@{ individual = @{ reference = "Practitioner/$DoctorInpe"; nom = $DoctorNom; prenom = $DoctorPrenom } }) }) -Write
            if ($r.Status -ne 200) { throw "Sejour $id cree mais association du medecin refusee ($($r.Status)) : $($r.Raw)" }
            Write-Host "NOUVEAU SEJOUR : $id ($StayHospital, medecin $DoctorInpe)"
        }
    }
    "Status" {
        $s = Get-G1Token "MEDECIN"
        Assert-Patient $s.Token
        $encs = @(Get-HopEncounters $s.Token)
        if (-not $encs) { Write-Host "Aucun sejour de Salma a $Hospital." }
        foreach ($e in $encs) {
            $doc = ($e.participant | ForEach-Object { $_.individual.reference }) -join ','
            Write-Host "Sejour $($e.id) status=$($e.status) medecin=$doc"
            Get-HopDocuments $s.Token $e.id | ForEach-Object { Write-Host "  DocumentReference $($_.id) : $($_.description)" }
        }
    }
    "Encounter" {
        if ($DoctorInpe -notmatch '^INPE\d{9}$' -or -not $DoctorNom -or -not $DoctorPrenom) {
            throw "Indiquez -DoctorInpe INPEnnnnnnnnn -DoctorNom -DoctorPrenom du medecin affecte a $Hospital." }
        $s = Get-G1Token "RECEPTIONNISTE"
        Assert-Patient $s.Token
        $encs = @(Get-HopEncounters $s.Token)
        if ($encs.Count -gt 1) { throw "Plusieurs sejours de Salma a $Hospital ($(($encs | % id) -join ',')) : choisissez-en un manuellement." }
        if ($encs.Count -eq 1) { $enc = $encs[0]; Write-Host "Sejour existant reutilise : $($enc.id)" }
        else {
            $r = Invoke-G4 POST "/Encounter" $s.Token (New-FhirJson @{
                resourceType = "Encounter"; status = "arrived"; class = @{ code = "AMB" }
                subject = @{ reference = "Patient/$PatientId" }
                period = @{ start = (Get-Date).ToString("yyyy-MM-ddTHH:mm:sszzz") }
                serviceProvider = @{ reference = "Organization/$Hospital" } }) -Write
            if ($r.Status -ne 201) { throw "Creation du sejour refusee ($($r.Status)) : $($r.Raw)" }
            $enc = $r.Json; Write-Host "Sejour cree : $($enc.id)"
        }
        $assigned = @($enc.participant | ForEach-Object { $_.individual.reference } | Where-Object { $_ })
        if ($assigned -contains "Practitioner/$DoctorInpe") { Write-Host "Medecin deja associe." }
        elseif ($assigned.Count -gt 0) { throw "Le sejour $($enc.id) a deja un autre medecin ($($assigned -join ',')) : rien n'est modifie." }
        else {
            $r = Invoke-G4 PATCH "/Encounter/$($enc.id)" $s.Token (New-FhirJson @{ resourceType = "Encounter"
                participant = @(@{ individual = @{ reference = "Practitioner/$DoctorInpe"; nom = $DoctorNom; prenom = $DoctorPrenom } }) }) -Write
            if ($r.Status -ne 200) { throw "Association du medecin refusee ($($r.Status)) : $($r.Raw)" }
            Write-Host "Medecin $DoctorInpe associe au sejour $($enc.id)."
        }
    }
    "Document" {
        $s = Get-G1Token "MEDECIN"
        Assert-Patient $s.Token
        $mine = @(@(Get-HopEncounters $s.Token) | Where-Object {
            @($_.participant | ForEach-Object { $_.individual.reference }) -contains "Practitioner/$($s.Claims.inpe)" })
        if ($mine.Count -ne 1) { throw "Il faut exactement un sejour de Salma a $Hospital associe a $($s.Claims.inpe) (trouve : $($mine.Count)). Lancez d'abord -Step Encounter." }
        $enc = $mine[0]
        $existing = @(Get-HopDocuments $s.Token $enc.id)
        if ($existing.Count -gt 0) { Write-Host "Document deja present ($($existing[0].id)) : rien a faire."; break }
        $key = "patient-$PatientId/consult-$($enc.id)/$FileName"
        $form = New-Object Net.Http.MultipartFormDataContent
        $pdf = New-Object Net.Http.ByteArrayContent(, (New-DemoPdf))
        $pdf.Headers.ContentType = [Net.Http.Headers.MediaTypeHeaderValue]::Parse("application/pdf")
        $form.Add($pdf, "file", $FileName)
        $form.Add((New-Object Net.Http.StringContent($PatientId)), "patient")
        $form.Add((New-Object Net.Http.StringContent($enc.id)), "encounter")
        $r = Invoke-G4 POST "/files" $s.Token $form -Write
        if ($r.Status -eq 201) { if ($r.Json.storage_key) { $key = $r.Json.storage_key }; Write-Host "PDF envoye dans G4/MinIO : $key" }
        elseif ($r.Status -eq 409) { Write-Host "PDF deja present dans MinIO (non reference) : reutilise." }
        else { throw "Envoi du PDF refuse ($($r.Status)) : $($r.Raw)" }
        $r = Invoke-G4 POST "/DocumentReference" $s.Token (New-FhirJson @{
            resourceType = "DocumentReference"; status = "current"
            type = @{ coding = @(@{ code = "lab_report" }) }
            subject = @{ reference = "Patient/$PatientId" }; description = $DocDescription
            content = @(@{ attachment = @{ contentType = "application/pdf"; url = "/fhir/v1/mdp/files/$key" } })
            context = @{ encounter = @(@{ reference = "Encounter/$($enc.id)" }) } }) -Write
        if ($r.Status -ne 201) { throw "DocumentReference refuse ($($r.Status)) : $($r.Raw)" }
        Write-Host "DocumentReference cree : $($r.Json.id) (sejour $($enc.id), $Hospital)."
    }
}
