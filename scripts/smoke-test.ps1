<#
.SYNOPSIS
    End-to-end smoke test of a RUNNING Scan Item API. Prints PASS/FAIL per check; exit code 1 if anything failed.

.DESCRIPTION
    Uses the seeded carts. Carts keep their items between runs, so checks compare before/after values
    (deltas) instead of absolute totals. The script can be run any number of times.
    Price changes made by the script are restored at the end.

.EXAMPLE
    # app started with: ./mvnw spring-boot:run
    powershell -ExecutionPolicy Bypass -File .\scripts\smoke-test.ps1

.EXAMPLE
    # docker compose up --build  (two pods sharing one database)
    powershell -ExecutionPolicy Bypass -File .\scripts\smoke-test.ps1 -BaseUrl http://localhost:8080 -SecondBaseUrl http://localhost:8081
#>
param(
    [string]$BaseUrl = 'http://localhost:8080',
    [string]$SecondBaseUrl = ''
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
[System.Net.ServicePointManager]::DefaultConnectionLimit = 100   # Windows PowerShell defaults to 2 per host
$http = New-Object System.Net.Http.HttpClient
$http.Timeout = [TimeSpan]::FromSeconds(60)
$inv = [Globalization.CultureInfo]::InvariantCulture

if (-not $SecondBaseUrl) { $SecondBaseUrl = $BaseUrl }
$pods = @($BaseUrl.TrimEnd('/'), $SecondBaseUrl.TrimEnd('/'))

# seed data
$cartOpen1     = '11111111-1111-1111-1111-111111111111'   # OPEN, branch 1
$cartCheckout  = '22222222-2222-2222-2222-222222222222'   # CHECKOUT_IN_PROGRESS, branch 1
$cartOpen2     = '33333333-3333-3333-3333-333333333333'   # OPEN, branch 2
$bamba         = '7290001000014'
$milk          = '7290001000021'
$cola          = '7290001000045'
$hummus        = '7290001000052'                          # not sold in branch 2
$tomatoesPlain = '7290001000076'
$tomatoes1250g = '2001234012508'

$script:passed = 0
$script:failed = 0

function Check([string]$name, [bool]$ok, [string]$detail = '') {
    if ($ok) { $script:passed++; Write-Host "  PASS  $name" -ForegroundColor Green }
    else     { $script:failed++; Write-Host "  FAIL  $name   $detail" -ForegroundColor Red }
}

function Section([string]$title) { Write-Host ''; Write-Host "== $title" -ForegroundColor Cyan }

function NewKey { [guid]::NewGuid().ToString() }

function Round2([decimal]$x) { [Math]::Round($x, 2, [MidpointRounding]::AwayFromZero) }   # = HALF_UP for prices

function New-Request([string]$method, [string]$url, [string]$body, [string]$key) {
    $request = New-Object System.Net.Http.HttpRequestMessage ([System.Net.Http.HttpMethod]::new($method)), $url
    if ($body) { $request.Content = New-Object System.Net.Http.StringContent $body, ([Text.Encoding]::UTF8), 'application/json' }
    if ($key)  { [void]$request.Headers.TryAddWithoutValidation('Idempotency-Key', $key) }
    return $request
}

function Read-Response($task) {
    $response = $task.Result
    $text = $response.Content.ReadAsStringAsync().Result
    $json = $null
    if ($text) { try { $json = $text | ConvertFrom-Json } catch { $json = $null } }
    $replayed = $null
    if ($response.Headers.Contains('Idempotent-Replayed')) { $replayed = @($response.Headers.GetValues('Idempotent-Replayed'))[0] }
    [pscustomobject]@{ Status = [int]$response.StatusCode; Body = $text; Json = $json; Replayed = $replayed }
}

function Api([string]$method, [string]$url, [string]$body = $null, [string]$key = $null) {
    Read-Response ($http.SendAsync((New-Request $method $url $body $key)))
}

function Scan([string]$pod, [string]$cart, [string]$barcode, [string]$key) {
    Api 'POST' "$pod/carts/$cart/items" "{`"barcode`":`"$barcode`"}" $key
}

function Scan-Parallel($requests) {
    # all requests are created first, then sent at once: they really overlap on the server
    $messages = @($requests | ForEach-Object { New-Request 'POST' "$($_.Pod)/carts/$($_.Cart)/items" "{`"barcode`":`"$($_.Barcode)`"}" $_.Key })
    $tasks = @($messages | ForEach-Object { $http.SendAsync($_) })
    [System.Threading.Tasks.Task]::WaitAll([System.Threading.Tasks.Task[]]$tasks)
    return @($tasks | ForEach-Object { Read-Response $_ })
}

function Get-Cart([string]$pod, [string]$cart) { (Api 'GET' "$pod/carts/$cart").Json }

function Quantity-Of($cartJson, [string]$barcode) {
    $sum = ($cartJson.lines | Where-Object { $_.barcode -eq $barcode } | Measure-Object -Property quantity -Sum).Sum
    if ($null -eq $sum) { return 0 } else { return [int]$sum }
}

function Price-On([string]$pod, [int]$branch, [string]$barcode) {
    [decimal](Api 'GET' "$pod/internal/branches/$branch/products/$barcode").Json.price
}

function Now-Iso { (Get-Date).ToUniversalTime().ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'", $inv) }

function Check-Totals([string]$name, $summary) {
    $promoSum = [decimal]0
    foreach ($p in @($summary.promotions)) { if ($p) { $promoSum += [decimal]$p.savings } }
    Check "$name : total = subtotal - totalDiscount" ([decimal]$summary.total -eq ([decimal]$summary.subtotal - [decimal]$summary.totalDiscount)) ($summary | ConvertTo-Json -Compress)
    Check "$name : sum of promotion savings = totalDiscount" ($promoSum -eq [decimal]$summary.totalDiscount)
}

Write-Host "Smoke testing $($pods[0])$(if ($pods[1] -ne $pods[0]) { " and $($pods[1])" })"

# ---------------------------------------------------------------------------------------------------------------
Section 'Health probes'
$ready = $false
for ($i = 0; $i -lt 60 -and -not $ready; $i++) {
    try { $ready = (Api 'GET' "$($pods[0])/actuator/health/readiness").Status -eq 200 } catch { $ready = $false }
    if (-not $ready) { Start-Sleep -Seconds 1 }
}
if (-not $ready) { Write-Host "App is not reachable/ready at $($pods[0]). Start it first (./mvnw spring-boot:run)." -ForegroundColor Red; exit 1 }
foreach ($pod in ($pods | Select-Object -Unique)) {
    $live = Api 'GET' "$pod/actuator/health/liveness"
    $readiness = Api 'GET' "$pod/actuator/health/readiness"
    Check "$pod liveness UP" ($live.Status -eq 200 -and $live.Json.status -eq 'UP') $live.Body
    Check "$pod readiness UP (includes db)" ($readiness.Status -eq 200 -and $null -ne $readiness.Json.components.db) $readiness.Body
}

# ---------------------------------------------------------------------------------------------------------------
Section 'Weighted barcode (20 | PLU | grams | check digit)'
$pricePerKg = Price-On $pods[0] 1 $tomatoes1250g
$first = Scan $pods[0] $cartOpen1 $tomatoes1250g (NewKey)
$line = $first.Json.line
Check 'scan returns 200' ($first.Status -eq 200) $first.Body
Check 'line has barcode, name, type' ($line.barcode -eq $tomatoes1250g -and $line.name -eq 'Tomatoes' -and $line.type -eq 'WEIGHTED')
Check 'weight decoded from label = 1.250 kg' ([decimal]$line.weightKg -eq [decimal]1.25)
Check "unit price = branch price per kg ($pricePerKg)" ([decimal]$line.unitPrice -eq $pricePerKg -and $line.priceUnit -eq 'PER_KG')
Check "line total = round_half_up(price x 1.250) = $(Round2 ($pricePerKg * 1.25))" ([decimal]$line.lineTotal -eq (Round2 ($pricePerKg * 1.25))) $line.lineTotal
Check 'response has subtotal, promotions, totalDiscount, total' ($null -ne $first.Json.cart.subtotal -and $null -ne $first.Json.cart.totalDiscount -and $null -ne $first.Json.cart.total -and $first.Json.cart.PSObject.Properties.Name -contains 'promotions')
Check-Totals 'scan response' $first.Json.cart
$second = Scan $pods[0] $cartOpen1 $tomatoes1250g (NewKey)
Check 'each weighted scan is a new line' ($second.Status -eq 200 -and $second.Json.line.lineId -ne $line.lineId)

# ---------------------------------------------------------------------------------------------------------------
Section 'UNIT product: repeat scan increments the same line'
$c1 = Scan $pods[0] $cartOpen1 $cola (NewKey)
$c2 = Scan $pods[1] $cartOpen1 $cola (NewKey)
Check 'same line id' ($c1.Json.line.lineId -eq $c2.Json.line.lineId)
Check 'quantity +1' ([int]$c2.Json.line.quantity -eq [int]$c1.Json.line.quantity + 1) "$($c1.Json.line.quantity) -> $($c2.Json.line.quantity)"

# ---------------------------------------------------------------------------------------------------------------
Section 'Idempotency: retry with the same key'
$key = NewKey
$original = Scan $pods[0] $cartOpen1 $milk $key
$versionAfterOriginal = (Get-Cart $pods[0] $cartOpen1).cartVersion
$retry = Scan $pods[1] $cartOpen1 $milk $key
Check 'retry returns 200 with Idempotent-Replayed: true' ($retry.Status -eq 200 -and $retry.Replayed -eq 'true' -and $original.Replayed -eq 'false')
Check 'retry body is identical to the original' ($retry.Body -eq $original.Body)
Check 'retry did not change the cart' ((Get-Cart $pods[0] $cartOpen1).cartVersion -eq $versionAfterOriginal)
$reused = Scan $pods[0] $cartOpen1 $bamba $key
Check 'same key + different barcode -> 422 IDEMPOTENCY_KEY_REUSED' ($reused.Status -eq 422 -and $reused.Json.code -eq 'IDEMPOTENCY_KEY_REUSED') $reused.Body

# ---------------------------------------------------------------------------------------------------------------
Section 'Concurrency: 20 simultaneous scans of the same product (alternating pods)'
$before = Get-Cart $pods[0] $cartOpen1
$requests = 0..19 | ForEach-Object { [pscustomobject]@{ Pod = $pods[$_ % 2]; Cart = $cartOpen1; Barcode = $bamba; Key = (NewKey) } }
$responses = Scan-Parallel $requests
$after = Get-Cart $pods[0] $cartOpen1
Check 'all 20 returned 200' (@($responses | Where-Object { $_.Status -eq 200 }).Count -eq 20) (($responses | ForEach-Object { $_.Status }) -join ',')
Check 'quantity increased by exactly 20' ((Quantity-Of $after $bamba) -eq (Quantity-Of $before $bamba) + 20) "$(Quantity-Of $before $bamba) -> $(Quantity-Of $after $bamba)"
Check 'cart version increased by exactly 20 (no lost update)' ([long]$after.cartVersion -eq [long]$before.cartVersion + 20)
Check 'every response saw a different cart version' (@($responses | ForEach-Object { $_.Json.cartVersion } | Sort-Object -Unique).Count -eq 20)
Check 'promotion "3 Bamba for 12 ILS" applied' (@($after.summary.promotions | Where-Object { $_.name -eq '3 Bamba for 12 ILS' }).Count -eq 1)
Check-Totals 'cart after concurrent scans' $after.summary

# ---------------------------------------------------------------------------------------------------------------
Section 'Concurrency: the same Idempotency-Key 6 times at the same moment (alternating pods)'
$before = Get-Cart $pods[0] $cartOpen1
$sameKey = NewKey
$responses = Scan-Parallel (0..5 | ForEach-Object { [pscustomobject]@{ Pod = $pods[$_ % 2]; Cart = $cartOpen1; Barcode = $bamba; Key = $sameKey } })
$after = Get-Cart $pods[0] $cartOpen1
Check 'all 6 returned 200' (@($responses | Where-Object { $_.Status -eq 200 }).Count -eq 6)
Check 'all 6 bodies identical' (@($responses | ForEach-Object { $_.Body } | Sort-Object -Unique).Count -eq 1)
Check 'exactly one original, 5 replays' (@($responses | Where-Object { $_.Replayed -eq 'false' }).Count -eq 1)
Check 'item added exactly once' ((Quantity-Of $after $bamba) -eq (Quantity-Of $before $bamba) + 1)

# ---------------------------------------------------------------------------------------------------------------
Section 'Cart not OPEN'
$locked = Scan $pods[0] $cartCheckout $bamba (NewKey)
Check 'CHECKOUT_IN_PROGRESS cart -> 409 CART_NOT_OPEN' ($locked.Status -eq 409 -and $locked.Json.code -eq 'CART_NOT_OPEN') $locked.Body

# ---------------------------------------------------------------------------------------------------------------
Section 'Errors (uniform body with code + traceId)'
$cases = @(
    @{ Name = 'wrong check digit';       Cart = $cartOpen1;  Barcode = '2001234012509'; Key = (NewKey); Status = 400; Code = 'INVALID_BARCODE_CHECKSUM' },
    @{ Name = 'not digits';              Cart = $cartOpen1;  Barcode = 'abc';           Key = (NewKey); Status = 400; Code = 'INVALID_BARCODE_FORMAT' },
    @{ Name = 'zero weight';             Cart = $cartOpen1;  Barcode = '2001234000000'; Key = (NewKey); Status = 400; Code = 'INVALID_WEIGHT' },
    @{ Name = 'missing Idempotency-Key'; Cart = $cartOpen1;  Barcode = $bamba;          Key = $null;    Status = 400; Code = 'MISSING_IDEMPOTENCY_KEY' },
    @{ Name = 'unknown product';         Cart = $cartOpen1;  Barcode = '7290009999990'; Key = (NewKey); Status = 404; Code = 'PRODUCT_NOT_FOUND' },
    @{ Name = 'not sold in branch 2';    Cart = $cartOpen2;  Barcode = $hummus;         Key = (NewKey); Status = 404; Code = 'PRODUCT_NOT_SOLD_IN_BRANCH' },
    @{ Name = 'unknown cart';            Cart = (NewKey);    Barcode = $bamba;          Key = (NewKey); Status = 404; Code = 'CART_NOT_FOUND' },
    @{ Name = 'weighed product w/o label'; Cart = $cartOpen1; Barcode = $tomatoesPlain; Key = (NewKey); Status = 422; Code = 'PRODUCT_TYPE_MISMATCH' }
)
foreach ($case in $cases) {
    $r = Scan $pods[0] $case.Cart $case.Barcode $case.Key
    Check "$($case.Name) -> $($case.Status) $($case.Code)" ($r.Status -eq $case.Status -and $r.Json.code -eq $case.Code -and $r.Json.traceId) $r.Body
}

# ---------------------------------------------------------------------------------------------------------------
Section 'Price update during the day (POS) reaches every pod; scanned lines keep their price'
$original = Price-On $pods[1] 2 $cola
$beforeScan = Scan $pods[1] $cartOpen2 $cola (NewKey)        # also caches the current price on pod 2
$newPrice = $original + [decimal]1.00
$update = Api 'POST' "$($pods[0])/internal/prices" ("{`"branchId`":2,`"posUpdatedAt`":`"$(Now-Iso)`",`"items`":[{`"barcode`":`"$cola`",`"price`":$($newPrice.ToString($inv))}]}")
Check "price update accepted ($original -> $newPrice)" ($update.Status -eq 200) $update.Body
$seen = $false
for ($i = 0; $i -lt 50 -and -not $seen; $i++) { $seen = (Price-On $pods[1] 2 $cola) -eq $newPrice; if (-not $seen) { Start-Sleep -Milliseconds 100 } }
Check 'other pod serves the new price within 5s' $seen
$afterScan = Scan $pods[1] $cartOpen2 $cola (NewKey)
Check 'new scan gets the new price' ([decimal]$afterScan.Json.line.unitPrice -eq $newPrice) $afterScan.Json.line.unitPrice
$colaLines = @((Get-Cart $pods[0] $cartOpen2).lines | Where-Object { $_.barcode -eq $cola })
Check 'line scanned before the update keeps the old price' (@($colaLines | Where-Object { [decimal]$_.unitPrice -eq $original -and $_.lineId -eq $beforeScan.Json.line.lineId }).Count -eq 1)
$stale = Api 'POST' "$($pods[0])/internal/prices" ("{`"branchId`":2,`"posUpdatedAt`":`"2026-01-02T00:00:00Z`",`"items`":[{`"barcode`":`"$cola`",`"price`":1.00}]}")
Check 'out-of-order (older) POS update -> 409 STALE_PRICE_UPDATE' ($stale.Status -eq 409 -and $stale.Json.code -eq 'STALE_PRICE_UPDATE') $stale.Body
Start-Sleep -Milliseconds 10
$restore = Api 'POST' "$($pods[0])/internal/prices" ("{`"branchId`":2,`"posUpdatedAt`":`"$(Now-Iso)`",`"items`":[{`"barcode`":`"$cola`",`"price`":$($original.ToString($inv))}]}")
Check "price restored to $original" ($restore.Status -eq 200) $restore.Body

# ---------------------------------------------------------------------------------------------------------------
Section 'Promotions per branch'
$t = Scan $pods[1] $cartOpen2 $tomatoes1250g (NewKey)
Check 'branch 2 applies "15% off produce"' (@($t.Json.cart.promotions | Where-Object { $_.name -eq '15% off produce' }).Count -eq 1) $t.Body
Check-Totals 'branch 2 cart' $t.Json.cart

# ---------------------------------------------------------------------------------------------------------------
Section 'Response time (informational)'
$times = New-Object System.Collections.Generic.List[double]
for ($i = 0; $i -lt 50; $i++) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    [void](Scan $pods[$i % 2] $cartOpen1 $milk (NewKey))
    $sw.Stop(); $times.Add($sw.Elapsed.TotalMilliseconds)
}
$sorted = $times | Sort-Object
Write-Host ("  50 sequential scans: p50 = {0:N1} ms, p95 = {1:N1} ms, max = {2:N1} ms" -f $sorted[24], $sorted[47], $sorted[49])

# ---------------------------------------------------------------------------------------------------------------
Write-Host ''
if ($script:failed -eq 0) {
    Write-Host "ALL $($script:passed) CHECKS PASSED" -ForegroundColor Green
    exit 0
}
Write-Host "$($script:failed) FAILED, $($script:passed) passed" -ForegroundColor Red
exit 1
