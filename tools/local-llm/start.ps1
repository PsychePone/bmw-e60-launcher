# Lokalny serwer modelu (llama-server z backendu Vulkan LM Studio), tylko localhost.
# Uzycie: powershell -File tools/local-llm/start.ps1 [-CpuMoe 20] [-Ctx 32768] [-Model sciezka.gguf]
param(
    [string]$Model = "B:\AI\lmstudio-community\Qwen3.6-35B-A3B-GGUF\Qwen3.6-35B-A3B-Q4_K_M.gguf",
    [int]$CpuMoe = 20,
    [int]$Ctx = 32768,
    [int]$Ub = 2048,
    [string]$Log = "$env:TEMP\e60-llama-server.log"
)
$backend = Get-ChildItem "$env:USERPROFILE\.lmstudio\extensions\backends" -Directory -Filter "llama.cpp-win-x86_64-vulkan-avx2-*" |
    Sort-Object { [version]($_.Name -replace '.*-', '') } | Select-Object -Last 1
$exe = Join-Path $backend.FullName "llama-server.exe"

# Klucz API: serwer ma CORS '*', wiec bez klucza dowolna strona w przegladarce moglaby z niego korzystac.
$keyFile = "$env:USERPROFILE\.lmstudio\e60-local-key.txt"
if (-not (Test-Path $keyFile)) { [guid]::NewGuid().ToString("N") | Set-Content -Encoding ascii $keyFile }
$key = (Get-Content $keyFile -Raw).Trim()

Get-Process llama-server -ErrorAction SilentlyContinue | Stop-Process -Force
& $exe -m $Model --alias local --host 127.0.0.1 --port 1234 --api-key $key `
    -ngl 99 --n-cpu-moe $CpuMoe -c $Ctx -np 1 -b $Ub -ub $Ub `
    -fa on -ctk q8_0 -ctv q8_0 --jinja -t 8 --no-repack --no-host *>&1 | Tee-Object -FilePath $Log
# --no-repack / --no-host: mniej kopii wag ekspertow w pamieci prywatnej
# (z repackingiem Q4_K_M zajmowal 15,8 GB commit i Gradle nie mial pamieci na testy)

