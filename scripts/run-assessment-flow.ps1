<#
    run-assessment-flow.ps1 —— 走一遍完整三级测评，验证后端 + MySQL 全链路。

    ── 为什么要有它 ──
    换库（SQL Server → MySQL）之后，"接口能返回 200"只说明查询没报错。
    真正的风险在于**写入路径**：一次提交要写 1 条 assessment_record
    + N 条 assessment_answer，还要判分、可能建 warning_record 工单、
    再按评分推导知识推荐。这条链路上任何一处 SQL 方言不对，都会在
    某个特定分支才炸 —— 而那条分支可能恰好是答辩要演的那条。

    这个脚本一次跑完：一级 → 二级 → 三级 → 查结果 → 查推荐，
    每一步都把响应里的关键字段打出来，失败立即停下并给原始响应。

    用法：pwsh -File scripts/run-assessment-flow.ps1 -Base http://127.0.0.1:18080
#>

param(
    [string]$Base = 'http://8.154.41.123',
    [string]$Username = '20260101001',
    [string]$Password = '123456',
    # 越大越容易触发高危/危机分支 —— 用来验证"建工单"这条路径
    [int]$Intensity = 0,
    # ⚠️ 两种入口的路径前缀不同，脚本必须都支持：
    #   · 经反向代理（真实部署形态）：http://8.154.41.123
    #     前端 baseURL 是 /api，代理会抹掉该前缀再转发 —— 所以脚本也要带 /api
    #   · 直连后端：http://127.0.0.1:8080
    #     后端 Controller 映射**不带** /api，所以要传这个开关把前缀去掉
    #   踩过的坑：直连能跑通的脚本直接指到公网地址会 405 Method Not Allowed，
    #   因为 /auth/login 在代理上并不存在（真实路径是 /api/auth/login）。
    [switch]$SkipApiPrefix
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# 统一把接口前缀拼到 Base 上，后面各步只写 /auth/login 这样的相对路径
if (-not $SkipApiPrefix) { $Base = $Base.TrimEnd('/') + '/api' }
$Base = $Base.TrimEnd('/')

function Step($m) { Write-Host "`n==> $m" -ForegroundColor Green }
function Ok($m)   { Write-Host "  ✅ $m" -ForegroundColor Green }
function Bad($m)  { Write-Host "  ❌ $m" -ForegroundColor Red }

$json = @{ 'Content-Type' = 'application/json' }

Step "1/6  登录 $Username"
$body = @{ username = $Username; password = $Password; role = 'student' } | ConvertTo-Json
$login = Invoke-RestMethod -Uri "$Base/auth/login" -Method Post -Headers $json -Body $body -TimeoutSec 20
if ($login.code -ne 200) { Bad "登录失败：$($login.msg)"; exit 1 }
$token = $login.data.token
$H = @{ Authorization = "Bearer $token" }
Ok "登录成功：$($login.data.userInfo.realName) / $($login.data.userInfo.college) / $($login.data.userInfo.grade)"

Step '2/6  开始一级筛查'
$start = Invoke-RestMethod -Uri "$Base/assessment/start" -Method Post -Headers ($H + $json) -Body '{}' -TimeoutSec 20
if ($start.code -ne 200) { Bad "start 失败：$($start.msg)"; exit 1 }
$sid = $start.data.sessionId
Ok "会话 $sid，级别 $($start.data.level)，量表 $($start.data.papers.Count) 张"

# ⚠️ papers 里的每张量表**已经内嵌了 questions**（每个 question 自带 scaleId /
#    questionNo / isCrisisItem），所以不需要再单独调 /scale/paper/{code}/questions。
#    我第一版多写了一次请求，还用了一个不存在的字段 $p.id（PaperVO 里没有 id，
#    只有 id 在 QuestionVO 上），结果在哈希索引处抛
#    "array index evaluated to null" —— 报错指向赋值那行，但根因是字段名猜错了。
function Build-Answers($papers, $score, [switch]$CrisisZero) {
    $answers = @()
    foreach ($p in $papers) {
        foreach ($q in $p.questions) {
            $s = $score
            # 危机条目：C-SSRS 任何 1 分即阳性。默认压成 0，
            # 只走"非危机"路径；要验证危机分支时由调用方传别的方式。
            if ($CrisisZero -and $q.isCrisisItem) { $s = 0 }
            $answers += @{ scaleId = $q.scaleId; questionNo = $q.questionNo; rawScore = $s }
        }
    }
    return $answers
}

$out1 = @{ sessionId = $sid; level = 1; answers = (Build-Answers $start.data.papers $Intensity -CrisisZero) } | ConvertTo-Json -Depth 6
$r1 = Invoke-RestMethod -Uri "$Base/assessment/submit" -Method Post -Headers ($H + $json) -Body $out1 -TimeoutSec 30
if ($r1.code -ne 200) { Bad "一级提交失败：$($r1.msg)"; exit 1 }
Ok "一级完成：finished=$($r1.data.finished) escalate=$($r1.data.escalate) crisis=$($r1.data.crisis) risk=$($r1.data.riskLevel)"

$level = 1
$papers = $start.data.papers
$result = $r1
while ($result.data.escalate -eq $true) {
    $level = $result.data.nextLevel
    Step "3/6  升级到第 $level 级"
    # 升级：再次 start 拿下一级量表
    $st = Invoke-RestMethod -Uri "$Base/assessment/start" -Method Post -Headers ($H + $json) -Body (@{ level = $level } | ConvertTo-Json) -TimeoutSec 20
    if ($st.code -ne 200) { Bad "升级 start 失败：$($st.msg)"; exit 1 }
    $papers = $st.data.papers
    Ok "第 $level 级量表 $($papers.Count) 张：$(($papers | ForEach-Object { $_.scaleCode }) -join ', ')"

    # 三级（C-SSRS）是非题：任何 1 分即危机阳性，所以固定答 0
    $score = if ($level -ge 3) { 0 } else { $Intensity }
    $outN = @{ sessionId = $sid; level = $level; answers = (Build-Answers $papers $score -CrisisZero) } | ConvertTo-Json -Depth 6
    $result = Invoke-RestMethod -Uri "$Base/assessment/submit" -Method Post -Headers ($H + $json) -Body $outN -TimeoutSec 30
    if ($result.code -ne 200) { Bad "第 $level 级提交失败：$($result.msg)"; exit 1 }
    Ok "第 $level 级完成：finished=$($result.data.finished) escalate=$($result.data.escalate) crisis=$($result.data.crisis) risk=$($result.data.riskLevel) tag=$($result.data.mainTag)"
}

Step '4/6  回查测评结果（/assessment/result/{id}）'
$detail = Invoke-RestMethod -Uri "$Base/assessment/result/$sid" -Headers $H -TimeoutSec 20
if ($detail.code -ne 200) { Bad "结果查询失败：$($detail.msg)"; exit 1 }
Ok "级别 $($detail.data.level)  风险 $($detail.data.riskLevel)  标签 $($detail.data.mainTag)"
Write-Host '  各量表得分：'
$detail.data.paperResults | ForEach-Object {
    Write-Host ("    {0,-8} 粗分 {1,3}  标准分 {2,3}  等级 {3,-8} 反向题 {4}" -f `
        $_.scaleCode, $_.rawScore, $_.standardScore, $_.level, $_.reverseCount)
}
Write-Host "  雷达图轴数：$($detail.data.radar.Count)"
Write-Host "  推荐方案：$($detail.data.plans.Count) 条"

Step '5/6  知识推荐（/knowledge/recommend/{id}）—— 本次新增功能'
$kn = Invoke-RestMethod -Uri "$Base/knowledge/recommend/$sid" -Headers $H -TimeoutSec 20
if ($kn.code -ne 200) { Bad "知识推荐失败：$($kn.msg)"; exit 1 }
$d = $kn.data
Ok "年级=$($d.gradeLabel)  第一组=$($d.grade.Count) 组  第二组=$($d.score.Count) 组"
Write-Host '  ── 第一组（按年级）──'
$d.grade | ForEach-Object { $_.topics | ForEach-Object { Write-Host "    [$($_.dimension)] $($_.title)"; Write-Host "       理由: $($_.reason)" } }
Write-Host '  ── 第二组（按评分差异）──'
if ($d.score.Count -eq 0) { Write-Host '    （空 —— 没有其它维度需要补）' }
$d.score | ForEach-Object { $_.topics | ForEach-Object { Write-Host "    [$($_.dimension)] $($_.title)"; Write-Host "       理由: $($_.reason)" } }
Write-Host '  ── 评分依据快照 ──'
$d.context | ForEach-Object { Write-Host ("    {0,-12} {1,4} / {2,4} = {3,3}%  elevated={4} high={5}" -f $_.scaleCode, $_.rawScore, $_.maxScore, $_.percent, $_.elevated, $_.high) }

Step '6/6  历史与个人资料'
$hist = Invoke-RestMethod -Uri "$Base/assessment/history?page=1&size=5" -Headers $H -TimeoutSec 20
Ok "历史记录 $($hist.data.records.Count) 条 / 共 $($hist.data.total)"
$prof = Invoke-RestMethod -Uri "$Base/student/profile" -Headers $H -TimeoutSec 20
Ok "个人资料 code=$($prof.code)"

Write-Host ''
Write-Host '✅ 全链路通过：登录 → 三级测评 → 判分 → 结果 → 知识推荐 → 历史' -ForegroundColor Green
Write-Host "   会话号 $sid（可在库里核对 assessment_record / assessment_answer / warning_record）"
