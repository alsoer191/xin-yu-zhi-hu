package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import com.psy.xinyuzhihu.mapper.KnowledgeTopicMapper;
import com.psy.xinyuzhihu.vo.KnowledgeAnswerVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 辅导员「心理知识」助手（用户 2026-11-19 第 2 条：
 * 「辅导员ai管理再加一个智能体，主要是传播相关心理知识，
 * 方便辅导员对于不是高危险学生的安抚」）。
 *
 * <h3>它和另外两个助手的分工</h3>
 * <ul>
 *   <li><b>总助手</b>（{@link StaffHubService}）：查数字、转个案会诊 —— 回答"有几个、是谁"；</li>
 *   <li><b>个案会诊</b>（{@link AiCounselService}）：把某个学生的材料翻透 —— 回答"这个人怎么回事"；</li>
 *   <li><b>本助手</b>：不碰任何学生数据，只回答"这种情绪该怎么接、话该怎么说"。</li>
 * </ul>
 * 所以它一个学生记录都不查 —— 辅导员描述里说什么，就按什么答。
 * 这不是偷懒：一旦去查库，它就会开始"猜是哪个学生"，而辅导员问的往往
 * 是一个还没建档的、只是有点低落的孩子。
 *
 * <h3>为什么要先从知识库挑条目再让模型写</h3>
 * 纯靠模型讲"怎么安慰人"，它会自信地给出听起来很专业、实际上没有依据的
 * 说法（"这叫适应障碍，建议做认知行为训练"）。这里先从
 * {@code knowledge_topic} 里按关键词挑 3~5 条真实条目塞进提示词，
 * 并要求"只能用这些条目里的事实" —— 模型负责组织语言，事实来自库里，
 * 而且被引用的条目会随回答一起返回，辅导员能点开看原文核对。
 *
 * <p>挑条目本身是确定性的（二元组重合度 + 优先级），同一句话任何时候
 * 挑到的都是同一批 —— 与选题策略（{@code AssessmentService}）同一条原则。
 */
@Service
public class KnowledgeAssistantService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeAssistantService.class);

    /** 塞给模型的知识条目上限。多了会把 200 字的回答挤成一锅汤，少了容易文不对题 */
    private static final int TOP_TOPICS = 4;

    /** 对话历史保留最近几轮（只用于理解"上面那句是什么意思"，不进任何库） */
    private static final int HISTORY_TURNS = 4;

    /** 挑不到任何相关条目时，用这几条撑住场面（通用向的科普，不给具体建议） */
    private static final int FALLBACK_TOPICS = 3;

    /**
     * 中文二元组里没有信息量的组合。
     *
     * <p>不滤掉的话，"我该怎么办""这个学生"这类每一句里都有的话会把
     * 完全不相关的条目顶上来（所有条目的摘要里都可能出现"学生""情况"）。
     */
    private static final Set<String> STOP_GRAMS = Set.of(
            "我的", "我们", "他的", "她的", "这个", "那个", "一个", "一下",
            "怎么", "什么", "为什", "应该", "可以", "需要", "觉得", "感觉",
            "学生", "老师", "同学", "情况", "问题", "最近", "现在", "时候",
            "他是", "她是", "我想", "想问", "请问", "帮我", "如何", "怎样");

    private static final String SYSTEM_PROMPT = """
            你是高校心理健康教育中心的一位老师，正在给辅导员做「怎么说话」的现场指导。
            辅导员要去安抚一个**不属于高危**的学生（情绪低落、失恋、挂科、宿舍矛盾、想家、
            拖延、考试焦虑这一类），问你怎么说、怎么做。

            请严格按下面四条来写：
            1. 只能用【可参考的知识条目】里的事实。条目里没有的心理学结论、数据、研究结论，
               一律不要补充 —— 你补的每一句，辅导员都会当成中心的意见去用。
            2. 分三段，每段开头用一个短句当小标题，小标题用「」括起来，不要用 Markdown、
               不要用 1.2.3. 这类序号：
               「先弄清什么」1~2 句，辅导员见到学生之前该先确认什么；
               「可以这么说」给 2~3 句能直接照着说的原话，每句用「」括起来；
               「别做什么」1~2 句，指出最容易起反作用的做法（例如急着给建议、
               说"这没什么大不了"、追问细节）。
            3. 不诊断。不用"抑郁症""焦虑症""障碍""病症"这类词，不下任何结论，
               也不建议任何药物或治疗方式。
            4. 200~320 字，中文，口语一点，像一个有经验的老师随口在教同事。

            特别注意：如果描述里出现不想活、自伤、伤害他人、交代后事这类内容，
            这已经超出"安抚"的范围。这种情况下第一句必须原样写
            「这需要立刻联系心理中心并走高危转介流程」，然后再接上面的三段。
            """;

    private final AiService aiService;
    private final KnowledgeTopicMapper topicMapper;

    public KnowledgeAssistantService(AiService aiService, KnowledgeTopicMapper topicMapper) {
        this.aiService = aiService;
        this.topicMapper = topicMapper;
    }

    /**
     * 问一轮。
     *
     * @param question 辅导员的描述/问题（例如"学生失恋了整天躺着，我该怎么开口"）
     * @param history  之前的对话（role: user/assistant），只用来接上下文，不落库
     */
    public KnowledgeAnswerVO ask(String question, List<Map<String, String>> history) {
        KnowledgeAnswerVO vo = new KnowledgeAnswerVO();
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) {
            vo.setAnswer("说说学生现在是什么情况吧，比如「大二男生，失恋两个月了，课也不去上，室友说他整天躺着」。");
            vo.setAiGenerated(false);
            return vo;
        }

        // 危机判定走本地词表（与树洞、适配方案同一个闸）：模型不可用时它也必须生效
        boolean crisis = AiService.containsCrisis(q);
        vo.setCrisis(crisis);

        List<KnowledgeAnswerVO.Item> topics = pick(q);
        vo.setTopics(topics);

        String userContent = buildUserContent(q, topics, history);
        String answer = aiService.complete(SYSTEM_PROMPT, userContent, false);
        boolean ai = answer != null && !answer.isBlank();
        if (!ai) {
            // 模型挂了也要能用：至少把挑出来的条目说清楚，别回一句"服务不可用"
            answer = fallback(q, topics);
            log.warn("心理知识助手未拿到模型回答，返回条目兜底（crisis={}、topics={}）", crisis, topics.size());
        }
        if (crisis && !answer.contains("高危转介")) {
            answer = "这需要立刻联系心理中心并走高危转介流程。" + answer;
        }
        vo.setAnswer(answer.trim());
        vo.setAiGenerated(ai);
        return vo;
    }

    // ── 选条目（确定性） ──────────────────────────────────────────────────

    /**
     * 按中文二元组重合度挑条目。
     *
     * <p>为什么不用分词：这里没有分词器，而"睡不着""室友""挂科"这类词
     * 恰恰是两个字到四个字的短词，二元组重合已经够用，还不会把
     * "睡不着他"切成莫名其妙的词。
     */
    private List<KnowledgeAnswerVO.Item> pick(String question) {
        List<KnowledgeTopic> all = topicMapper.selectList(new LambdaQueryWrapper<KnowledgeTopic>()
                .eq(KnowledgeTopic::getStatus, 1)
                .orderByAsc(KnowledgeTopic::getPriority)
                .orderByAsc(KnowledgeTopic::getId));
        Set<String> grams = bigrams(question);

        List<Hit> hits = new ArrayList<>();
        for (KnowledgeTopic t : all) {
            String text = join(t.getTitle(), t.getSummary(), t.getTag(), t.getDimension(),
                    t.getSolutions());
            int overlap = 0;
            for (String g : grams) {
                if (text.contains(g)) {
                    overlap++;
                }
            }
            if (overlap > 0) {
                // 优先级是 1 最好；把"命中数"放在主位，同级再看优先级，
                // 免得一条什么都能沾上的通用条目压过真正对口的那条
                int priority = t.getPriority() == null ? 50 : Math.max(0, 50 - t.getPriority());
                hits.add(new Hit(t, overlap, priority));
            }
        }
        hits.sort(Comparator.comparingInt(Hit::overlap).reversed()
                .thenComparing(Comparator.comparingInt(Hit::priority).reversed())
                .thenComparing(h -> h.topic().getId()));

        List<KnowledgeAnswerVO.Item> out = new ArrayList<>(TOP_TOPICS);
        for (Hit h : hits) {
            if (out.size() >= TOP_TOPICS) {
                break;
            }
            out.add(KnowledgeAnswerVO.Item.of(h.topic()));
        }
        if (out.isEmpty()) {
            // 一个词都没沾上（比如"他最近有点怪"），退回优先级最高的通用条目：
            // 与其让模型凭空写，不如给它几条"本来就适合大多数人"的内容
            for (KnowledgeTopic t : all) {
                if (out.size() >= FALLBACK_TOPICS) {
                    break;
                }
                if (t.getPriority() != null && t.getPriority() <= 12) {
                    out.add(KnowledgeAnswerVO.Item.of(t));
                }
            }
        }
        return out;
    }

    private static Set<String> bigrams(String question) {
        Set<String> out = new LinkedHashSet<>();
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < question.length(); i++) {
            char c = question.charAt(i);
            if (isCjk(c)) {
                run.append(c);
            } else {
                flush(run, out);
            }
        }
        flush(run, out);
        return out;
    }

    private static void flush(StringBuilder run, Set<String> out) {
        for (int i = 0; i + 1 < run.length(); i++) {
            String g = run.substring(i, i + 2);
            if (!STOP_GRAMS.contains(g)) {
                out.add(g);
            }
        }
        run.setLength(0);
    }

    private static boolean isCjk(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null) {
                sb.append(p).append('\n');
            }
        }
        return sb.toString();
    }

    // ── 提示词 ────────────────────────────────────────────────────────────

    private static String buildUserContent(String question, List<KnowledgeAnswerVO.Item> topics,
                                           List<Map<String, String>> history) {
        StringBuilder sb = new StringBuilder();
        sb.append("【辅导员说的情况和他的问题】\n").append(question).append('\n');
        sb.append("\n【可参考的知识条目】（只能引用这些，条目里没有的不要编）\n");
        if (topics.isEmpty()) {
            sb.append("（这次没有匹配到条目 —— 那就只给通用的沟通原则，不要引用任何具体结论）\n");
        } else {
            for (int i = 0; i < topics.size(); i++) {
                sb.append(i + 1).append(". ").append(topics.get(i).line()).append('\n');
            }
        }
        List<Map<String, String>> recent = recent(history);
        if (!recent.isEmpty()) {
            sb.append("\n【之前的对话】\n");
            for (Map<String, String> m : recent) {
                String role = "assistant".equals(m.get("role")) ? "你" : "辅导员";
                String content = m.get("content");
                if (content != null && !content.isBlank()) {
                    sb.append(role).append("：").append(clip(content, 300)).append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static List<Map<String, String>> recent(List<Map<String, String>> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        int from = Math.max(0, history.size() - HISTORY_TURNS);
        return history.subList(from, history.size());
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String fallback(String question, List<KnowledgeAnswerVO.Item> topics) {
        StringBuilder sb = new StringBuilder();
        sb.append("「先说一句」模型这次没连上，我先把相关的内容挑出来给你，回头可以再问一次。\n");
        if (topics.isEmpty()) {
            sb.append("「可以这么做」先听他说，不急着给建议；把「你最难受的是哪一件事」问清楚，"
                    + "再约定下次什么时候聊。");
            return sb.toString();
        }
        sb.append("「可以这么说」看完下面");
        sb.append(topics.size());
        sb.append("条再开口，里面都有具体可用的说法。");
        for (KnowledgeAnswerVO.Item t : topics) {
            sb.append('\n').append("「").append(t.getTitle()).append("」");
            if (t.getSummary() != null) {
                sb.append(t.getSummary());
            }
        }
        return sb.toString();
    }

    private record Hit(KnowledgeTopic topic, int overlap, int priority) {
    }
}
