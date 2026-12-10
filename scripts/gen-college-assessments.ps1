<#
    gen-college-assessments.ps1 —— 为每个学院生成至少 N 个学生的测评记录（SQL）。

    ── 目标 ──
    让 23 个学院里**每个学院**至少有 3 个学生带测评记录。
    这样任何一个辅导员（范围 = 学院 [+ 年级]）登录后，
    数据大屏、工作台、学生档案都有真实可看的内容，而不是一片空白。

    ── 三条设计原则（都是为了"数据自洽"）──

    ① **风险等级由分数算出来，不是随机标的**
       若随机给 risk_level，会出现 "PHQ-9 粗分 2 但等级 HIGH" 这种数据 ——
       演示时点进学生详情，量表分数与风险等级对不上，比空数据更糟。
       所以每个档案先定**分数**，再按 ScaleDefs 的真实阈值反推等级：

         PHQ-9（粗分）  ≤4 NONE / ≤9 LOW / ≤14 MEDIUM / ≥15 HIGH
         GAD-7（粗分）  ≤4 NONE / ≤9 LOW / ≤14 MEDIUM / ≥15 HIGH
         SDS（标准分）  ≤52 NONE / ≤62 LOW / ≤72 MEDIUM / ≥73 HIGH
         SAS（标准分）  ≤49 NONE / ≤59 LOW / ≤69 MEDIUM / ≥70 HIGH

       ⚠️ SDS/SAS 的阈值作用在**标准分**上，而标准分 = Math.floor(粗分 × 1.25)。
          所以反推粗分时要 floor 回来，且生成的标准分必须正好等于
          floor(粗分×1.25) —— 否则详情页显示的标准分与粗分对不上。

    ② **main_tag 也按 ScoringEngine.deriveMainTag 的规则算**
       规则（见 ScoringEngine）：
         有危机条目阳性           → 危机
         SDS标准分≥63 或 PHQ9≥15  → 年级是大四(2023) ? 就业 : 抑郁
         SAS标准分≥60 或 GAD7≥15  → 焦虑
         SDS标准分≥53            → 就业 / 抑郁
         SAS标准分≥50            → 焦虑
         其余                     → 适应
       这样"问题标签排行"里的数字与逐条记录的分数一致。

    ③ **逐题作答也要造，且求和等于粗分**
       只写 assessment_record 不写 assessment_answer 的话，
       点开"查看作答明细"会是空的 —— 而这正是分级披露要演示的东西。
       所以按目标粗分摊成 N 个合法选项值（每题 0~3 或 1~4）。

    ── 不做的事 ──
    · 不生成预警工单。有危机条目阳性却不建工单，会在看板上看到
      "测评有危机但工单 0 条"。这是**刻意的**：工单由业务流程产生，
      要演示"危机 → 自动建单"这条链路时，应该现场跑一次测评而不是看造的数据。
    · 不动已有数据。只 INSERT，且用 NOT EXISTS 守卫，可重复执行。

    用法：pwsh -File scripts/gen-college-assessments.ps1
#>
param(
    [int]$PerCollege = 3,
    [string]$OutFile = "$PSScriptRoot\..\sql\mysql\95_seed_college_assessments.sql"
)

# ⚠️ param() 必须是脚本的**第一条可执行语句**（注释不算）。
#    放在 Set-StrictMode 之后会报 "The assignment expression is not valid" ——
#    报错指向 param 块里的赋值，看起来像变量名写错了，实际是位置问题。
#    这个坑在本项目的 knowledge 种子生成器与迁移脚本里各踩过一次。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'


$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }

# ── 与 ScaleDefs 一致的风险分档 ──────────────────────────────────────────────
# 阈值语义：ThresholdBand 是"上界含"，按升序取第一个 score <= upper 的档
function Get-RiskLevel([int]$score, [int[]]$uppers, [string[]]$levels) {
    for ($i = 0; $i -lt $uppers.Count; $i++) {
        if ($score -le $uppers[$i]) { return $levels[$i] }
    }
    return $levels[-1]
}
$PHQ9_UP = @(4, 9, 14, 999);      $PHQ9_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$GAD7_UP = @(4, 9, 14, 999);      $GAD7_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$SDS_UP  = @(52, 62, 72, 999);    $SDS_LV  = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$SAS_UP  = @(49, 59, 69, 999);    $SAS_LV  = @('NONE', 'LOW', 'MEDIUM', 'HIGH')

# 标准分 = floor(粗分 × 1.25)；这里给的是**标准分**，反推一个粗分并保证自洽
function RawFromStd([int]$std) {
    # 找最小的 raw 使 floor(raw*1.25) >= std 且恰好等于 std
    for ($raw = 1; $raw -le 80; $raw++) {
        if ([Math]::Floor($raw * 1.25) -eq $std) { return $raw }
    }
    # 该 std 不可达（例如 std=63 由 raw=51: 63.75→63 可达；
    # 但 std=61 不可达：raw48=60, raw49=61.25→61 可达）—— 兜底返回最接近的
    for ($raw = 1; $raw -le 80; $raw++) {
        if ([Math]::Floor($raw * 1.25) -ge $std) { return $raw }
    }
    return 1
}

# ── 学院 → 专业（从种子班级选项里取第一个专业，保证与班级命名自洽）──────
$collegeMajor = [ordered]@{
    '马克思主义学院'                 = '思想政治教育（师范）'
    '文学院'                         = '汉语言文学（师范）'
    '历史文化学院（考古文博学院）'   = '历史学（师范）'
    '新闻传播学院'                   = '新闻学'
    '外国语学院'                     = '英语（师范）'
    '政治与行政学院'                 = '政治学与行政学'
    '法学院'                         = '法学'
    '管理学院'                       = '人力资源管理'
    '商学院'                         = '经济学'
    '学前与初等教育学院'             = '小学教育（师范）'
    '教育学院'                       = '教育学（师范）'
    '数学科学学院'                   = '数学与应用数学（师范）'
    '物理与天文学院'                 = '物理学（师范）'
    '化学化工学院'                   = '化学（师范）'
    '生命科学学院'                   = '生物科学（师范）'
    '地理科学学院'                   = '地理科学（师范）'
    '计算机学院'                     = '计算机科学与技术'
    '电子信息工程学院'               = '电子信息工程'
    '环境科学与工程学院'             = '环境科学'
    '体育学院'                       = '体育教育（师范）'
    '美术学院'                       = '美术学（师范）'
    '书法学院'                       = '书法学'
    '音乐舞蹈学院'                   = '音乐学（师范）'
}

# ── 生成档案：每个档案给一组分数，等级与标签由分数推出 ────────────────────
# 学院按专业代码后缀编学号；年级轮换，让"近 12 个月趋势"按年级分组有内容。
$surnames = @('王','李','张','刘','陈','杨','赵','黄','周','吴','徐','孙','马','朱','胡','郭','何','高','林','罗')
$givens   = @('明','婷','浩','雨欣','子轩','思远','嘉怡','宇轩','梦琪','俊杰','欣怡','泽宇','诗涵','浩然','静怡','博文','雅静','天佑','晓彤','沐辰')

$sql = [System.Text.StringBuilder]::new()
[void]$sql.AppendLine('/* ============================================================================')
[void]$sql.AppendLine('   心语智护 —— 各学院演示测评数据（自动生成，勿手工编辑）')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   由 scripts/gen-college-assessments.ps1 生成。要调整数量或分数分布，')
[void]$sql.AppendLine('   改那个脚本再重新生成，不要直接改本文件。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ⚠️ merge 策略：全部使用 INSERT ... SELECT ... WHERE NOT EXISTS，')
[void]$sql.AppendLine('      按 (student_no) / (用户+会话+量表) 判重，可重复执行。')
[void]$sql.AppendLine('   ⚠️ 风险等级与 main_tag 都由分数按 ScaleDefs / ScoringEngine 的规则推出，')
[void]$sql.AppendLine('      不是随机标注 —— 保证点进详情看到的分数与等级一致。')
[void]$sql.AppendLine('   ============================================================================ */')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('USE `db_xinyu_zhi_hu`;')
[void]$sql.AppendLine('SET NAMES utf8mb4;')
[void]$sql.AppendLine('')

$theHash = '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei'   # = 123456
$scaleId = @{ 'PHQ9' = 3; 'GAD7' = 4; 'SDS' = 5; 'SAS' = 6 }
$scaleBase = @{ 'PHQ9' = 0; 'GAD7' = 0; 'SDS' = 1; 'SAS' = 1 }   # 每题选项最小值
$qCount = @{ 'PHQ9' = 9; 'GAD7' = 7; 'SDS' = 20; 'SAS' = 20 }

$collegeIdx = 0
$studentSeq = 0
$profileSeq = 0
$plan = @()   # 用于最后的统计输出

foreach ($college in $collegeMajor.Keys) {
    $major = $collegeMajor[$college]
    $collegeIdx++
    $cCode = '{0:D3}' -f $collegeIdx

    for ($k = 1; $k -le $PerCollege; $k++) {
        $studentSeq++
        $profileSeq++

        # 年级轮换 2023/2024/2025/2026；其中 2023=大四，标签会走"就业"分支
        $grade = @('2023', '2024', '2025', '2026')[($studentSeq - 1) % 4]
        $classNo = '{0:D2}' -f $k
        $className = "$major$($grade.Substring(2))$classNo" + '班'

        $name = $surnames[($profileSeq * 7) % $surnames.Count] + $givens[($profileSeq * 11) % $givens.Count]

        # 学号 / 登录名 / 手机号：11 位纯数字，避免与现有 20xxxxxxxx / 13xxxxxxxxx 冲突。
        # 用 139 + 学院码 + 序号，前缀 139 是真实手机号段，能通过后端的手机号正则。
        $phone = "139$cCode" + ('{0:D5}' -f $studentSeq)
        $studentNo = $phone

        # ── 分数档位：每 5 个学生循环，保证各风险等级都有样本 ──
        $tier = ($studentSeq - 1) % 5
        switch ($tier) {
            0 { $phq9 = 3;  $gad7 = 2;  $sdsStd = 45; $sasStd = 42 }   # 全 NONE  → 适应
            1 { $phq9 = 7;  $gad7 = 6;  $sdsStd = 56; $sasStd = 53 }   # LOW      → 焦虑
            2 { $phq9 = 12; $gad7 = 11; $sdsStd = 58; $sasStd = 64 }   # SAS↑     → 焦虑
            3 { $phq9 = 17; $gad7 = 13; $sdsStd = 66; $sasStd = 57 }   # PHQ9↑    → 就业/抑郁
            4 { $phq9 = 19; $gad7 = 16; $sdsStd = 74; $sasStd = 71 }   # 中重度   → 就业/抑郁
        }
        $sdsRaw = RawFromStd $sdsStd
        $sasRaw = RawFromStd $sasStd
        # 反推后标准分可能因为"不可达"而略高，以实际 floor 值为准
        $sdsStd = [Math]::Floor($sdsRaw * 1.25)
        $sasStd = [Math]::Floor($sasRaw * 1.25)

        $phq9Lv = Get-RiskLevel $phq9 $PHQ9_UP $PHQ9_LV
        $gad7Lv = Get-RiskLevel $gad7 $GAD7_UP $GAD7_LV
        $sdsLv  = Get-RiskLevel $sdsStd $SDS_UP $SDS_LV
        $sasLv  = Get-RiskLevel $sasStd $SAS_UP $SAS_LV

        # 会话级风险 = 各量表最高档
        $rank = @{ 'NONE' = 0; 'LOW' = 1; 'MEDIUM' = 2; 'HIGH' = 3; 'CRISIS' = 4 }
        $sessionRisk = 'NONE'
        foreach ($lv in @($phq9Lv, $gad7Lv, $sdsLv, $sasLv)) {
            if ($rank[$lv] -gt $rank[$sessionRisk]) { $sessionRisk = $lv }
        }

        # main_tag：照 ScoringEngine.deriveMainTag 的规则
        $senior = ($grade -eq '2023')
        if ($sdsStd -ge 63 -or $phq9 -ge 15)      { $tag = if ($senior) { '就业' } else { '抑郁' } }
        elseif ($sasStd -ge 60 -or $gad7 -ge 15)  { $tag = '焦虑' }
        elseif ($sdsStd -ge 53)                    { $tag = if ($senior) { '就业' } else { '抑郁' } }
        elseif ($sasStd -ge 50)                    { $tag = '焦虑' }
        else                                       { $tag = '适应' }

        # 测评时间：铺在近 12 个月内，让趋势图按月有分布
        $monthsAgo = ($studentSeq - 1) % 12
        $sessionNo = "XZDEMO-$cCode-$classNo"
        $plan += [pscustomobject]@{
            college = $college; studentNo = $studentNo; name = $name; grade = $grade
            className = $className; risk = $sessionRisk; tag = $tag
            phq9 = $phq9; gad7 = $gad7; sdsRaw = $sdsRaw; sdsStd = $sdsStd
            sasRaw = $sasRaw; sasStd = $sasStd; monthsAgo = $monthsAgo
        }

        # ── ① 学籍（注册校验与名册要用） ──
        [void]$sql.AppendLine("/* ── $college / $name（$grade 级）── */")
        [void]$sql.AppendLine("INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)")
        [void]$sql.AppendLine("SELECT '$studentNo','$name','$college','$major','$grade','$className','$([int]($studentSeq % 2) + 1)',1,NOW() FROM DUAL")
        [void]$sql.AppendLine(" WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no='$studentNo');")
        [void]$sql.AppendLine('')

        # ── ② 账号（登录名=手机号；密码统一 123456，比赛演示要能直接登录） ──
        [void]$sql.AppendLine("INSERT INTO sys_user (username, real_name, role, college, major, grade, class_name, student_no, phone, password, status, create_time)")
        [void]$sql.AppendLine("SELECT '$studentNo','$name','student','$college','$major','$grade','$className','$studentNo','$phone','$theHash',1,NOW() FROM DUAL")
        [void]$sql.AppendLine(" WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username='$studentNo');")
        [void]$sql.AppendLine('')

        # ── ③ 四张量表的测评记录 ──
        $papers = @(
            @{ code = 'PHQ9'; raw = $phq9; std = $phq9; lv = $phq9Lv },
            @{ code = 'GAD7'; raw = $gad7; std = $gad7; lv = $gad7Lv },
            @{ code = 'SDS';  raw = $sdsRaw; std = $sdsStd; lv = $sdsLv },
            @{ code = 'SAS';  raw = $sasRaw; std = $sasStd; lv = $sasLv }
        )
        foreach ($p in $papers) {
            $ct = "DATE_SUB(DATE_ADD(DATE_FORMAT(NOW(),'%Y-%m-01'), INTERVAL 10 DAY), INTERVAL $monthsAgo MONTH)"
            [void]$sql.AppendLine("INSERT INTO assessment_record (user_id, scale_id, total_score, dimension_scores, risk_level, create_time, session_no, paper_code, level, standard_score, crisis_flag, crisis_reason, main_tag, college, grade, class_name, deleted)")
            [void]$sql.AppendLine("SELECT u.id, $($scaleId[$p.code]), $($p.raw), NULL, '$($p.lv)', $ct, '$sessionNo', '$($p.code)', 2, $($p.std), 0, NULL, '$tag', '$college', '$grade', '$className', 0")
            [void]$sql.AppendLine("  FROM sys_user u")
            [void]$sql.AppendLine(" WHERE u.username='$studentNo'")
            [void]$sql.AppendLine("   AND NOT EXISTS (SELECT 1 FROM assessment_record r WHERE r.user_id=u.id AND r.session_no='$sessionNo' AND r.paper_code='$($p.code)');")
            [void]$sql.AppendLine('')
        }

        # ── ④ 逐题作答：把目标粗分摊成合法选项值，求和必须等于粗分 ──
        foreach ($p in $papers) {
            $n = $qCount[$p.code]
            $base = $scaleBase[$p.code]
            $maxOpt = $base + 3          # PHQ/GAD 是 0~3；SDS/SAS 是 1~4
            $remaining = $p.raw
            $vals = @()
            for ($qi = 1; $qi -le $n; $qi++) {
                $left = $n - $qi                      # 后面还剩几题
                $maxHere = [Math]::Min($maxOpt, $remaining - $base * $left)
                $minHere = [Math]::Max($base, $remaining - $maxOpt * $left)
                if ($maxHere -lt $minHere) { $maxHere = $minHere }
                # 取一个既合法又能把剩余量留得下的值；用确定性取法避免随机导致不可复现
                $v = [Math]::Min($maxHere, [Math]::Max($minHere, [int][Math]::Floor($remaining / ($left + 1))))
                $vals += $v
                $remaining -= $v
            }
            # 兜底：若仍有残差（理论上不会），塞给第一题
            if ($remaining -ne 0) { $vals[0] += $remaining }

            $rows = @()
            for ($qi = 0; $qi -lt $n; $qi++) {
                $qno = $qi + 1
                $rows += "SELECT r.id, NULL, $qno, NULL, 0, $($vals[$qi]), $($vals[$qi]), 0, r.create_time FROM assessment_record r JOIN sys_user u ON u.id=r.user_id WHERE u.username='$studentNo' AND r.session_no='$sessionNo' AND r.paper_code='$($p.code)' AND NOT EXISTS (SELECT 1 FROM assessment_answer a WHERE a.record_id=r.id AND a.question_no=$qno)"
            }
            [void]$sql.AppendLine("INSERT INTO assessment_answer (record_id, question_id, question_no, dimension, is_reverse, raw_score, final_score, is_crisis_item, create_time)")
            [void]$sql.AppendLine(($rows -join "`r`nUNION ALL`r`n") + ';')
            [void]$sql.AppendLine('')
        }
    }
}

# ── 自检查询（执行后看结果）────────────────────────────────────────────────
[void]$sql.AppendLine('/* ── 自检：各学院有测评记录的学生数（应每个学院 >= ' + $PerCollege + '）── */')
[void]$sql.AppendLine('SELECT o.college AS `学院`,')
[void]$sql.AppendLine('       (SELECT COUNT(DISTINCT u.id) FROM sys_user u JOIN assessment_record r ON r.user_id = u.id')
[void]$sql.AppendLine('         WHERE u.role = ''student'' AND u.college = o.college) AS `有测评学生数`,')
[void]$sql.AppendLine('       (SELECT COUNT(*) FROM assessment_record r JOIN sys_user u ON u.id = r.user_id')
[void]$sql.AppendLine('         WHERE u.college = o.college) AS `记录数`')
[void]$sql.AppendLine('  FROM (SELECT DISTINCT college FROM sys_class_option) o ORDER BY `有测评学生数`, o.college;')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：风险等级分布（应四档都有）── */')
[void]$sql.AppendLine('SELECT risk_level AS `风险等级`, COUNT(*) AS `记录数` FROM assessment_record GROUP BY risk_level ORDER BY FIELD(risk_level,''CRISIS'',''HIGH'',''MEDIUM'',''LOW'',''NONE'');')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：标签分布 ── */')
[void]$sql.AppendLine('SELECT IFNULL(main_tag,''NULL'') AS `标签`, COUNT(*) AS `记录数` FROM assessment_record GROUP BY main_tag ORDER BY COUNT(*) DESC;')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：粗分与逐题求和是否一致（应为 0 行不一致）── */')
[void]$sql.AppendLine('SELECT r.id, r.paper_code, r.total_score AS `存储粗分`, SUM(a.final_score) AS `逐题求和`')
[void]$sql.AppendLine('  FROM assessment_record r JOIN assessment_answer a ON a.record_id = r.id')
[void]$sql.AppendLine(' GROUP BY r.id, r.paper_code, r.total_score HAVING `存储粗分` <> `逐题求和` LIMIT 10;')

[System.IO.File]::WriteAllText($OutFile, $sql.ToString(), (New-Object System.Text.UTF8Encoding($false)))

Write-Host ''
Write-Host ("已生成各学院测评数据：{0} 个学生（{1} 个学院 × {2} 人）" -f $studentSeq, $collegeIdx, $PerCollege)
Write-Host ("输出：{0}（{1:N0} 字节）" -f $OutFile, (Get-Item $OutFile).Length)
Write-Host ''
Write-Host '── 生成的档案分布 ──'
$plan | Group-Object college | ForEach-Object {
    $tags = ($_.Group | ForEach-Object { $_.tag } | Group-Object | ForEach-Object { "$($_.Name)×$($_.Count)" }) -join ' '
    Write-Host ("  {0,-32} {1}" -f $_.Name, $tags)
}
Write-Host ''
Write-Host '── 风险等级 / 标签 合计 ──'
$plan | Group-Object risk | Sort-Object Name | ForEach-Object { Write-Host ("  风险 {0,-8} {1}" -f $_.Name, $_.Count) }
$plan | Group-Object tag  | Sort-Object Name | ForEach-Object { Write-Host ("  标签 {0,-8} {1}" -f $_.Name, $_.Count) }
