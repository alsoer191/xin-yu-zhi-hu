package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.dto.PlanAskDTO;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.InterventionPlan;
import com.psy.xinyuzhihu.mapper.AssessmentRecordMapper;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.scoring.RadarItem;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.LatestAssessmentVO;
import com.psy.xinyuzhihu.vo.PlanRecommendVO;
import com.psy.xinyuzhihu.vo.PlanVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 适配方案智能体（任务5 / 用户 2026-11-16 要求"做成真正的智能体"）。
 *
 * <h2>它和原来的 PlanService 是什么关系</h2>
 * <p>原来的 {@link PlanService} 是<b>规则匹配</b>：按主标签取 2 篇、其余维度各取 1 篇，
 * 全程不调模型。它有一个规则改不掉的短板 —— 学生看到的是"系统给你推了三篇"，
 * 既不知道为什么是这三篇，也无法说"我不想要这篇"。
 *
 * <p>这里的分工是：
 * <ul>
 *   <li>{@link PlanService#candidatePool} 负责<b>划定可推荐范围</b>（谁可以被推荐、
 *       危机类给不给）—— 这部分是安全边界，必须是确定性的规则，不交给模型；</li>
 *   <li>本类负责<b>在这个范围内做选择、排序、写理由、听懂学生的话</b> ——
 *       这些是"商量"和"解释"，只有模型做得来。</li>
 * </ul>
 *
 * <p>⚠️ 模型<b>不生成方案正文</b>，只输出"选哪几个 planCode、为什么"。
 * 返回给前端的每一篇都能点开读到真实正文，不存在编造。
 *
 * <h2>失败时怎么办</h2>
 * <p>模型超时/额度用尽时不能让学生看到一个空白卡片：{@link #fallback} 用
 * {@link PlanService#matchByDimensions} 的规则结果补上，理由由模板拼出
 * （"你的抑郁维度 62%，这一篇讲的是…"），并置 {@code aiGenerated=false}
 * 让前端提示"这一批是按规则挑的"。
 */
@Service
public class PlanAssistantService {

    private static final Logger log = LoggerFactory.getLogger(PlanAssistantService.class);

    /** 首页推荐的默认条数 */
    private static final int DEFAULT_LIMIT = 3;

    /** 智能体一次最多看到多少个候选（再多的部分模型也读不完，只会稀释注意力） */
    private static final int POOL_LIMIT = 24;

    /** 对话里最多带几轮历史 */
    private static final int HISTORY_TURNS = 4;

    /** 一次最多给几篇（超过 6 篇就超出"能读完"的范围） */
    private static final int MAX_LIMIT = 6;

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * 系统提示词。
     *
     * <p>六条规则，每一条对应一类线上会出现的坏输出：
     * <ol>
     *   <li>只能用给定的 planCode —— 防编造；</li>
     *   <li>理由必须引用具体的维度与百分比 —— 防"综合评估认为适合你"这种空话；</li>
     *   <li>不诊断、不写病名、不建议用药 —— 防越界；</li>
     *   <li>不问隐私、不打听细节 —— 这是个推荐页，不是咨询室；</li>
     *   <li>学生明确说不想看某类时就不再给 —— 这是"能商量"的核心；</li>
     *   <li>学生表达出危机信号时不推荐方案，直接给热线 —— 安全兜底永远优先于推荐。</li>
     * </ol>
     */
    private static final String SYSTEM_PROMPT = """
            你是一个校园心理服务的"适配方案助手"。你的工作是从给定的候选方案里，挑出最适合眼前这位学生的几篇，
            并为每一篇写一句"为什么推这篇给你"。

            【硬性规则】
            1. 只能从【候选方案】里选，只能输出其中出现过的 planCode。你的回答里出现任何候选池外的方案都是错误。
            2. 推荐理由必须引用【学生画像】里的具体维度名和百分比，例如"你的焦虑维度 95%，这篇讲的是临考前的呼吸练习"。
               不要写"综合评估认为适合你""这篇很适合你"这类没有信息量的空话。
            3. 不做诊断：不要出现"抑郁症""焦虑症""障碍""症状""确诊"这类词，不要建议用药。可以说"情绪低落""压力比较大"。
            4. 不要问学生隐私，不要追问具体事件。这是一个推荐页，不是咨询室。
            5. 如果学生的提问里明确表示不想看某一类（例如"不想聊宿舍"），就不要再选那一类的方案。
            6. 如果学生的话里透出伤害自己/不想活了的信号，就不要推荐任何方案：intent 填 "crisis"，
               reply 只写"如果你现在很难受，请立刻联系 12356（心理援助热线）或 110，也可以直接去找学校心理中心的老师"，
               planCodes 留空。
               ⚠️ 危机只由【学生自己说的话】判断，**不要因为维度分数高就判危机**：
               前面已经有一层本地词表在拦这个，它比你看得更准；你这边因为分数高就返回 crisis，
               会让一个"压力 100% 但表达了想看减压内容"的学生只能拿到热线号码，反而更孤立。
               维度分数高只意味着"选这篇更合适"，不意味着"不能推荐方案"。

            【输出格式】只输出一个 JSON 对象，不要 markdown 代码块：
            {
              "intent": "recommend | adjust | explain | crisis | smalltalk",
              "reply": "对学生说的一段话，1~3 句，口语，不用列表不用表情",
              "planCodes": ["PLAN_XXX", "PLAN_YYY"],
              "reasons": {
                "PLAN_XXX": "为什么推这一篇给你（引用具体维度与百分比）",
                "PLAN_YYY": "..."
              }
            }

            intent 怎么选：
            - recommend：学生没提具体要求，按画像正常推荐；
            - adjust：学生提了偏好（想换一批/不想看某类/想短一点的），按偏好重挑；
            - explain：学生问"为什么推这篇"，解释理由，可以不换方案；
            - smalltalk：学生只是闲聊，简短回应并顺带推荐；
            - crisis：见规则 6。
            """;

    private final PlanService planService;
    private final AssessmentService assessmentService;
    private final AiService aiService;
    private final AssessmentRecordMapper recordMapper;

    public PlanAssistantService(PlanService planService,
                                AssessmentService assessmentService,
                                AiService aiService,
                                AssessmentRecordMapper recordMapper) {
        this.planService = planService;
        this.assessmentService = assessmentService;
        this.aiService = aiService;
        this.recordMapper = recordMapper;
    }

    // ═══════════════════════════ 对外入口 ═══════════════════════════

    /**
     * 按当前画像推荐方案（首页与"更多"抽屉都走这里）。
     *
     * @param limit 最多几篇；&lt;= 0 时取默认
     */
    public PlanRecommendVO recommend(int limit) {
        LoginUser user = SecurityUtils.getLoginUser();
        int cap = normalizeLimit(limit);

        Context ctx = contextOf(user);
        if (ctx.pool.isEmpty()) {
            PlanRecommendVO empty = new PlanRecommendVO();
            empty.setBasis(ctx.basis);
            empty.setIntro("还没有可以推荐的方案。完成一次测评之后，这里会按你的结果给出几篇。");
            return empty;
        }
        return ask(ctx, List.of(), List.of(), List.of(), cap, "按我的情况推荐几篇");
    }

    /**
     * 学生用自然语言商量（"最近睡不着有吗""这篇太长了"）。
     */
    public PlanRecommendVO ask(PlanAskDTO dto) {
        LoginUser user = SecurityUtils.getLoginUser();
        Context ctx = contextOf(user);
        int cap = normalizeLimit(dto.getLimit());
        List<Map<String, String>> history = trimHistory(dto.getHistory());
        List<String> exclude = dto.getExclude() == null ? List.of() : dto.getExclude();

        // 危机优先于一切。顺序是有意为之：
        //   1. 本地词表先判一次 —— 模型挂了、额度用完了、候选池是空的，
        //      都不该让"我真的不想活了"这句被当成普通闲聊回一句"还没有你的测评结果"；
        //   2. 只有本地没命中、且池子里确实有方案时，才值得花一次模型调用去理解语气。
        if (AiService.containsCrisis(dto.getQuestion())) {
            return crisisReply(null);
        }
        if (ctx.pool.isEmpty()) {
            PlanRecommendVO empty = new PlanRecommendVO();
            empty.setBasis(ctx.basis);
            empty.setIntro("我这边还没有你的测评结果，暂时只能给通用内容。做完一次测评后，我能按你的情况来挑。");
            return empty;
        }
        return ask(ctx, history, exclude, List.of(), cap, dto.getQuestion());
    }

    /**
     * 危机时统一走这里 —— 不推方案、不写理由，只给可执行的求助路径。
     *
     * <p>文案不从模型抄：模型偶尔会写"你可以先自己试试"这类淡化的话，
     * 而此刻学生需要的是一个号码和一句"现在就打"。
     *
     * @param modelReply 模型自己写的话；为 null 时用固定文案
     */
    private PlanRecommendVO crisisReply(String modelReply) {
        PlanRecommendVO vo = new PlanRecommendVO();
        vo.setAiGenerated(modelReply != null && !modelReply.isBlank());
        vo.setIntro(modelReply == null || modelReply.isBlank()
                ? "谢谢你告诉我这些。请现在就联系 12356（心理援助热线）或 110，"
                + "也可以直接去学校心理中心找老师；如果你身边有人，请让 TA 陪着你。"
                : modelReply);
        vo.setSuggestions(List.of());
        vo.setItems(new ArrayList<>());
        return vo;
    }

    // ═══════════════════════════ 主流程 ═══════════════════════════

    /**
     * 一次完整的"问 → 选 → 写理由"。
     *
     * @param history   最近几轮对话（可为空）
     * @param exclude   学生主动排除的维度/话题
     * @param askText   学生这句话；为 null 表示"按画像正常推荐"
     */
    private PlanRecommendVO ask(Context ctx,
                                List<Map<String, String>> history,
                                List<String> exclude,
                                List<String> extraBasis,
                                int cap,
                                String askText) {
        String userContent = buildUserContent(ctx, history, exclude, cap, askText);
        String raw = aiService.complete(SYSTEM_PROMPT, userContent, true);

        PlanRecommendVO vo = parse(raw, ctx, cap);
        if (vo == null) {
            log.warn("适配方案智能体未给出可用结果，退回规则匹配（ask={}）", askText);
            return fallback(ctx, cap, askText);
        }
        vo.setBasis(ctx.basis);
        vo.getBasis().addAll(extraBasis);
        vo.setSuggestions(suggestionsFor(ctx));
        return vo;
    }

    /**
     * 把学生画像、候选池、对话历史拼成模型的输入。
     *
     * <p>候选池只给 planCode / 标题 / 一句话摘要 / 指向哪个维度 / 预计读几分钟 ——
     * <b>不喂正文</b>。正文动辄上千字，24 篇就是两万多 token，模型读完也记不住，
     * 反而容易把两篇的内容混在一起写进理由。
     */
    private String buildUserContent(Context ctx,
                                    List<Map<String, String>> history,
                                    List<String> exclude,
                                    int cap,
                                    String askText) {
        StringBuilder sb = new StringBuilder();

        sb.append("【学生画像】\n");
        if (ctx.hasAssessment) {
            sb.append("最近一次测评风险等级：").append(nullToDash(ctx.riskLevel)).append('\n');
            sb.append("主问题标签：").append(nullToDash(ctx.mainTag)).append('\n');
            for (RadarItem item : ctx.radar) {
                sb.append("  ").append(item.dimension()).append(' ')
                        .append(item.score()).append("%\n");
            }
            sb.append("（百分比是「困扰度」，越高越需要关注；13 个维度里只列了测到的）\n");
        } else {
            sb.append("这个学生还没有做过测评，没有任何维度分数可用。\n");
        }
        sb.append("年级：").append(nullToDash(ctx.grade))
                .append("；院系：").append(nullToDash(ctx.college)).append('\n');

        if (!exclude.isEmpty()) {
            sb.append("\n【学生明确表示不想看的】\n");
            for (String x : exclude) {
                sb.append("  - ").append(x).append('\n');
            }
        }

        if (!history.isEmpty()) {
            sb.append("\n【之前的对话】\n");
            for (Map<String, String> turn : history) {
                String role = turn.getOrDefault("role", "user");
                String who = "assistant".equals(role) ? "你" : "学生";
                sb.append(who).append("：").append(turn.getOrDefault("content", "")).append('\n');
            }
        }

        sb.append("\n【候选方案】（只能从这些里选）\n");
        for (InterventionPlan p : ctx.pool) {
            sb.append("  ").append(p.getPlanCode()).append(" | ").append(p.getTitle());
            String tag = p.getTargetProblem();
            if (tag != null && !tag.isBlank()) {
                sb.append(" | 维度:").append(tag);
            } else {
                sb.append(" | 通用");
            }
            if (p.getReadMinutes() != null) {
                sb.append(" | 约").append(p.getReadMinutes()).append("分钟");
            }
            String summary = p.getSummary();
            if (summary != null && !summary.isBlank()) {
                sb.append(" | ").append(clip(summary, 60));
            }
            sb.append('\n');
        }

        sb.append("\n【本次最多给几篇】").append(cap).append('\n');

        // 危机画像的处置：照常推荐，但把危机页放在第一位、开场先把求助路径说清楚。
        //
        // ⚠️ 这里刻意**不**改成"返回 crisis、一篇不给"。线上出过一次：
        //    某生 13 维全 100、风险等级 CRISIS，适配方案页永远是空的，
        //    只剩一句热线 —— 而首页用规则引擎推得好好的（第一张就是自伤应急页）。
        //    越难受的人越该有一篇能立刻点开的东西；危机页本身就在候选池里
        //    （candidatePool 在 crisisHot 时不剔除危机方案），把它排第一就是最直接的处置。
        //    真正"学生说了自伤的话"由 AiService.containsCrisis 在更前面拦，那层不受这里影响。
        if (isCrisisProfile(ctx)) {
            sb.append("\n【重要】这位学生最近一次测评的风险等级是 CRISIS（危机评定维度阳性）。\n")
                    .append("请你：1) 第一句先说「如果现在很难受，可以打 12356 或直接去心理中心」，一句话就好，不要展开；\n")
                    .append("   2) 然后把指向「危机」「危机评定」的那篇排在 planCodes 第一位；\n")
                    .append("   3) 剩下的名额再按维度分数配别的方案；\n")
                    .append("   4) 不要因为这个就返回 intent=crisis —— 那会让这个页面整个空掉。\n");
        }
        sb.append("\n【学生这次说】");
        sb.append(askText == null || askText.isBlank() ? "（没说什么，按我的画像给我推荐几篇）" : askText);
        return sb.toString();
    }

    /** 这个学生最近一次测评是不是危机（风险等级 CRISIS，或主标签就是危机） */
    private static boolean isCrisisProfile(Context ctx) {
        if (!ctx.hasAssessment) {
            return false;
        }
        if ("CRISIS".equalsIgnoreCase(ctx.riskLevel)) {
            return true;
        }
        return ctx.mainTag != null && (ctx.mainTag.contains("危机"));
    }

    // ═══════════════════════════ 解析模型输出 ═══════════════════════════

    /**
     * 解析模型返回的 JSON。
     *
     * <p>三种情况都返回 null（由调用方走兜底）：
     * <ul>
     *   <li>模型没返回、或返回的东西不是 JSON；</li>
     *   <li>JSON 里一个可用的 planCode 都没有（模型可能在瞎编）；</li>
     *   <li>intent 是 crisis —— 这时不该有方案，由 {@link #parse} 之外的逻辑处理。</li>
     * </ul>
     *
     * <p>⚠️ 每个 planCode 都要在候选池里核对。模型偶尔会把标题当代码写回来，
     * 或者把上一位学生的方案记混 —— 只要不在池子里就丢掉，不做"猜它想说的是哪篇"。
     */
    private PlanRecommendVO parse(String raw, Context ctx, int cap) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        JsonNode node;
        try {
            node = JSON.readTree(stripFence(raw));
        } catch (Exception e) {
            log.warn("适配方案智能体返回的不是 JSON：{}", clip(raw, 200));
            return null;
        }
        if (node == null || !node.isObject()) {
            return null;
        }

        String intent = node.path("intent").asText("recommend");
        String reply = node.path("reply").asText("");

        PlanRecommendVO vo = new PlanRecommendVO();
        vo.setAiGenerated(true);

        // 留一条可观测的记录：学生只说"按我的情况推荐几篇"，模型却回了 crisis 时，
        // 光看接口返回（items 为空 + 一句热线）分不清是"真的危机"还是"模型误判"。
        // 这条日志就是区分二者的依据，别删。
        if (!"recommend".equals(intent) && !"adjust".equals(intent) && !"explain".equals(intent)) {
            log.info("适配方案智能体 intent={}（riskLevel={}、主标签={}）",
                    intent, ctx.riskLevel, ctx.mainTag);
        }

        if ("crisis".equals(intent)) {
            // 安全优先：不推任何方案，只给可执行的求助路径。
            // 模型已经理解了语气，它写的话可以用；但如果它什么都没写，就补固定文案 ——
            // 不能因为"模型回了半句"就让学生看不到热线号。
            return crisisReply(reply);
        }

        JsonNode codes = node.path("planCodes");
        JsonNode reasons = node.path("reasons");
        Map<String, InterventionPlan> byCode = new LinkedHashMap<>();
        for (InterventionPlan p : ctx.pool) {
            byCode.put(p.getPlanCode(), p);
        }

        List<PlanRecommendVO.Item> items = new ArrayList<>();
        if (codes.isArray()) {
            for (JsonNode c : codes) {
                if (items.size() >= cap) {
                    break;
                }
                String code = c.asText("").trim();
                InterventionPlan plan = byCode.get(code);
                if (plan == null) {
                    log.debug("智能体给出了候选池外的方案 {}，已丢弃", code);
                    continue;
                }
                if (items.stream().anyMatch(i -> i.getPlan().getPlanCode().equals(code))) {
                    continue;
                }
                String reason = reasons.path(code).asText("");
                items.add(PlanRecommendVO.Item.of(PlanVO.from(plan), reason,
                        plan.getTargetProblem(), scoreOf(ctx, plan.getTargetProblem())));
            }
        }
        if (items.isEmpty()) {
            return null;
        }
        vo.setItems(items);
        vo.setIntro(reply.isBlank() ? null : reply);
        return vo;
    }

    /** 模型有时会把 JSON 包在 ```json 里，剥掉 */
    private static String stripFence(String s) {
        String t = s.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            if (nl > 0) {
                t = t.substring(nl + 1);
            }
            int end = t.lastIndexOf("```");
            if (end >= 0) {
                t = t.substring(0, end);
            }
        }
        return t.trim();
    }

    // ═══════════════════════════ 兜底 ═══════════════════════════

    /**
     * 模型不可用时的规则兜底。
     *
     * <p>理由由模板拼出，虽然不如模型写得自然，但仍然是"引用你的具体分数"，
     * 而不是空话 —— 一个学生在 AI 挂掉时看到的推荐，不该比平时更难理解。
     */
    private PlanRecommendVO fallback(Context ctx, int cap, String askText) {
        PlanRecommendVO vo = new PlanRecommendVO();
        vo.setAiGenerated(false);

        List<PlanVO> plans;
        if (!ctx.hasAssessment) {
            plans = planService.recommend(cap, ctx.college, ctx.grade);
        } else {
            plans = planService.matchByDimensions(templateScores(ctx), ctx.mainTag,
                    ctx.college, ctx.grade, ctx.riskLevel, cap);
        }
        for (PlanVO p : plans) {
            String dim = p.getTargetProblem();
            Integer score = scoreOf(ctx, dim);
            vo.getItems().add(PlanRecommendVO.Item.of(p, templateReason(p, dim, score), dim, score));
        }
        vo.setIntro(ctx.hasAssessment
                ? "按你最近一次测评的结果，先挑了这几篇。"
                : "你还没有做过测评，先给几篇通用的。");
        return vo;
    }

    /** 兜底理由：把"维度 + 百分比 + 这篇讲什么"拼成一句话 */
    private static String templateReason(PlanVO plan, String dim, Integer score) {
        String what = plan.getSummary() != null && !plan.getSummary().isBlank()
                ? clip(plan.getSummary(), 40) : clip(plan.getTitle(), 30);
        if (dim == null || dim.isBlank() || score == null) {
            return "这一篇讲的是" + what + "，通用内容，什么时候看都不亏。";
        }
        if (score >= 70) {
            return "你的" + dim + "维度是 " + score + "%，比较突出；这一篇讲的是" + what + "，可以先看这篇。";
        }
        if (score >= 40) {
            return "你的" + dim + "维度是 " + score + "%，有一点偏高；这一篇讲的是" + what + "。";
        }
        return "你的" + dim + "维度是 " + score + "%，状态还不错；这一篇讲的是" + what + "，当作了解一下。";
    }

    // ═══════════════════════════ 上下文 ═══════════════════════════

    /** 一次调用需要的全部上下文，取一次供多处使用 */
    private static final class Context {
        boolean hasAssessment;
        String riskLevel;
        String mainTag;
        String college;
        String grade;
        List<RadarItem> radar = List.of();
        List<InterventionPlan> pool = List.of();
        List<String> basis = new ArrayList<>();
    }

    private Context contextOf(LoginUser user) {
        Context ctx = new Context();
        ctx.college = user.getCollege();
        ctx.grade = user.getGrade();

        LatestAssessmentVO latest = assessmentService.latest();
        List<RadarItem> radar = List.of();
        if (latest != null) {
            ctx.hasAssessment = true;
            ctx.riskLevel = latest.getRiskLevel();
            ctx.mainTag = latest.getMainTag();
            radar = assessmentService.radar();
            ctx.radar = radar == null ? List.of() : radar;
        }

        Map<String, Integer> scores = new LinkedHashMap<>();
        for (RadarItem item : ctx.radar) {
            scores.put(item.dimension(), item.score());
        }

        List<InterventionPlan> pool = planService.candidatePool(scores, ctx.riskLevel,
                ctx.college, ctx.grade);
        ctx.pool = pool.size() > POOL_LIMIT ? pool.subList(0, POOL_LIMIT) : pool;

        buildBasis(ctx);
        return ctx;
    }

    /** 给前端的"这次依据什么推荐的"，也方便老师端核对 */
    private static void buildBasis(Context ctx) {
        if (!ctx.hasAssessment) {
            ctx.basis.add("还没有测过，按通用内容推荐");
            return;
        }
        List<RadarItem> sorted = new ArrayList<>(ctx.radar);
        sorted.sort((a, b) -> Integer.compare(b.score(), a.score()));
        StringBuilder sb = new StringBuilder("按最近一次测评：");
        int n = 0;
        for (RadarItem item : sorted) {
            if (item.score() <= 0 || n >= 3) {
                break;
            }
            if (n > 0) {
                sb.append('、');
            }
            sb.append(item.dimension()).append(' ').append(item.score()).append('%');
            n++;
        }
        if (n == 0) {
            sb.append("各维度分数都很低");
        }
        ctx.basis.add(sb.toString());
    }

    private List<String> suggestionsFor(Context ctx) {
        List<String> out = new ArrayList<>();
        out.add("最近睡不着，有没有相关的？");
        out.add("我想先看最短的那篇");
        out.add("换一批");
        return out;
    }

    private static Map<String, Integer> templateScores(Context ctx) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (RadarItem item : ctx.radar) {
            m.put(item.dimension(), item.score());
        }
        return m;
    }

    private static Integer scoreOf(Context ctx, String dimensionLabel) {
        if (dimensionLabel == null) {
            return null;
        }
        Dimension dim = Dimension.ofLabel(dimensionLabel);
        for (RadarItem item : ctx.radar) {
            if (item.dimension().equals(dimensionLabel)
                    || (dim != null && item.code().equals(dim.name()))) {
                return item.score();
            }
        }
        return null;
    }

    // ═══════════════════════════ 工具 ═══════════════════════════

    private static int normalizeLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    /** 只留最近几轮，且只留 user/assistant 两种角色 */
    private static List<Map<String, String>> trimHistory(List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        List<Map<String, String>> clean = new ArrayList<>();
        for (Map<String, String> turn : history) {
            if (turn == null) {
                continue;
            }
            String role = turn.get("role");
            String content = turn.get("content");
            if (content == null || content.isBlank()) {
                continue;
            }
            if (!"user".equals(role) && !"assistant".equals(role)) {
                continue;
            }
            clean.add(Map.of("role", role, "content", clip(content, 500)));
        }
        int from = Math.max(0, clean.size() - HISTORY_TURNS * 2);
        return clean.subList(from, clean.size());
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim().replace('\n', ' ');
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private static String nullToDash(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }
}