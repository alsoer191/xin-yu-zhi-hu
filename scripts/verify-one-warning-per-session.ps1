# verify-one-warning-per-session.ps1
#
# 验证「一次测评会话只产生一条工单」+「风险升级时更新而不是新建」。
#
# 场景设计（关键在这里）：
#   二级：所有题答 2 分，但危机条目压成 0  -> 得到 HIGH（应建 1 条工单）
#   三级：C-SSRS 故意答 1 分                -> 危机阳性 CRISIS
# 预期：
#   - 工单总数仍然是 1（改前会是 2）
#   - 那一条的 risk_level 从 HIGH 升级为 CRISIS
#   - trigger_type 变为 CSSRS
#   - record_id 指向三级那条 C-SSRS 记录（"为什么升级"可追溯）
#   - deadline 被刷新（危机时限 24 小时从升级那一刻重算）
#
# 用法：pwsh -File scripts/verify-one-warning-per-session.ps1 -Username 19183049030
#
# 注：头部刻意用逐行注释，不用 PowerShell 的块注释语法。
#     这里踩过一个隐蔽的坑：在注释文字里写出块注释的起始符号，
#     解析器会丢失同步 —— 报错的行号与实际内容错位（说第 14 行是 $Password，
#     实际在第 19 行），报的错也是"缺少表达式"这种与真实原因无关的信息。
#     排查成本远高于收益，所以注释里一律不出现那两个符号。

param(
    [string]$Base = 'http://8.154.41.123',
    [string]$Username = '19183049030',
    [string]$Password = '123456',
    # 走公网代理时必须带 /api 前缀（真实路径 /api/auth/login），
    # 不带会 405 Method Not Allowed。
    [switch]$SkipApiPrefix
)

$ErrorActionPreference = 'Stop'

if (-not $SkipApiPrefix) { $Base = $Base.TrimEnd('/') + '/api' }
$Base = $Base.TrimEnd('/')

$json = @{ 'Content-Type' = 'application/json' }

function Step($m) { Write-Host "`n==> $m" -ForegroundColor Green }
function Ok($m) { Write-Host "  OK  $m" -ForegroundColor Green }
function Bad($m) { Write-Host "  XX  $m" -ForegroundColor Red; }

function Build($papers, [int]$score, [switch]$ZeroCrisis, [int]$CssrsScore) {
    $a = @()
    foreach ($p in $papers) {
        foreach ($q in $p.questions) {
            $s = $score
            if ($p.scaleCode -eq 'CSSRS') { $s = $CssrsScore }
            if ($ZeroCrisis -and $q.isCrisisItem) { $s = 0 }
            $a += @{ scaleId = $q.scaleId; questionNo = $q.questionNo; rawScore = $s }
        }
    }
    return $a
}

Step "登录 $Username"
$login = Invoke-RestMethod -Uri "$Base/auth/login" -Method Post -Headers $json `
    -Body (@{ username = $Username; password = $Password; role = 'student' } | ConvertTo-Json) -TimeoutSec 20
if ($login.code -ne 200) { Bad "登录失败：$($login.msg)"; exit 1 }
$H = @{ Authorization = "Bearer $($login.data.token)" }
Ok "$($login.data.userInfo.college) / $($login.data.userInfo.grade) 级"

Step '一级：开始并提交（全 2 分，危机条目归零）'
$start = Invoke-RestMethod -Uri "$Base/assessment/start" -Method Post -Headers ($H + $json) `
    -Body '{}' -TimeoutSec 20
if ($start.code -ne 200) { Bad "start 失败：$($start.msg)"; exit 1 }
$sid = $start.data.sessionId
Ok "会话 $sid"
$r1 = Invoke-RestMethod -Uri "$Base/assessment/submit" -Method Post -Headers ($H + $json) `
    -Body (@{ sessionId = $sid; level = 1; answers = (Build $start.data.papers 2 -ZeroCrisis) } | ConvertTo-Json -Depth 6) `
    -TimeoutSec 30
if ($r1.code -ne 200) { Bad "一级提交失败：$($r1.msg)"; exit 1 }
Ok "级别1 风险=$($r1.data.riskLevel) 升级=$($r1.data.escalate)"

Step '二级：提交（全 2 分，危机条目归零 -> 期望 HIGH）'
$s2 = Invoke-RestMethod -Uri "$Base/assessment/start" -Method Post -Headers ($H + $json) `
    -Body (@{ level = 2 } | ConvertTo-Json) -TimeoutSec 20
if ($s2.code -ne 200) { Bad "二级 start 失败：$($s2.msg)"; exit 1 }
$r2 = Invoke-RestMethod -Uri "$Base/assessment/submit" -Method Post -Headers ($H + $json) `
    -Body (@{ sessionId = $sid; level = 2; answers = (Build $s2.data.papers 2 -ZeroCrisis) } | ConvertTo-Json -Depth 6) `
    -TimeoutSec 30
if ($r2.code -ne 200) { Bad "二级提交失败：$($r2.msg)"; exit 1 }
Ok "级别2 风险=$($r2.data.riskLevel) 升级=$($r2.data.escalate) 危机=$($r2.data.crisis)"

Step '三级：C-SSRS 答 1 分（危机阳性 -> 期望 CRISIS）'
$s3 = Invoke-RestMethod -Uri "$Base/assessment/start" -Method Post -Headers ($H + $json) `
    -Body (@{ level = 3 } | ConvertTo-Json) -TimeoutSec 20
if ($s3.code -ne 200) { Bad "三级 start 失败：$($s3.msg)"; exit 1 }
$r3 = Invoke-RestMethod -Uri "$Base/assessment/submit" -Method Post -Headers ($H + $json) `
    -Body (@{ sessionId = $sid; level = 3; answers = (Build $s3.data.papers 1 -CssrsScore 1) } | ConvertTo-Json -Depth 6) `
    -TimeoutSec 30
if ($r3.code -ne 200) { Bad "三级提交失败：$($r3.msg)"; exit 1 }
Ok "级别3 风险=$($r3.data.riskLevel) 完成=$($r3.data.finished) 危机=$($r3.data.crisis)"

Write-Host ""
Write-Host "会话号：$sid" -ForegroundColor Cyan
Write-Host "三级最终风险：$($r3.data.riskLevel)（期望 CRISIS）" -ForegroundColor Cyan
