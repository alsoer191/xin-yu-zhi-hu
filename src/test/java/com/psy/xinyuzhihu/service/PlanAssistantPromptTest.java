package com.psy.xinyuzhihu.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 适配方案智能体的危机边界。
 *
 * <p>线上真出过一次：学生的维度分很高（压力 100%、焦虑 100%），模型在"按我的情况推荐几篇"
 * 这种根本不含危机信号的请求里返回了 {@code intent=crisis}，
 * 结果学生只能看到一串热线号码，一篇方案都没有 —— 越难受的人越拿不到内容。
 *
 * <p>所以这里把规则 6 的措辞钉住：**危机只由学生自己说的话判断，不由分数判断**。
 * 本地词表（{@link AiService#containsCrisis}）已经在更前面拦过一次，它比模型稳；
 * 模型这边因为分数高就返回 crisis 是纯粹的误伤。
 *
 * <p>这不方便用行为测试（要走真实模型），所以直接读源码断言提示词里两句话都在。
 * 措辞一改，这个测试就会红 —— 那正是提醒该复核安全语义的时候。
 */
@DisplayName("适配方案智能体：危机边界（高分≠危机）")
class PlanAssistantPromptTest {

    private static final Path SOURCE =
            Path.of("src/main/java/com/psy/xinyuzhihu/service/PlanAssistantService.java");

    private static String source() throws IOException {
        return Files.readString(SOURCE, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("规则 6 明确：危机只由学生说的话判断，不因分数高就判危机")
    void crisisIsJudgedByWordsNotScores() throws IOException {
        String src = source();
        assertTrue(src.contains("危机只由【学生自己说的话】判断"),
                "提示词必须写明危机判据是学生的话，否则模型会拿画像分数当危机信号");
        assertTrue(src.contains("不要因为维度分数高就判危机"),
                "提示词必须显式排除'分数高'这个误判来源");
    }

    @Test
    @DisplayName("规则 6 仍保留了危机处置：给热线、不推方案")
    void crisisStillShortCircuits() throws IOException {
        String src = source();
        assertTrue(src.contains("12356"), "危机文案必须给出 12356 心理援助热线");
        assertTrue(src.contains("planCodes 留空"),
                "危机时不能推方案，提示词必须写清 planCodes 留空");
    }

    @Test
    @DisplayName("本地词表仍是第一道闸：先判词表，再问模型")
    void localWordListIsFirstGate() throws IOException {
        String src = source();
        // ask(dto) 里必须出现"先 containsCrisis 再碰 ctx.pool"的顺序
        int call = src.indexOf("AiService.containsCrisis(dto.getQuestion())");
        int pool = src.indexOf("ctx.pool.isEmpty()", call >= 0 ? call : 0);
        assertTrue(call > 0, "ask() 里必须先调用本地词表判定危机");
        assertTrue(pool > call,
                "词表判定必须出现在候选池判空之前 —— 否则'我真的不想活了'会被回成'还没有你的测评结果'");
    }

    @Test
    @DisplayName("危机兜底文案不依赖模型：模型没写也要有热线")
    void crisisReplyHasFallbackText() throws IOException {
        String src = source();
        assertTrue(src.contains("谢谢你告诉我这些"),
                "crisisReply 必须有固定兜底文案，不能因为模型回了半句就让学生看不到热线号");
    }

    @Test
    @DisplayName("提示词常量确实存在且非空")
    void systemPromptExists() throws Exception {
        Class<?> cls = Class.forName("com.psy.xinyuzhihu.service.PlanAssistantService");
        Field f = cls.getDeclaredField("SYSTEM_PROMPT");
        f.setAccessible(true);
        String prompt = (String) f.get(null);
        assertFalse(prompt == null || prompt.isBlank(), "SYSTEM_PROMPT 不能为空");
        assertTrue(prompt.contains("planCode"), "提示词必须约束只能选候选池里的 planCode");
    }

    @Test
    @DisplayName("危机画像照样给方案：前缀说明里必须写明不要返回 crisis")
    void crisisProfileStillGetsPlans() throws IOException {
        String src = source();
        assertTrue(src.contains("isCrisisProfile"),
                "必须按画像判断危机，并单独给出处置，否则危机学生的方案页会全空");
        assertTrue(src.contains("不要因为这个就返回 intent=crisis"),
                "危机画像下必须明确要求模型不要给 crisis intent —— 那会把页面清空");
        assertTrue(src.contains("排在 planCodes 第一位"),
                "危机画像下要求把危机页排第一，这是最直接的处置方式");
    }

    @Test
    @DisplayName("危机画像判据：风险等级 CRISIS 或主标签含危机")
    void crisisProfilePredicate() throws Exception {
        Class<?> cls = Class.forName("com.psy.xinyuzhihu.service.PlanAssistantService");
        // 被测方法需要一个私有内部类 Context，通过反射构造
        Class<?> ctxCls = null;
        for (Class<?> inner : cls.getDeclaredClasses()) {
            if (inner.getSimpleName().equals("Context")) {
                ctxCls = inner;
                break;
            }
        }
        assertTrue(ctxCls != null, "Context 内部类必须存在");

        var ctor = ctxCls.getDeclaredConstructor();
        ctor.setAccessible(true);
        java.lang.reflect.Method pred = cls.getDeclaredMethod("isCrisisProfile", ctxCls);
        pred.setAccessible(true);

        // 没测评 → false
        Object ctx = ctor.newInstance();
        setField(ctxCls, ctx, "hasAssessment", false);
        assertEquals(false, pred.invoke(null, ctx), "没测评过就不是危机画像");

        // 有测评 + riskLevel=CRISIS → true
        ctx = ctor.newInstance();
        setField(ctxCls, ctx, "hasAssessment", true);
        setField(ctxCls, ctx, "riskLevel", "CRISIS");
        assertEquals(true, pred.invoke(null, ctx), "riskLevel=CRISIS 必须判为危机画像");

        // 有测评 + riskLevel=HIGH + mainTag 含危机 → true
        ctx = ctor.newInstance();
        setField(ctxCls, ctx, "hasAssessment", true);
        setField(ctxCls, ctx, "riskLevel", "HIGH");
        setField(ctxCls, ctx, "mainTag", "危机");
        assertEquals(true, pred.invoke(null, ctx), "主标签是危机时也要按危机画像处理");

        // 有测评 + riskLevel=HIGH + 普通标签 → false
        ctx = ctor.newInstance();
        setField(ctxCls, ctx, "hasAssessment", true);
        setField(ctxCls, ctx, "riskLevel", "HIGH");
        setField(ctxCls, ctx, "mainTag", "焦虑");
        assertEquals(false, pred.invoke(null, ctx), "普通高风险不是危机画像，应正常推荐");
    }

    private static void setField(Class<?> cls, Object target, String name, Object value) throws Exception {
        Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}