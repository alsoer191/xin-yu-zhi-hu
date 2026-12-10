<#
    init-database.ps1 —— 建库并灌入种子数据（MySQL 8.4 / Windows Server）

    前置：已运行 install-mysql.ps1，MySQL 服务在跑。

    ⚠️ 本脚本会**连接**部署目录下的 sql\mysql\*.sql 依次执行。
       这些脚本是从 SQL Server 版转换来的（见 docs/数据库切换说明.md），
       转换过程中的验证点都写在脚本自己的注释里。

    ⚠️ 执行顺序不能乱：
       00 建库建表 → 20 量表题库 → 30 干预方案 → 40 演示账号 → 70 班级选项
       70_knowledge_schema 建知识库表 → 80 知识库种子
       知识库的建表与种子必须相邻且在建表之后，否则 80 会报"表不存在"。

    用法：powershell -ExecutionPolicy Bypass -File init-database.ps1
#>

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Base     = 'C:\xinyu'
$MySqlDir = "$Base\mysql"
$SqlDir   = "$Base\sql\mysql"
$Port     = 3306
$DbName   = 'db_xinyu_zhi_hu'
$RootPwd  = if ($env:MYSQL_ROOT_PASSWORD) { $env:MYSQL_ROOT_PASSWORD } else { 'Xinyu@2026' }

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "[!] $msg" -ForegroundColor Yellow }

$mysqlExe = "$MySqlDir\bin\mysql.exe"
if (-not (Test-Path $mysqlExe)) { throw "找不到 $mysqlExe，请先运行 install-mysql.ps1" }
if (-not (Test-Path $SqlDir))   { throw "找不到 SQL 目录 $SqlDir，请确认部署包已完整上传" }

# 密码走环境变量而不是命令行参数：
#   命令行参数在 Windows 上对同机其他用户可以见（Get-CimInstance Win32_Process），
#   数据库密码不该出现在进程命令行里。
$env:MYSQL_PWD = $RootPwd

function Invoke-Sql {
    param([string]$File, [switch]$Quiet)
    # ⚠️ 变量名不能用 $args —— 它是 PowerShell 的**自动变量**（当前脚本的
    #    未绑定参数数组），赋值会失败或行为异常。用 $mysqlArgs。
    $mysqlArgs = @('--protocol=tcp', '-h', '127.0.0.1', '-P', $Port, '-u', 'root',
                   '--default-character-set=utf8mb4', $DbName)
    if ($Quiet) { $mysqlArgs += '-N' }   # 不输出列名，便于取值
    # --default-character-set=utf8mb4 是必须的：
    #   不带的话客户端会用系统默认字符集（中文 Windows 上是 gbk），
    #   脚本里的中文在**传输环节**就被转坏，库再对也救不回来。
    $mysqlArgs += '-e', "source $($File.Replace('\','/'))"
    $out = & $mysqlExe @mysqlArgs 2>&1
    if ($LASTEXITCODE -ne 0) {
        Write-Host $out
        throw "执行失败：$File"
    }
    return $out
}

Step '0/7  检查 MySQL 连通性'
$ver = & $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e "SELECT VERSION();" 2>&1
if ($LASTEXITCODE -ne 0) { Write-Host $ver; throw '无法连接 MySQL，请确认服务在运行且密码正确' }
Write-Host "MySQL 版本：$ver"

# ── 1. 建库建表 ───────────────────────────────────────────────────────────
Step '1/7  建库 + 建表（00_base_tables.sql）'
# 这一步的脚本里带 CREATE DATABASE IF NOT EXISTS，
# 所以不需要先用 mysql -e 单独建库。
Invoke-Sql "$SqlDir\00_base_tables.sql" | Write-Host

# 之后所有脚本都要指定库名，重新确认一次
$tblCount = & $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e `
    "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$DbName';" 2>&1
Write-Host "已建表数量：$tblCount（应为 11）"

# ── 2. 量表与题库 ─────────────────────────────────────────────────────────
Step '2/7  量表与题库（20_scale_seed.sql）'
Invoke-Sql "$SqlDir\20_scale_seed.sql" | Write-Host

# ── 3. 干预方案 ───────────────────────────────────────────────────────────
Step '3/7  图文干预方案（30_plan_seed.sql）'
Invoke-Sql "$SqlDir\30_plan_seed.sql" | Write-Host

# ── 4. 演示账号与学籍 ─────────────────────────────────────────────────────
Step '4/7  演示账号与学籍名单（40_demo_seed.sql）'
Invoke-Sql "$SqlDir\40_demo_seed.sql" | Write-Host

# ── 5. 班级选项 ───────────────────────────────────────────────────────────
Step '5/7  注册页班级选项（70_class_option.sql，800 行）'
Invoke-Sql "$SqlDir\70_class_option.sql" | Write-Host

# ── 6. 知识库 ─────────────────────────────────────────────────────────────
Step '6/7  知识库建表 + 种子（70_knowledge_schema.sql + 80_knowledge.sql）'
Invoke-Sql "$SqlDir\70_knowledge_schema.sql" | Write-Host
Invoke-Sql "$SqlDir\80_knowledge.sql" | Write-Host

# ── 7. 总自检 ─────────────────────────────────────────────────────────────
Step '7/7  数据自检'

function Count($table, $where = '1=1') {
    $sql = "SELECT COUNT(*) FROM $table WHERE $where;"
    $v = & $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e $sql 2>&1
    return $v
}

Write-Host ''
Write-Host ('{0,-24} {1,8}' -f '对象', '行数')
Write-Host ('-' * 34)

$checks = @(
    @{ label = '账号 sys_user';           sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.sys_user WHERE deleted=0" },
    @{ label = '学籍 sys_student_info';   sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.sys_student_info WHERE deleted=0" },
    @{ label = '量表 scale_info';         sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.scale_info" },
    @{ label = '题库 scale_question';     sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.scale_question" },
    @{ label = '方案 intervention_plan';  sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.intervention_plan" },
    @{ label = '知识条目 knowledge_topic'; sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.knowledge_topic" },
    @{ label = '班级选项 sys_class_option'; sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.sys_class_option WHERE deleted=0" },
    @{ label = '邀请码 invite_code';      sql = "SELECT COUNT(*) FROM db_xinyu_zhi_hu.invite_code WHERE deleted=0" }
)
foreach ($c in $checks) {
    $v = (& $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e $c.sql 2>&1) -join ''
    Write-Host ('{0,-24} {1,8}' -f $c.label, $v)
}

Write-Host ''
Write-Host '期望值：账号 4（2 学生 + 2 待激活辅导员）· 学籍 10 · 量表 7 · 题库 66'
Write-Host '        方案 11 · 知识条目 118（KB1 42 + KB2 76）· 班级 800 · 邀请码 2'

Write-Host ''
Write-Host '--- 中文是否完好（抽查知识库标题）---'
& $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root --default-character-set=utf8mb4 -e `
    "SELECT topic_code, LEFT(title, 24) AS title FROM db_xinyu_zhi_hu.knowledge_topic ORDER BY id LIMIT 3;"

Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
Write-Host ''
Write-Host '完成。若上面的行数都对、中文正常，数据库就绪。' -ForegroundColor Green
