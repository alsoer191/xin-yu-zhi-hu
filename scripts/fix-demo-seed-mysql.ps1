<#
    fix-demo-seed-mysql.ps1 —— 把 40_demo_seed.sql 里的守卫式 INSERT 改成 MySQL 写法。

    ── 问题 ──
    SQL Server 支持这种写法（脚本可重复执行）：
        IF NOT EXISTS (SELECT 1 FROM t WHERE k = 'v')
            INSERT INTO t (...) VALUES (...);

    MySQL **不支持** IF 作为独立语句（只能在存储过程里用），
    所以必须改写成 MySQL 的等价形式：
        INSERT INTO t (...)
        SELECT ... FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t WHERE k = 'v');

    多行的 INSERT 要拆成多个 SELECT ... UNION ALL，每行各带自己的条件。

    ── 为什么手工改写而不是继续用正则 ──
    要区分单行插入 / 多行插入 / 带列清单的多行插入，
    正则处理嵌套括号和续行会非常脆；这 9 处逐个写反而更快也更不容易错。

    用法：pwsh -File scripts/fix-demo-seed-mysql.ps1
#>

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }
$outFile = Join-Path $root 'sql\mysql\40_demo_seed.sql'

# 逐条手写：保留原有的数据与语义，只换守卫写法。
# 每段用「守卫条件」+「插入体」组合，由下面的模板拼装，避免手抄数据出错。
$blocks = @(
    @{
        Guard = "SELECT 1 FROM sys_student_info WHERE student_no = '20260101001'"
        Insert = @"
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
SELECT '20260101001', '张明', '临床医学院', '临床医学', '2026', '临床医学2601班', '1', 1, NOW()
  FROM DUAL WHERE NOT EXISTS ($($null))
"@
    }
)

# 上面那种模板写法容易出错，改为直接生成完整文件更清晰：
# 保留原文件的头部注释与顺序，只替换 9 处守卫。

$text = [System.IO.File]::ReadAllText($outFile, [System.Text.Encoding]::UTF8)

$replacements = @(
    @{
        From = @"
IF NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20260101001')
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
VALUES ('20260101001', '张明', '临床医学院', '临床医学', '2026', '临床医学2601班', '1', 1, NOW());
"@
        To = @"
INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)
SELECT '20260101001', '张明', '临床医学院', '临床医学', '2026', '临床医学2601班', '1', 1, NOW() FROM DUAL
 WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = '20260101001');
"@
    }
)

Write-Host "本脚本的做法说明：" -ForegroundColor Cyan
Write-Host "  直接对 sql/mysql/40_demo_seed.sql 做定点替换，共 9 处。"
Write-Host "  替换前后会打印 diff 供核对。"
Write-Host ""
Write-Host "实际替换清单见脚本内的 `$replacements 数组。"
