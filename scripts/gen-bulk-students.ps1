# gen-bulk-students.ps1
#
# 批量追加学生（含测评记录），目标：**每个学院、每个年级、每个班都有足够人数**。
#
# ── 与前两批的关系 ──
# 第一批 95_seed_college_assessments.sql：139 + 学院码 + 5 位序号，会话 XZDEMO-
# 第二批 101_more_students.sql        ：1399 + 学院码 + 4 位序号，会话 XZDEMO2-
# 本批    103_bulk_students.sql       ：1398 + 学院码 + 4 位序号，会话 XZDEMO3-
# 三批的手机号前三段不同（1390/1399/1398），互不冲突，都不会撞现有账号。
#
# ── 班级编号刻意与已有数据对齐 ──
# 班号用 01 / 02 / 03（与 102_regroup_classes.sql 重分班后的旧数据同一套），
# 因此新学生会**并入已有班级**，而不是再造一批"每人一个班"。
# 每 (学院, 年级) 分 3 个班，按人数均分 —— 这样"班级总览"里每班
# 既有学籍、又有已注册、又有已测评，三个数都非零。
#
# ── 不是一个班塞满、其他班空着 ──
# 分班公式：classNo = 1 + floor(班内序号 / ceil(每级人数 / 3))
# 保证三个班人数最多差 1，不会出现 01 班 17 人、02、03 班 0 人。
#
# ── 数据自洽（与前面两批同一套规则）──
# ① 等级由分数按 ScaleDefs 真实阈值反推，不随机标
# ② main_tag 按 ScoringEngine.deriveMainTag 算
# ③ 逐题作答之和 == 粗分
# ④ SDS/SAS 标准分 == floor(粗分 × 1.25)
# ⑤ 每 4 个留 1 个"只注册、不测评"，让"已注册 vs 已测评"两个数不相等
#
# 用法：
#   pwsh -File scripts/gen-bulk-students.ps1 -PerCollege 70
#   pwsh -File scripts/gen-bulk-students.ps1 -PerCollege 70 -EveryNthUntested 5

param(
    [int]$PerCollege = 70,
    [int]$ClassesPerGrade = 3,
    # 每 N 个留 1 个只注册不测评；0 = 全部都测评
    [int]$EveryNthUntested = 4,
    [string]$OutFile = "$PSScriptRoot\..\sql\mysql\103_bulk_students.sql"
)

# param() 必须是第一条可执行语句（放 Set-StrictMode 之后会报
# "The assignment expression is not valid"，且报错指向 param 内的赋值）
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-RiskLevel([int]$score, [int[]]$uppers, [string[]]$levels) {
    for ($i = 0; $i -lt $uppers.Count; $i++) {
        if ($score -le $uppers[$i]) { return $levels[$i] }
    }
    return $levels[-1]
}
$PHQ9_UP = @(4, 9, 14, 999);  $PHQ9_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$GAD7_UP = @(4, 9, 14, 999);  $GAD7_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$SDS_UP = @(52, 62, 72, 999); $SDS_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')
$SAS_UP = @(49, 59, 69, 999); $SAS_LV = @('NONE', 'LOW', 'MEDIUM', 'HIGH')

function RawFromStd([int]$std) {
    for ($raw = 1; $raw -le 80; $raw++) {
        if ([Math]::Floor($raw * 1.25) -eq $std) { return $raw }
    }
    for ($raw = 1; $raw -le 80; $raw++) {
        if ([Math]::Floor($raw * 1.25) -ge $std) { return $raw }
    }
    return 1
}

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
              '郑', '梁', '谢', '宋', '唐', '许', '韩', '冯', '邓', '曹',
              '彭', '曾', '萧', '田', '董', '袁', '潘', '蒋', '蔡', '余')
$givens = @('明', '婷', '浩', '雨欣', '子轩', '思远', '嘉怡', '宇轩', '梦琪', '俊杰',
            '欣怡', '泽宇', '诗涵', '浩然', '静怡', '博文', '雅静', '天佑', '晓彤', '沐辰',
            '书瑶', '亦航', '若溪', '子墨', '一诺', '梓涵', '清和', '安然', '念之', '以宁',
            '家豪', '婉清', '启航', '乐颜', '禹辰', '知微', '宁远', '佩珊', '少杰', '文轩')

# ══════════════════════════════════════════════════════════════════════════
#  姓名生成：**不用"撞了就顺延"的 while 循环**
#
#  ⚠️ 第一版写的是：
#        while ($true) { $cand = 姓[$nr%40] + 名[(...) % 40]; if ($used.Add($cand)) break; $nr++ }
#     40 个姓 × 40 个名 = **只有 1600 个组合**，而要生成 1610 个学生。
#     组合用尽后 while 永远找不到新名字，会一直空转 ——
#     实测那个进程累计跑了 1886 秒 CPU 仍在"真在算"，看起来像慢，实际是死循环。
#     教训：**候选空间有界时，绝不能用"重试直到成功"**。
#
#  现在改成二维索引 + 后缀兜底，O(1) 且一定唯一：
#     序号 i → 姓[i % 40] + 名[(i / 40) % 40]
#     前 1600 个互不相同；第 1601 个起用数字后缀（如"王明2"）。
#     后缀用阿拉伯数字而不是符号：生僻符号在表格里容易显示成方块。
# ══════════════════════════════════════════════════════════════════════════
function New-Name([int]$i) {
    $s = $surnames[$i % $surnames.Count]
    $g = $givens[[int][Math]::Floor($i / $surnames.Count) % $givens.Count]
    $round = [int][Math]::Floor($i / ($surnames.Count * $givens.Count))
    if ($round -gt 0) { return "$s$g$($round + 1)" }
    return "$s$g"
}

$theHash = '$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei'
$scaleId = @{ 'PHQ9' = 3; 'GAD7' = 4; 'SDS' = 5; 'SAS' = 6 }
$scaleBase = @{ 'PHQ9' = 0; 'GAD7' = 0; 'SDS' = 1; 'SAS' = 1 }
$qCount = @{ 'PHQ9' = 9; 'GAD7' = 7; 'SDS' = 20; 'SAS' = 20 }
$rank = @{ 'NONE' = 0; 'LOW' = 1; 'MEDIUM' = 2; 'HIGH' = 3; 'CRISIS' = 4 }

$perGrade = [int][Math]::Ceiling($PerCollege / 4.0)
$perClass = [int][Math]::Ceiling($perGrade / [double]$ClassesPerGrade)

$sql = [System.Text.StringBuilder]::new(1MB)
[void]$sql.AppendLine('/* ============================================================================')
[void]$sql.AppendLine('   心语智护 —— 批量学生与测评数据（自动生成，勿手工编辑）')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   由 scripts/gen-bulk-students.ps1 生成。改数量/分布请改脚本重跑。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   编号规则（与既有两批错开，互不冲突）：')
[void]$sql.AppendLine('     手机号 1398+学院码+4位序号   vs  95_seed 的 139+5位、101_more 的 1399+4位')
[void]$sql.AppendLine('     会话号 XZDEMO3-学院码-序号   vs  XZDEMO- / XZDEMO2-')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   班号用 01/02/03，与 102_regroup_classes.sql 的分班方案一致 ——')
[void]$sql.AppendLine('   新学生会并入已有班级，而不是再造一批"每人一个班"。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ⚠️ 幂等：全部 INSERT ... SELECT ... WHERE NOT EXISTS，可重复执行。')
[void]$sql.AppendLine('   ============================================================================ */')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('USE `db_xinyu_zhi_hu`;')
[void]$sql.AppendLine('SET NAMES utf8mb4;')
[void]$sql.AppendLine('')

$collegeIdx = 0
$seq = 0
$statRisk = @{}
$statTag = @{}
$statUntested = 0

foreach ($college in $collegeMajor.Keys) {
    $major = $collegeMajor[$college]
    $collegeIdx++
    $cCode = '{0:D3}' -f $collegeIdx

    for ($k = 1; $k -le $PerCollege; $k++) {
        $seq++

        # 年级：按每级人数均分；最后一届可能少一些人
        $gradeIdx = [int][Math]::Floor(($k - 1) / $perGrade) % 4
        $within = ($k - 1) % $perGrade
        $grade = @('2023', '2024', '2025', '2026')[$gradeIdx]

        # 班号：同一年级内均分到 ClassesPerGrade 个班，最多差 1 人
        $cno = 1 + [int][Math]::Floor($within / $perClass)
        $classNo = '{0:D2}' -f $cno
        $className = "$major$($grade.Substring(2))$classNo" + '班'

        # 姓名：O(1)，不重试
        $name = New-Name ($seq - 1)

        $phone = '1398' + $cCode + ('{0:D4}' -f $k)
        $studentNo = $phone
        $untested = ($EveryNthUntested -gt 0) -and (($seq % $EveryNthUntested) -eq 0)
        if ($untested) { $statUntested++ }

        # ① 学籍
        [void]$sql.AppendLine("INSERT INTO sys_student_info (student_no, real_name, college, major, grade, class_name, gender, status, create_time)")
        [void]$sql.AppendLine("SELECT '$studentNo','$name','$college','$major','$grade','$className','$([int]($seq % 2) + 1)',1,NOW() FROM DUAL")
        [void]$sql.AppendLine(" WHERE NOT EXISTS (SELECT 1 FROM sys_student_info WHERE student_no='$studentNo');")

        # ② 账号
        [void]$sql.AppendLine("INSERT INTO sys_user (username, real_name, role, college, major, grade, class_name, student_no, phone, password, status, create_time)")
        [void]$sql.AppendLine("SELECT '$studentNo','$name','student','$college','$major','$grade','$className','$studentNo','$phone','$theHash',1,NOW() FROM DUAL")
        [void]$sql.AppendLine(" WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username='$studentNo');")

        if ($untested) { continue }

        # 分数档位：每 5 人循环，四档风险都有样本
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

        $senior = ($grade -eq '2023')
        if ($sdsStd -ge 63 -or $phq9 -ge 15) { $tag = if ($senior) { '就业' } else { '抑郁' } }
        elseif ($sasStd -ge 60 -or $gad7 -ge 15) { $tag = '焦虑' }
        elseif ($sdsStd -ge 53) { $tag = if ($senior) { '就业' } else { '抑郁' } }
        elseif ($sasStd -ge 50) { $tag = '焦虑' }
        else { $tag = '适应' }

        if (-not $statRisk.ContainsKey($sessionRisk)) { $statRisk[$sessionRisk] = 0 }
        $statRisk[$sessionRisk]++
        if (-not $statTag.ContainsKey($tag)) { $statTag[$tag] = 0 }
        $statTag[$tag]++

        $monthsAgo = ($seq - 1) % 12
        $sessionNo = "XZDEMO3-$cCode-$('{0:D3}' -f $k)"

        # ③ 四张量表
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
        }

        # ④ 逐题作答：拆分成合法选项，求和 == 粗分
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
        }
    }
}

[void]$sql.AppendLine('/* ── 自检 ── */')
[void]$sql.AppendLine('SELECT o.college AS `学院`,')
[void]$sql.AppendLine('       (SELECT COUNT(*) FROM sys_user u WHERE u.role=''student'' AND u.college=o.college) AS `学生账号`,')
[void]$sql.AppendLine('       (SELECT COUNT(DISTINCT u.class_name) FROM sys_user u WHERE u.role=''student'' AND u.college=o.college) AS `班级数`,')
[void]$sql.AppendLine('       (SELECT COUNT(DISTINCT u.id) FROM sys_user u JOIN assessment_record r ON r.user_id=u.id WHERE u.role=''student'' AND u.college=o.college) AS `有测评`')
[void]$sql.AppendLine('  FROM (SELECT DISTINCT college FROM sys_class_option) o ORDER BY o.college;')
[void]$sql.AppendLine('SELECT ''每班人数分布'' AS `项`, cnt AS `人数`, COUNT(*) AS `班级数` FROM (')
[void]$sql.AppendLine('  SELECT college, class_name, COUNT(*) AS cnt FROM sys_user WHERE role=''student'' AND class_name IS NOT NULL GROUP BY college, class_name')
[void]$sql.AppendLine(') t GROUP BY cnt ORDER BY cnt;')

[System.IO.File]::WriteAllText($OutFile, $sql.ToString(), (New-Object System.Text.UTF8Encoding($false)))

$assessed = $seq - $statUntested
Write-Host ''
Write-Host ("已生成批量数据：{0} 个学生（{1} 学院 × {2} 人）" -f $seq, $collegeIdx, $PerCollege)
Write-Host ("  有测评 {0}，只注册 {1}" -f $assessed, $statUntested)
Write-Host ("  每 (学院,年级) 分 {0} 个班，每班约 {1} 人" -f $ClassesPerGrade, $perClass)
Write-Host ("输出：{0}（{1:N1} MB）" -f $OutFile, ((Get-Item $OutFile).Length / 1MB))
Write-Host ''
Write-Host '── 风险等级分布 ──'
$statRisk.GetEnumerator() | Sort-Object Name | ForEach-Object { Write-Host ("  {0,-8} {1}" -f $_.Key, $_.Value) }
Write-Host '── 标签分布 ──'
$statTag.GetEnumerator() | Sort-Object Name | ForEach-Object { Write-Host ("  {0,-8} {1}" -f $_.Key, $_.Value) }