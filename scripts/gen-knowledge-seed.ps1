<#
    gen-knowledge-seed.ps1 —— 由 CSV 源数据生成 knowledge_topic 的建表与种子 SQL。

    ── 为什么要有这个脚本 ──
    与仓库里 30_plan_seed.sql（源真 = src/mock/data/plans.js）同一套做法：
    内容与 SQL 分开，内容住在 svn 友好的 CSV 里，SQL 由机器生成并写明"不要手工编辑"。
    手工维护 100+ 条含换行中文长文本的 INSERT 语句，迟早会出现引号不配对、
    换行丢字、"改了 CSV 忘了改 SQL"这类问题，而它们在 SQL Server 上的表现
    只是"某条内容的正文少了一段"，不会报错，很难被发现。

    ── 这个脚本负责的四件事 ──
    1. 用 TextFieldParser 按 RFC 4180 解析 CSV（能正确处理字段内的换行与逗号）。
    2. **转义归一**：把正文里出现的半角双引号 "" 统一换成中文全角引号“”。
       CSV 用双引号做字段定界，字段内部再出现半角双引号会让解析结果产生歧义
       （写入时被吞掉、或把后面几列错位）；而这些引号在中文文案里本来就是
       引用或强调，用全角引号既不影响阅读，也不会再和定界符冲突。
    3. 单引号 '' 转义：SQL Server 的字符串字面量用单引号定界，正文里若出现
       单引号必须写成两个（例如 don''t）。中文文案里少见，但不能不处理。
    4. 按 20/30 两个脚本的文件头格式写出 80_knowledge.sql。

    ── 幂等性 ──
    生成的 SQL 开头 DELETE FROM knowledge_topic; 再带 IDENTITY_INSERT 显式指定 id。
    理由同 30_plan_seed.sql：这张表没有被任何表引用，重跑是安全的。

    用法：pwsh -File scripts/gen-knowledge-seed.ps1
#>

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

Add-Type -AssemblyName Microsoft.VisualBasic

$SqlDir = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $SqlDir 'sql'))) { $SqlDir = $PSScriptRoot }
$DataDir = Join-Path $SqlDir 'sql\data'
$OutFile = Join-Path $SqlDir 'sql\80_knowledge.sql'

$Inputs = @(
    @{ File = 'kb1_grade.csv'; Blurb = '知识库 1 ・ 分年级焦虑成因（32 条）与跨年级通用压力源（10 条）' }
    @{ File = 'kb2_cognition.csv'; Blurb = '知识库 2 ・ 认知误区与思维陷阱（76 条）' }
)

$Columns = @(
    'topic_code', 'source_kb', 'kind', 'item_no', 'grade_level', 'dimension', 'tag',
    'severity_level', 'title', 'summary', 'detail', 'solutions', 'read_minutes', 'priority'
)

# ── SQL Server 字符串字面量转义 ─────────────────────────────────────────────

<#
    把正文里的半角双引号折叠成一对合法中文引号。

    CSV 用双引号做字段定界，字段内部再出现半角双引号会让解析结果产生歧义
    （写入时被吞掉、或把后面几列错位）；而这些引号在中文文案里本来就是
    引用或强调，换成全角引号既不影响阅读，也不会再和定界符 / SQL 定界符冲突。

    做法是按出现顺序交替替换成 “ 与 ”，使成对的引号仍然成对。
    个数为奇数时最后一个保持左引号 —— 中文排版上不完美，但不会破坏语义，
    而且生成日志里会报出总数，便于人工回源数据修掉。
#>
function Convert-BalancedQuotes {
    param([string]$Text)
    if ([string]::IsNullOrEmpty($Text)) { return $Text }
    $sb = [System.Text.StringBuilder]::new($Text.Length)
    $open = $false
    foreach ($ch in $Text.ToCharArray()) {
        if ($ch -eq '"') {
            if ($open) { [void]$sb.Append([char]0x201D); $open = $false }
            else { [void]$sb.Append([char]0x201C); $open = $true }
        }
        else {
            [void]$sb.Append($ch)
        }
    }
    return $sb.ToString()
}

<#
    转成 SQL 字面量。空/空白 → NULL（对应库里 target_* 为 NULL 表示"通用"的既有口径）。
    单引号必须写成两个，否则字符串会提前闭合，后面整段变成语法错误。
#>
function ConvertTo-SqlText {
    param([string]$Value)
    if ([string]::IsNullOrWhiteSpace($Value)) { return 'NULL' }
    $v = Convert-BalancedQuotes $Value.Trim()
    $v = $v.Replace("'", "''")
    return "N'$v'"
}

<#
    把源数据里字面的反斜杠 n 还原成真实换行。

    ── 为什么需要这一步 ──
    CSV 的字段定界符是双引号，字段内部**可以**放真实换行（RFC 4180 允许），
    但那样每条记录在文件里会占好几行，人工核对序号、diff 定位都变得很难。
    所以 source 侧统一约定：**多行文本里的换行写成两个字面字符 `\n`**，
    由生成脚本负责还原成 SQL 里的真实换行。

    ── 不还原会怎样 ──
    `\n` 会被原样存进 NVARCHAR 列，前端按行 split 时什么也切不出来 ——
    表现为"解决方法那一段挤成一坨、①②③ 连在一起"。
    这个故障不会报错，看起来只是排版没做好，所以必须在这里处理干净。

    ⚠️ 顺序很重要：必须在单引号转义**之前**还原。
       反斜杠在 SQL 字符串里不是转义符，所以 `\n` → 换行 的替换
       放在转义前后都不会破坏引号，但放在前面语义更清楚。
#>
function Expand-LiteralNewlines {
    param([string]$Value)
    if ([string]::IsNullOrEmpty($Value)) { return $Value }
    # -replace 的替换串里 `n 是 PowerShell 的换行转义；模式串里反斜杠要转义成 \\
    return ($Value -replace '\\n', "`n")
}

<#
    去掉源数据里成对的 Markdown 粗体记号 `**`。

    ── 为什么要处理 ──
    这些正文是给**界面**读的纯文本，前端按段落直接渲染，不做 Markdown 解析。
    于是 `**节奏不同**` 会连星号一起显示出来，读起来像是排版坏了。
    （真机截图里出现过，所以这不是理论问题。）

    ── 为什么在生成阶段去掉、而不是回源数据手改 ──
    源数据里 18 行含 40 个 `**`，散在 detail / solutions 两列里。
    手工删容易漏，漏一个就在界面上留一对星号。统一在这里处理，
    源数据保持人类可读的加粗意图，产物一定是干净的。

    ⚠️ 只处理**成对**的：`\*\*(.+?)\*\*` 要求后面还有配对的 `**`。
       个数为奇数时最后一个 `**` 会原样留下 —— 宁可留一对可见的星号
       让人发现，也不要把半截文本吃掉。
#>
function Remove-MarkdownBold {
    param([string]$Value)
    if ([string]::IsNullOrEmpty($Value)) { return $Value }
    return ($Value -replace '\*\*(.+?)\*\*', '$1')
}

# ── 读取并校验 ──────────────────────────────────────────────────────────────
$allRows = New-Object System.Collections.Generic.List[object]
$stats = New-Object System.Collections.Generic.List[string]
$quoteFixes = 0

foreach ($input in $Inputs) {
    $path = Join-Path $DataDir $input.File
    if (-not (Test-Path $path)) { throw "缺少源文件：$path" }

    $parser = [Microsoft.VisualBasic.FileIO.TextFieldParser]::new($path, [System.Text.Encoding]::UTF8)
    $parser.TextFieldType = [Microsoft.VisualBasic.FileIO.FieldType]::Delimited
    $parser.SetDelimiters(',')
    $parser.HasFieldsEnclosedInQuotes = $true
    $parser.TrimWhiteSpace = $false

    $header = $parser.ReadFields()
    if ($null -eq $header) { throw "$($input.File)：文件为空" }
    for ($i = 0; $i -lt $Columns.Count; $i++) {
        if ($header[$i] -ne $Columns[$i]) {
            throw "$($input.File)：第 $($i + 1) 列表头应为 '$($Columns[$i])'，实际为 '$($header[$i])'"
        }
    }

    $n = 0
    while (-not $parser.EndOfData) {
        $fields = $parser.ReadFields()
        if ($null -eq $fields) { continue }
        if ($fields.Count -ne $Columns.Count) {
            throw "$($input.File)：第 $($n + 2) 条记录有 $($fields.Count) 个字段，期望 $($Columns.Count)"
        }
        $row = [ordered]@{}
        for ($i = 0; $i -lt $Columns.Count; $i++) {
            $value = $fields[$i]
            # 源数据里若混进半角双引号，CSV 解析阶段就会把它当成字段结束符：
            # 这一列被截断、后面各列整体错位，而解析本身不会报错。这里记数，
            # 生成时统一折叠成全角引号（见 Convert-BalancedQuotes）。
            if ($value -match '"') { $quoteFixes++ }
            # 源数据里的字面 \n 在这里还原成真实换行（见 Expand-LiteralNewlines）；
            # 成对的 Markdown 粗体记号在这里去掉（见 Remove-MarkdownBold）
            $row[$Columns[$i]] = Remove-MarkdownBold (Expand-LiteralNewlines $value)
        }
        $row['__file'] = $input.File
        $allRows.Add([pscustomobject]$row)
        $n++
    }
    $parser.Close()
    $stats.Add(("  {0,-22} {1,3} 条   {2}" -f $input.File, $n, $input.Blurb))
    Write-Host ("  {0} → {1} 条" -f $input.File, $n)
}

# ── 交叉校验：编码唯一、kind/维度词表正确 ───────────────────────────────────
#
# ⚠️ 这里刻意**不用** `$array -notcontains $value` 来判空串。
#    PowerShell 的比较运算符把空数组 / 空字符串当作"不匹配任何元素"，
#    `@('大一','大二') -notcontains ''` 返回 **True**，
#    于是"FALLACY 的 grade_level 留空"这条合法数据会被判成非法值。
#    所以空值一律先单独拿出来判断，其余才走词表包含检查。
$seen = @{}
$validKind = @('GRADE_CAUSE', 'GENERAL', 'FALLACY')
$validDim = @('抑郁', '焦虑', '人际', '学业', '适应', '就业', '睡眠', '危机')
$validGrade = @('大一', '大二', '大三', '大四', '通用')

foreach ($r in $allRows) {
    if ($seen.ContainsKey($r.topic_code)) { throw "topic_code 重复：$($r.topic_code)" }
    $seen[$r.topic_code] = $true

    if (-not $r.kind -or -not ($validKind -contains $r.kind)) {
        throw "$($r.topic_code)：kind 非法 '$($r.kind)'"
    }
    if (-not $r.dimension -or -not ($validDim -contains $r.dimension)) {
        throw "$($r.topic_code)：dimension 非法 '$($r.dimension)'"
    }
    # severity_level 允许留空（表示"这条不依赖评分"）
    if ($r.severity_level -and -not (@('ELEVATED', 'HIGH') -contains $r.severity_level)) {
        throw "$($r.topic_code)：severity_level 非法 '$($r.severity_level)'"
    }

    if ($r.kind -eq 'FALLACY') {
        # 认知误区不看年级，三列必须留空 —— 留了值说明源数据的列对错了位
        if ($r.grade_level) { throw "$($r.topic_code)：FALLACY 的 grade_level 必须留空，实际为 '$($r.grade_level)'" }
        if ($r.tag) { throw "$($r.topic_code)：FALLACY 的 tag 必须留空，实际为 '$($r.tag)'" }
        if ($r.severity_level) { throw "$($r.topic_code)：FALLACY 的 severity_level 必须留空" }
    }
    else {
        if (-not $r.grade_level -or -not ($validGrade -contains $r.grade_level)) {
            throw "$($r.topic_code)：grade_level 非法 '$($r.grade_level)'"
        }
        if (-not $r.tag) { throw "$($r.topic_code)：缺少 tag" }
        if ($r.kind -eq 'GRADE_CAUSE' -and $r.grade_level -eq '通用') {
            throw "$($r.topic_code)：GRADE_CAUSE 不应该标为通用（通用条目请用 kind=GENERAL）"
        }
        if ($r.kind -eq 'GENERAL' -and -not $r.severity_level) {
            throw "$($r.topic_code)：GENERAL 条目必须标 severity_level，否则它会在任何评分下都被推荐"
        }
    }
}

# ── 生成 SQL ────────────────────────────────────────────────────────────────
$csvHash = ($Inputs | ForEach-Object {
        $p = Join-Path $DataDir $_.File
        $h = (Get-FileHash $p -Algorithm SHA256).Hash.Substring(0, 16).ToLower()
        "       $($_.File.PadRight(22)) $h"
    }) -join "`n"

$sb = [System.Text.StringBuilder]::new()
[void]$sb.AppendLine('/* ============================================================================')
[void]$sb.AppendLine('   心语智护 —— 心理科普知识库种子（SQL Server）　80_knowledge.sql')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ⚠️ 本文件由脚本机器生成，不要手工编辑 —— 改了会在下次重新生成时被覆盖。')
[void]$sb.AppendLine('      生成脚本：scripts/gen-knowledge-seed.ps1')
[void]$sb.AppendLine('      源数据（CSV，UTF-8）：')
[void]$sb.AppendLine($csvHash)
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ── 内容构成 ──')
foreach ($line in $stats) { [void]$sb.AppendLine($line.TrimEnd()) }
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ── 两类条目的匹配方式完全不同 ──')
[void]$sb.AppendLine('      GRADE_CAUSE（年级成因）：按 grade_level 精确取该年级的 8 条，')
[void]$sb.AppendLine('          再按 dimension 与本次评分排序。学生是大二就只看大二那一组，')
[void]$sb.AppendLine('          所以"大二最容易焦虑的 8 件事"是可查的、可被追问的。')
[void]$sb.AppendLine('      GENERAL（通用压力源）：grade_level = 通用，任何年级都可出现，')
[void]$sb.AppendLine('          但要 severity_level 达到才推荐（ELEVATED 中风险 / HIGH 高风险）。')
[void]$sb.AppendLine('      FALLACY（认知误区）：不看年级，只按 dimension 挂到"评分偏向哪个维度"上。')
[void]$sb.AppendLine('          它补的是年级成因清单讲不到的那个方向。')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ── 与 intervention_plan 的分工（不要合并这两张表）──')
[void]$sb.AppendLine('      intervention_plan 是"要执行的干预方案"：匹配键是单一 target_problem 标签，')
[void]$sb.AppendLine('          一次只命中一个维度，有封面图、读完即止。')
[void]$sb.AppendLine('      knowledge_topic 是"要看懂的知识内容"：需要同时按年级筛 + 按多个评分')
[void]$sb.AppendLine('          维度排序，还要能解释"为什么推荐给你"。塞进一个标签列会立刻失真。')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('   ⚠️ 正文里的换行是**真实换行**（不是字面的反斜杠 n）。前端按行渲染，')
[void]$sb.AppendLine('      所以 detail / solutions 里的分段直接对应界面上的段落与条目。')
[void]$sb.AppendLine('   ⚠️ 所有中文串都带 N 前缀（NVARCHAR）。漏掉 N 时 SQL Server 会按')
[void]$sb.AppendLine('      当前排序规则做隐式转换，在 SQL_Latin1 排序规则下中文会变成问号。')
[void]$sb.AppendLine('   ============================================================================ */')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('USE [db_xinyu_zhi_hu];')
[void]$sb.AppendLine('GO')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('SET NOCOUNT ON;')
[void]$sb.AppendLine('GO')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('-- 幂等重建（本表不被任何表引用，重跑不影响测评记录与干预记录）')
[void]$sb.AppendLine('DELETE FROM knowledge_topic;')
[void]$sb.AppendLine('GO')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('SET IDENTITY_INSERT knowledge_topic ON;')
[void]$sb.AppendLine('GO')
[void]$sb.AppendLine('')

$id = 0
$lastKind = ''
foreach ($r in $allRows) {
    $id++
    $kindLabel = switch ($r.kind) {
        'GRADE_CAUSE' { "年级焦虑成因 ・ $($r.grade_level)" }
        'GENERAL' { '跨年级通用压力源' }
        'FALLACY' { "认知误区 ・ $($r.dimension)" }
        default { $r.kind }
    }
    if ($r.kind -ne $lastKind) {
        [void]$sb.AppendLine('')
        # ⚠️ 必须写成完整的 `/* ... */`，不能只写开头的 `/*`。
        #    SQL Server 的块注释是**可嵌套**的，一个没闭合的 `/*` 会把后面所有
        #    INSERT 全部吞掉，而 sqlcmd 只报一句"缺少注释的结尾标记"警告，
        #    退出码仍然是 0 —— 症状是"脚本跑完了但表里没数据"，很容易被误判成
        #    "种子脚本没生效"而去查别的地方。30_plan_seed.sql 的文件头也记着这条坑。
        [void]$sb.AppendLine(('/* ── {0} {1} */' -f $kindLabel, ('─' * [Math]::Max(4, 60 - $kindLabel.Length))))
        $lastKind = $r.kind
    }
    # 标题做定长截断只为让 SQL 里的注释整齐；正文本身不截断
    if ($r.title.Length -gt 34) {
        $title = $r.title.Substring(0, 34) + '…'
    }
    else {
        $title = $r.title
    }
    # ⚠️ `-f` 必须整体加括号。
    #    写成 `$sb.AppendLine("...{0}..." -f $a, $b)` 时，PowerShell 会把
    #    `-f` 之后的 `$a, $b` 当成**方法参数列表的一部分**去解析：
    #    结果是格式串只拿到一个参数（$a），运行到 {1} 就抛
    #    "Index (zero based) must be greater than or equal to zero and less than
    #     the size of the argument list"。
    #    这个错误只发生在生成阶段，已经写出的 SQL 不受影响，但脚本会中断在半路 ——
    #    症状是"只生成了前几条"，看日志才知道是格式化报错，而不是内容有问题。
    [void]$sb.AppendLine(("-- {0:d2}　{1}　{2}" -f $id, ($kindLabel.PadRight(18)), $title))

    $values = @(
        [string]$id
        ConvertTo-SqlText $r.topic_code
        ConvertTo-SqlText $r.source_kb
        ConvertTo-SqlText $r.kind
        [string][int]$r.item_no
        ConvertTo-SqlText $r.grade_level
        ConvertTo-SqlText $r.dimension
        ConvertTo-SqlText $r.tag
        ConvertTo-SqlText $r.severity_level
        ConvertTo-SqlText $r.title
        ConvertTo-SqlText $r.summary
        ConvertTo-SqlText $r.detail
        ConvertTo-SqlText $r.solutions
        [string][int]$r.read_minutes
        [string][int]$r.priority
        '1'
        'GETDATE()'
    )
    [void]$sb.AppendLine('INSERT INTO knowledge_topic (id, topic_code, source_kb, kind, item_no, grade_level, dimension, tag, severity_level, title, summary, detail, solutions, read_minutes, priority, status, create_time) VALUES (' + ($values -join ', ') + ');')
}
[void]$sb.AppendLine('GO')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('SET IDENTITY_INSERT knowledge_topic OFF;')
[void]$sb.AppendLine('GO')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('/* ── 自检：按来源与类型统计（期望 KB1=42 / KB2=76，合计 118）────────── */')
[void]$sb.AppendLine('SELECT source_kb AS 来源, kind AS 类型, COUNT(*) AS 条数')
[void]$sb.AppendLine('  FROM knowledge_topic')
[void]$sb.AppendLine(' GROUP BY source_kb, kind')
[void]$sb.AppendLine(' ORDER BY source_kb, kind;')
[void]$sb.AppendLine('')
[void]$sb.AppendLine('SELECT grade_level AS 年级, COUNT(*) AS 条数')
[void]$sb.AppendLine('  FROM knowledge_topic')
[void]$sb.AppendLine(' WHERE kind = N''GRADE_CAUSE''')
[void]$sb.AppendLine(' GROUP BY grade_level')
[void]$sb.AppendLine(' ORDER BY grade_level;')
[void]$sb.AppendLine('GO')

# UTF-8 无 BOM：sqlcmd -f 65001 读无 BOM 的 UTF-8；带 BOM 时 BOM 会作为
# 不可见字符进入第一条语句，在 SQL Server 上表现为"第一行语法错误"。
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
[System.IO.File]::WriteAllText($OutFile, $sb.ToString(), $utf8NoBom)

$bytes = [System.IO.File]::ReadAllBytes($OutFile)
$bom = ($bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF)
Write-Host ''
Write-Host ("生成完成：{0}" -f $OutFile)
Write-Host ("  条目总数 {0} 条，{1:N0} 字节，BOM = {2}" -f $allRows.Count, $bytes.Length, $bom)
if ($quoteFixes -gt 0) {
    Write-Host ("  ⚠ 源数据里有 {0} 个字段含半角双引号，已折叠为全角引号（只影响排版，不影响语义）" -f $quoteFixes)
}
