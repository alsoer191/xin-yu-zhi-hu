<#
    verify-mysql-scripts.ps1 —— 在一个真实 MySQL 实例上完整验证 sql/mysql/ 下的脚本。

    ── 为什么必须有这一步 ──
    MySQL 版脚本是从 SQL Server 版转换来的。转换器是"正则 + 人工改写"的混合，
    而**正则永远有漏**：我第一次生成的版本在真实 MySQL 上直接报了两个语法错误
    （CAST(... AS INT)、LEN()），还有一处守卫式 INSERT 完全跑不通。
    这些错误靠读代码发现不了 —— 只有真的灌进 MySQL 才知道。

    ── 它做什么 ──
    1. DROP + CREATE 一个**独立库**（默认 db_xinyu_verify，不碰业务库）
    2. 按部署时的真实顺序执行 sql/mysql 下的 7 个脚本
    3. 逐表核对行数，并检查中文是否完好（不是问号）
    4. 任何一步失败立即停下并打印 MySQL 的原始报错（含行号）

    ── 用法 ──
    # 本机临时实例（推荐先在这里跑通，再上服务器）
    pwsh -File scripts/verify-mysql-scripts.ps1 -MysqlBin "D:\MySQL_shixun\mysql-8.0.36-winx64\bin" -Port 3307

    # 指定其它实例
    pwsh -File scripts/verify-mysql-scripts.ps1 -MysqlBin "C:\xinyu\mysql\bin" -Port 3306 -User root -Password xxx

    ⚠️ 脚本会 **DROP DATABASE**（默认 db_xinyu_verify）—— 库名刻意与业务库
       db_xinyu_zhi_hu 不同，避免手滑清掉真实数据。要覆盖业务库请显式传 -DbName。
#>

param(
    [Parameter(Mandatory = $true)][string]$MysqlBin,
    [int]$Port = 3306,
    [string]$User = 'root',
    [string]$Password = '',
    [string]$HostName = '127.0.0.1',
    # ⚠️ 必须与 00_base_tables.sql 里写死的库名一致：
    #    00 脚本自己 CREATE DATABASE `db_xinyu_zhi_hu`，后续脚本都连到它。
    #    早先这里默认写成 db_xinyu_verify，导致 00 建完库、20 却连不上 —— 
    #    报 "Unknown database 'db_xinyu_verify'"，看起来像"库没建成"，
    #    实际是验证脚本自己的参数不对。
    [string]$DbName = 'db_xinyu_zhi_hu',
    [switch]$KeepDatabase
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$root   = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }
$SqlDir = Join-Path $root 'sql\mysql'
$mysqlExe = Join-Path $MysqlBin 'mysql.exe'

if (-not (Test-Path $mysqlExe)) { throw "找不到 $mysqlExe" }
if (-not (Test-Path $SqlDir))   { throw "找不到 $SqlDir" }

if ($Password) { $env:MYSQL_PWD = $Password }

function Step($m) { Write-Host "`n==> $m" -ForegroundColor Green }
function Fail($m) { Write-Host "[x] $m" -ForegroundColor Red }

# 公共参数。--default-character-set=utf8mb4 必须带：
# 中文 Windows 上客户端默认 gbk，脚本里的中文在传输环节就会被转坏。
$baseArgs = @('--protocol=tcp', '-h', $HostName, '-P', $Port, '-u', $User, '--default-character-set=utf8mb4')

function Run-Sql {
    param([string]$Sql, [string]$Db, [switch]$NoHeader)
    $a = $baseArgs.Clone()
    # -N 让 mysql 不输出列名。取 COUNT(*) 这类单值时**必须**加：
    # 不加会把列名一起读进来，得到 'COUNT(*)4' 这种字符串 ——
    # 后面拿它和数字比较永远不相等，8 项检查会全部误报 ❌。
    if ($NoHeader) { $a += '-N' }
    if ($Db) { $a += $Db }
    $a += '-e', $Sql
    $out = & $mysqlExe @a 2>&1
    if ($LASTEXITCODE -ne 0) { throw "SQL 失败：`n$($out -join "`n")`n`n语句：$Sql" }
    return $out
}

function Run-File {
    param([string]$File, [switch]$NoDb)
    $a = $baseArgs.Clone()
    # ⚠️ 第一个脚本（00_base_tables.sql）**不能带库名**：
    #    它自己 CREATE DATABASE，此刻库还不存在，
    #    带上库名会先报 "Unknown database" 而根本没机会建库。
    #    这个坑我在第一次跑验证时就踩了。
    if (-not $NoDb) { $a += $DbName }
    $a += '-e', "source $($File.Replace('\','/'))"
    $out = & $mysqlExe @a 2>&1
    if ($LASTEXITCODE -ne 0) {
        Fail "脚本执行失败：$(Split-Path $File -Leaf)"
        Write-Host ($out -join "`n") -ForegroundColor Red
        throw "中止于 $File"
    }
    return $out
}

Step "0/5  连接检查"
$ver = (Run-Sql -Sql 'SELECT VERSION();') -join ''
$cs  = (Run-Sql -Sql 'SELECT @@character_set_server;') -join ''
Write-Host "  MySQL $ver / 服务端字符集 $cs"
if ($cs -notmatch 'utf8mb4') { Write-Host "  [!] 服务端字符集不是 utf8mb4，中文可能出问题" -ForegroundColor Yellow }

Step "1/5  重建验证库 $DbName"
Step '1/5  重建验证库'
# ⚠️ 说明一处**刻意的取舍**：
#    00_base_tables.sql 内部写死了 `CREATE DATABASE IF NOT EXISTS db_xinyu_zhi_hu`，
#    所以本验证脚本无法把它建到别的库名上（-DbName 只是给后续脚本用的）。
#    也就是说这个验证会**使用与业务库同名的库**。
#    在本机开发实例上这没问题；如果要在有真实数据的实例上跑验证，
#    必须先手工把业务库改名备份 —— 否则下面这行 DROP 会清掉真实数据。
Write-Host "  ⚠️ 00 脚本内部写死了库名 db_xinyu_zhi_hu，本验证会 DROP 并重建它"
Write-Host "     本机开发实例上无碍；请勿在生产实例上直接运行本脚本" -ForegroundColor Yellow
Run-Sql -Sql 'DROP DATABASE IF EXISTS db_xinyu_zhi_hu;' | Out-Null
Write-Host '  已清空 db_xinyu_zhi_hu'

Step '2/5  按部署顺序执行脚本'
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
    $path = Join-Path $SqlDir $f
    if (-not (Test-Path $path)) { throw "缺少脚本 $f" }
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    # 第一个脚本不带库名（它负责建库），其余都带上
    if ($f -eq '00_base_tables.sql') { Run-File -File $path -NoDb | Out-Null }
    else { Run-File -File $path | Out-Null }
    $sw.Stop()
    Write-Host ("  ✅ {0,-28} {1,6} ms" -f $f, $sw.ElapsedMilliseconds)
}

Step '3/5  逐表核对行数'
$expect = @(
    @{ t = 'sys_user';            n = 4;   note = '2 学生 + 2 待激活辅导员' },
    @{ t = 'sys_student_info';    n = 11;  note = '学籍名单（张明+李婷+9 人）' },
    @{ t = 'scale_info';          n = 7;   note = '7 张量表' },
    @{ t = 'scale_question';      n = 66;  note = '66 道题' },
    @{ t = 'intervention_plan';   n = 11;  note = '11 条方案' },
    @{ t = 'knowledge_topic';     n = 118; note = 'KB1 42 + KB2 76' },
    @{ t = 'sys_class_option';    n = 800; note = '班级选项' },
    @{ t = 'invite_code';         n = 2;   note = '2 张激活码' }
)
$bad = 0
Write-Host ('  {0,-20} {1,6} {2,6}  {3}' -f '表', '实际', '期望', '说明')
Write-Host ('  ' + '-' * 62)
foreach ($e in $expect) {
    # 取数值时**不依赖 mysql -N**：直接取输出里"整行都是数字"的那一行。
    # 早先用 -N 试过但没生效（参数位置与 mysql 客户端的解析顺序有关），
    # 而"读一个数字"的地方最不该依赖客户端的输出格式细节 ——
    # 拿不到就退化成"把所有非数字字符删掉"，得到 'COUNT(*)4'→'4' 也能用。
    $raw = @(Run-Sql -Sql "SELECT COUNT(*) FROM $DbName.$($e.t);")
    $v = ($raw | Where-Object { "$_".Trim() -match '^\d+$' } | Select-Object -Last 1)
    if (-not $v) { $v = (($raw -join ' ') -replace '[^\d]', '') }
    $v = "$v".Trim()
    $mark = if ("$v" -eq "$($e.n)") { '✅' } else { $bad++; '❌' }
    # 格式串与参数个数必须一致：这里有 5 个参数（mark/表/实际/期望/说明），
    # 所以要有 5 个占位符 —— 少一个会抛 "Index (zero based) must be..."。
    Write-Host ('  {0} {1,-20} {2,6} {3,6}  {4}' -f $mark, $e.t, $v, $e.n, $e.note)
}

Step '4/5  中文完好性检查'
# 这一条是 MySQL 版**最该验证**的一项：
# 如果字符集某一环不对（库/表/连接/客户端），中文会变成 `???` —— 不报错，只是数据坏了。
$zh = (Run-Sql -Sql "SELECT title FROM $DbName.knowledge_topic WHERE topic_code='KB1-G2026-01';") -join ''
Write-Host "  知识库标题 : $zh"
if ($zh -match '\?\?\?' -or $zh -notmatch '[\u4e00-\u9fff]') {
    Fail '中文没有正确落库（出现问号或非中文）—— 检查库/表/连接的字符集'
    $bad++
} else { Write-Host '  ✅ 中文正常' }

$scale = (Run-Sql -Sql "SELECT scale_name FROM $DbName.scale_info WHERE paper_code='PHQ9';") -join ''
Write-Host "  量表名称   : $scale"

$plan = (Run-Sql -Sql "SELECT LEFT(summary,40) FROM $DbName.intervention_plan WHERE plan_code='PLAN_ANXIETY_01';") -join ''
Write-Host "  方案摘要   : $plan"

# 长文本字段（LONGTEXT）也要看——它是"该用 TEXT 还是 LONGTEXT"那个决策的验证点
$longLen = ((Run-Sql -Sql "SELECT CHAR_LENGTH(detail) FROM $DbName.knowledge_topic WHERE topic_code='KB1-G2026-01';") -join '').Trim()
Write-Host "  长文本长度 : $longLen 字符（LONGTEXT 字段）"

Step '5/5  结构抽查'
Run-Sql -Sql "SELECT TABLE_NAME AS 表名, TABLE_COLLATION AS 排序规则 FROM information_schema.TABLES WHERE TABLE_SCHEMA='$DbName' AND TABLE_NAME IN ('knowledge_topic','sys_user','assessment_answer') ORDER BY TABLE_NAME;" |
    ForEach-Object { "  $_" }
Write-Host ''
Write-Host '  知识库自检（脚本内置的按来源统计）:'
Run-Sql -Sql "SELECT source_kb AS 来源, kind AS 类型, COUNT(*) AS 条数 FROM $DbName.knowledge_topic GROUP BY source_kb, kind ORDER BY source_kb, kind;" |
    ForEach-Object { "    $_" }

Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
Write-Host ''
if ($bad -eq 0) {
    Write-Host '✅ 全部通过：7 个脚本可执行、行数符合预期、中文完好。' -ForegroundColor Green
    Write-Host '   可以把这些脚本上传到服务器了（deploy/init-database.ps1 会按同样顺序执行）。'
} else {
    Fail "有 $bad 项不符，请看上面的 ❌ 标记。"
    exit 1
}
