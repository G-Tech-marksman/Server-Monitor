$ErrorActionPreference = "Stop"
& (Join-Path $PSScriptRoot "build.cmd")
exit $LASTEXITCODE
