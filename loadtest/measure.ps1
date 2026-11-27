# 부하 시험 한 번 실행 + 같은 시간대의 Prometheus 값·kubectl top 을 같이 기록한다.
# 사용: .\loadtest\measure.ps1 -Name base-mixed -Scenario mixed -Vus 30 -Duration 60s [-Strategy PESSIMISTIC]
param(
  [Parameter(Mandatory)][string]$Name,
  [string]$Scenario = 'mixed',
  [int]$Vus = 30,
  [string]$Duration = '60s',
  [string]$Strategy = 'CONDITIONAL',
  [string]$ExtraEnv = ''
)
$root = Split-Path $PSScriptRoot -Parent
$out = Join-Path $root 'results\k8s'
New-Item -ItemType Directory -Force $out | Out-Null
$prom = 'http://127.0.0.1:19090/api/v1/query'

function Q([string]$expr) {
  try {
    $r = curl.exe -s --get $prom --data-urlencode "query=$expr" | ConvertFrom-Json
    if ($r.data.result.Count -eq 0) { return 'n/a' }
    return ($r.data.result | ForEach-Object { '{0}={1:N4}' -f $_.metric.pod, [double]$_.value[1] }) -join ' '
  } catch { return 'err' }
}

$seconds = [int]($Duration -replace 's','')
$envArgs = @('-e', "SCENARIO=$Scenario", '-e', "VUS=$Vus", '-e', "DURATION=$Duration", '-e', "STRATEGY=$Strategy")
if ($ExtraEnv) { foreach ($e in $ExtraEnv.Split(',')) { $envArgs += @('-e', $e) } }
$job = Start-Job -ScriptBlock {
  param($root, $envArgs, $Name)
  docker run --rm -v "$root/loadtest:/s" -v "$root/results/k8s:/r" grafana/k6:0.55.0 run @envArgs "--summary-export=/r/$Name.json" /s/erp.js 2>&1 | Out-String
} -ArgumentList $root, $envArgs, $Name

Start-Sleep -Seconds ([math]::Max(15, [int]($seconds * 0.6)))   # 부하가 한창일 때 측정(셋업 시간 포함)
$snap = [ordered]@{
  time            = (Get-Date).ToString('s')
  top             = (kubectl -n erp top pods --no-headers 2>&1 | Out-String).Trim()
  hikari_active   = Q 'max_over_time(hikaricp_connections_active[30s])'
  hikari_pending  = Q 'max_over_time(hikaricp_connections_pending[30s])'
  hikari_acquire_ms = Q 'rate(hikaricp_connections_acquire_seconds_sum[30s]) / rate(hikaricp_connections_acquire_seconds_count[30s]) * 1000'
  app_cpu_usage   = Q 'max_over_time(process_cpu_usage[30s])'
  http_p95_s      = Q 'histogram_quantile(0.95, sum by (le,pod)(rate(http_server_requests_seconds_bucket{uri!~"/actuator.*"}[30s])))'
  http_rps        = Q 'sum by (pod)(rate(http_server_requests_seconds_count{uri!~"/actuator.*"}[30s]))'
  heap_used_mb    = Q 'jvm_memory_used_bytes{area="heap"} / 1048576'
}
$log = Receive-Job $job -Wait
Remove-Job $job
$snap | ConvertTo-Json | Set-Content (Join-Path $out "$Name.prom.json") -Encoding utf8
$log | Set-Content (Join-Path $out "$Name.k6.txt") -Encoding utf8
"=== $Name ($Scenario, VUs=$Vus, $Duration, $Strategy) ==="
($log -split "`n") | Select-String -Pattern 'http_reqs|http_req_duration|http_req_failed|checks\.|unexpected_status|business_409' | ForEach-Object { $_.Line.Trim() }
$snap.GetEnumerator() | ForEach-Object { '{0,-18} {1}' -f $_.Key, $_.Value }
