package com.psy.xinyuzhihu.service;

import com.psy.xinyuzhihu.common.AppTime;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.MoodCheckin;
import com.psy.xinyuzhihu.entity.PsychBooking;
import com.psy.xinyuzhihu.entity.PsychReferral;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.MoodCheckinMapper;
import com.psy.xinyuzhihu.mapper.PsychBookingMapper;
import com.psy.xinyuzhihu.mapper.PsychReferralMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.scoring.DimensionScore;
import com.psy.xinyuzhihu.scoring.ScoringEngine;
import com.psy.xinyuzhihu.vo.AiCounselVO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 老师端的 AI 个案会诊（任务11 "AI管理" / 任务9 辅导员端 AI）。
 *
 * <h3>它和树洞不是一回事</h3>
 *
 * <p>树洞是**对的当事人说话**，提示词里写着"你是一位温柔的朋友"。
 * 这里是对**老师**说话，输入是结构化的测评数据、情绪打卡、预约、干预流水，
 * 输出是"这个学生现在最该关注什么、下一次谈话可以怎么开始"。
 * 两者共用同一套凭据（{@link AiService#complete}），但提示词、语气、
 * 输出格式完全不同 —— 绝不能把树洞的提示词拿来用，否则 AI 会对老师
 * 说"我也有点难过，谢谢你告诉我"。
 *
 * <h3>三条硬边界</h3>
 *
 * <ol>
 *   <li><b>不发原始对话</b>。树洞的记录是学生以为自己"可以随便说"才写下的，
 *       把它塞进给老师的上下文里，等于背着学生把私房话交出去。这里只发
 *       **测评分数、情绪打卡等级、预约时间**这类学生预期会被看到的信息。</li>
 *   <li><b>不做诊断、不下结论</b>。输出里明确要求"用建议的语气、给可选的下一步"，
 *       并且 {@link #sanitize} 会把"确诊/诊断为/患有"这类词替换掉。</li>
 *   <li><b>AI 失败了不能挡路</b>。模型超时/额度用尽时返回一份"数据摘要 +
 *       空白建议"，让老师至少能看到数据 —— 不能让一个外部服务决定
 *       老师能不能看学生档案。</li>
 * </ol>
 */
@Service
public class AiCounselService {

    private static final Logger log = LoggerFactory.getLogger(AiCounselService.class);

    /** 会诊材料最多带几次测评：再多对判断帮助很小，反而稀释重点 */
    private static final int MAX_RECORDS = 4;
    /** 情绪打卡只带最近 14 天 */
    private static final int MOOD_DAYS = 14;

    private static final String SYSTEM_PROMPT = """
            你是一位有十年经验的学校心理健康中心督导师，正在协助心理老师或辅导员理解一位学生的个案。
            你的读者是老师，不是学生。说话对象是老师。

            你会收到这位学生的：风险等级与触发原因、最近几次心理测评的 13 个维度分数
            （分数越高代表该维度的困扰越明显）、最近两周的情绪打卡、预约记录、以及已有的干预记录。

            请严格按以下三节输出，每节 2~4 句，直接说结论和可操作的做法：

            【怎么看这个情况】
            结合数据说明当前最值得关注的是什么。如果多个维度同时偏高，指出它们可能相互牵动的关系。
            不要复述数字，老师能看到数字。

            【下次谈话可以从哪开始】
            给 2~3 个具体的开场方式或提问方向。要贴合这位学生的年龄、年级和当前困扰，
            不要给"多倾听、多共情"这类放在任何人身上都成立的话。

            【接下来注意什么】
            指出风险升级的信号（哪些变化说明需要升级处理），以及可以给的资源或转介方向。

            ⚠️ 硬性要求：
            - 不做精神科诊断，不使用"确诊""诊断为""患有""重度抑郁"这类表述；
              用"表现为""分数提示""值得进一步评估"。
            - 不评判学生，也不评判老师已经做过的事。
            - 材料里没有的信息不要编造。信息不足就直接说"这一项信息不足"。
            - 全程用中文，不用 Markdown 标题符号（不要 #、**）。
            """;

    private final AiService aiService;
    private final SysUserMapper userMapper;
    private final AssessmentRecordMapper recordMapper;
    private final MoodCheckinMapper moodMapper;
    private final PsychBookingMapper bookingMapper;
    private final PsychReferralMapper referralMapper;
    private final WarningRecordMapper warningMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiCounselService(AiService aiService,
                            SysUserMapper userMapper,
                            AssessmentRecordMapper recordMapper,
                            MoodCheckinMapper moodMapper,
                            PsychBookingMapper bookingMapper,
                            PsychReferralMapper referralMapper,
                            WarningRecordMapper warningMapper) {
        this.aiService = aiService;
        this.userMapper = userMapper;
        this.recordMapper = recordMapper;
        this.moodMapper = moodMapper;
        this.bookingMapper = bookingMapper;
        this.referralMapper = referralMapper;
        this.warningMapper = warningMapper;
    }

    /**
     * 生成一份会诊材料 + AI 建议。
     *
     * @param studentId 学生 userId
     * @param focus    老师自己关心的问题（可空）。带上它能让建议更贴，
     *                 比如"他最近不来上课，但我不确定是不是心理原因"
     */
    public AiCounselVO counsel(Long studentId, String focus) {
        SysUser student = userMapper.selectById(studentId);
        if (student == null) {
            throw new BizException("这位学生不存在");
        }
        if (!"student".equalsIgnoreCase(student.getRole())) {
            throw new BizException("只能对学生做个案会诊");
        }

        AiCounselVO vo = new AiCounselVO();
        vo.setStudentId(studentId);
        vo.setStudentName(student.getRealName());
        vo.setCollege(student.getCollege());
        vo.setGrade(student.getGrade());
        vo.setClassName(student.getClassName());

        // ── 材料 ──
        List<Map<String, Object>> materials = new ArrayList<>();
        materials.add(fact("基本信息", String.format("%s %s 级 %s",
                nvl(student.getCollege()), nvl(student.getGrade()), nvl(student.getClassName()))));

        List<WarningRecord> warnings = warningsOf(studentId);
        Map<String, Object> risk = latestRisk(warnings);
        if (!risk.isEmpty()) {
            materials.add(risk);
        }
        vo.setRiskLevel((String) risk.get("等级"));

        List<AssessmentRecord> records = recordsOf(studentId);
        Map<String, Object> assessment = assessmentFacts(records);
        if (assessment != null) {
            materials.add(assessment);
        }
        vo.setRecordCount(records.size());

        Map<String, Object> mood = moodFacts(studentId);
        if (mood != null) {
            materials.add(mood);
        }

        List<PsychBooking> bookings = bookingsOf(studentId);
        if (!bookings.isEmpty()) {
            materials.add(fact("预约记录", bookingText(bookings)));
        }

        List<PsychReferral> referrals = referralsOf(studentId);
        if (!referrals.isEmpty()) {
            materials.add(fact("高危推送与跟进", referralText(referrals)));
        }

        if (warnings != null && !warnings.isEmpty()) {
            materials.add(fact("干预流水", interventionText(warnings)));
        }

        vo.setMaterials(materials);

        // ── AI 建议 ──
        String userContent = buildUserContent(student, materials, focus);
        long start = System.currentTimeMillis();
        String advice = aiService.complete(SYSTEM_PROMPT, userContent, false);
        vo.setElapsedMs(System.currentTimeMillis() - start);

        if (advice == null) {
            // 外部服务挂了不该让老师看不到数据：给一份"只有材料、没有建议"的结果
            vo.setSections(new ArrayList<>());
            vo.setNote("AI 暂时没有响应（可能是网络或额度问题）。上面的材料照常可用，"
                    + "过一会儿再试一次生成建议。");
        } else {
            vo.setSections(parseSections(advice));
            if (vo.getSections().isEmpty()) {
                // 模型没按三节格式回 —— 宁可把原文整段给出来，也不要假装解析成功
                vo.getSections().add(new AiCounselVO.Section("建议", sanitize(advice.trim())));
            }
            vo.setNote(null);
        }
        return vo;
    }

    // ── 材料收集 ────────────────────────────────────────────────────────────

    private List<WarningRecord> warningsOf(Long studentId) {
        return warningMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<WarningRecord>lambdaQuery()
                        .eq(WarningRecord::getUserId, studentId)
                        .orderByDesc(WarningRecord::getCreateTime)
                        .last("LIMIT 10"));
    }

    /** 最新一条工单的风险等级 + 触发原因 */
    private Map<String, Object> latestRisk(List<WarningRecord> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return Map.of();
        }
        WarningRecord latest = warnings.get(0);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", "当前风险");
        m.put("value", String.format("%s · %s · %s",
                nvl(latest.getRiskLevel()), nvl(latest.getTriggerType()), nvl(latest.getTriggerDetail())));
        m.put("等级", latest.getRiskLevel());
        return m;
    }

    /**
     * 取"最近一次测评"的全部行。
     *
     * <p>两步：先按 create_time 找到最近一次提交落在哪个会话、哪一级
     * （一条足够，因为同一批的行时间戳相同或相差 1 秒），
     * 再把该会话该级的**所有**行取回来。
     *
     * <p>⚠️ 不能简单 `ORDER BY create_time DESC LIMIT N`：三级测评一次就是 10 行，
     * N 小了会把这次测评自己的行截断，N 大了又会把上一会话的行混进来。
     * 先认会话再按会话取，才是"这一次测评"的正确口径。
     */
    private List<AssessmentRecord> recordsOf(Long studentId) {
        List<AssessmentRecord> probe = recordMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<AssessmentRecord>lambdaQuery()
                        .eq(AssessmentRecord::getUserId, studentId)
                        .orderByDesc(AssessmentRecord::getCreateTime)
                        .orderByDesc(AssessmentRecord::getId)
                        .last("LIMIT 1"));
        if (probe.isEmpty()) {
            return List.of();
        }
        AssessmentRecord latest = probe.get(0);
        if (latest.getSessionNo() == null || latest.getLevel() == null) {
            // 老数据没有会话号：退化成"同一时刻附近的行"
            return recordMapper.selectList(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<AssessmentRecord>lambdaQuery()
                            .eq(AssessmentRecord::getUserId, studentId)
                            .orderByDesc(AssessmentRecord::getCreateTime)
                            .orderByDesc(AssessmentRecord::getId)
                            .last("LIMIT " + (MAX_RECORDS * 3)));
        }
        return recordMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<AssessmentRecord>lambdaQuery()
                        .eq(AssessmentRecord::getUserId, studentId)
                        .eq(AssessmentRecord::getSessionNo, latest.getSessionNo())
                        .eq(AssessmentRecord::getLevel, latest.getLevel())
                        .orderByAsc(AssessmentRecord::getId));
    }
    /**
     * 把最近几次测评的维度分数压成一行一维的文本。
     *
     * <p>⚠️ <b>一次测评不一定只有一条 record。</b> 三级测评是按题包分头计算的：
     * 同一时刻会有 {乐观性 6, 冲动性 10}、{就业 7, 适应 6}、{危机评定 12} 这样
     * 几条记录，只有同一 {@code create_time} 的才属于同一次。取最新一条当"这次测评"
     * 会得到"危机评定 12，其余 12 个维度信息不足"—— 看起来像数据缺失，
     * 实际只是取错了行。
     *
     * <p>合并口径：同一 create_time 的若干条 → 维度并集（同一维度以总分为准取最大）。
     * 为什么取最大而不是平均：这些分头计算的子记录之间没有重叠，
     * 真出现重复更多是"同一维度在两个题包里各算了一次"，此时偏高的那个
     * 才是需要老师看见的。
     */
    private Map<String, Object> assessmentFacts(List<AssessmentRecord> records) {
        if (records == null || records.isEmpty()) {
            return null;
        }
        // ── 找到"最近一次测评"，并把它的全部行都收进来 ──
        //
        // ⚠️ 一次测评会落成**多条** record：每个计分包一条 —— 一级 6 行、二级 7 行、三级 8 行。
        // 两个防伪包（SENSE/CONS）**刻意不落库**（见 AssessmentService.submit 的 continue），
        // 所以这里的行数就是"这次测评真正算过分的那几个题包"，不是全部题包。
        // 而且三级是**跨会话**的：
        // 一级、二级、三级各有一个 session_no，20 分钟内推进三级就是三个会话。
        //
        // 因此"最近一次测评"必须先按 session_no 认出会话，再在这个会话里
        // 取**最高级别**的那一批行 —— 只用 create_time 近似会在两个会话
        // 前后脚完成时（e2e 回归就是这样）把两次测评的行混成一批，
        // 表现是"由 21 个题包分头计算"这种明显不可能是真实一次测评的读数。
        AssessmentRecord latest = records.get(0);
        String session = latest.getSessionNo();
        int level = latest.getLevel() == null ? 0 : latest.getLevel();

        List<AssessmentRecord> batch = new ArrayList<>();
        for (AssessmentRecord r : records) {
            boolean sameSession = session == null
                    ? r.getSessionNo() == null
                    : session.equals(r.getSessionNo());
            if (sameSession && r.getLevel() != null && r.getLevel() == level) {
                batch.add(r);
            }
        }
        if (batch.isEmpty()) {
            batch.add(latest);
        }
        // 同一会话同一级别里，时间戳偶有 1 秒差（分头计算），所以不按时刻切分，
        // 只把最早那条的时刻当"这次测评的时间"展示
        LocalDateTime moment = batch.stream()
                .map(AssessmentRecord::getCreateTime)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);

        int total = 0;
        String risk = null;
        String tag = null;
        int packets = 0;
        for (AssessmentRecord r : batch) {
            packets++;
            total += r.getTotalScore() == null ? 0 : r.getTotalScore();
            risk = worseOf(risk, r.getRiskLevel());
            if (tag == null || "危机".equals(r.getMainTag())) {
                tag = r.getMainTag();
            }
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", "最近一次测评");
        m.put("value", String.format("%d 级测评（会话 %s，完成于 %s，共 %d 个题包），合计总分 %s，风险等级 %s，主问题标签「%s」",
                level, nvl(session), fmt(moment), packets, total, nvl(risk), nvl(tag)));

        // 维度并集：同一维度可能在不同题包里各算一次，取更高的那个
        Map<String, Integer> current = new LinkedHashMap<>();
        for (AssessmentRecord r : batch) {
            dimensionPercents(r.getDimensionScores())
                    .forEach((k, v) -> current.merge(k, v, Math::max));
        }

        StringBuilder dims = new StringBuilder();
        if (current.isEmpty()) {
            dims.append("（这次测评没有分维度数据）");
        } else {
            dims.append(current.size()).append(" 个维度有分数：");
            current.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                    .forEach(e -> dims.append(e.getKey()).append(' ').append(e.getValue()).append("；"));
            int missing = Dimension.values().length - current.size();
            if (missing > 0) {
                dims.append("另有 ").append(missing).append(" 个维度这一级未测。");
            }
        }
        m.put("dims", dims.toString());
        return m;
    }
    /** 风险等级取更重的那个（工具方法的顺序见 {@link #riskRank(String)}） */
    private static String worseOf(String a, String b) {
        return riskRank(b) > riskRank(a) ? b : a;
    }

    private static int riskRank(String level) {
        if (level == null) {
            return -1;
        }
        return switch (level.toUpperCase()) {
            case "CRISIS" -> 4;
            case "HIGH" -> 3;
            case "MEDIUM" -> 2;
            case "LOW" -> 1;
            case "NONE" -> 0;
            default -> -1;
        };
    }
    /**
     * 解析 dimension_scores 列。它是长文本 JSON，可能有几种历史形态
     * （{"抑郁": 62} 或 [{"dimension":"抑郁","percent":62}]），两种都认。
     */
    private Map<String, Integer> dimensionPercents(String json) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.isObject()) {
                node.fields().forEachRemaining(e -> out.put(displayName(e.getKey()), clamp(e.getValue())));
            } else if (node.isArray()) {
                for (JsonNode item : node) {
                    String name = item.has("dimension") ? item.get("dimension").asText()
                            : item.has("name") ? item.get("name").asText() : null;
                    JsonNode pct = item.has("percent") ? item.get("percent")
                            : item.has("score") ? item.get("score") : null;
                    if (name != null && pct != null) {
                        out.put(displayName(name), clamp(pct));
                    }
                }
            }
        } catch (Exception e) {
            log.debug("dimension_scores 解析失败（忽略）: {}", json, e);
        }
        return out;
    }

    private Map<String, Object> moodFacts(Long studentId) {
        LocalDate to = AppTime.today();
        LocalDate from = to.minusDays(MOOD_DAYS - 1L);
        List<MoodCheckin> list = moodMapper.between(studentId, from, to);
        if (list == null || list.isEmpty()) {
            return null;
        }
        long bad = list.stream().filter(c -> c.getMoodLevel() != null && c.getMoodLevel() >= 4).count();
        double avg = list.stream().filter(c -> c.getMoodLevel() != null)
                .mapToInt(MoodCheckin::getMoodLevel).average().orElse(0);
        String latestLabel = list.get(list.size() - 1).getMoodLevel() == null
                ? "—" : MoodCheckin.labelOf(list.get(list.size() - 1).getMoodLevel());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", "近两周情绪打卡");
        m.put("value", String.format("打了 %d 天（共 %d 天），平均 %s，心情明显不好 %d 天，最后一次是「%s」",
                list.size(), MOOD_DAYS, String.format("%.1f", avg), bad, latestLabel));
        return m;
    }

    private List<PsychBooking> bookingsOf(Long studentId) {
        return bookingMapper.recentOfStudent(studentId, 5);
    }

    private String bookingText(List<PsychBooking> list) {
        return list.stream()
                .limit(4)
                .map(b -> String.format("%s %s %s %s",
                        b.getSlotDate(), b.getStartTime(), b.getEndTime(), bookingStatus(b.getStatus())))
                .reduce((a, b) -> a + "；" + b)
                .orElse("—");
    }

    private List<PsychReferral> referralsOf(Long studentId) {
        return referralMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<PsychReferral>lambdaQuery()
                        .eq(PsychReferral::getStudentId, studentId)
                        .orderByDesc(PsychReferral::getCreateTime)
                        .last("LIMIT 3"));
    }

    private String referralText(List<PsychReferral> list) {
        return list.stream()
                .map(r -> String.format("%s（%s）%s",
                        fmt(r.getCreateTime()), referralStatus(r.getStatus()),
                        r.getProgress() == null ? "" : "进度：" + r.getProgress()))
                .reduce((a, b) -> a + "；" + b)
                .orElse("—");
    }

    /**
     * 干预流水。
     *
     * <p>⚠️ 只带 log_type 与内容的**摘要**，不带联系人电话：
     * 家长电话不该出现在一次外部 API 调用的 payload 里。
     */
    private String interventionText(List<WarningRecord> warnings) {
        // 工单里没有直接的干预记录关联字段（intervention_log 按 warning_id 关联），
        // 这里只给工单层面的处置状态，避免再放一次大查询
        return warnings.stream()
                .limit(5)
                .map(w -> String.format("%s 工单 %s，状态 %s",
                        fmt(w.getCreateTime()), nvl(w.getWarningNo()), nvl(w.getStatus())))
                .reduce((a, b) -> a + "；" + b)
                .orElse("—");
    }

    // ── 提示词组装 ──────────────────────────────────────────────────────────

    private String buildUserContent(SysUser student, List<Map<String, Object>> materials, String focus) {
        StringBuilder sb = new StringBuilder();
        sb.append("学生：").append(student.getRealName()).append('\n');
        for (Map<String, Object> m : materials) {
            sb.append("- ").append(m.get("label")).append('：').append(m.get("value"));
            if (m.get("dims") != null) {
                sb.append("\n  13 个维度的困扰程度（0~100，越高越明显）：").append(m.get("dims"));
            }
            sb.append('\n');
        }
        if (focus != null && !focus.isBlank()) {
            sb.append("\n老师特别想了解：").append(focus.trim()).append('\n');
        }
        sb.append("\n请按三节输出。");
        return sb.toString();
    }

    /** 把模型输出切成三节；切不出来就返回空表，由调用方兜底给整段 */
    private List<AiCounselVO.Section> parseSections(String text) {
        List<AiCounselVO.Section> out = new ArrayList<>();
        String[] titles = {"怎么看这个情况", "下次谈话可以从哪开始", "接下来注意什么"};
        String body = text.replace("**", "");
        for (int i = 0; i < titles.length; i++) {
            String title = titles[i];
            int start = body.indexOf(title);
            if (start < 0) {
                continue;
            }
            int from = start + title.length();
            // 跳过【】与冒号
            while (from < body.length() && "】：: \n\t\r".indexOf(body.charAt(from)) >= 0) {
                from++;
            }
            int end = body.length();
            for (int j = i + 1; j < titles.length; j++) {
                int next = body.indexOf(titles[j], from);
                if (next >= 0) {
                    // 回退到这一节标题的 【 之前
                    int br = body.lastIndexOf('【', next);
                    end = br >= from ? br : next;
                    break;
                }
            }
            String content = sanitize(body.substring(from, end).trim());
            if (!content.isEmpty()) {
                out.add(new AiCounselVO.Section(title, content));
            }
        }
        return out;
    }

    private static final String[][] BANNED = {
            {"确诊为", "表现为"},
            {"诊断为", "分数提示"},
            {"患有", "表现出"},
            {"重度抑郁", "抑郁分数明显偏高"},
            {"重度焦虑", "焦虑分数明显偏高"},
    };

    /** 即使提示词写了不许诊断，模型仍可能越界；这里做最后一道替换 */
    private String sanitize(String text) {
        String out = text;
        for (String[] pair : BANNED) {
            out = out.replace(pair[0], pair[1]);
        }
        return out;
    }

    // ── 小工具 ──────────────────────────────────────────────────────────────

    private static Map<String, Object> fact(String label, String value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("value", value);
        return m;
    }

    private static int clamp(JsonNode node) {
        int v = node.isNumber() ? node.asInt() : 0;
        return Math.max(0, Math.min(100, v));
    }

    /** 维度 key 可能是枚举名（SELF_EFFICACY），也可能已存中文标签 */
    private static String displayName(String key) {
        if (key == null) {
            return "";
        }
        for (Dimension d : Dimension.values()) {
            if (d.name().equalsIgnoreCase(key)) {
                return d.label();
            }
        }
        return key;
    }

    private static String referralStatus(String s) {
        return switch (s == null ? "" : s) {
            case "pending" -> "待心理老师接单";
            case "following" -> "心理老师跟进中";
            case "resolved" -> "已结案";
            case "rejected" -> "已退回";
            default -> nvl(s);
        };
    }

    private static String bookingStatus(Integer s) {
        return switch (Objects.requireNonNullElse(s, -1)) {
            case PsychBooking.STATUS_PENDING -> "待确认";
            case PsychBooking.STATUS_CONFIRMED -> "已确认";
            case PsychBooking.STATUS_DONE -> "已完成";
            case PsychBooking.STATUS_CANCELLED -> "已取消";
            case PsychBooking.STATUS_NO_SHOW -> "爽约";
            default -> "—";
        };
    }

    /** 时间只在材料里给人看，固定 yyyy-MM-dd HH:mm 就够了 */
    private static String fmt(java.time.LocalDateTime t) {
        return t == null ? "—" : t.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    private static String nvl(Object o) {
        return o == null ? "—" : String.valueOf(o);
    }
}