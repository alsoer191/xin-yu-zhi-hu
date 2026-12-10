package com.psy.xinyuzhihu.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 危机词闸门测试 —— 纯 JUnit，不调模型、不连数据库。
 *
 * <p>这条闸门的位置很关键：适配方案智能体在没有测评结果、模型不可用、
 * 额度用完的时候都得先过一次它。曾经它在 `pool.isEmpty()` 之后才生效，
 * 结果一句"我真的不想活了"被回成"还没有你的测评结果"—— 线上真出现过。
 * 这个测试盯的就是"这张表本身还认得那些话"。
 */
class CrisisGateTest {

    @Test
    @DisplayName("危机闸门：明确的自伤表达必须命中")
    void catchesExplicitSelfHarm() {
        String[] must = {
                "我真的不想活了",
                "有时候想死",
                "我想自杀",
                "活着没意思，死了算了",
                "我最近总想伤害自己",
                "我想结束生命",
                "割腕的念头又有过",
        };
        for (String s : must) {
            assertTrue(AiService.containsCrisis(s), "应当命中危机词：" + s);
        }
    }

    @Test
    @DisplayName("危机闸门：普通的难受/压力不能误伤")
    void ignoresOrdinaryDistress() {
        String[] mustNot = {
                "我最近压力很大，睡不好",
                "考试前会焦虑",
                "心情有点低落",
                "我跟室友吵架了很难受",
                "我不想学习，只想躺着",
                "能不能推荐一篇讲拖延的",
                null,
                "",
        };
        for (String s : mustNot) {
            assertFalse(AiService.containsCrisis(s), "不该命中危机词：" + s);
        }
    }

    @Test
    @DisplayName("危机闸门：词表本身不能是空的")
    void wordListIsNotEmpty() {
        assertTrue(AiService.CRISIS_WORDS.length >= 10,
                "危机词表只有 " + AiService.CRISIS_WORDS.length + " 条，可能被误删");
        assertFalse(List.of(AiService.CRISIS_WORDS).contains(""),
                "词表里出现了空串 —— 空串会让任何输入都判成危机");
    }
}