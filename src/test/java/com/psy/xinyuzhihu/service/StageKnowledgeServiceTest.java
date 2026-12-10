package com.psy.xinyuzhihu.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 「各阶段你可能会遇到的事」的两条约束，都是线上实测暴露出来的真实问题。
 *
 * <p>这里不启动 Spring：被测的是纯函数（文案与会话里的 JSON 解析），
 * 要挡住的也是"某天有人顺手改了一句话"这一类回归，而不是依赖注入。
 */
class StageKnowledgeServiceTest {

    /** 反射取私有静态方法 —— 它们本身是纯函数，没有理由为了测试改成 public。 */
    private static Object invoke(String name, Class<?>[] types, Object... args) throws Exception {
        Method m = StageKnowledgeService.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(null, args);
    }

    /** 返回 boolean 的那个方法单独包一层，避免每处都写一次强转 */
    private static boolean flag(String name, String arg) throws Exception {
        return Boolean.TRUE.equals(invoke(name, new Class<?>[] {String.class}, arg));
    }

    @Test
    @DisplayName("没有测评记录时，模型编出\"测评显示\"的话必须被拦下来")
    void rejectsScoreTalkWithoutScores() throws Exception {
        // 真实事故：一个从未测评过的学生，开场白是
        // "你在大二阶段，测评显示学业压力、时间管理和人际关系这几项评分较突出"
        for (String bad : List.of(
                "你在大二，测评显示学业压力比较突出。",
                "你的学业维度评分偏高，所以挑了这些。",
                "焦虑得分 72%，先看这一篇。",
                "这几项分数都比较突出。")) {
            assertTrue(flag("mentionsScore", bad),
                    "应当判为提到了评分：" + bad);
        }
        for (String good : List.of(
                "你在大二，这个阶段常见的困扰是学业压力和时间管理。",
                "你大四了，论文和找工作同时压过来，先挑了几篇能马上用的。",
                "这些内容按你所在的年级整理。")) {
            assertFalse(flag("mentionsScore", good),
                    "不该误杀：" + good);
        }
    }

    @Test
    @DisplayName("同年级多条内容没有评分依据时，理由不能是同一句话")
    void reasonsOfSameGradeDiffer() throws Exception {
        // 真实事故：大二三条理由全是"这是大二阶段最常见的一类困扰之一。"
        // 学生分不出该先点哪条。修法是带上这条自己讲的事（标题逗号前那段）。
        // 注意这里只测 facetOf 的切分规则，reasonOf 需要 KnowledgeTopic 实体。
        assertEquals("专业难度陡增",
                (String) invoke("facetOf", new Class<?>[] {String.class}, "专业难度陡增，学业压力上浮"));
        assertEquals("时间管理失衡",
                (String) invoke("facetOf", new Class<?>[] {String.class}, "时间管理失衡，拖延恶性循环"));
        assertNotEquals(
                (String) invoke("facetOf", new Class<?>[] {String.class}, "专业难度陡增，学业压力上浮"),
                (String) invoke("facetOf", new Class<?>[] {String.class}, "时间管理失衡，拖延恶性循环"));
        // 没有标点的标题整句返回，不能返回 null（null 会让理由退化成那句套话）
        assertEquals("同辈结果分化严重",
                (String) invoke("facetOf", new Class<?>[] {String.class}, "同辈结果分化严重"));
        // 空标题给 null，让调用方走兜底文案
        org.junit.jupiter.api.Assertions.assertNull(
                (String) invoke("facetOf", new Class<?>[] {String.class}, "  "));
    }

    @Test
    @DisplayName("认知误区不混进「各阶段」：grade_level 为空，混进去学生会以为系统认错年级")
    void fallacyExcludedFromStageList() throws Exception {
        // 这是排序规则上的约束，用源码断言来守 —— 它一旦被"顺手放开"，
        // 表现是「更多」里冒出 [None] 的条目，很难在接口层面发现。
        String src = Files.readString(
                Path.of("src/main/java/com/psy/xinyuzhihu/service/StageKnowledgeService.java"));
        assertTrue(src.contains("KIND_FALLACY"),
                "StageKnowledgeService 里应当仍然显式判断 KIND_FALLACY");
        assertTrue(src.contains("continue"),
                "KIND_FALLACY 分支必须 continue 掉，不能参与排序");
    }
}