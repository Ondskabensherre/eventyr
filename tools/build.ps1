# Builds build/libs/Eventyr.jar without Gradle: javac against the live server's own libraries
# (C:\MinecraftServer\Eventyr\libraries, which include paper-api 26.3 build 237), then packs classes, resources and
# content/ like build.gradle does. One build at a time (lock file), small heap so it never crowds the server PC.
#   powershell -File tools/build.ps1            full build -> build/libs/Eventyr.jar
#   powershell -File tools/build.ps1 -Check     compile only (no jar)
param([switch]$Check)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jdk = 'C:\MinecraftServer\jdk25\bin'
$libs = 'C:\MinecraftServer\Eventyr\libraries'
$lock = Join-Path $root 'build\.build.lock'
New-Item -ItemType Directory -Force (Join-Path $root 'build') | Out-Null

$fs = $null
for ($i = 0; $i -lt 600 -and -not $fs; $i++) {
    try { $fs = [IO.File]::Open($lock, 'OpenOrCreate', 'ReadWrite', 'None') } catch { Start-Sleep -Milliseconds 500 }
}
if (-not $fs) { Write-Error 'another build holds build/.build.lock for 5 minutes'; exit 2 }
try {
    $classes = Join-Path $root 'build\classes'
    $stage = Join-Path $root 'build\stage'
    Remove-Item $classes, $stage -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force $classes, $stage | Out-Null

    $cp = (Get-ChildItem $libs -Recurse -Filter *.jar).FullName -join ';'
    $srcList = Join-Path $root 'build\sources.txt'
    (Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter *.java).FullName |
        ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' } | Set-Content -Encoding ascii $srcList
    # -g matches Gradle's default (full debug info), so host classes compile byte-identical to the Gradle-built jars
    # on the server and /eventyr reload code accepts the result without a restart
    & "$jdk\javac.exe" -J-Xmx768m -g -encoding UTF-8 --release 25 -proc:none -nowarn -Xlint:-deprecation -Xlint:-removal `
        -Xmaxerrs 60 -cp $cp -d $classes "@$srcList"
    if ($LASTEXITCODE -ne 0) { Write-Host 'BUILD FAILED (javac)'; exit 1 }
    if ($Check) { Write-Host 'COMPILE OK'; exit 0 }

    Copy-Item (Join-Path $classes '*') $stage -Recurse
    Copy-Item (Join-Path $root 'src\main\resources\*') $stage -Recurse
    $yml = Join-Path $stage 'paper-plugin.yml'
    [IO.File]::WriteAllText($yml, ([IO.File]::ReadAllText($yml)).Replace('${version}', '1.0.0'), (New-Object Text.UTF8Encoding $false))
    New-Item -ItemType Directory -Force (Join-Path $stage 'content') | Out-Null
    Copy-Item (Join-Path $root 'content\*.json') (Join-Path $stage 'content')

    $out = Join-Path $root 'build\libs\Eventyr.jar'
    New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
    Remove-Item $out -ErrorAction SilentlyContinue
    & "$jdk\jar.exe" --create --file $out -C $stage .
    if ($LASTEXITCODE -ne 0) { Write-Host 'BUILD FAILED (jar)'; exit 1 }
    Write-Host ('BUILD OK ' + $out + ' sha1 ' + (Get-FileHash $out -Algorithm SHA1).Hash.ToLower())
} finally {
    $fs.Close()
}
