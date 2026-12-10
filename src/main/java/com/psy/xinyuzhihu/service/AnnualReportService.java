package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.MoodCheckin;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.mapper.MoodCheckinMapper;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.vo.AnnualReportVO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.*;

/**
 * 年度个人心理年报（任务6）。
 *
 * <p>── 聚合口径 ──
 * 一次测评要按 session_no 去重：三级流程会落 6~8 行记录，
 * 按行数算会得出"这一年做了 24 次测评"这种荒谬数字。
 *
 * <p>── 维度的"变化"怎么算 ──
 * 取每个维度在**这一年里的第一条与最后一条**困扰度做差。
 * 不能用均值：一个从 90 降到 20 的维度，均值是 55，看起来像"一直有困扰"，
 * 而它恰恰是这一年最值得高兴的变化。
 *
 * <p>── 为什么部分字段可以是 null ──
 * 只测过一次就没有"变化"，只能给 first 和 last；
 * 某个月没打卡就是 null 而不是 0 —— 0 会把折线拽到底，
 * 让人以为自己那个月"情绪崩溃"，实际是"那个月没记"。
 */
@Service
public class AnnualReportService {

    private final AssessmentRecordMapper recordMapper;
    private final MoodCheckinMapper moodMapper;
    private final AiService aiService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 变化小于这个幅度就算"基本持平"——问卷测量误差本来就在 5 分上下 */
    private static final int STEADY_BAND = 5;

    public AnnualReportService(AssessmentRecordMapper recordMapper,
                               MoodCheckinMapper moodMapper,
                               AiService aiService) {
        this.recordMapper = recordMapper;
        this.moodMapper = moodMapper;
        this.aiService = aiService;
    }

    public AnnualReportVO annual(Long userId, Integer year, boolean allowAi) {
        int y = (year == null || year < 2000 || year > 2100) ? LocalDate.now().getYear() : year;
        AnnualReportVO vo = new AnnualReportVO();
        vo.setYear(y);
        vo.setTrendLabels(Map.of(
                "better", "变轻了",
                "worse", "变重了",
                "steady", "基本持平",
                "unknown", "记录不足"));

        LocalDateTime from = LocalDate.of(y, 1, 1).atStartOfDay();
        LocalDateTime to = from.plusYears(1);

        List<AssessmentRecord> records = recordMapper.selectList(
                Wrappers.<AssessmentRecord>lambdaQuery()
                        .eq(AssessmentRecord::getUserId, userId)
                        .ge(AssessmentRecord::getCreateTime, from)
                        .lt(AssessmentRecord::getCreateTime, to)
                        .orderByAsc(AssessmentRecord::getCreateTime)
                        .orderByAsc(AssessmentRecord::getId));

        // 一次会话算一次测评；同会话的多行按级别排好，用最高级别那行的风险
        Map<String, List<AssessmentRecord>> bySession = new LinkedHashMap<>();
        for (AssessmentRecord r : records) {
            String key = r.getSessionNo() == null ? "R" + r.getId() : r.getSessionNo();
            bySession.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }

        List<MoodCheckin> moods = moodMapper.selectList(
                Wrappers.<MoodCheckin>lambdaQuery()
                        .eq(MoodCheckin::getUserId, userId)
                        .ge(MoodCheckin::getCheckinDate, LocalDate.of(y, 1, 1))
                        .lt(MoodCheckin::getCheckinDate, LocalDate.of(y + 1, 1, 1))
                        .orderByAsc(MoodCheckin::getCheckinDate));

        vo.setAssessmentCount(bySession.size());
        vo.setMoodDays(moods.size());
        vo.setHasData(!records.isEmpty() || !moods.isEmpty());

        fillRiskFlow(vo, bySession);
        fillMood(vo, moods);
        fillChanges(vo, records);
        fillHighlights(vo, bySession, moods);

        if (!vo.isHasData()) {
            vo.setSummary(String.format("%d 年还没有留下记录。做一次测评或打一次卡，这一年就会有痕迹了。", y));
            return vo;
        }

        if (allowAi) {
            vo.setAiNote(aiNote(vo));
        }
        return vo;
    }

    /** 风险流水：这一年出现过几次高危、几次良好 */
    private void fillRiskFlow(AnnualReportVO vo, Map<String, List<AssessmentRecord>> bySession) {
        Map<String, Integer> count = new LinkedHashMap<>();
        for (List<AssessmentRecord> rows : bySession.values()) {
            String risk = worstRisk(rows);
            if (risk != null) {
                count.merge(risk, 1, Integer::sum);
            }
        }
        List<AnnualReportVO.RiskCount> flow = new ArrayList<>();
        for (String level : List.of("CRISIS", "HIGH", "MEDIUM", "LOW", "NONE")) {
            int n = count.getOrDefault(level, 0);
            if (n > 0) {
                AnnualReportVO.RiskCount rc = new AnnualReportVO.RiskCount();
                rc.setLevel(level);
                rc.setLabel(riskLabel(level));
                rc.setCount(n);
                flow.add(rc);
            }
        }
        vo.setRiskFlow(flow);
    }

    /** 月度打卡均值 + 最长连续 */
    private void fillMood(AnnualReportVO vo, List<MoodCheckin> moods) {
        List<BigDecimal> byMonth = new ArrayList<>(Collections.nCopies(12, null));
        int[] monthSum = new int[12];
        int[] monthCount = new int[12];
        for (MoodCheckin m : moods) {
            int idx = m.getCheckinDate().getMonthValue() - 1;
            Integer lv = m.getMoodLevel();
            if (lv == null) continue;
            monthSum[idx] += lv;
            monthCount[idx]++;
        }
        for (int i = 0; i < 12; i++) {
            if (monthCount[i] > 0) {
                byMonth.set(i, BigDecimal.valueOf(monthSum[i])
                        .divide(BigDecimal.valueOf(monthCount[i]), 1, RoundingMode.HALF_UP));
            }
        }
        vo.setMoodByMonth(byMonth);

        // 连续天数：按日期排序后扫一遍，顺便记下最长的那个月
        int best = 0;
        int cur = 0;
        LocalDate prev = null;
        LocalDate bestStart = null;
        LocalDate curStart = null;
        for (MoodCheckin m : moods) {
            LocalDate d = m.getCheckinDate();
            if (prev != null && d.equals(prev.plusDays(1))) {
                cur++;
            } else {
                cur = 1;
                curStart = d;
            }
            if (cur > best) {
                best = cur;
                bestStart = curStart;
            }
            prev = d;
        }
        vo.setMoodStreak(best);
        if (bestStart != null && best > 1) {
            vo.setBestStreakMonth(Month.of(bestStart.getMonthValue())
                    .getDisplayName(TextStyle.FULL, Locale.CHINA));
        }
    }

    /**
     * 维度变化。
     *
     * <p>困扰度取自 dimension_scores 里的 percent —— 与雷达图同一口径，
     * 前端不需要再做一次方向换算。
     */
    private void fillChanges(AnnualReportVO vo, List<AssessmentRecord> records) {
        // code -> 这一年的序列 [困扰度]，按时间顺序
        Map<String, List<Integer>> series = new LinkedHashMap<>();

        for (AssessmentRecord r : records) {
            Map<String, Integer> dims = parsePercents(r.getDimensionScores());
            for (Map.Entry<String, Integer> e : dims.entrySet()) {
                series.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
            }
        }

        List<AnnualReportVO.DimensionChange> out = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> e : series.entrySet()) {
            List<Integer> list = e.getValue();
            if (list.isEmpty()) continue;

            AnnualReportVO.DimensionChange c = new AnnualReportVO.DimensionChange();
            c.setCode(e.getKey());
            c.setLabel(labelOf(e.getKey()));
            c.setSamples(list.size());
            c.setFirst(list.get(0));
            c.setLast(list.get(list.size() - 1));
            c.setMin(Collections.min(list));
            c.setMax(Collections.max(list));

            if (list.size() < 2) {
                c.setTrend("unknown");
            } else {
                int delta = c.getLast() - c.getFirst();
                c.setDelta(delta);
                // 困扰度下降是好事，所以 delta 为负 = better
                if (delta <= -STEADY_BAND) {
                    c.setTrend("better");
                } else if (delta >= STEADY_BAND) {
                    c.setTrend("worse");
                } else {
                    c.setTrend("steady");
                }
            }
            out.add(c);
        }

        // 变化最大的排前面，没变化的靠后——年报的注意力应该在"动了的地方"
        out.sort((a, b) -> {
            int da = a.getDelta() == null ? 0 : Math.abs(a.getDelta());
            int db = b.getDelta() == null ? 0 : Math.abs(b.getDelta());
            return Integer.compare(db, da);
        });
        vo.setChanges(out);
    }

    /** 观察句：全部来自算出来的事实，不让 AI 编 */
    private void fillHighlights(AnnualReportVO vo, Map<String, List<AssessmentRecord>> bySession,
                                List<MoodCheckin> moods) {
        List<String> lines = new ArrayList<>();
        int n = bySession.size();

        if (n == 0) {
            lines.add("这一年还没有做过测评。");
            // 只有打卡没有测评时也要有一句总览，否则页面顶部是空的
            vo.setSummary(String.format("%d 年你打了 %d 天情绪卡，没有做测评。",
                    vo.getYear(), moods.size()));
        } else {
            vo.setSummary(String.format("%d 年你做了 %d 次心理测评，情绪打卡 %d 天。",
                    vo.getYear(), n, moods.size()));
        }

        long crisis = bySession.values().stream().filter(rows -> "CRISIS".equals(worstRisk(rows))).count();
        if (crisis > 0) {
            lines.add(String.format("有 %d 次测评出现了危机信号。学校心理中心在这之后联系过你，这不代表你有问题，"
                    + "相反，愿意说出来本身就是一件挺不容易的事。", crisis));
        }

        List<AnnualReportVO.DimensionChange> better = vo.getChanges().stream()
                .filter(c -> "better".equals(c.getTrend())).toList();
        if (!better.isEmpty()) {
            AnnualReportVO.DimensionChange top = better.get(0);
            lines.add(String.format("「%s」从年初的 %d 降到 %d，是这一年里变化最明显的一项。",
                    top.getLabel(), top.getFirst(), top.getLast()));
        }

        List<AnnualReportVO.DimensionChange> worse = vo.getChanges().stream()
                .filter(c -> "worse".equals(c.getTrend())).toList();
        if (!worse.isEmpty()) {
            AnnualReportVO.DimensionChange top = worse.get(0);
            lines.add(String.format("「%s」从 %d 升到 %d，值得留意。如果它一直没降下来，找个人聊聊会比一个人扛着轻松。",
                    top.getLabel(), top.getFirst(), top.getLast()));
        }

        if (vo.getMoodStreak() >= 7) {
            lines.add(String.format("最长连续打卡 %d 天，从%s开始。能坚持记录不容易。",
                    vo.getMoodStreak(), vo.getBestStreakMonth() == null ? "某个月" : vo.getBestStreakMonth()));
        }
        if (moods.isEmpty() && n > 0) {
            lines.add("这一年没有打过情绪卡。打卡不参与任何评分，只是给你自己留个记录。");
        }

        vo.setHighlights(lines);
    }

    /**
     * AI 写几句。
     *
     * <p>只给它已经算好的事实，不给原始作答；并且明确要求不外推、不诊断。
     * AI 挂了就返回 null，年报照常显示 —— 年报的主体是数据，不是这段话。
     */
    private String aiNote(AnnualReportVO vo) {
        StringBuilder facts = new StringBuilder();
        facts.append("年份：").append(vo.getYear()).append('\n');
        facts.append("测评次数：").append(vo.getAssessmentCount()).append('\n');
        facts.append("情绪打卡天数：").append(vo.getMoodDays()).append("，最长连续 ").append(vo.getMoodStreak()).append('\n');
        if (!vo.getRiskFlow().isEmpty()) {
            facts.append("风险分布：");
            vo.getRiskFlow().forEach(r -> facts.append(r.getLabel()).append(' ').append(r.getCount()).append(" 次，"));
            facts.append('\n');
        }
        if (!vo.getChanges().isEmpty()) {
            facts.append("维度变化（困扰度，越高越困扰）：\n");
            for (AnnualReportVO.DimensionChange c : vo.getChanges()) {
                if (c.getDelta() == null) {
                    facts.append("  ").append(c.getLabel()).append("：只测过一次，").append(c.getLast()).append('\n');
                } else {
                    facts.append("  ").append(c.getLabel())
                            .append('：').append(c.getFirst()).append(" → ").append(c.getLast())
                            .append("（").append(vo.getTrendLabels().get(c.getTrend())).append("）\n");
                }
            }
        }

        String system = """
                你在给一位大学生写年度心理年报里的一段话，读的人是这位学生。
                规则：
                1. 只用下面给出的事实，不要编造任何没提到的内容。
                2. 不做任何诊断，不出现"抑郁症""焦虑症""障碍"这类词，不给用药建议。
                3. 语气像一个了解情况、不做评判的老师，平实、具体，不要励志鸡汤。
                4. 120~180 字，分成两段，不要用 Markdown 标题符号，不要用感叹号堆情绪。
                5. 如果有变好的维度就点出来；有变重的维度要说清"这是提醒，不是判决"。
                6. 结尾给一句具体可做的事（比如继续打卡、找人聊一次），不要泛泛而谈。
                """;
        String text = aiService.complete(system, facts.toString(), false);
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    // ── 工具 ──

    private String worstRisk(List<AssessmentRecord> rows) {
        int worst = Integer.MAX_VALUE;
        String found = null;
        for (AssessmentRecord r : rows) {
            int rank = riskRank(r.getRiskLevel());
            if (rank < worst) {
                worst = rank;
                found = r.getRiskLevel();
            }
        }
        return found;
    }

    private static int riskRank(String level) {
        if (level == null) return 99;
        return switch (level) {
            case "CRISIS" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            case "NONE" -> 4;
            default -> 99;
        };
    }

    private static String riskLabel(String level) {
        return switch (level) {
            case "CRISIS" -> "危机";
            case "HIGH" -> "高风险";
            case "MEDIUM" -> "中等";
            case "LOW" -> "轻度";
            case "NONE" -> "状态良好";
            default -> level;
        };
    }

    /**
     * 解析 dimension_scores。
     *
     * <p>历史数据有两种形态：{@code {"抑郁":62}} 与
     * {@code [{"dimension":"抑郁","percent":62}]}，两种都要认。
     */
    private Map<String, Integer> parsePercents(String json) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (json == null || json.isBlank()) return out;
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.isObject()) {
                node.fields().forEachRemaining(e -> {
                    JsonNode v = e.getValue();
                    if (v.isNumber()) out.put(e.getKey(), v.asInt());
                });
            } else if (node.isArray()) {
                for (JsonNode item : node) {
                    JsonNode dim = item.get("dimension");
                    JsonNode pct = item.get("percent");
                    if (dim != null && pct != null && pct.isNumber()) {
                        out.put(dim.asText(), pct.asInt());
                    }
                }
            }
        } catch (Exception ignored) {
            // 解析不出来就当这个学生这一年没有维度数据，不要让年报整页失败
        }
        return out;
    }

    /** 枚举名 → 中文名；已经是中文的（历史数据）原样返回 */
    private static String labelOf(String code) {
        if (code == null) return "";
        try {
            return Dimension.valueOf(code).label();
        } catch (Exception e) {
            return code;
        }
    }
}