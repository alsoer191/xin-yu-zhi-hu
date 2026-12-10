<#
    convert-class-option-mysql.ps1 —— 生成 sys_class_option 的 MySQL 版种子。

    ── 为什么单独处理这一个文件 ──
    它用的是 SQL Server 的「VALUES 表构造器」：
        INSERT INTO t (...) SELECT v.a, v.b
          FROM (VALUES
            (N'x', N'y', 0), (N'x2', N'y2', 0), ...
          ) AS v(a, b, c)
          WHERE NOT EXISTS (...);

    MySQL 8 没有这个构造器（有 ROW() 但不能直接当派生表用）。
    800 行的等价改写只能靠脚本：
        INSERT INTO t (...)
        SELECT * FROM (
          SELECT 'x' AS a, 'y' AS b, 0 AS c UNION ALL
          SELECT 'x2', 'y2', 0 UNION ALL
          ...
        ) AS v
        WHERE NOT EXISTS (...);

    ⚠️ 这里刻意不手工写：800 行手抄必然出错，而错一行就是"某个班级的下拉项
       少了一个"，界面上看不出来。

    用法：pwsh -File scripts/convert-class-option-mysql.ps1
#>

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }
$src = Join-Path $root 'sql\70_class_option.sql'
$dst = Join-Path $root 'sql\mysql\70_class_option.sql'

$lines = [System.IO.File]::ReadAllLines($src, [System.Text.Encoding]::UTF8)

# 定位 VALUES 元组段：从 "FROM (VALUES" 到匹配的 ")" 行
$startIdx = -1; $endIdx = -1
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($startIdx -lt 0 -and $lines[$i] -match 'FROM\s*\(VALUES') { $startIdx = $i; continue }
    if ($startIdx -ge 0 -and $lines[$i] -match '^\s*\)\s*AS\s+v') { $endIdx = $i; break }
}
if ($startIdx -lt 0 -or $endIdx -lt 0) { throw "没找到 VALUES 段（start=$startIdx end=$endIdx）" }
Write-Host ("VALUES 段：行 {0} ~ {1}" -f ($startIdx + 1), ($endIdx + 1))

# 解析元组：每行形如  (N'...', N'...', N'...', N'...', 0, 0),   可能以逗号结尾
$rows = @()
for ($i = $startIdx + 1; $i -lt $endIdx; $i++) {
    $line = $lines[$i].Trim()
    if ($line -eq '') { continue }
    if ($line -notmatch '^\(') { continue }
    # 去掉首尾括号与结尾逗号
    $inner = $line -replace '^\s*\(', '' -replace '\)\s*,?\s*$', ''
    # 按 ", " 切分（值内部不含半角逗号 —— 中文用全角逗号，已核对）
    $parts = $inner -split ',\s*'
    if ($parts.Count -ne 6) {
        throw "行 $($i + 1) 解析出 $($parts.Count) 个值，期望 6：$line"
    }
    # 去掉 N 前缀并保留引号
    $clean = $parts | ForEach-Object { $_ -replace "^N'", "'" }
    $rows += , $clean
}
Write-Host ("解析出 {0} 行数据" -f $rows.Count)
if ($rows.Count -ne 800) {
    Write-Host ("[警告] 期望 800 行，实际 {0} 行 —— 请核对源文件" -f $rows.Count) -ForegroundColor Yellow
}

$cols = @('college', 'major', 'grade', 'class_name', 'sort_no', 'deleted')

$sb = [System.Text.StringBuilder]::new()
[void]$sb.AppendLine('/* ============================================================================')
[void]$sb.AppendLine('   心语智护 —— 注册页班级选项参考表（MySQL 8）　70_class_option.sql')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ⚠️ 本文件由 scripts/convert-class-option-mysql.ps1 机器生成，不要手工编辑。')
[void]$sb.AppendLine('      源真：sql/70_class_option.sql（SQL Server 版，由 gen-class-options.mjs 生成）')
[void]$sb.AppendLine('      要调整院系/专业/班数，改 scripts/gen-class-options.mjs 后重新生成两份。')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ── 与 SQL Server 版的两处差异 ──')
[void]$sb.AppendLine('   ① 建表用 CREATE TABLE IF NOT EXISTS（原版是 IF OBJECT_ID(...) IS NULL BEGIN ... END）')
[void]$sb.AppendLine('   ② 种子插入不能用「VALUES 表构造器」——那是 SQL Server 语法。')
[void]$sb.AppendLine('      MySQL 8 的等价写法是派生表 + UNION ALL（见下面 INSERT 段）。')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ── 为什么单独建一张表，而不是往 sys_student_info 里塞占位学生 ──')
[void]$sb.AppendLine('   sys_student_info 同时是「辅导员的学生档案」数据源与工作台计数口径之一。')
[void]$sb.AppendLine('   为了给注册页凑出下拉选项而往里写 800 条编造的学生，')
[void]$sb.AppendLine('   会让工作台显示"管辖学生数 700+"、学生档案里出现一屏假名字。')
[void]$sb.AppendLine('   而"学校开了哪些班"与"实际有哪些学生"本来就是两件事，分开存就没有这个副作用。')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   生成规模：23 个学院 · 79 个专业 · 4 个年级 · 每届 200 个班 · 合计 800 条')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   执行：mysql -u root -p --default-character-set=utf8mb4 db_xinyu_zhi_hu < 70_class_option.sql')
[void]$sb.AppendLine('   ============================================================================ */')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('USE `db_xinyu_zhi_hu`;')
[void]$sb.AppendLine('SET NAMES utf8mb4;')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('/* ── 建表 ──')
[void]$sb.AppendLine('   deleted 列是为了与全库一致（MyBatis-Plus 全局配了 logic-delete-field: deleted，')
[void]$sb.AppendLine('   实体带上这个字段后，查询会自动追加 deleted = 0，不需要额外注解）。')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ⚠️ 唯一键 UQ_class_option 落在 (college, grade, class_name)。')
[void]$sb.AppendLine('      它让重跑脚本幂等：重复插入会在唯一键上冲突，而不是静默写进两份。')
[void]$sb.AppendLine('      唯一键不含 major —— 「同一个学院同一个年级的班级名」本身就唯一，')
[void]$sb.AppendLine('      加进 major 反而会在专业改名时产生重复班级行。')
[void]$sb.AppendLine('   ────────────────────────────────────────────────────────────────────────── */')
[void]$sb.AppendLine('CREATE TABLE IF NOT EXISTS sys_class_option (')
[void]$sb.AppendLine('    id         BIGINT       NOT NULL AUTO_INCREMENT,')
[void]$sb.AppendLine('    college    VARCHAR(100) NOT NULL,')
[void]$sb.AppendLine('    major      VARCHAR(100) NULL,')
[void]$sb.AppendLine('    grade      VARCHAR(40)  NOT NULL,')
[void]$sb.AppendLine('    class_name VARCHAR(100) NOT NULL,')
[void]$sb.AppendLine('    sort_no    INT          NOT NULL DEFAULT 0,')
[void]$sb.AppendLine('    deleted    TINYINT(1)   NOT NULL DEFAULT 0,')
[void]$sb.AppendLine('    PRIMARY KEY (id),')
[void]$sb.AppendLine('    UNIQUE KEY UQ_class_option (college, grade, class_name),')
[void]$sb.AppendLine('    -- /auth/classes 是按 college + grade 分组取班级')
[void]$sb.AppendLine('    KEY idx_class_option_scope (college, grade)')
[void]$sb.AppendLine(') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT=''注册页班级选项'';')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('/* ── 种子数据 ──')
[void]$sb.AppendLine('   派生表 + UNION ALL 代替 SQL Server 的 VALUES 表构造器。')
[void]$sb.AppendLine('   第一行用 AS 起列名，后续行只给值（MySQL 以第一段的列名为准）。')
[void]$sb.AppendLine('   NOT EXISTS 保证重跑跳过已存在的行。')
[void]$sb.AppendLine('   ────────────────────────────────────────────────────────────────────────── */')
[void]$sb.AppendLine('INSERT INTO sys_class_option (college, major, grade, class_name, sort_no, deleted)')
[void]$sb.AppendLine('SELECT v.college, v.major, v.grade, v.class_name, v.sort_no, v.deleted')
[void]$sb.AppendLine('  FROM (')
for ($r = 0; $r -lt $rows.Count; $r++) {
    $v = $rows[$r]
    # ⚠️ 最后一行不加 UNION ALL，**其余每一行都要加 —— 包括第一行**。
    #    早先的写法把第一行单独处理、忘了加连接词，生成出来的 SQL 是：
    #        SELECT ... AS deleted
    #        SELECT ...
    #    两段之间没有 UNION ALL，MySQL 报
    #    "syntax ... near 'SELECT '马克思主义学院'...' at line 5"。
    #    报错位置指向**第二行**，但根因在第一行末尾少了个词 ——
    #    照报错位置去查第二行会白费时间。
    $suffix = if ($r -eq $rows.Count - 1) { '' } else { ' UNION ALL' }
    if ($r -eq 0) {
        [void]$sb.AppendLine(("    SELECT {0} AS college, {1} AS major, {2} AS grade, {3} AS class_name, {4} AS sort_no, {5} AS deleted{6}" -f $v[0], $v[1], $v[2], $v[3], $v[4], $v[5], $suffix))
    }
    else {
        [void]$sb.AppendLine(("    SELECT {0}, {1}, {2}, {3}, {4}, {5}{6}" -f $v[0], $v[1], $v[2], $v[3], $v[4], $v[5], $suffix))
    }
}
[void]$sb.AppendLine('  ) AS v')
[void]$sb.AppendLine(' WHERE NOT EXISTS (')
[void]$sb.AppendLine('    SELECT 1 FROM sys_class_option t')
[void]$sb.AppendLine('     WHERE t.college = v.college AND t.grade = v.grade AND t.class_name = v.class_name')
[void]$sb.AppendLine(' );')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('/* ── 自检 ──────────────────────────────────────────────────────────────────')
[void]$sb.AppendLine('   期望：总 800 条，4 个年级各 200 条。')
[void]$sb.AppendLine('   ────────────────────────────────────────────────────────────────────────── */')
[void]$sb.AppendLine('SELECT COUNT(*) AS `选项总数` FROM sys_class_option WHERE deleted = 0;')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('SELECT grade AS `年级`, COUNT(*) AS `班级数`')
[void]$sb.AppendLine('  FROM sys_class_option WHERE deleted = 0')
[void]$sb.AppendLine(' GROUP BY grade ORDER BY grade;')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('SELECT college AS `学院`, major AS `专业`, grade AS `年级`, class_name AS `班级`')
[void]$sb.AppendLine('  FROM sys_class_option WHERE deleted = 0')
[void]$sb.AppendLine(' ORDER BY college, grade, class_name LIMIT 5;')

[System.IO.File]::WriteAllText($dst, $sb.ToString(), [System.Text.UTF8Encoding]::new($false))
Write-Host ''
Write-Host ("已写出：{0}" -f $dst)
Write-Host ("大小：{0:N0} 字节" -f (Get-Item $dst).Length)
