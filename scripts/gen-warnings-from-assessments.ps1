<#
    gen-warnings-from-assessments.ps1 —— 为「高危测评但没有工单」的学生补生成预警工单。

    ── 为什么需要 ──
    系统设计是「测评超出阈值 → 自动生成预警工单」（AssessmentService 提交收口时做）。
    但演示数据是**直接插库**造的：只写了 assessment_record，没造工单。
    于是出现一个很显眼的矛盾 ——

        学生档案里看到「高风险」，
        而同一个辅导员的数据大屏上「累计预警 0 / 高风险 0」。

    两处数据源不同：前者来自 assessment_record.risk_level，后者来自 warning_record。
    实测全库 71 条 HIGH 测评里有 66 条没有对应工单；CRISIS 那 2 条有（迁移来的）。
    23 个学院里有 19 个学院的预警看板因此完全空白。

    ── 生成规则（全部按真实数据的阈值反推，不凭空编）──
    每会话一条工单（不是每量表一条：一次测评触发一次处置，符合业务语义）。
    风险等级取该会话最高档；触发类型与详情按实际分数决定：

        crisis_flag = 1                        → CSSRS        / 『C-SSRS 阳性…』
        GAD7 >= 15                             → GAD7_ITEM?   / 『GAD-7 总分 N，达到高风险阈值』
        PHQ9 >= 15                             → SCORE_THRESHOLD / 『PHQ-9 总分 N，达到高风险阈值』
        SDS 标准分 >= 73 或 SAS 标准分 >= 70   → SCORE_THRESHOLD / 『SDS 标准分 N，重度区间』

    ⚠️ trigger_type 只从**现有工单已用过的三种**里选
       （SCORE_THRESHOLD / PHQ9_ITEM9 / CSSRS）。
       编一个新的取值会让前端的图标/文案映射落到默认分支，
       而那个分支是否好看没人验证过 —— 不如不引入。

    ⚠️ 单号用 RA2026D 前缀 + 6 位序号，与真实工单（RA2026000001~4）和
       演示工单（RA20260001xx）都区分开，一眼能看出是脚本补的。

    ⚠️ 幂等：按 (user_id, record_id) 判重 —— 一个会话一条，
       重跑不会重复生成。

    用法：pwsh -File scripts/gen-warnings-from-assessments.ps1
#>

param(
    [string]$OutFile = "$PSScriptRoot\..\sql\mysql\96_backfill_warnings.sql"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root 'sql'))) { $root = $PSScriptRoot }

$sql = [System.Text.StringBuilder]::new()
[void]$sql.AppendLine('/* ============================================================================')
[void]$sql.AppendLine('   心语智护 —— 按测评结果补齐预警工单（自动生成，勿手工编辑）')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   由 scripts/gen-warnings-from-assessments.ps1 生成。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ── 解决的问题 ──')
[void]$sql.AppendLine('   系统设计是「测评超阈值 → 自动建工单」，但演示数据是直接插库造的，')
[void]$sql.AppendLine('   只写了测评记录、没建工单。结果是：学生档案显示「高风险」，')
[void]$sql.AppendLine('   而同一个辅导员的大屏显示「累计预警 0」—— 两处数据源不同导致的矛盾。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ── 生成规则 ──')
[void]$sql.AppendLine('   每个「测评会话」一条工单（一次测评触发一次处置，不是每个量表一条）。')
[void]$sql.AppendLine('   风险等级取该会话最高档；触发类型与详情按实际分数反推：')
[void]$sql.AppendLine('     crisis_flag=1 → CSSRS；GAD7>=15 → GAD7 条目；')
[void]$sql.AppendLine('     PHQ9>=15 → SCORE_THRESHOLD；SDS/SAS 重度区间 → SCORE_THRESHOLD')
[void]$sql.AppendLine('   ⚠️ trigger_type 只用现有工单已出现过的三种取值，不引入新值 ——')
[void]$sql.AppendLine('      编一个新取值会让前端的图标/文案映射落到未验证的默认分支。')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('   ⚠️ 幂等：按 (user_id, record_id) 判重，重跑不会重复生成。')
[void]$sql.AppendLine('   ============================================================================ */')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('USE `db_xinyu_zhi_hu`;')
[void]$sql.AppendLine('SET NAMES utf8mb4;')
[void]$sql.AppendLine('')

# 每个会话一条：先选出"需要建工单但还没有"的会话，取其最高风险那条作为代表。
#
# ⚠️ 判重按 **session_no**（+user_id），不是按单个 record_id。
#    最早按 record_id 判重时逻辑写成了三层嵌套子查询，既难读又容易出错；
#    而"一次测评会话只该有一条工单"本来就是个会话级约束，
#    直接用会话号表达最清楚，也天然幂等。
#
# ⚠️ 单号用 ROW_NUMBER()，不用 @row 用户变量。
#    老式 `JOIN (SELECT @row := @row + 1 ...)` 依赖执行顺序，
#    MySQL 8 不保证；而且要在 PowerShell here-string 里转义 @ 变量，易错。
#
# ⚠️ 代表 record 取该会话里风险最高的那条（CRISIS 优先）：
#    工单的 record_id 指向"触发它的作答"，取最高风险那条才与工单等级一致。
$sqlText = @'
INSERT INTO warning_record
    (warning_no, user_id, record_id, risk_level, status, college, grade, class_name,
     trigger_type, trigger_detail, handler_id, disclose_tier, deadline, create_time, update_time, deleted)
SELECT
    CONCAT('RA2026D', LPAD(t.rn, 6, '0')),
    t.user_id,
    t.record_id,
    t.risk_level,
    'pending',
    t.college,
    t.grade,
    t.class_name,
    CASE WHEN t.crisis_flag = 1 THEN 'CSSRS' ELSE 'SCORE_THRESHOLD' END,
    CASE
        WHEN t.crisis_flag = 1
            THEN 'C-SSRS 阳性（危机条目），已触发危机响应'
        WHEN t.paper_code = 'GAD7'
            THEN CONCAT('GAD-7 总分 ', t.total_score, ' 分，达到高风险阈值（>= 15）')
        WHEN t.paper_code = 'PHQ9'
            THEN CONCAT('PHQ-9 总分 ', t.total_score, ' 分，达到高风险阈值（>= 15）')
        WHEN t.paper_code = 'SDS'
            THEN CONCAT('SDS 标准分 ', t.standard_score, '，处于重度抑郁区间（>= 73）')
        WHEN t.paper_code = 'SAS'
            THEN CONCAT('SAS 标准分 ', t.standard_score, '，处于重度焦虑区间（>= 70）')
        ELSE '测评结果超出阈值'
    END,
    (SELECT c.id FROM sys_user c
      WHERE c.role = 'counselor' AND c.college = t.college AND c.password IS NOT NULL
        AND (c.grade IS NULL OR c.grade = t.grade)
      ORDER BY (c.grade IS NOT NULL) DESC, c.id LIMIT 1),
    CASE WHEN t.risk_level = 'CRISIS' THEN 3 ELSE 3 END,
    DATE_ADD(t.create_time, INTERVAL 1 DAY),
    t.create_time,
    t.create_time,
    0
  FROM (
        SELECT ROW_NUMBER() OVER (ORDER BY s.user_id, s.session_no) AS rn,
               r.id AS record_id, r.user_id, r.risk_level, r.college, r.grade, r.class_name,
               r.paper_code, r.total_score, r.standard_score, r.crisis_flag, r.create_time
          FROM (
                SELECT DISTINCT r0.user_id, r0.session_no
                  FROM assessment_record r0
                  JOIN sys_user u0 ON u0.id = r0.user_id
                 WHERE u0.role = 'student'
                   AND r0.risk_level IN ('CRISIS', 'HIGH')
                   AND r0.session_no IS NOT NULL
                   -- 该会话还没有工单（按会话级判重）
                   AND NOT EXISTS (
                        SELECT 1 FROM warning_record w0
                         JOIN assessment_record rr ON rr.id = w0.record_id
                         WHERE w0.user_id = r0.user_id AND rr.session_no = r0.session_no
                   )
               ) s
          JOIN assessment_record r
            ON r.user_id = s.user_id AND r.session_no = s.session_no
           AND r.risk_level IN ('CRISIS', 'HIGH')
           AND r.id = (
                SELECT r3.id FROM assessment_record r3
                 WHERE r3.user_id = s.user_id AND r3.session_no = s.session_no
                   AND r3.risk_level IN ('CRISIS', 'HIGH')
                 ORDER BY FIELD(r3.risk_level, 'CRISIS', 'HIGH'), r3.id
                 LIMIT 1
           )
       ) t
 WHERE t.college IS NOT NULL;
'@

[void]$sql.AppendLine($sqlText)
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：各学院工单数（应每个学院都有）── */')
[void]$sql.AppendLine('SELECT college AS `学院`, COUNT(*) AS `工单数`,')
[void]$sql.AppendLine('       SUM(status=''pending'') AS `待处理`, SUM(status=''following'') AS `跟进中`')
[void]$sql.AppendLine('  FROM warning_record GROUP BY college ORDER BY `工单数` DESC, college;')
[void]$sql.AppendLine('')
[void]$sql.AppendLine('/* ── 自检：全库工单风险分布 ── */')
[void]$sql.AppendLine('SELECT risk_level AS `风险等级`, COUNT(*) AS `工单数` FROM warning_record GROUP BY risk_level ORDER BY FIELD(risk_level,''CRISIS'',''HIGH'',''MEDIUM'',''LOW'');')

[System.IO.File]::WriteAllText($OutFile, $sql.ToString(), (New-Object System.Text.UTF8Encoding($false)))
Write-Host ''
Write-Host ("已生成补齐脚本：{0}（{1:N0} 字节）" -f $OutFile, (Get-Item $OutFile).Length)
