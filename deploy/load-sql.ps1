<#
    load-sql.ps1 —— 在服务器上按顺序执行 sql\mysql\*.sql（Windows / MySQL 8）。

    ── 为什么单独做成一个脚本文件 ──
    最初我是把这段逻辑**内联**在通过 SSH 下发的命令里执行的，
    结果本机的 ssh 进程挂死了 20 分钟（CPU 几乎为 0，远端也无任何数据库活动）——
    典型的"大段脚本经 base64 塞进 ssh 命令行 + stdin"不稳定。
    做成独立文件后：SSH 只下发一句 `& 'C:\xinyu\deploy\load-sql.ps1'`，
    短、稳、可重跑。

    ── 设计要点 ──
    ① 全部外部程序输出重定向（`*> $null` 或写日志文件）。
       走 SSH 执行时，远端任何写 stderr 的程序都会破坏 PowerShell 的
       CLIXML 反序列化，直接中断管道 —— curl / tar 已经踩过两次。
    ② 每个脚本单独一个 mysql 客户端进程，失败立即停并打印原始报错（含行号）。
    ③ 执行完逐表核对行数 + 检查中文，输出一份可读的报告。
       核对不通过就退出码非 0，便于上层判断。

    用法：powershell -NoProfile -File C:\xinyu\deploy\load-sql.ps1
#>

$ErrorActionPreference = 'Stop'

$MySqlDir = 'C:\xinyu\mysql'
$SqlDir   = 'C:\xinyu\sql\mysql'
$Port     = 3306
$Db       = 'db_xinyu_zhi_hu'
$RootPwd  = 'Xinyu@2026'
$LogFile  = 'C:\xinyu\logs\load-sql.log'

$mysqlExe = "$MySqlDir\bin\mysql.exe"
if (-not (Test-Path $mysqlExe)) { throw "找不到 $mysqlExe" }
if (-not (Test-Path $SqlDir))   { throw "找不到 $SqlDir" }
New-Item -ItemType Directory -Path (Split-Path $LogFile) -Force | Out-Null

$env:MYSQL_PWD = $RootPwd

function W([string]$m) { Write-Output $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }

# -N 不输出列名；--default-character-set=utf8mb4 必须带
# （中文 Windows 上客户端默认 gbk，会把脚本里的中文在传输环节就转坏）
function Run-Sql {
    param([string]$Sql, [switch]$NoHeader)
    $a = @('--protocol=tcp','-h','127.0.0.1','-P',$Port,'-u','root','--default-character-set=utf8mb4')
    if ($NoHeader) { $a += '-N' }
    $a += '-e', $Sql
    return (& $mysqlExe @a 2>&1)
}

function Run-File {
    param([string]$Name)
    $path = Join-Path $SqlDir $Name
    if (-not (Test-Path $path)) { throw "缺少脚本 $Name" }
    $a = @('--protocol=tcp','-h','127.0.0.1','-P',$Port,'-u','root','--default-character-set=utf8mb4')
    # 00 自带 CREATE DATABASE：首次执行时库还不存在，带库名会先报 Unknown database
    if ($Name -ne '00_base_tables.sql') { $a += $Db }
    $a += '-e', "source $($path.Replace('\','/'))"
    $out = & $mysqlExe @a 2>&1
    if ($LASTEXITCODE -ne 0) {
        W "  ❌ $Name 执行失败："
        $out | Select-Object -First 15 | ForEach-Object { W ("      " + $_) }
        throw "$Name 执行失败"
    }
    return $out
}

W "=== 开始 $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') ==="

W ''
W '--- 清空旧库（保证可复现）---'
Run-Sql -Sql "DROP DATABASE IF EXISTS $Db;" | Out-Null
W "  已清空 $Db（若存在）"

W ''
W '--- 按顺序执行脚本 ---'
$order = @(
    '00_base_tables.sql',
    '20_scale_seed.sql',
    '30_plan_seed.sql',
    '40_demo_seed.sql',
    '70_class_option.sql',
    '70_knowledge_schema.sql',
    '80_knowledge.sql'
)
foreach ($f in $order) {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    Run-File -Name $f | Out-Null
    $sw.Stop()
    W ("  ✅ {0,-28} {1,6} ms" -f $f, $sw.ElapsedMilliseconds)
}

W ''
W '--- 逐表核对行数 ---'
$expect = [ordered]@{
    'sys_user'          = 4
    'sys_student_info'  = 11
    'scale_info'        = 7
    'scale_question'    = 66
    'intervention_plan' = 11
    'knowledge_topic'   = 118
    'sys_class_option'  = 800
    'invite_code'       = 2
}
$allOk = $true
foreach ($t in $expect.Keys) {
    $raw = @(Run-Sql -Sql "SELECT COUNT(*) FROM $Db.$t;" -NoHeader)
    $v = "$(($raw | Where-Object { "$_".Trim() -match '^\d+$' } | Select-Object -Last 1))".Trim()
    if (-not $v) { $v = (($raw -join ' ') -replace '[^\d]', '') }
    $ok = ("$v" -eq "$($expect[$t])")
    if (-not $ok) { $allOk = $false }
    W ("  {0} {1,-22} {2,5} / 期望 {3}" -f $(if ($ok) { '✅' } else { '❌' }), $t, $v, $expect[$t])
}

W ''
W '--- 中文完好性检查 ---'
# 这是 MySQL 部署**最该验证**的一项：字符集某一环不对时中文会变成 ???，
# 不报错、只是数据坏了。所以必须显式比对。
$zhTitle = ((Run-Sql -Sql "SELECT title FROM $Db.knowledge_topic WHERE topic_code='KB1-G2026-01';" -NoHeader) -join '').Trim()
W "  知识库标题: $zhTitle"
$zhScale = ((Run-Sql -Sql "SELECT scale_name FROM $Db.scale_info WHERE paper_code='PHQ9';" -NoHeader) -join '').Trim()
W "  量表名称  : $zhScale"

if ($zhTitle -match '\?\?\?' -or $zhTitle -notmatch '[\u4e00-\u9fff]') {
    W '  ❌ 中文没有正确落库'
    $allOk = $false
} else {
    W '  ✅ 中文正常'
}

W ''
# ⚠️ 期望 13 张表，不是 11：00_base_tables 建 11 张（含 4 张新增表），
#    70_class_option 另建 sys_class_option，70_knowledge_schema 另建 knowledge_topic。
#    第一版这里写 11，导致 8 项行数全 ✅ 的情况下整体仍报 MISMATCH ——
#    检查项本身写错时，会浪费时间去怀疑数据。
$tblCount = ((Run-Sql -Sql "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$Db';" -NoHeader) -join '').Trim()
W "  表数量: $tblCount（期望 13）"
$kb = Run-Sql -Sql "SELECT source_kb, kind, COUNT(*) FROM $Db.knowledge_topic GROUP BY source_kb, kind ORDER BY source_kb, kind;"
$kb | ForEach-Object { W ("  知识库 " + $_) }

Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
W ''
if ($allOk -and $tblCount -eq '13') {
    W 'RESULT: ALL OK'
    exit 0
} else {
    W 'RESULT: HAS MISMATCH'
    exit 1
}
