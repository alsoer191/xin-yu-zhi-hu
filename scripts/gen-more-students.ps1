# gen-more-students.ps1
#
# 为每个学院追加一批学生（含测评记录），用于把演示数据做厚。
#
# ── 为什么不直接改 gen-college-assessments.ps1 的 -PerCollege ──
# 那个脚本用**全局递增序号** $studentSeq 编号，而且会话号是
# "XZDEMO-学院码-班级号"。把 PerCollege 从 3 调到 10 之后，
# 第 2 个学院的序号从 4 变成 11，于是它的班级号仍是 01..10 ——
# 班级 01 会被**另一个学生**占用，而会话号还是 XZDEMO-002-01。
# 碰撞守卫是 (用户+会话+量表)，不同用户 + 同一会话不会拦住，
# 结果就是两个学生共用同一个会话号。所以这里另起一批：
#   手机号  1399 + 学院码 + 序号(4位)   ← 与已有 139 + 学院码 + 序号(5位) 不重叠
#   会话号  XZDEMO2-学院码-班级号        ← 与已有 XZDEMO- 前缀不重叠
#
# ── 数据自洽（与 gen-college-assessments 同一套规则）──
# ① 等级由分数按 ScaleDefs 的真实阈值反推，不随机标
# ② main_tag 按 ScoringEngine.deriveMainTag 的规则算
# ③ 逐题作答之和必须等于粗分
# ④ SDS/SAS 标准分 = floor(粗分 × 1.25)
#
# ── 这一批额外做的两件"更像真的"的事 ──
# A. **不是每个人都测评过**：每 4 个里留 1 个只注册不测评（EveryNthUntested=4）。
#    否则「班级总览」里"已注册 = 已测评"，那张卡片就失去意义了。
# B. **姓名不重复**：全局去重。原来那批用取模生成姓名，
#    161 个学生会撞出十几个同名（实测"郭博文"同时出现在 4 个学院）。
#
# 用法：
#   pwsh -File scripts/gen-more-students.ps1 -PerCollege 7
#   pwsh -File scripts/gen-more-students.ps1 -PerCollege 7 -OutFile ..\sql\mysql\101_more_students.sql

param(
    [int]$PerCollege = 7,
    # 每 N 个新增学生里留 1 个"只注册、不测评"；0 表示全部都测评
    [int]$EveryNthUntested = 4,
    [string]$OutFile = "$PSScriptRoot\..\sql\mysql\101_more_students.sql"
)

# param() 必须是第一条可执行语句 —— 放在 Set-StrictMode 之后会报
# "The assignment expression is not valid"，而报错指向 param 里的赋值。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# ── 与 ScaleDefs 一致的风险分档（ThresholdBand 是"上界含"，升序取第一档）──
function Get-RiskLevel([int]$score, [int[]]$uppers, [string[]]$levels) {
    for ($i = 0; $i -lt $uppers.Count; $i++) {
        if ($score -le $uppers[$i]) { return $levels[$i] }
    }
    return $levels[-1]
}
$PHQ9_UP = @(4, 9, 14, 999);   $PHQ9_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$GAD7_UP = @(4, 9, 14, 999);   $GAD7_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$SDS_UP = @(52, 62, 72, 999);  $SDS_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$SAS_UP = @(49, 59, 69, 999);  $SAS_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')

# 标准分 = floor(粗分 × 1.25)；给定标准分反推一个能对上号的粗分
function RawFromStd([int]$std) {
    for ($raw = 1; $raw -le 80; $raw++) {
        if ([Math]::Floor($raw * 1.25) -eq $std) { return $raw }
    }
    for ($raw = 1; $raw -le 80; $raw++) {
        if ([Math]::Floor($raw * 1.25) -ge $std) { return $raw }
    }
    return 1
}

# 学院 → 专业（与已有批次保持一致，班级命名才对得上）
$collegeMajor = [ordered]@{
    '马克思主义学院'               = '思想政治教育（师范）'
    '文学院'                       = '汉语言文学（师范）'
    '历史文化学院（考古文博学院）' = '历史学（师范）'
    '新闻传播学院'                 = '新闻学'
    '外国语学院'                   = '英语（师范）'
    '政治与行政学院'               = '政治学与行政学'
    '法学院'                       = '法学'
    '管理学院'                     = '人力资源管理'
    '商学院'                       = '经济学'
    '学前与初等教育学院'           = '小学教育（师范）'
    '教育学院'                     = '教育学（师范）'
    '数学科学学院'                 = '数学与应用数学（师范）'
    '物理与天文学院'               = '物理学（师范）'
    '化学化工学院'                 = '化学（师范）'
    '生命科学学院'                 = '生物科学（师范）'
    '地理科学学院'                 = '地理科学（师范）'
    '计算机学院'                   = '计算机科学与技术'
    '电子信息工程学院'             = '电子信息工程'
    '环境科学与工程学院'           = '环境科学'
    '体育学院'                     = '体育教育（师范）'
    '美术学院'                     = '美术学（师范）'
    '书法学院'                     = '书法学'
    '音乐舞蹈学院'                 = '音乐学（师范）'
}

$surnames = @('王', '李', '张', '刘', '陈', '杨', '赵', '黄', '周', '吴',
              '徐', '孙', '马', '朱', '胡', '郭', '何', '高', '林', '罗',
              '郑', '梁', '谢', '宋', '唐', '许', '韩', '冯', '邓', '曹')
$givens = @('明', '婷', '浩', '雨欣', '子轩', '思远', '嘉怡', '宇轩', '梦琪', '俊杰',
            '欣怡', '泽宇', '诗涵', '浩然', '静怡', '博文', '雅静', '天佑', '晓彤', '沐辰',
            '书瑶', '亦航', '若溪', '子墨', '一诺', '梓涵', '清和', '安然', '念之', '以宁')

$theHash = '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei'   # = 123456
$scaleId = @{ 'PHQ9' = 3; 'GAD7' = 4; 'SDS' = 5; 'SAS' = 6 }
$scaleBase = @{ 'PHQ9' = 0; 'GAD7' = 0; 'SDS' = 1; 'SAS' = 1 }
$qCount = @{ 'PHQ9' = 9; 'GAD7' = 7; 'SDS' = 20; 'SAS' = 20 }
$rank = @{ 'NONE' = 0; 'LOW' = 1; 'MEDIUM' = 2; 'HIGH' = 3; 'CRISIS' = 4 }

$sql = [System.Text.StringBuilder]::new()
[void]$sql.AppendLine('/* ============================================================================')
[void]$sql.AppendLine('   心语智护 —— 追加批次的学生与测评数据（自动生成，勿手工编辑）')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   由 scripts/gen-more-students.ps1 生成。要调整数量或分布，改脚本重跑。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ⚠️ 与 95_seed_college_assessments.sql 是**两批**，编号规则刻意错开：')
[void]$sql.AppendLine('      手机号 1399+学院码+4位序号  vs  已有 139+学院码+5位序号')
[void]$sql.AppendLine('      会话号 XZDEMO2- 前缀       vs  已有 XZDEMO- 前缀')
[void]$sql.AppendLine('      原因见脚本头部：全局序号递增会让"改大 PerCollege 重跑"撞会话号。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ⚠️ 幂等：全部 INSERT ... SELECT ... WHERE NOT EXISTS，可重复执行。')
[void]$sql.AppendLine('   ⚠️ 风险等级与 main_tag 都由分数按真实阈值推出，不是随机标注。')
[void]$sql.AppendLine('   ============================================================================ */')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('USE `db_xinyu_zhi_hu`;')
[void]$sql.AppendLine('SET NAMES utf8mb4;')
[void]$sql.AppendLine('')

$collegeIdx = 0
$seq = 0
$usedNames = New-Object System.Collections.Generic.HashSet[string]
$plan = @()

foreach ($college in $collegeMajor.Keys) {
    $major = $collegeMajor[$college]
    $collegeIdx++
    $cCode = '{0:D3}' -f $collegeIdx

    for ($k = 1; $k -le $PerCollege; $k++) {
        $seq++

        # 年级按学院内轮换：同一个学院尽量覆盖四个年级
        $grade = @('2023', '2024', '2025', '2026')[($k - 1) % 4]
        # ⚠️ 班级号从 11 起：前一批用的是 01..03，
        #    这里另起一段，避免"同一个班级名出现两批不同学生"
        $classNo = '{0:D2}' -f (10 + $k)
        $className = "$major$($grade.Substring(2))$classNo" + '班'

        # 姓名全局去重：撞了就往后取下一个组合
        $nr = $seq
        $name = ''
        while ($true) {
            $cand = $surnames[$nr % $surnames.Count] + $givens[[int](($nr * 7) / $surnames.Count) % $givens.Count]
            if ($usedNames.Add($cand)) { $name = $cand; break }
            $nr++
        }

        $phone = '1399' + $cCode + ('{0:D4}' -f $k)
        $studentNo = $phone

        # 每 EveryNthUntested 个留一个"只注册、不测评"
        $untested = ($EveryNthUntested -gt 0) -and (($seq % $EveryNthUntested) -eq 0)

        [void]$sql.AppendLine("/* ── $college / $name（$grade 级）$([string]::Empty) ── */")

        # ① 学籍
        [void]$sql.AppendLine('INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)')
        [void]$sql.AppendLine("SELECT '$studentNo','$name','$college','$major','$grade','$className','$([int]($seq % 2) + 1)',1,NOW() FROM DUAL")
        [void]$sql.AppendLine(" WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no='$studentNo');")
        [void]$sql.AppendLine('')

        # ② 账号
        [void]$sql.AppendLine('INSERT INTO sys_user (username, real_name, role, college, major, grade, class_name, student_no, phone, password, status, create_time)')
        [void]$sql.AppendLine("SELECT '$studentNo','$name','student','$college','$major','$grade','$className','$studentNo','$phone','$theHash',1,NOW() FROM DUAL")
        [void]$sql.AppendLine(" WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username='$studentNo');")
        [void]$sql.AppendLine('')

        if ($untested) {
            $plan += [pscustomobject]@{ college = $college; name = $name; risk = '(未测评)'; tag = '-' }
            continue
        }

        # ── 分数档位：每 5 人循环，保证各风险等级都有样本 ──
        $tier = ($seq - 1) % 5
        switch ($tier) {
            0 { $phq9 = 3; $gad7 = 2; $sdsStd = 45; $sasStd = 42 }
            1 { $phq9 = 7; $gad7 = 6; $sdsStd = 56; $sasStd = 53 }
            2 { $phq9 = 12; $gad7 = 11; $sdsStd = 58; $sasStd = 64 }
            3 { $phq9 = 17; $gad7 = 13; $sdsStd = 66; $sasStd = 57 }
            4 { $phq9 = 19; $gad7 = 16; $sdsStd = 74; $sasStd = 71 }
        }
        $sdsRaw = RawFromStd $sdsStd
        $sasRaw = RawFromStd $sasStd
        # 反推后以实际 floor 值为准，保证"标准分 == floor(粗分×1.25)"
        $sdsStd = [Math]::Floor($sdsRaw * 1.25)
        $sasStd = [Math]::Floor($sasRaw * 1.25)

        $phq9Lv = Get-RiskLevel $phq9 $PHQ9_UP $PHQ9_LV
        $gad7Lv = Get-RiskLevel $gad7 $GAD7_UP $GAD7_LV
        $sdsLv = Get-RiskLevel $sdsStd $SDS_UP $SDS_LV
        $sasLv = Get-RiskLevel $sasStd $SAS_UP $SAS_LV

        $sessionRisk = 'NONE'
        foreach ($lv in @($phq9Lv, $gad7Lv, $sdsLv, $sasLv)) {
            if ($rank[$lv] -gt $rank[$sessionRisk]) { $sessionRisk = $lv }
        }

        # main_tag：照 ScoringEngine.deriveMainTag
        $senior = ($grade -eq '2023')
        if ($sdsStd -ge 63 -or $phq9 -ge 15) { $tag = if ($senior) { '就业' } else { '抑郁' } }
        elseif ($sasStd -ge 60 -or $gad7 -ge 15) { $tag = '焦虑' }
        elseif ($sdsStd -ge 53) { $tag = if ($senior) { '就业' } else { '抑郁' } }
        elseif ($sasStd -ge 50) { $tag = '焦虑' }
        else { $tag = '适应' }

        # 铺在近 12 个月里，让趋势图按月有分布
        $monthsAgo = ($seq - 1) % 12
        $sessionNo = "XZDEMO2-$cCode-$classNo"

        $plan += [pscustomobject]@{ college = $college; name = $name; risk = $sessionRisk; tag = $tag }

        # ③ 四张量表的测评记录
        $papers = @(
            @{ code = 'PHQ9'; raw = $phq9; std = $phq9; lv = $phq9Lv },
            @{ code = 'GAD7'; raw = $gad7; std = $gad7; lv = $gad7Lv },
            @{ code = 'SDS'; raw = $sdsRaw; std = $sdsStd; lv = $sdsLv },
            @{ code = 'SAS'; raw = $sasRaw; std = $sasStd; lv = $sasLv }
        )
        foreach ($p in $papers) {
            $ct = "DATE_SUB(DATE_ADD(DATE_FORMAT(NOW(),'%Y-%m-01'), INTERVAL 10 DAY), INTERVAL $monthsAgo MONTH)"
            [void]$sql.AppendLine('INSERT INTO assessment_record (user_id, scale_id, total_score, dimension_scores, risk_level, create_time, session_no, paper_code, level, standard_score, crisis_flag, crisis_reason, main_tag, college, grade, class_name, deleted)')
            [void]$sql.AppendLine("SELECT u.id, $($scaleId[$p.code]), $($p.raw), NULL, '$($p.lv)', $ct, '$sessionNo', '$($p.code)', 2, $($p.std), 0, NULL, '$tag', '$college', '$grade', '$className', 0")
            [void]$sql.AppendLine('  FROM sys_user u')
            [void]$sql.AppendLine(" WHERE u.username='$studentNo'")
            [void]$sql.AppendLine("   AND NOT EXISTS (SELECT 1 FROM assessment_record r WHERE r.user_id=u.id AND r.session_no='$sessionNo' AND r.paper_code='$($p.code)');")
            [void]$sql.AppendLine('')
        }

        # ④ 逐题作答：把粗分拆成合法选项，求和必须等于粗分
        foreach ($p in $papers) {
            $n = $qCount[$p.code]
            $base = $scaleBase[$p.code]
            $maxOpt = $base + 3
            $remaining = $p.raw
            $vals = @()
            for ($qi = 1; $qi -le $n; $qi++) {
                $left = $n - $qi
                $maxHere = [Math]::Min($maxOpt, $remaining - $base * $left)
                $minHere = [Math]::Max($base, $remaining - $maxOpt * $left)
                if ($maxHere -lt $minHere) { $maxHere = $minHere }
                $v = [Math]::Min($maxHere, [Math]::Max($minHere, [int][Math]::Floor($remaining / ($left + 1))))
                $vals += $v
                $remaining -= $v
            }
            if ($remaining -ne 0) { $vals[0] += $remaining }

            $rows = @()
            for ($qi = 0; $qi -lt $n; $qi++) {
                $qno = $qi + 1
                $rows += "SELECT r.id, NULL, $qno, NULL, 0, $($vals[$qi]), $($vals[$qi]), 0, r.create_time FROM assessment_record r JOIN sys_user u ON u.id=r.user_id WHERE u.username='$studentNo' AND r.session_no='$sessionNo' AND r.paper_code='$($p.code)' AND NOT EXISTS (SELECT 1 FROM assessment_answer a WHERE a.record_id=r.id AND a.question_no=$qno)"
            }
            [void]$sql.AppendLine('INSERT INTO assessment_answer (record_id, question_id, question_no, dimension, is_reverse, raw_score, final_score, is_crisis_item, create_time)')
            [void]$sql.AppendLine(($rows -join "`r`nUNION ALL`r`n") + ';')
            [void]$sql.AppendLine('')
        }
    }
}

# ── 自检 ────────────────────────────────────────────────────────────────────
[void]$sql.AppendLine('/* ── 自检：各学院学生数与测评数 ── */')
[void]$sql.AppendLine('SELECT o.college AS `学院`,')
[void]$sql.AppendLine('       (SELECT COUNT(*) FROM sys_user u WHERE u.role=''student'' AND u.college=o.college) AS `学生账号`,')
[void]$sql.AppendLine('       (SELECT COUNT(DISTINCT u.id) FROM sys_user u JOIN assessment_record r ON r.user_id=u.id')
[void]$sql.AppendLine('         WHERE u.role=''student'' AND u.college=o.college) AS `有测评`')
[void]$sql.AppendLine('  FROM (SELECT DISTINCT college FROM sys_class_option) o ORDER BY o.college;')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：粗分与逐题求和是否一致（应为 0 行）── */')
[void]$sql.AppendLine('SELECT r.id, r.paper_code, r.total_score AS `存储粗分`, SUM(a.final_score) AS `逐题求和`')
[void]$sql.AppendLine('  FROM assessment_record r JOIN assessment_answer a ON a.record_id=r.id')
[void]$sql.AppendLine(' WHERE r.session_no LIKE ''XZDEMO2-%''')
[void]$sql.AppendLine(' GROUP BY r.id, r.paper_code, r.total_score HAVING `存储粗分` <> `逐题求和` LIMIT 10;')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：SDS/SAS 标准分是否等于 floor(粗分*1.25)（应为 0 行）── */')
[void]$sql.AppendLine('SELECT r.id, r.paper_code, r.total_score, r.standard_score, FLOOR(r.total_score*1.25) AS `应为`')
[void]$sql.AppendLine('  FROM assessment_record r')
[void]$sql.AppendLine(' WHERE r.session_no LIKE ''XZDEMO2-%'' AND r.paper_code IN (''SDS'',''SAS'')')
[void]$sql.AppendLine('   AND r.standard_score <> FLOOR(r.total_score*1.25) LIMIT 10;')

[System.IO.File]::WriteAllText($OutFile, $sql.ToString(), (New-Object System.Text.UTF8Encoding($false)))

Write-Host ''
Write-Host ("已生成追加批次：{0} 个学生（{1} 个学院 × {2} 人，其中每 {3} 个留 1 个不测评）" -f `
        $seq, $collegeIdx, $PerCollege, $EveryNthUntested)
Write-Host ("输出：{0}（{1:N0} 字节）" -f $OutFile, (Get-Item $OutFile).Length)
Write-Host ''
Write-Host '── 风险等级分布 ──'
$plan | Group-Object risk | Sort-Object Name | ForEach-Object { Write-Host ("  {0,-10} {1}" -f $_.Name, $_.Count) }
Write-Host '── 标签分布 ──'
$plan | Group-Object tag | Sort-Object Name | ForEach-Object { Write-Host ("  {0,-10} {1}" -f $_.Name, $_.Count) }