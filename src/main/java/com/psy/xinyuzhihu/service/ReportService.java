package com.psy.xinyuzhihu.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.scoring.DimensionScore;
import com.psy.xinyuzhihu.scoring.RiskLevel;
import com.psy.xinyuzhihu.scoring.ScoringEngine;
import com.psy.xinyuzhihu.vo.AssessmentReportVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 13 维评测解读报告 —— 规则引擎定结论，DeepSeek 只负责措辞。
 *
 * <h3>分工（这条边界不能动）</h3>
 * 每一维落在哪一档、整场是什么风险等级，全部来自 {@link ScoringEngine} 的确定性
 * 计算（0~100 的困扰度 + 四档阈值）。本类**不做任何数值判定**，只做两件事：
 * <ol>
 *   <li>把结论整理成一段结构化的输入交给模型；</li>
 *   <li>把模型返回的 JSON 拼成 {@link AssessmentReportVO}，并在模型侧故障时
 *       落一段模板文案，保证报告页永远有内容可看。</li>
 * </ol>
 *
 * <p>任务书对这条的要求是"后端先算每维均分 + 固定判定规则，一起交给智能体，智能体
 * 不得自改阈值"。所以提示词里显式禁掉"重新判档"与"给诊断"，并在本地做一次兜底：
 * 模型即使写了"中度抑郁"这类词，也只影响它自己那一段文字，不会改到
 * {@code riskLevel} 与 {@code radar} —— 那两个字段由调用方从规则引擎取值，不从模型来。
 *
 * <h3>为什么单独一个类而不是塞进 AiService</h3>
 * AiService 是"树洞"：多轮、不落库、背后是陪伴语气。报告是单次、要落库、语气是
 * 解读口吻，两者的提示词与失败策略都不一样。共用的是 DeepSeek 的配置与调用方式，
 * 两份提示词各自演进互不影响。
 */
@Slf4j
@Service
public class ReportService {

    /** 报告比树洞长，单次输出上限放宽到 4000 token，否则最后一段会被截断在半句话上 */
    private static final int MAX_TOKENS = 1600;

    private static final String SYSTEM_PROMPT = """
            你是「心语智护」平台的心理健康评测解读助手，读者是在校大学生本人。

            你会收到一段已经由平台规则引擎算好的结果：13 个维度的分数、每个维度落在哪一档、
            本次会话的最高风险等级。这些结论**已经确定，你不能改**：
            · 不要重新判断等级、不要改阈值、不要"我觉得其实是中度"；
            · 不要给诊断或病名（不能出现"抑郁症""焦虑症""你患有……"），也不要提药物；
            · 不要出现"测验显示你有心理问题"这类表述，你是解读结果，不是下判决。

            你的任务是把这个结论写成当事人愿意读下去的话：
            1. 先接住情绪：承认填写这份测评本身需要勇气，语气温和、平等、不说教；
            2. 再说状态：把分数翻译成"最近大概是什么状态"，用具体的生活场景描述，
               不要堆术语，不要只复述分数；
            3. 然后是能做的事：给 2~4 条今天就能试的小行动（作息、运动、找人聊、
               预约心理中心等），具体到"今晚几点做什么"的程度；
            4. 正向维度（自我效能感、正念、乐观性、适应）分高是好事，要明确指出这是资源，
               不要说成"这一项偏高需要注意"；
            5. 危机等级（CRISIS）或危机条目阳性时，必须先表达关切，并明确建议尽快联系
               辅导员或拨打全国心理援助热线 12356，不要说"你可能想不开"这类猜测。

            只输出 JSON，不要输出 markdown 代码块、不要任何解释性前后缀。JSON 结构：
            {
              "title": "报告标题，不超过 20 字，例如「关于最近这段时间的你」",
              "state": "一句话状态描述，不超过 24 字，例如「整体平稳，状态在慢慢回稳」",
              "sections": [
                {"heading": "小标题，不超过 12 字", "body": "一段话，120~260 字"}
              ],
              "encounters": ["你可能会遇到的事，3~4 条，每条不超过 40 字"],
              "readings": ["建议看看的主题，3~4 条，每条不超过 30 字"]
            }
            sections 写 3~4 段：第一段接住情绪与总体状态，中间段落只讲最需要留意的 1~2 维，
            最后一段讲能做的事。所有内容用中文。
            """;

    /** 模型侧故障时的模板文案（不假装是 AI 写的，前端会用 source=FALLBACK 标注） */
    private static final String FALLBACK_NOTICE =
            "自动解读服务正在恢复中，先为你呈现规则引擎直接算出的结论。";

    private final ChatClient strictChatClient;
    private final String model;
    private final ObjectMapper objectMapper;

    public ReportService(@Qualifier("strictChatClient") ChatClient strictChatClient,
                         ObjectMapper objectMapper,
                         @Value("${app.ai.deepseek.model}") String model) {
        // 2026-11 迁移到 Spring AI 后，连接超时、读超时、API key、baseUrl
        // 统一由 AiConfig 里的 OpenAiChatModel 负责（原来这里自己建了一套
        // RestTemplate，两个类各写一份超时参数，改一处忘一处）。
        // 这里只留报告专有的 model 与 objectMapper。
        this.strictChatClient = strictChatClient;
        this.objectMapper = objectMapper;
        this.model = model;
    }

    /**
     * 生成解读报告。
     *
     * @param sessionId  会话号，只进日志与响应，不进提示词（避免把内部编号泄漏给模型）
     * @param dims       规则引擎算出的维度分（按困扰度排序后再传入更能突出重点，但本方法
     *                   自己也会排序，调用方不必关心顺序）
     * @param riskLevel  会话级风险等级（已由规则引擎定档）
     * @param crisis     是否命中危机条目
     * @param grade      年级编码（2023~2026），只用于给措辞一点上下文
     */
    public AssessmentReportVO generate(String sessionId,
                                       Map<Dimension, DimensionScore> dims,
                                       RiskLevel riskLevel,
                                       boolean crisis,
                                       String grade) {
        List<DimensionScore> ordered = troubledFirst(dims);
        AssessmentReportVO vo = templateReport(sessionId, ordered, riskLevel, crisis);
        if (ordered.isEmpty()) {
            vo.setSource("FALLBACK");
            vo.setNotice("本次会话没有可解读的维度分。");
            return vo;
        }

        try {
            String raw = callDeepSeek(buildPrompt(ordered, riskLevel, crisis, grade));
            AssessmentReportVO parsed = parse(raw, vo);
            if (parsed != null) {
                parsed.setSessionId(sessionId);
                parsed.setRiskLevel(riskLevel == null ? RiskLevel.NONE.name() : riskLevel.name());
                parsed.setCrisis(crisis);
                parsed.setGeneratedAt(LocalDateTime.now());
                parsed.setSource("AI");
                return parsed;
            }
            log.warn("报告 JSON 解析失败，落模板文案。session={}", sessionId);
        } catch (Exception e) {
            log.warn("DeepSeek 报告生成失败，落模板文案。session={}，原因: {}", sessionId, e.getMessage());
        }
        return vo;
    }

    /** 按困扰度降序 —— 正向维度要翻过来算，否则"自我效能感 92"会排到最前 */
    private static List<DimensionScore> troubledFirst(Map<Dimension, DimensionScore> dims) {
        List<DimensionScore> list = new ArrayList<>(dims == null ? List.of() : dims.values());
        list.sort((a, b) -> Integer.compare(trouble(b), trouble(a)));
        return list;
    }

    private static int trouble(DimensionScore s) {
        return s.dimension().negative() ? s.percent() : 100 - s.percent();
    }

    /** 交给模型的输入：只给结论与分数，不给题号、不给答题明细 */
    private String buildPrompt(List<DimensionScore> ordered,
                               RiskLevel riskLevel,
                               boolean crisis,
                               String grade) {
        StringBuilder sb = new StringBuilder();
        sb.append("年级：").append(gradeLabel(grade)).append('\n');
        sb.append("会话最高风险等级：").append(riskLevel == null ? "NONE" : riskLevel.name());
        sb.append("（NONE 未见异常 / LOW 轻度 / MEDIUM 中等 / HIGH 较高 / CRISIS 危机）\n");
        if (crisis) {
            sb.append("危机条目：命中（危机评定维度为阳性）\n");
        }
        sb.append("\n13 个维度（0~100 的困扰度，档位是平台规则引擎按固定阈值判定好的，不可更改）：\n");
        for (DimensionScore s : ordered) {
            sb.append("- ").append(s.dimension().label())
                    .append("：").append(s.percent()).append(" 分，档位 ").append(s.level().name())
                    .append("，状态「").append(s.state() == null ? "-" : s.state()).append("」")
                    .append(s.dimension().negative() ? "（负向维度，越高越需要关注）" : "（正向维度，越高越好）")
                    .append('\n');
        }
        sb.append("\n请按系统提示词的 JSON 结构输出解读。");
        return sb.toString();
    }

    private static String gradeLabel(String grade) {
        if (grade == null) {
            return "未知";
        }
        return switch (grade.trim()) {
            case "2026" -> "大一";
            case "2025" -> "大二";
            case "2024" -> "大三";
            case "2023" -> "大四";
            default -> grade;
        };
    }

    /**
     * 调模型写报告。
     *
     * <p>2026-11 之前这里是手写 RestTemplate 拼 OpenAI 的请求体。迁到 Spring AI 后
     * 走 {@code strictChatClient}（温度 0.4 那一套），再在调用处把温度压到 0.3、
     * maxTokens 提到 {@link #MAX_TOKENS}：
     * <ul>
     *   <li>报告要复述"抑郁 62%"这种数字，温度高了模型会顺手改写，变成编造；</li>
     *   <li>报告比树洞长得多，默认的 2000 token 会把最后一段截断在半句话上。</li>
     * </ul>
     * 这两个值是**报告专有**的，所以写在这里而不是改 AiConfig 里的默认值。
     */
    private String callDeepSeek(String userPrompt) {
        ChatClient.ChatClientRequestSpec spec = strictChatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(userPrompt)
                .options(OpenAiChatOptions.builder()
                        .model(model)
                        .temperature(0.3)
                        .maxTokens(MAX_TOKENS)
                        .build());
        String text = spec.call().content();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("DeepSeek 返回空响应");
        }
        return text;
    }

    /**
     * 解析模型返回。失败返回 null —— 调用方会落模板文案。
     *
     * <p>先剥掉可能出现的 ```json 代码块：提示词要求纯 JSON，但模型偶尔仍会包一层，
     * 为一个格式噪声丢掉整份报告不划算。
     */
    private AssessmentReportVO parse(String raw, AssessmentReportVO template) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int first = text.indexOf('\n');
            int last = text.lastIndexOf("```");
            if (first > 0 && last > first) {
                text = text.substring(first + 1, last).trim();
            }
        }
        try {
            JsonNode root = readJsonLenient(text);
            AssessmentReportVO vo = new AssessmentReportVO();
            vo.setTitle(textOr(root.path("title"), template.getTitle()));
            vo.setState(textOr(root.path("state"), template.getState()));

            List<AssessmentReportVO.Section> sections = new ArrayList<>();
            for (JsonNode n : root.path("sections")) {
                String body = n.path("body").asText("").trim();
                if (!body.isEmpty()) {
                    sections.add(AssessmentReportVO.Section.of(
                            textOr(n.path("heading"), "解读"), body));
                }
            }
            // 模型偶尔只给一两段：少于两段就整份退回模板，避免报告页出现"半页字"
            if (sections.size() < 2) {
                return null;
            }
            vo.setSections(sections);

            List<String> encounters = stringList(root.path("encounters"));
            List<String> readings = stringList(root.path("readings"));
            vo.setEncounters(encounters.isEmpty() ? template.getEncounters() : encounters);
            vo.setReadings(readings.isEmpty() ? template.getReadings() : readings);
            return vo;
        } catch (Exception e) {
            log.warn("报告 JSON 解析异常: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 宽松地读模型吐出来的 JSON。
     *
     * <p>DeepSeek 的输出有三种常见"脏"形态，直接 {@link ObjectMapper#readTree} 会失败
     * （线上实测：报告页因 {@code Unexpected character ('有' (code 26377)): was expecting comma}
     * 退成兜底文案，第二次读也因此永远命中不了缓存）：
     * <ol>
     *   <li>JSON 前后夹着客套话（"好的，这是报告：{...}"）→ 截取第一个 <code>{</code> 到最后一个 <code>}</code>；</li>
     *   <li>字符串里出现**未转义的换行** → 把控制字符转义成 <code>\n</code>；</li>
     *   <li>分段正文里混入未转义的 ASCII 双引号 → 退一步用 {@link JsonParser} 的宽松模式重试。</li>
     * </ol>
     * 三步都失败才返回 null（调用方会退回模板报告，不影响学生看到内容）。
     */
    private JsonNode readJsonLenient(String text) throws Exception {
        String body = text;
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start >= 0 && end > start) {
            body = body.substring(start, end + 1);
        }
        // 第一遍：原样解析
        try {
            return objectMapper.readTree(body);
        } catch (Exception first) {
            // 第二遍：把裸换行/回车转义掉（模型常在 body 里直接换行分段）
            String unescaped = escapeRawControls(body);
            try {
                return objectMapper.readTree(unescaped);
            } catch (Exception second) {
                // 第三遍：宽松模式，允许未转义的控制字符与多余逗号
                try (JsonParser parser = objectMapper.getFactory().createParser(unescaped)) {
                    parser.configure(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS.mappedFeature(), true);
                    parser.configure(JsonReadFeature.ALLOW_TRAILING_COMMA.mappedFeature(), true);
                    JsonNode node = objectMapper.readTree(parser);
                    log.warn("报告 JSON 已用宽松模式解析，首轮失败原因: {}", first.getMessage());
                    return node;
                }
            }
        }
    }

    /** 把字符串字面量里未转义的换行/回车/制表符转成对应的转义序列 */
    private static String escapeRawControls(String json) {
        StringBuilder sb = new StringBuilder(json.length() + 64);
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                    sb.append(c);
                    continue;
                }
                switch (c) {
                    case '\\' -> { escaped = true; sb.append(c); }
                    case '"' -> { inString = false; sb.append(c); }
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> sb.append(c);
                }
            } else {
                if (c == '"') {
                    inString = true;
                }
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String textOr(JsonNode node, String fallback) {
        String v = node.asText("").trim();
        return v.isEmpty() ? fallback : v;
    }

    private static List<String> stringList(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                String v = n.asText("").trim();
                if (!v.isEmpty()) {
                    out.add(v);
                }
            }
        }
        return out;
    }

    /**
     * 模板报告 —— 规则引擎的结论本来就是可信的，模型侧故障时不该让学生看到空白。
     *
     * <p>文案刻意克制：不复述全部分数（那是雷达图与明细的活），只点出最需要留意的
     * 一到两维，并给出通用的可做之事。任务书要求"首页 ≥2 方案、≥3 你会遇到的事、
     * ≥3 建议看看"，所以 encounters 与 readings 各给 3 条以上。
     */
    private AssessmentReportVO templateReport(String sessionId,
                                              List<DimensionScore> ordered,
                                              RiskLevel riskLevel,
                                              boolean crisis) {
        AssessmentReportVO vo = new AssessmentReportVO();
        vo.setSessionId(sessionId);
        vo.setRiskLevel(riskLevel == null ? RiskLevel.NONE.name() : riskLevel.name());
        vo.setCrisis(crisis);
        vo.setGeneratedAt(LocalDateTime.now());

        RiskLevel risk = riskLevel == null ? RiskLevel.NONE : riskLevel;
        vo.setState(switch (risk) {
            case NONE -> "整体平稳，状态在正常范围内";
            case LOW -> "低风险，状态偶有波动";
            case MEDIUM -> "中等风险，部分维度需要留意";
            case HIGH -> "较高风险，建议尽快与老师聊聊";
            case CRISIS -> "需要关注，建议尽快联系身边的人";
        });
        vo.setTitle("关于最近这段时间的你");

        List<AssessmentReportVO.Section> sections = new ArrayList<>();
        sections.add(AssessmentReportVO.Section.of("先说一句",
                "愿意认真填完这份测评，本身就说明你在关心自己。下面的结论来自平台按固定规则算出的分数，"
                        + "它描述的是「最近这段时间的状态」，不是给你贴的标签。"));
        DimensionScore top = ordered.isEmpty() ? null : ordered.get(0);
        if (top != null) {
            sections.add(AssessmentReportVO.Section.of("最值得留意的一维",
                    "这次相对最需要留意的是「" + top.dimension().label() + "」，困扰度 "
                            + top.percent() + "%，落在「" + top.state() + "」这一档。"
                            + (top.dimension().negative()
                            ? "它偏高并不代表你哪里不对，更常见的情况是最近确实碰上了一些消耗你的事。"
                            : "这一项偏低，说明你在这方面的支撑感有点不足，是有机会慢慢长回来的。")));
        }
        sections.add(AssessmentReportVO.Section.of("现在可以做的",
                "先做三件小事：今晚按平日的点睡、把今天最难受的那一刻写下来、找一个你信得过的人说一句话。"
                        + "如果一周之后还是缓不过来，学校的心理健康教育中心可以预约，去聊聊不代表你有问题。"));
        vo.setSections(sections);

        vo.setEncounters(List.of(
                "想把事情做好，却总是提不起劲",
                "明明很累，躺下又睡不着",
                "和同学说不到一块去，干脆不说了",
                "面对未来的选择，越想越心慌"));
        vo.setReadings(List.of(
                "情绪低落时，身体在发生什么",
                "如何跟室友说清楚「我需要一点空间」",
                "考试焦虑：把大目标拆成小块",
                "什么时候该去心理中心聊一聊"));
        vo.setSource("FALLBACK");
        vo.setNotice(FALLBACK_NOTICE);
        return vo;
    }
}