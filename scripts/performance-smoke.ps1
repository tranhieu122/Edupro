param(
    [string]$BaseUrl = 'http://127.0.0.1:8081',
    [long]$DetailId = 203,
    [int]$Samples = 20,
    [string]$OutputPath
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$client = [System.Net.Http.HttpClient]::new()
$client.Timeout = [TimeSpan]::FromSeconds(30)
$routes = [ordered]@{
    home = '/'
    repository = '/repository'
    search = '/repository?keyword=java'
    detail = "/repository/$DetailId"
    suggestions = '/api/search/suggestions?keyword=java'
    login = '/auth/login'
}

try {
    $results = [ordered]@{}
    foreach ($name in $routes.Keys) {
        $url = $BaseUrl.TrimEnd('/') + $routes[$name]
        $times = @()
        $bytes = 0
        $status = 0
        for ($i = -2; $i -lt $Samples; $i++) {
            $clock = [System.Diagnostics.Stopwatch]::StartNew()
            $response = $client.GetAsync($url).GetAwaiter().GetResult()
            $body = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
            $clock.Stop()
            $status = [int]$response.StatusCode
            $bytes = $body.Length
            if ($i -ge 0) { $times += $clock.Elapsed.TotalMilliseconds }
            $response.Dispose()
        }
        $sorted = @($times | Sort-Object)
        $results[$name] = [ordered]@{
            path = $routes[$name]
            status = $status
            samples = $Samples
            p50_ms = [math]::Round($sorted[[math]::Floor(($Samples - 1) * 0.50)], 1)
            # Conservative upper-rank estimate; with 20 samples this is the maximum.
            p95_ms = [math]::Round($sorted[[math]::Ceiling(($Samples - 1) * 0.95)], 1)
            response_bytes = $bytes
        }
    }
    $json = $results | ConvertTo-Json -Depth 5
    if ($OutputPath) { Set-Content -Path $OutputPath -Value $json -Encoding utf8 }
    $json
} finally {
    $client.Dispose()
}
