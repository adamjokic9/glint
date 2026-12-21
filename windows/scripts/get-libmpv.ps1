# Downloads libmpv (mpv's video engine, LGPL/GPL build by shinchiro) into resources/windows,
# where the installer picks it up. Run by CI before packaging; never committed.
$ErrorActionPreference = "Stop"
$dest = Join-Path $PSScriptRoot "..\resources\windows"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
if (Test-Path (Join-Path $dest "libmpv-2.dll")) { Write-Host "libmpv already there"; exit 0 }

$headers = @{ "User-Agent" = "atv-ci" }
if ($env:GITHUB_TOKEN) { $headers["Authorization"] = "Bearer $env:GITHUB_TOKEN" }

$asset = $null
foreach ($repo in @("shinchiro/mpv-winbuild-cmake", "zhongfly/mpv-winbuild")) {
    try {
        $rel = Invoke-RestMethod -Headers $headers -Uri "https://api.github.com/repos/$repo/releases/latest"
        # The x86_64 developer package (has libmpv-2.dll); not the -v3 one, which needs a newer CPU.
        $asset = $rel.assets | Where-Object { $_.name -match '^mpv-dev-x86_64-\d{8}-git-[0-9a-f]+\.7z$' } | Select-Object -First 1
        if ($asset) { Write-Host "Using $($asset.name) from $repo ($($rel.tag_name))"; break }
    } catch { Write-Host "No release from $repo : $_" }
}
if (-not $asset) { throw "Couldn't find a libmpv download" }

$tmp = Join-Path $env:RUNNER_TEMP "mpv-dev"
New-Item -ItemType Directory -Force -Path $tmp | Out-Null
$archive = Join-Path $tmp $asset.name
Invoke-WebRequest -Headers @{ "User-Agent" = "atv-ci" } -Uri $asset.browser_download_url -OutFile $archive
& 7z x $archive "-o$tmp" -y | Out-Null
$dll = Get-ChildItem -Path $tmp -Recurse -Filter "libmpv-2.dll" | Select-Object -First 1
if (-not $dll) { throw "libmpv-2.dll not in $($asset.name)" }
Copy-Item $dll.FullName $dest
Write-Host "libmpv-2.dll: $([math]::Round($dll.Length / 1MB, 1)) MB"
