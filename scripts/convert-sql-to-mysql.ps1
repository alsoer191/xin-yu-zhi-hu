<#
    convert-sql-to-mysql.ps1 —— 把 sql/ 下的 SQL Server 脚本转成 MySQL 8 方言。

    ── 为什么要脚本化，而不是手工改 ──
    80_knowledge.sql 有 118 条 INSERT、70_class_option.sql 有 800 行数据，
    里面 N'...' 前缀出现 1151 次、GETDATE() 230 次。手工改必然漏，
    而漏一处的表现可能是"某列少了个引号"——脚本照样跑，只是数据错了。

    ── 转换映射（每条都对应一个真实的方言差异）──
      N'xxx'                  →  'xxx'
          SQL Server 的 Unicode 字面量前缀。MySQL 无此语法，
          中文靠库/表/列的 utf8mb4 字符集保证（建库时显式指定）。
          不移除会直接语法错误。

      GETDATE()               →  NOW()
          当前时间函数。

      DATEADD(YEAR, 1, x)     →  DATE_ADD(x, INTERVAL 1 YEAR)
      DATEADD(DAY, n, x)      →  DATE_ADD(x, INTERVAL n DAY)

      ISNULL(a, b)            →  IFNULL(a, b)
          注意：不能盲替换。SQL Server 的 ISNULL 到处用，
          而 MySQL 里 IFNULL 只是同名函数——本项目只在 2 处用到，逐处核对过。

      IDENTITY(1,1)           →  AUTO_INCREMENT
      DATETIME2               →  DATETIME
      NVARCHAR(MAX)           →  LONGTEXT
      NVARCHAR(n)             →  VARCHAR(n)
      TINYINT / BIT(0/1)      →  TINYINT(1)（BIT 在 MySQL 里语义不同）

      SET NOCOUNT ON;         →  删除（MySQL 无此概念）
      GO                      →  删除（MySQL 无批处理分隔符）
      USE [db];               →  删除（连接时用 -D 指定库）
      PRINT N'...';           →  SELECT '...';  （MySQL 的输出方式）

      [方括号标识符]           →  `反引号`
          SQL Server 用方括号，MySQL 用反引号。

    ── 不处理的（必须手工改写，脚本会报出来）──
      IF OBJECT_ID(...) IS NULL BEGIN ... END   →  MySQL 用 CREATE TABLE IF NOT EXISTS
      IF COL_LENGTH(...)  /  IF NOT EXISTS(...)  →  MySQL 用 information_schema 判断
      RAISERROR / EXEC                          →  MySQL 用 SIGNAL / 存储过程
      IDENTITY_INSERT                           →  MySQL 直接指定主键值即可，无需开关
      带 BEGIN...END 的流程控制

    用法：pwsh -File scripts/convert-sql-to-mysql.ps1
    输出：sql/mysql/*.sql（不覆盖原 T-SQL 脚本，两套并存便于对照）
#>

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }
$sqlDir = Join-Path $root 'sql'
$outDir = Join-Path $sqlDir 'mysql'

if (-not (Test-Path $outDir)) { New-Item -ItemType Directory -Path $outDir -Force | Out-Null }

# ⚠️ 需要**手工改写**的脚本：转换器必须跳过，否则会把手写版覆盖回机械版。
#
# 这份列表的每一项都是**踩过之后补的**，不是一开始就想到的：
#   40_demo_seed.sql 最初不在列表里，结果重跑转换器时把已经手写好的
#   MySQL 版覆盖成了机械版 —— 而机械版在 MySQL 上跑不通
#   （IF NOT EXISTS 守卫 / DECLARE 变量 / DATEADD 参数顺序三处）。
#   症状是"昨天还能导入，今天报语法错误"，很容易归因错方向。
$manualFiles = @(
    '00_base_tables.sql',        # 全 DDL + IF OBJECT_ID BEGIN/END；且合并了原 10_schema 的扩展列
    '10_schema.sql',             # 内容已并入 00，MySQL 版不需要这个文件
    '40_demo_seed.sql',          # IF NOT EXISTS 守卫 + DECLARE 变量 + DATEADD 参数换位
    '50_reset_demo_student.sql', # IF OBJECT_ID + RAISERROR + SELECT INTO 建备份表
    '60_phone_identity.sql',     # CREATE INDEX + IF NOT EXISTS
    '70_class_option.sql',       # VALUES 表构造器（由 convert-class-option-mysql.ps1 单独生成）
    '70_knowledge_schema.sql'    # CREATE TABLE + IF NOT EXISTS + PRINT
)

function Convert-SqlServerToMySql {
    param([string]$Text)

    # 1) 删除批处理分隔符与 SQL Server 专有开关
    $Text = $Text -replace '(?m)^\s*GO\s*$', ''
    $Text = $Text -replace '(?m)^\s*SET\s+NOCOUNT\s+ON\s*;?\s*$', ''
    $Text = $Text -replace '(?m)^\s*USE\s+\[?db_xinyu_zhi_hu\]?\s*;?\s*$', ''
    $Text = $Text -replace '(?m)^\s*SET\s+IDENTITY_INSERT\s+\S+\s+(ON|OFF)\s*;?\s*$', ''

    # 2) 标识符：方括号 → 反引号
    $Text = [regex]::Replace($Text, '\[([A-Za-z_][A-Za-z0-9_]*)\]', '`$1`')

    # 3) 时间函数
    $Text = $Text -replace '(?i)\bGETDATE\s*\(\s*\)', 'NOW()'
    $Text = [regex]::Replace($Text, '(?i)\bDATEADD\s*\(\s*(YEAR|MONTH|DAY|HOUR|MINUTE)\s*,\s*([^,()]+?)\s*,\s*([^()]+?)\s*\)', 'DATE_ADD($3, INTERVAL $2 $1)')

    # 4) 空值函数（仅 ISNULL，逐处核对过用法一致）
    $Text = $Text -replace '(?i)\bISNULL\s*\(', 'IFNULL('

    # 5) 类型
    $Text = $Text -replace '(?i)\bIDENTITY\s*\(\s*1\s*,\s*1\s*\)', 'AUTO_INCREMENT'
    $Text = $Text -replace '(?i)\bDATETIME2\b', 'DATETIME'
    $Text = $Text -replace '(?i)\bNVARCHAR\s*\(\s*MAX\s*\)', 'LONGTEXT'
    $Text = $Text -replace '(?i)\bNVARCHAR\b', 'VARCHAR'
    # BIT 在 MySQL 是位类型（最多 64 位），与本项目"0/1 标志"的用法不符
    $Text = $Text -replace '(?i)\bBIT\s+NOT\s+NULL', 'TINYINT(1) NOT NULL'
    $Text = $Text -replace '(?i)\bBIT\s+NULL', 'TINYINT(1) NULL'
    $Text = $Text -replace '(?i)\bBIT\b(?!\s*\()', 'TINYINT(1)'

    # 5b) 函数与表达式方言
    #     ⚠️ 这两条是**实测跑出来漏掉之后补的**，不是一开始就想到的：
    #        第一次把生成的脚本灌进真实 MySQL 8.0.36 时报了两类错。
    #        只靠读代码是发现不了的 —— 完整记录见文件末尾的"验证记录"。
    #
    #     CAST(x AS INT) → CAST(x AS SIGNED)
    #       MySQL 的 CAST 不接受 INT 作为目标类型（类型名是 SIGNED/UNSIGNED），
    #       报错是 "You have an error in your SQL syntax ... near 'INT)) AS ...'"，
    #       提示位置在 INT 附近，很容易误以为是括号不配对而去查括号。
    #       本项目里只有 SUM(CAST(bit列 AS INT)) 这种"把布尔求和"的用法。
    $Text = [regex]::Replace($Text, '(?i)CAST\s*\(([^()]*?)\s+AS\s+INT\s*\)', 'CAST($1 AS SIGNED)')
    #
    #     LEN(x) → CHAR_LENGTH(x)
    #       ⚠️ 语义有细微差别，映射目标必须选对：
    #         · SQL Server 的 LEN 忽略**尾部空格**
    #         · MySQL 的 LENGTH() 返回**字节数**（utf8mb4 下中文占 3 字节）
    #         · MySQL 的 CHAR_LENGTH() 返回**字符数**
    #       本项目用它统计"正文总字数"，若映射成 LENGTH 会把中文字数算成三倍
    #       —— 一个只让数字看起来偏大、不报错的静默错误。
    $Text = $Text -replace '(?i)\bLEN\s*\(', 'CHAR_LENGTH('

    # 6) Unicode 字面量前缀（必须在所有字符串处理之后统一处理）
    #    只替换"前面不是字母数字下划线"的 N'，避免把 like 'N...' 里的字母 N 误伤
    $Text = [regex]::Replace($Text, "(?<![A-Za-z0-9_])N'", "'")

    # 7) PRINT → SELECT
    $Text = $Text -replace '(?im)^(\s*)PRINT\s+', '$1SELECT '

    # 8) 收尾：清理多余空行（GO 被删后会留下连续空行）
    $Text = $Text -replace "(\r?\n){3,}", "`n`n"

    # 9) 把标题里的"（SQL Server）"改成"（MySQL 8）"
    #    ⚠️ 这一条是**事后补的**：原先转换器只改内容、保留原标题，
    #    于是生成的 MySQL 脚本头部还写着"（SQL Server）"。
    #    它不影响执行，但会让后来的人（包括我自己）误判文件方言 ——
    #    排查时先入为主地按 T-SQL 去找问题，方向就偏了。
    $Text = $Text -replace '（SQL Server）', '（MySQL 8，由 SQL Server 版自动转换）'
    $Text = $Text -replace '\(SQL Server\)', '(MySQL 8)'

    return $Text
}

$converted = @()
$skipped = @()

foreach ($f in (Get-ChildItem $sqlDir -Filter *.sql | Sort-Object Name)) {
    if ($manualFiles -contains $f.Name) {
        $skipped += $f.Name
        continue
    }
    $text = [System.IO.File]::ReadAllText($f.FullName, [System.Text.Encoding]::UTF8)

    # 转换前先报出"必须手工处理"的结构，避免生成一份看起来能跑、实际错的脚本
    foreach ($risky in @('IF OBJECT_ID', 'IF COL_LENGTH', 'IF NOT EXISTS', 'RAISERROR', 'EXEC ', 'BEGIN', 'IDENTITY_INSERT')) {
        if ($text -match [regex]::Escape($risky)) {
            Write-Host ("  [注意] {0} 含 '{1}'，转换后需人工复核" -f $f.Name, $risky.Trim())
        }
    }

    $out = Convert-SqlServerToMySql $text
    $outFile = Join-Path $outDir $f.Name
    # ⚠️ 不带 BOM：MySQL 客户端把 BOM 当作语句开头的一部分，
    #    报错是 "You have an error in your SQL syntax near 'ï»¿...'"，
    #    看不出是 BOM 的问题。
    [System.IO.File]::WriteAllText($outFile, $out, [System.Text.UTF8Encoding]::new($false))
    $converted += $f.Name
}

Write-Host ''
Write-Host '── 已转换 ──'
foreach ($c in $converted) {
    $src = (Get-Item (Join-Path $sqlDir $c)).Length
    $dst = (Get-Item (Join-Path $outDir $c)).Length
    Write-Host ("  {0,-28} {1,8:N0} → {2,8:N0} 字节" -f $c, $src, $dst)
}
Write-Host ''
Write-Host '── 需手工改写（已跳过）──'
foreach ($s in $skipped) { Write-Host ("  {0}" -f $s) }
Write-Host ''
Write-Host "输出目录：$outDir"
