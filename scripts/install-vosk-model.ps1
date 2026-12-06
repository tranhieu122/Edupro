param(
    [string]$Destination = "models/vosk/vi/vosk-model-small-vn-0.4",
    [string]$ArchivePath = ""
)

$ErrorActionPreference = 'Stop'
$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$target = [IO.Path]::GetFullPath((Join-Path $projectRoot $Destination))
$modelRoot = [IO.Path]::GetFullPath((Join-Path $projectRoot 'models/vosk/vi'))
if (-not $target.StartsWith($modelRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Destination must remain inside models/vosk/vi.'
}
if (Test-Path -LiteralPath $target) {
    throw "Model path already exists: $target"
}
New-Item -ItemType Directory -Path $modelRoot -Force | Out-Null
$temporary = Join-Path $modelRoot ('.install-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $temporary | Out-Null
$archive = Join-Path $temporary 'model.zip'
$extract = Join-Path $temporary 'extract'
New-Item -ItemType Directory -Path $extract | Out-Null
$source = 'https://alphacephei.com/vosk/models/vosk-model-small-vn-0.4.zip'
try {
    if ($ArchivePath) { Copy-Item -LiteralPath $ArchivePath -Destination $archive }
    else { Invoke-WebRequest -Uri $source -OutFile $archive }
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($archive)
    try {
        foreach ($entry in $zip.Entries) {
            $output = [IO.Path]::GetFullPath((Join-Path $extract $entry.FullName))
            if (-not $output.StartsWith($extract + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
                throw 'Unsafe path inside model archive.'
            }
            if ($entry.FullName.EndsWith('/')) {
                New-Item -ItemType Directory -Path $output -Force | Out-Null
            } else {
                New-Item -ItemType Directory -Path (Split-Path $output) -Force | Out-Null
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $output, $false)
            }
        }
    } finally { $zip.Dispose() }
    $unpacked = Join-Path $extract 'vosk-model-small-vn-0.4'
    foreach ($required in @('am/final.mdl', 'graph/HCLr.fst', 'graph/Gr.fst', 'conf/model.conf')) {
        if (-not (Test-Path -LiteralPath (Join-Path $unpacked $required) -PathType Leaf)) {
            throw "Downloaded model is incomplete: $required"
        }
    }
    Move-Item -LiteralPath $unpacked -Destination $target
    Write-Host "Installed Vosk model at $target"
} finally {
    $resolvedTemp = [IO.Path]::GetFullPath($temporary)
    if ($resolvedTemp.StartsWith($modelRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase) -and
            (Test-Path -LiteralPath $resolvedTemp)) {
        Remove-Item -LiteralPath $resolvedTemp -Recurse -Force
    }
}
