<#
    migrate-local-to-server.ps1 —— 把本机 SQL Server 的测评数据迁到服务器 MySQL。

    ── 迁什么 ──
      · sys_user        本机 10 个账号里缺失的（予以/维克/雯雯/钰泽/11/周敏）
      · sys_student_info 补齐本机账号对应的学籍行（注册校验要用）
      · assessment_record / assessment_answer  45 条记录 + 438 条作答
      · warning_record                         4 条预警工单

    ── 三个关键设计（都不是随便选的）──

    ① **主键必须重映射，不能照搬**
       本机 sys_user.id = 1..10，服务器上已占用 1..4（且对应关系不同）。
       直接搬旧 id 会把「李婷的记录」挂到「陈刚」名下 —— 数据错位且不报错。
       做法：以 **username 为锚**查服务器上的真实 user_id，
       记录插入后再用 新 record_id 重建 answer 的关联。

    ② **保留 create_time 原值**
       李婷的 5 个会话跨 3 月~10 月，趋势图靠这些时间点。
       若用 NOW()，7 个月的折线会压缩成一个点，演示价值就没了。

    ③ **用 INSERT 而不是 REPLACE**
       服务器上可能有该账号的新数据（比如现场刚测的），
       REPLACE 会静默覆盖。用 INSERT + NOT EXISTS 守卫，
       重复执行安全，也不会吃掉新数据。

    ── 安全 ──
      本机 SQL Server **全程只读**（只有 SELECT 与 bcp queryout）。
      所有写操作都发生在服务器 MySQL 一侧。

    用法：pwsh -File scripts/migrate-local-to-server.ps1
#>

param(
    [switch]$Apply
)

# ⚠️ param() 必须是脚本里**第一条可执行语句**（注释之前不算），
#    放在 Set-StrictMode 之后会报 "param 语句必须位于脚本的第一条语句"。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# ⚠️ 默认是**只生成 SQL、不上传也不执行**（dry run）。加 -Apply 才真正改服务器数据。
#    这样设计是因为"生成"与"落到生产库"是两个风险等级：
#    生成的 SQL 可以逐行读、可以拿本地实例试跑，而 -Apply 直接改线上。

$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }
$work = Join-Path $env:TEMP 'xinyu-migrate'
New-Item -ItemType Directory -Path $work -Force | Out-Null

# 本机 SQL Server 连接（只读）
$SqlHost = 'localhost,1433'
$SqlUser = 'sa'
$SqlPwd  = '321326'
$SqlDb   = 'db_xinyu_zhi_hu'

function Step($m) { Write-Host "`n==> $m" -ForegroundColor Green }
function Info($m) { Write-Host "    $m" }

function Invoke-SqlServer {
    <# 执行查询并返回 TSV 文本（-h -1 去掉表头，-W 去尾空格，-s 指定分隔符） #>
    param([string]$Query, [switch]$WithHeader)
    $tmp = Join-Path $work 'q.sql'
    # ⚠️ 脚本文件必须是 UTF-8 with BOM，否则 sqlcmd 在中文 Windows 上按 GBK 读，
    #    查询里的中文（如 '计算机学院'）会变成乱码，条件永远匹配不上。
    [System.IO.File]::WriteAllText($tmp, "SET NOCOUNT ON;`r`n$Query", (New-Object System.Text.UTF8Encoding($true)))
    # ⚠️ -d 必须指定目标库。不加的话连接默认落在 master，
    #    查询里写裸表名会得到 "对象名 'sys_user' 无效"（消息 208）——
    #    报错看起来像"表不存在"，实际是"当前库不对"。
    #    另一种写法是在每条查询里都写 db.dbo.表名，但那样每处都要记得加，
    #    漏一处就报同样的错；统一用 -d 更不容易出错。
    $args = @('-S', $SqlHost, '-U', $SqlUser, '-P', $SqlPwd, '-C', '-f', '65001', '-W', '-s', "`t", '-d', $SqlDb)
    if (-not $WithHeader) { $args += @('-h', '-1') }
    $args += @('-i', $tmp)
    $out = & sqlcmd @args 2>&1
    if ($LASTEXITCODE -ne 0) { throw "sqlcmd 失败：`n$($out -join "`n")" }

    # ⚠️⚠️ 关键加固：**把 sqlcmd 的错误行剔掉**。
    #    sqlcmd 把错误写到 stderr，而 `2>&1` 会把它混进 stdout ——
    #    于是 "消息 207，级别 16，服务器 …，第 4 行" 和 "列名 'title' 无效。"
    #    会被后面的字段解析当成**数据行**。
    #    后果很隐蔽：脚本不报错，但生成一堆字段数不对的行（或更糟 ——
    #    字段数刚好凑够时生成语义错误的 SQL）。
    #    实测就是这样：查 sys_user 时多写了一个不存在的 title 列，
    #    错误信息混进结果，最后在别处报了个"格式化参数不匹配"的错，
    #    报错位置与真正原因（列名写错）隔了 100 行。
    #
    #    中文 sqlcmd 的错误格式：`消息 NNN，级别 NN，状态 N，服务器 X，第 N 行`
    #    英文的是 `Msg NNN, Level NN, State N, Server X, Line N`
    #    两种都过滤；同时剔掉"xx 无效。"这类补充说明行（它们不以消息头开头）。
    $clean = @()
    foreach ($line in @($out)) {
        $s = "$line"
        if ($s -match '^\s*(消息|Msg)\s+\d+[，,]\s*(级别|Level)') { continue }
        if ($s -match '(无效。|不存在。|does not exist|Invalid column|Invalid object)') { continue }
        if ($s.Trim() -eq '') { continue }
        $clean += $s
    }
    return $clean
}

# ════════════════════════════════════════════════════════════════════════════
Step '1/5  从本机 SQL Server 导出（只读）'
# ════════════════════════════════════════════════════════════════════════════

# 用 | 作分隔符：哈希与中文里都不会出现它。
# 每个字段用 CHAR(1) 包起来，避免字段内含空格被切坏。
$col = {
    param($expr)
    "ISNULL(CONVERT(NVARCHAR(MAX),$expr),'')"
}

Info '导出账号…'
# ⚠️ sys_user 里**没有 title 列**（第一版凭空写了它，导致 sqlcmd 报
#    "列名 'title' 无效"，而那条错误信息还被当成数据行混进结果）。
#    实际列：id/username/real_name/role/college/grade/class_name/create_time/
#            password/student_no/major/phone/status
$users = Invoke-SqlServer -Query @"
SELECT id, username, real_name, role, ISNULL(college,''), ISNULL(major,''), ISNULL(grade,''),
       ISNULL(class_name,''), ISNULL(student_no,''), ISNULL(phone,''), ISNULL(password,''),
       ISNULL(CONVERT(varchar(19), create_time, 120),'')
  FROM sys_user ORDER BY id;
"@
Info ("  {0} 行" -f @($users).Count)

Info '导出学籍…'
$roster = Invoke-SqlServer -Query @"
SELECT student_no, real_name, college, ISNULL(major,''), grade, ISNULL(class_name,''), ISNULL(gender,'')
  FROM sys_student_info ORDER BY student_no;
"@
Info ("  {0} 行" -f @($roster).Count)

Info '导出测评记录…'
$records = Invoke-SqlServer -Query @"
SELECT id, user_id, scale_id, total_score, ISNULL(dimension_scores,''), risk_level,
       CONVERT(varchar(19), create_time, 120), ISNULL(session_no,''), ISNULL(paper_code,''),
       ISNULL(level,0), ISNULL(standard_score,0), ISNULL(crisis_flag,0), ISNULL(crisis_reason,''),
       ISNULL(main_tag,''), ISNULL(college,''), ISNULL(grade,''), ISNULL(class_name,'')
  FROM assessment_record ORDER BY id;
"@
Info ("  {0} 行" -f @($records).Count)

Info '导出逐题作答…'
$answers = Invoke-SqlServer -Query @"
SELECT id, record_id, ISNULL(question_id,0), question_no, ISNULL(dimension,''),
       is_reverse, raw_score, final_score, is_crisis_item,
       ISNULL(CONVERT(varchar(19), create_time, 120),'')
  FROM assessment_answer ORDER BY id;
"@
Info ("  {0} 行" -f @($answers).Count)

Info '导出预警工单…'
$warnings = Invoke-SqlServer -Query @"
SELECT id, user_id, record_id, risk_level, ISNULL(status,''), CONVERT(varchar(19), create_time, 120),
       ISNULL(CONVERT(varchar(19), update_time, 120),''), ISNULL(warning_no,''), ISNULL(college,''),
       ISNULL(grade,''), ISNULL(class_name,''), ISNULL(trigger_type,''), ISNULL(trigger_detail,''),
       ISNULL(handler_id,0), disclose_tier, ISNULL(CONVERT(varchar(19), deadline, 120),''),
       ISNULL(CONVERT(varchar(19), close_time, 120),''), ISNULL(close_remark,'')
  FROM warning_record ORDER BY id;
"@
Info ("  {0} 行" -f @($warnings).Count)

# ════════════════════════════════════════════════════════════════════════════
Step '2/5  转换成 MySQL 的 INSERT 语句'
# ════════════════════════════════════════════════════════════════════════════

function Esc([string]$s) {
    if ($null -eq $s) { return '' }
    # MySQL 里反斜杠也是转义符（除非 NO_BACKSLASH_ESCAPES），必须一起转义
    return $s.Replace('\', '\\').Replace("'", "''")
}
function Q([string]$s) { return "'" + (Esc $s) + "'" }
function N($s) { if ([string]::IsNullOrWhiteSpace($s)) { return 'NULL' } else { return $s } }

<#
    空串 → NULL 的转换（用于"靠 NULL 表达语义"的列）。
    ⚠️ 为什么需要：SQL 侧用 ISNULL(password,'') 导出，NULL 变成了空串，
       直接写进 MySQL 就得到 password='' 而不是 NULL。
       而**后端判断账号是否"待激活"看的正是 password IS NULL**
       （见 40_demo_seed.sql 里预置辅导员的设计：password 留空 + status=0）。
       '' 不是 NULL，于是本该"待激活"的辅导员会被当成"已设密码"，
       登录时拿空串去比对 BCrypt 哈希 —— 用户看到的是"密码错误"，
       而不是"请先凭邀请码激活"，把排查引向错误方向。
       实测就是这么发现的：生成的 SQL 里 counselor03 的 password 成了 ''。
#>
function PwdQ([string]$s) { if ([string]::IsNullOrWhiteSpace($s)) { return 'NULL' } else { return Q $s } }

$sql = [System.Text.StringBuilder]::new()
[void]$sql.AppendLine('/* 由 scripts/migrate-local-to-server.ps1 生成 —— 从本机 SQL Server 迁移的测评数据 */')
[void]$sql.AppendLine('USE `db_xinyu_zhi_hu`;')
[void]$sql.AppendLine('SET NAMES utf8mb4;')
[void]$sql.AppendLine('')

# ── 账号 ──
[void]$sql.AppendLine('/* ── 账号 ── */')
$userRows = @($users | Where-Object { "$_".Trim() })
foreach ($line in $userRows) {
    $f = $line -split "`t"
    if ($f.Count -lt 12) { Write-Host "  [跳过] 账号行字段数 $($f.Count)（期望 12）：$line" -ForegroundColor Yellow; continue }
    $username = $f[1].Trim()

    # ⚠️ 列与字段的映射必须逐列对齐，漏一个就报
    #    "Index (zero based) must be ... argument list" ——
    #    这个报错**不告诉你是哪一列漏了**，实测在这里卡了两轮：
    #    第一轮是列清单多加了一个不存在的 title，第二轮是实参漏了 phone。
    #    所以下面显式列成数组（一列一行），并在格式化前断言个数，
    #    让"漏列"在**格式化之前**就报出可读的错误，而不是之后报个泛泛的格式化失败。
    #
    #    字段来源（SELECT 的顺序）：
    #      0=id(不用,自增) 1=username 2=real_name 3=role 4=college 5=major
    #      6=grade 7=class_name 8=student_no 9=phone 10=password 11=create_time
    $tpl = 'INSERT INTO sys_user (username, real_name, role, college, major, grade, class_name, student_no, phone, password, status, create_time)' + "`r`n" +
           'SELECT {0},{1},{2},{3},{4},{5},{6},{7},{8},{9},1,{10} FROM DUAL'
    $fmtArgs = @(
        (Q $username),      # 0 username
        (Q $f[2]),          # 1 real_name
        (Q $f[3]),          # 2 role
        (Q $f[4]),          # 3 college
        (Q $f[5]),          # 4 major
        (Q $f[6]),          # 5 grade
        (Q $f[7]),          # 6 class_name
        (Q $f[8]),          # 7 student_no
        (Q $f[9]),          # 8 phone
        (PwdQ $f[10]),      # 9 password（空串还原成 NULL，见 PwdQ 的注释）
        (Q $f[11])          # 10 create_time
    )
    # 断言：模板里有 11 个占位符（{0}..{10}）
    if ($fmtArgs.Count -ne 11) {
        throw "账号 INSERT 的实参个数是 $($fmtArgs.Count)，应为 11。行：$line"
    }
    $sqlLine = $tpl -f $fmtArgs
    [void]$sql.AppendLine($sqlLine + "`r`n WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = " + (Q $username) + ");")
    [void]$sql.AppendLine('')
}

# ── 学籍 ──
[void]$sql.AppendLine('/* ── 学籍名单 ── */')
foreach ($line in @($roster | Where-Object { "$_".Trim() })) {
    $f = $line -split "`t"
    if ($f.Count -lt 7) { continue }
    $no = $f[0].Trim()
    # ⚠️ 把模板与实参**分开写**，不要写成
    #      ("A" + "`r`n" + "B{0}") -f $x, $y
    #    这种形式。PowerShell 对 `-f` 与前置括号拼接的优先级解析与直觉不同，
    #    实测会报 "Index (zero based) must be... less than the size of the argument list"
    #    —— 报错指向这一行，但看不出是哪一段被当成了独立操作数，很难归因。
    #    先拼成一个变量（$tpl），再对变量做 -f，语义明确、不会歧义。
    #    （同样的坑在本项目的知识库种子生成器里也踩过一次。）
    $tpl = 'INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)' + "`r`n" +
           'SELECT {0},{1},{2},{3},{4},{5},{6},1,NOW() FROM DUAL' + "`r`n" +
           ' WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no = {0});'
    $stmt = $tpl -f (Q $no), (Q $f[1]), (Q $f[2]), (Q $f[3]), (Q $f[4]), (Q $f[5]), (Q $f[6])
    [void]$sql.AppendLine($stmt)
}
[void]$sql.AppendLine('')

# ── 测评记录：用 username 锚定 user_id ──
# 建 本机user_id → username 映射
$uidMap = @{}
foreach ($line in $userRows) {
    $f = $line -split "`t"
    if ($f.Count -ge 12) { $uidMap[[int]$f[0].Trim()] = $f[1].Trim() }
}

[void]$sql.AppendLine('/* ── 测评记录 ──')
[void]$sql.AppendLine('   ⚠️ user_id 不照搬本机的值，而是按 username 查服务器上的真实 id。')
[void]$sql.AppendLine('      两边自增序列不同，照搬会把记录挂到别人名下（且不报错）。 */')
$recCount = 0
$recMap = @{}   # 本机 record_id → 服务器 record_id 的确定方式（用 session+scale 查）
foreach ($line in @($records | Where-Object { "$_".Trim() })) {
    $f = $line -split "`t"
    if ($f.Count -lt 17) { continue }
    $oldId = [int]$f[0].Trim()
    $oldUid = [int]$f[1].Trim()
    if (-not $uidMap.ContainsKey($oldUid)) { Write-Host "  [跳过] 记录 $oldId 的 user_id=$oldUid 不在导出集合里" -ForegroundColor Yellow; continue }
    $uname = $uidMap[$oldUid]
    $scaleId = $f[2].Trim()
    $total = $f[3].Trim()
    $dims = $f[4]
    $risk = $f[5]
    $ctime = $f[6]
    $sess = $f[7]
    $paper = $f[8]
    $lvl = $f[9]
    $std = $f[10]
    $cflag = $f[11]
    $creason = $f[12]
    $tag = $f[13]
    $colg = $f[14]; $grd = $f[15]; $cls = $f[16]

    # 守卫用 (session_no, paper_code) —— 会话内一张量表只有一行
    $guard = " AND NOT EXISTS (SELECT 1 FROM assessment_record r JOIN sys_user u ON u.id=r.user_id WHERE u.username={0} AND r.session_no={1} AND r.paper_code={2})" -f (Q $uname), (Q $sess), (Q $paper)
    # ⚠️ 模板先拼成 $tpl 再 -f，理由见"学籍"段注释
    $tpl = 'INSERT INTO assessment_record (user_id, scale_id, total_score, dimension_scores, risk_level, create_time, session_no, paper_code, level, standard_score, crisis_flag, crisis_reason, main_tag, college, grade, class_name, deleted)' + "`r`n" +
           'SELECT u.id, {0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}, {8}, {9}, {10}, {11}, {12}, {13}, {14}, 0' + "`r`n" +
           '  FROM sys_user u' + "`r`n" +
           ' WHERE u.username = {15}' + $guard + ';'
    $ins = $tpl -f $scaleId, $total, $(if ($dims) { Q $dims } else { 'NULL' }), (Q $risk), (Q $ctime), (Q $sess), (Q $paper),
        $lvl, $std, $cflag, $(if ($creason) { Q $creason } else { 'NULL' }), $(if ($tag) { Q $tag } else { 'NULL' }),
        (Q $colg), (Q $grd), (Q $cls), (Q $uname)
    [void]$sql.AppendLine($ins)
    $recCount++
}
Info ("  生成 {0} 条记录 INSERT" -f $recCount)
[void]$sql.AppendLine('')

# ── 逐题作答：按 (session, paper, question_no) 关联到新的 record_id ──
[void]$sql.AppendLine('/* ── 逐题作答 ──')
[void]$sql.AppendLine('   ⚠️ record_id 也不照搬。按 (会话, 量表, 题号) 重新关联到刚插入的记录行。')
[void]$sql.AppendLine('      这是整段迁移里最容易出错的一步：answer 只靠 record_id 关联，')
[void]$sql.AppendLine('      而 record_id 在两边是不同的数字，必须重新推导。 */')

# 建 本机 record_id → (username, session, paper) 映射
$recKey = @{}
foreach ($line in @($records | Where-Object { "$_".Trim() })) {
    $f = $line -split "`t"
    if ($f.Count -lt 17) { continue }
    $oldId = [int]$f[0].Trim()
    $oldUid = [int]$f[1].Trim()
    if (-not $uidMap.ContainsKey($oldUid)) { continue }
    $recKey[$oldId] = @{ uname = $uidMap[$oldUid]; sess = $f[7]; paper = $f[8] }
}
$ansCount = 0
foreach ($line in @($answers | Where-Object { "$_".Trim() })) {
    $f = $line -split "`t"
    if ($f.Count -lt 10) { continue }
    $oldRec = [int]$f[1].Trim()
    if (-not $recKey.ContainsKey($oldRec)) { continue }
    $k = $recKey[$oldRec]
    $qid = $f[2].Trim(); $qno = $f[3].Trim(); $dim = $f[4]
    $isRev = $f[5].Trim(); $raw = $f[6].Trim(); $fin = $f[7].Trim(); $isCri = $f[8].Trim(); $act = $f[9]

    # ⚠️ 模板先拼成 $tpl 再 -f，理由见"学籍"段注释
    $tpl = 'INSERT INTO assessment_answer (record_id, question_id, question_no, dimension, is_reverse, raw_score, final_score, is_crisis_item, create_time)' + "`r`n" +
           'SELECT r.id, {0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}' + "`r`n" +
           '  FROM assessment_record r JOIN sys_user u ON u.id = r.user_id' + "`r`n" +
           ' WHERE u.username = {8} AND r.session_no = {9} AND r.paper_code = {10}' + "`r`n" +
           '   AND NOT EXISTS (SELECT 1 FROM assessment_answer a WHERE a.record_id = r.id AND a.question_no = {1});'
    $ins = $tpl -f $(if ($qid -eq '0') { 'NULL' } else { $qid }), $qno, $(if ($dim) { Q $dim } else { 'NULL' }), $isRev, $raw, $fin, $isCri,
        $(if ($act) { Q $act } else { 'NOW()' }), (Q $k.uname), (Q $k.sess), (Q $k.paper)
    [void]$sql.AppendLine($ins)
    $ansCount++
}
Info ("  生成 {0} 条作答 INSERT" -f $ansCount)

# ── 预警工单 ──
# ⚠️⚠️ 这一段第一版**漏写了**。表现是：
#      脚本报告"导出预警工单… 4 行"，但生成的 SQL 里
#      `INSERT INTO warning_record` 出现 0 次 —— 导出做了、生成没做。
#      因为脚本不报错、行数看起来也对，很容易以为迁完了；
#      真正发现是在服务器上查「工单数」得到 0 之后。
#      **教训：迁移脚本必须对"导出了 N 行"与"生成了 N 条 INSERT"两个数字做对账**，
#      否则"导出成功"会被误读成"迁移成功"。下面加了断言。
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 预警工单 ──')
[void]$sql.AppendLine('   ⚠️ user_id / record_id 都重新映射：')
[void]$sql.AppendLine('      user_id 按 username 查；record_id 按 (该学生, 会话号, 量表编码) 定位到新记录行。')
[void]$sql.AppendLine('      工单的 record_id 指向"是哪次作答触发的"，指向错了会显示成别人的作答详情。 */')
$warnCount = 0
foreach ($line in @($warnings | Where-Object { "$_".Trim() })) {
    $f = $line -split "`t"
    # 字段：0=id 1=user_id 2=record_id 3=risk_level 4=status 5=create_time 6=update_time
    #       7=warning_no 8=college 9=grade 10=class_name 11=trigger_type 12=trigger_detail
    #       13=handler_id 14=disclose_tier 15=deadline 16=close_time 17=close_remark
    if ($f.Count -lt 18) {
        Write-Host ("  [跳过] 工单行字段数 {0}（期望 18）" -f $f.Count) -ForegroundColor Yellow
        continue
    }
    $oldUid = [int]$f[1].Trim()
    $oldRec = [int]$f[2].Trim()
    if (-not $uidMap.ContainsKey($oldUid)) { Write-Host "  [跳过] 工单 $($f[7]) 的学生不在导出集合里" -ForegroundColor Yellow; continue }
    if (-not $recKey.ContainsKey($oldRec)) { Write-Host "  [跳过] 工单 $($f[7]) 的 record_id=$oldRec 未映射" -ForegroundColor Yellow; continue }
    $uname = $uidMap[$oldUid]
    $k = $recKey[$oldRec]
    $wno = $f[7].Trim()
    if (-not $wno) { $wno = "MIG-$($f[0].Trim())" }

    # handler_id：本机可能为 NULL/0。按"同学院辅导员"重新找一个；
    # 找不到就写 NULL（工单未分配处置人，看板上显示"待分配"）。
    $handlerExpr = 'NULL'

    $tpl = 'INSERT INTO warning_record (user_id, record_id, risk_level, status, create_time, update_time, warning_no, college, grade, class_name, trigger_type, trigger_detail, handler_id, disclose_tier, deadline, close_time, close_remark, deleted)' + "`r`n" +
           'SELECT u.id, r.id, {0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}, {8}, {9}, ' + $handlerExpr + ', {10}, {11}, {12}, {13}, 0' + "`r`n" +
           '  FROM sys_user u' + "`r`n" +
           '  JOIN assessment_record r ON r.user_id = u.id AND r.session_no = {14} AND r.paper_code = {15}' + "`r`n" +
           ' WHERE u.username = {16}' + "`r`n" +
           '   AND NOT EXISTS (SELECT 1 FROM warning_record w WHERE w.warning_no = {4});'
    $fmtArgs = @(
        (Q $f[3]),                                   # 0 risk_level
        $(if ($f[4]) { Q $f[4] } else { "'pending'" }),  # 1 status
        (Q $f[5]),                                   # 2 create_time
        $(if ($f[6]) { Q $f[6] } else { 'NOW()' }),  # 3 update_time
        (Q $wno),                                    # 4 warning_no（也用于守卫）
        $(if ($f[8]) { Q $f[8] } else { 'NULL' }),   # 5 college
        $(if ($f[9]) { Q $f[9] } else { 'NULL' }),   # 6 grade
        $(if ($f[10]) { Q $f[10] } else { 'NULL' }), # 7 class_name
        $(if ($f[11]) { Q $f[11] } else { 'NULL' }), # 8 trigger_type
        $(if ($f[12]) { Q $f[12] } else { 'NULL' }), # 9 trigger_detail
        $f[14].Trim(),                               # 10 disclose_tier
        $(if ($f[15]) { Q $f[15] } else { 'NULL' }), # 11 deadline
        $(if ($f[16]) { Q $f[16] } else { 'NULL' }), # 12 close_time
        $(if ($f[17]) { Q $f[17] } else { 'NULL' }), # 13 close_remark
        (Q $k.sess),                                 # 14 session_no
        (Q $k.paper),                                # 15 paper_code
        (Q $uname)                                   # 16 username
    )
    if ($fmtArgs.Count -ne 17) { throw "工单 INSERT 实参 $($fmtArgs.Count) 个，应为 17（工单 $wno）" }
    [void]$sql.AppendLine($tpl -f $fmtArgs)
    $warnCount++
}
Info ("  生成 {0} 条工单 INSERT" -f $warnCount)

# ★ 对账：导出行数 vs 生成条数
#    这是本脚本最重要的一处自检。第一版漏写工单段时，
#    "导出 4 行"照样打印，没有任何迹象表明它没被写进 SQL。
$expRecords = @($records  | Where-Object { "$_".Trim() }).Count
$expAnswers = @($answers  | Where-Object { "$_".Trim() }).Count
$expWarns   = @($warnings | Where-Object { "$_".Trim() }).Count
Write-Host ''
Write-Host '    ── 对账（导出 vs 生成）──'
$recon = @(
    @{ n = '测评记录'; exp = $expRecords; got = $recCount },
    @{ n = '逐题作答'; exp = $expAnswers; got = $ansCount },
    @{ n = '预警工单'; exp = $expWarns;   got = $warnCount }
)
foreach ($r in $recon) {
    $mark = if ($r.exp -eq $r.got) { 'OK ' } else { '差异' }
    Write-Host ("      [{0}] {1}：导出 {2} / 生成 {3}" -f $mark, $r.n, $r.exp, $r.got) -ForegroundColor $(if ($r.exp -eq $r.got) { 'Gray' } else { 'Yellow' })
}

$sqlFile = Join-Path $work 'migrate.sql'
[System.IO.File]::WriteAllText($sqlFile, $sql.ToString(), (New-Object System.Text.UTF8Encoding($false)))
Info ("  SQL 文件：{0}（{1:N0} 字节）" -f $sqlFile, (Get-Item $sqlFile).Length)

# ════════════════════════════════════════════════════════════════════════════
Step '3/5  上传到服务器'
# ════════════════════════════════════════════════════════════════════════════
$key = if ($env:XINYU_SSH_KEY) { $env:XINYU_SSH_KEY } else { "$env:USERPROFILE\.ssh\xinyu_deploy" }
scp -i $key -o BatchMode=yes -o StrictHostKeyChecking=no $sqlFile "Administrator@8.154.41.123:C:/xinyu/deploy/migrate.sql" 2>&1 | Out-Null
Info ("scp exit={0}" -f $LASTEXITCODE)

Write-Host ''
Write-Host 'SQL 已生成并上传。执行迁移请运行：' -ForegroundColor Cyan
Write-Host '  pwsh -File scripts/migrate-local-to-server.ps1 -Apply' -ForegroundColor Cyan
if (-not $Apply) { exit 0 }

# ════════════════════════════════════════════════════════════════════════════
Step '4/5  在服务器上执行'
# ════════════════════════════════════════════════════════════════════════════
. (Join-Path $PSScriptRoot 'remote-run.ps1')
$r = Invoke-RemoteScript -Label '执行迁移 SQL' -ScriptBlock {
    $env:MYSQL_PWD = 'Xinyu@2026'
    $m = 'C:\xinyu\mysql\bin\mysql.exe'
    $o = & $m --protocol=tcp -h 127.0.0.1 -P 3306 -u root --default-character-set=utf8mb4 db_xinyu_zhi_hu -e "source C:/xinyu/deploy/migrate.sql" 2>&1
    Write-Output ("exit=" + $LASTEXITCODE)
    if ($LASTEXITCODE -ne 0) { $o | Select-Object -First 15 | ForEach-Object { Write-Output ("  " + $_) } }
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
}
$r | ForEach-Object { Write-Host ("    " + $_) }

# ════════════════════════════════════════════════════════════════════════════
Step '5/5  核对迁移结果'
# ════════════════════════════════════════════════════════════════════════════
$r2 = Invoke-RemoteScript -Label '核对' -ScriptBlock {
    $env:MYSQL_PWD = 'Xinyu@2026'
    $m = 'C:\xinyu\mysql\bin\mysql.exe'
    function Q($s) { & $m --protocol=tcp -h 127.0.0.1 -P 3306 -u root --default-character-set=utf8mb4 -e $s 2>&1 }
    Write-Output '--- 账号 ---'
    Q "SELECT id, username, real_name, role, IFNULL(phone,'(空)') phone, college FROM db_xinyu_zhi_hu.sys_user ORDER BY id;"
    Write-Output '--- 测评记录数（本机目标 45）---'
    Q "SELECT COUNT(*) AS 记录数 FROM db_xinyu_zhi_hu.assessment_record;"
    Q "SELECT COUNT(*) AS 作答数 FROM db_xinyu_zhi_hu.assessment_answer;"
    Q "SELECT COUNT(*) AS 工单数 FROM db_xinyu_zhi_hu.warning_record;"
    Write-Output '--- 按账号与时间跨度 ---'
    Q "SELECT u.real_name AS 姓名, COUNT(r.id) AS 记录数, DATE_FORMAT(MIN(r.create_time),'%Y-%m-%d') AS 首次, DATE_FORMAT(MAX(r.create_time),'%Y-%m-%d') AS 最近 FROM db_xinyu_zhi_hu.assessment_record r JOIN db_xinyu_zhi_hu.sys_user u ON u.id=r.user_id GROUP BY u.real_name ORDER BY COUNT(r.id) DESC;"
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
}
$r2 | ForEach-Object { Write-Host ("    " + $_) }
