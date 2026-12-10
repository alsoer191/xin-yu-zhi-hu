<#
    fix-demo-seed.ps1 —— 把 sql/mysql/40_demo_seed.sql 从「临床医学院」校正为「计算机学院」，
                        并给学生账号补上 phone 列。

    ⚠️⚠️ 状态：**已执行完毕、不要重跑** ⚠️⚠️
        目标文件 sql/mysql/40_demo_seed.sql 已经是修正后的状态，
        再跑一次没有意义（学院替换会变成空操作，phone 回填是幂等 UPDATE）。
        保留本脚本是为了记录「服务器上的演示数据为什么一开始是临床医学院」。

    ── 本脚本第一版的 bug（值得记下来）──
        第 ② 步用正则往 SELECT 值行里塞手机号，脚本**报告"已改动行 107、115"**，
        但写进文件的内容实际没变（$lines[$i] 赋值与 continue 配合有误）。
        于是把一个"声称改好了、其实没改"的 SQL 拿去执行，报：
            ERROR 1136 Column count doesn't match value count at row 1
        列清单加了 phone、值里没有，两边对不上。
        最后这两处是用 edit 工具逐字改的。

        **教训：生成脚本必须验证它的输出，不能只信它自己打的报告。**
        这与本项目另一个坑同源（知识库种子生成器曾声称成功、实际漏了注释结尾标记）——
        "工具说成功"和"结果确实对"是两件事，中间必须有一次实际执行来验证。

    ── 另外两处修正（同一批）──
        · 学生账号 INSERT 的列清单缺 phone → 服务器上手机号为空，
          导致演示时按手机号登录会得到"该账号尚未注册"
        · 补了幂等的 phone 回填 UPDATE（对应原先没被执行的 sql/60_phone_identity.sql）

    ── 原始问题 ──
    服务器上的演示数据一开始是错的，错在两处，且两处都会影响比赛演示：

    ① **学院与本地开发环境不一致**
       sql 种子写的是「临床医学院 / 临床医学」，而项目后来用 DemoSeedRunner
       整体换到了「计算机学院 / 软件工程」（见 students.js 里的注释：
       "院系已从临床医学院整体换到计算机学院"）。sql 种子没跟着改，
       于是服务器上是临床医学院、本机是计算机学院 —— 两套并存。
       后果：知识库按 target_college 定向匹配的内容对不上，
       辅导员管辖范围也按学院过滤，演示时看到的是另一套数据。

    ② **学生账号没有 phone**
       登录逻辑（AuthService.login）是「先按 username 查，查不到再按 phone 回退」，
       而服务器上学生账号 username 是学号、phone 为 NULL ——
       于是只能用学号登录。登录页写的是"学生可用手机号或学号登录"，
       演示时若按手机号输入就会得到"该账号尚未注册"（实测踩过）。

    ── 做法 ──
    按行处理，只改该改的：
      · 学籍/账号 INSERT 里的「临床医学院」→「计算机学院」
      · 「临床医学」→「软件工程」，「临床医学NNNN班」→「软件工程NNNN班」
      · 学生账号的 INSERT 列清单加 phone，值区第一个值后插入手机号
      · 给 UPDATE 段补 phone 回填（幂等：只在该行 phone 为 NULL 时写）

    用法：pwsh -File scripts/fix-demo-seed.ps1
#>

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }
$file = Join-Path $root 'sql\mysql\40_demo_seed.sql'
if (-not (Test-Path $file)) { throw "找不到 $file" }

$lines = [System.IO.File]::ReadAllLines($file, [System.Text.Encoding]::UTF8)
Write-Host ("原文件 {0} 行" -f $lines.Count)

# 学号 → 手机号 的映射（与 .env.development 的演示账号、本机库一致）
$phoneOf = @{
    '20260101001' = '13800000011'
    '20230101001' = '13800000012'
}

$changed = 0
$phoneAdded = @()

for ($i = 0; $i -lt $lines.Count; $i++) {
    $orig = $lines[$i]
    $l = $orig

    # ── ① 学院 / 专业 / 班级改名 ──
    $l = $l -replace '临床医学院', '计算机学院'
    $l = $l -replace '临床医学', '软件工程'
    # 辅导员那两条也归到计算机学院（另有一个护理学院账号，按需求保留）
    if ($l -match 'counselor02') { $l = $l -replace '护理学院', '文学院' }

    # ── ② 学生账号 INSERT：补 phone 列与值 ──
    # 形如：INSERT INTO sys_user (username, real_name, role, college, grade, class_name, password, student_no, major, status, create_time)
    #       SELECT s.student_no, s.real_name, 'student', ... , s.student_no, s.major, 1, NOW()
    if ($l -match 'INSERT INTO sys_user' -and $l -notmatch 'phone' -and $l -notmatch 'counselor') {
        $l = $l -replace 'password, student_no, major, status, create_time', 'password, phone, student_no, major, status, create_time'
        $lines[$i] = $l
        # 下一行是 SELECT，需要在 s.major 前插入手机号表达式
        if ($i + 1 -lt $lines.Count -and $lines[$i + 1] -match 'SELECT s\.student_no') {
            $sel = $lines[$i + 1]
            # 用 CASE 按学号给手机号，避免依赖两行之间的距离
            $sel = $sel -replace "s\.student_no, s\.major, 1, NOW\(\)",
                "s.student_no, CASE s.student_no WHEN '20260101001' THEN '13800000011' WHEN '20230101001' THEN '13800000012' END, s.major, 1, NOW()"
            $lines[$i + 1] = $sel
            $phoneAdded += "行 $($i + 2)"
        }
        $changed++
        continue
    }

    if ($l -ne $orig) { $changed++ }
    $lines[$i] = $l
}

# ── ③ 给辅导员之外的存量账号补 phone 回填（幂等 UPDATE）──
$insertAt = -1
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '/\* ── 邀请码') { $insertAt = $i; break }
}
if ($insertAt -lt 0) { throw "找不到邀请码段落，无法确定插入位置" }

$backfill = @(
    '',
    '/* ── 手机号回填（存量账号）─────────────────────────────────────────────────',
    '   ⚠️ 这一段对应原先的 sql/60_phone_identity.sql。',
    '   作用：给学生账号补上 phone，让「手机号或学号」两种方式都能登录。',
    '   登录逻辑是「先按 username 查，查不到再按 phone 回退」（AuthService.login），',
    '   所以 phone 为 NULL 时手机号登录会得到"该账号尚未注册" —— 实测踩过。',
    '',
    '   写成幂等：只在该行 phone 仍为 NULL 时写入，重跑不会覆盖已改过的值。',
    '   ────────────────────────────────────────────────────────────────────────── */',
    "UPDATE sys_user SET phone = '13800000011' WHERE username = '20260101001' AND phone IS NULL;",
    "UPDATE sys_user SET phone = '13800000012' WHERE username = '20230101001' AND phone IS NULL;",
    "UPDATE sys_user SET college = '计算机学院', major = '软件工程', class_name = '软件工程2601班' WHERE username = '20260101001';",
    "UPDATE sys_user SET college = '计算机学院', major = '软件工程', class_name = '软件工程2301班' WHERE username = '20230101001';",
    "UPDATE sys_student_info SET college = '计算机学院', major = '软件工程', class_name = '软件工程2601班' WHERE student_no = '20260101001';",
    "UPDATE sys_student_info SET college = '计算机学院', major = '软件工程', class_name = '软件工程2301班' WHERE student_no = '20230101001';",
    ''
)
$lines = @($lines[0..($insertAt - 1)]) + $backfill + @($lines[$insertAt..($lines.Count - 1)])

[System.IO.File]::WriteAllLines($file, $lines, [System.Text.UTF8Encoding]::new($false))

Write-Host ''
Write-Host ("改写完成：{0} 行 → {1} 行，改动 {2} 行" -f $lines.Count, $lines.Count, $changed)
if ($phoneAdded) { Write-Host ("补 phone 的 SELECT 行：{0}" -f ($phoneAdded -join ', ')) }
Write-Host ''
Write-Host '--- 校验 ---'
$t = [System.IO.File]::ReadAllText($file, [System.Text.Encoding]::UTF8)
Write-Host ("  残留「临床医学院」= {0}（应为 0）" -f ([regex]::Matches($t, '临床医学院')).Count)
Write-Host ("  残留「临床医学」  = {0}（应为 0）" -f ([regex]::Matches($t, '临床医学')).Count)
Write-Host ("  「计算机学院」出现 = {0} 次" -f ([regex]::Matches($t, '计算机学院')).Count)
Write-Host ("  含 phone 回填 UPDATE = {0}" -f ($t -match 'UPDATE sys_user SET phone'))
Write-Host ("  含 13800000011 = {0}" -f ($t -match '13800000011'))
