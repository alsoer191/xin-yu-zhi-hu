package com.psy.xinyuzhihu.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 辅导员「心理知识」助手的护栏（用户 2026-11-19 第 2 条）。
 *
 * <p>这里断言的不是"模型答得好不好"（那要看线上），而是**几条不能退让的边界**：
 * 危机必须先说转介、不许诊断、不许编造条目以外的结论、挑条目的二元组不能全是废话。
 * 这些条件一旦被后来的改动碰掉，接口仍然 200，问题只会出现在学生/辅导员读到的话里 ——
 * 所以用源码与静态方法把它们钉住。
 */
@DisplayName("心理知识助手：边界与挑条目")
class KnowledgeAssistantServiceTest {

    private static final Path SERVICE = Path.of(
            "src/main/java/com/psy/xinyuzhihu/service/KnowledgeAssistantService.java");

    private static String source() throws Exception {
        return Files.readString(SERVICE, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("提示词禁止编造条目以外的结论，并要求三段式")
    void promptStaysInsideKnowledgeBase() throws Exception {
        String src = source();
        assertTrue(src.contains("只能用【可参考的知识条目】里的事实"), "必须限定只能用给定条目");
        assertTrue(src.contains("条目里没有的心理学结论"), "必须点名不许补条目外的结论");
        assertTrue(src.contains("「先弄清什么」"), "第一段小标题");
        assertTrue(src.contains("「可以这么说」"), "第二段小标题");
        assertTrue(src.contains("「别做什么」"), "第三段小标题");
        assertTrue(src.contains("不诊断"), "必须明确不诊断");
        assertTrue(src.contains("抑郁症") && src.contains("障碍"), "要显式点名禁用的词");
    }

    @Test
    @DisplayName("危机字眼必须先说转介，且走本地词表")
    void crisisComesFirst() throws Exception {
        String src = source();
        assertTrue(src.contains("boolean crisis = AiService.containsCrisis(q)"),
                "危机判定必须走 AiService 的本地词表（模型挂了也要生效）");
        assertTrue(src.contains("这需要立刻联系心理中心并走高危转介流程"), "转介原话");
        // 拼接处必须带"高危转介"判重，避免模型已经写了又被前置一遍
        assertTrue(src.contains("!answer.contains(\"高危转介\")"), "禁止重复前置转介提示");
        assertTrue(src.contains("if (crisis && !answer.contains"), "危机前置必须在拼装最后一步");
    }

    @Test
    @DisplayName("模型失败时不能只说'服务不可用'")
    void fallbackStillHelps() throws Exception {
        String src = source();
        assertTrue(src.contains("private static String fallback("), "必须有兜底文案");
        assertTrue(src.contains("模型这次没连上"), "兜底必须解释清楚发生了什么");
        assertTrue(src.contains("setAiGenerated"), "必须把'是否模型生成'交给前端");
    }

    @Test
    @DisplayName("停用二元组非空，且真的会从问题里被剔掉")
    void stopGramsActuallyFiltered() throws Exception {
        Method bigrams = KnowledgeAssistantService.class.getDeclaredMethod("bigrams", String.class);
        bigrams.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<String> grams = (Set<String>) bigrams.invoke(null, "学生这个情况怎么问他");
        assertNotNull(grams);
        assertFalse(grams.isEmpty(), "过滤后不应为空（还剩'问他'这类实词）");
        assertFalse(grams.contains("学生"), "停用二元组必须被剔除");
        assertFalse(grams.contains("这个"), "停用二元组必须被剔除");
        assertFalse(grams.contains("怎么"), "停用二元组必须被剔除");
    }

    @Test
    @DisplayName("挑条目只认状态正常的条目，且不去查学生数据")
    void picksOnlyFromKnowledgeBase() throws Exception {
        String src = source();
        assertTrue(src.contains("KnowledgeTopic::getStatus, 1"), "只挑 status=1 的条目");
        assertFalse(src.contains("userMapper"), "这个助手不该碰用户表");
        assertFalse(src.contains("assessment"), "这个助手不该碰测评数据");
    }
}
