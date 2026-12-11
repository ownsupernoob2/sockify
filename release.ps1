# Builds the next version and publishes it, so installed copies of Sockify offer to update.
# Usage:  .\release.ps1 "What changed"
param([Parameter(Mandatory)][string]$Notes)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$file = 'app\build.gradle'
$text = [IO.File]::ReadAllText("$PWD\$file")
$next = [int][regex]::Match($text, 'def build = (\d+)').Groups[1].Value + 1
[IO.File]::WriteAllText("$PWD\$file", ($text -replace 'def build = \d+', "def build = $next"))

& .\.tools\dist\gradle-8.13\bin\gradle.bat assembleRelease --console=plain -q
if ($LASTEXITCODE) { [IO.File]::WriteAllText("$PWD\$file", $text); throw 'The build failed' }

foreach ($abi in 'arm32', 'arm64') {
    Copy-Item "app\build\outputs\apk\$abi\release\app-$abi-release.apk" "dist\Sockify-$abi.apk" -Force
}
gh release create "v$next" dist\Sockify-arm32.apk dist\Sockify-arm64.apk --repo ownsupernoob2/sockify --title "Sockify 1.$($next - 1)" --notes $Notes
if ($LASTEXITCODE) { throw 'Publishing failed' }
