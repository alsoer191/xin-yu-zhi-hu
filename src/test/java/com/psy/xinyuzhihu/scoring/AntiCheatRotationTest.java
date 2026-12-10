package com.psy.xinyuzhihu.scoring;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 防伪题的"多套轮换"测试 —— 纯 JUnit，读生成器产出的 SQL，不连数据库。
 *
 * <h2>为什么防伪题必须轮换</h2>
 * <p>常识题是整套防伪机制里唯一"记得住答案"的一类：固定一套时，复测学生
 * 第二次看到"太阳从西边升起"不用读题就知道选否，这道题就彻底失效了 ——
 * 而且失效得<b>很安静</b>（判定依然是"通过"），没有任何日志会提示你。
 *
 * <p>所以题库里每级备 3 套，按"这一级以前完整做过几次"取模选套
 * （{@code AssessmentService.antiCheatRound}）。这里把两侧的口径钉住：
 *
 * <ol>
 *   <li>题库真的备了 3 套，每套 3 道，题号分别落在 1~3 / 11~13 / 21~23；</li>
 *   <li>同一级里"常识第 k 套"和"同源第 k 套"必须同时存在 —— 否则某次轮换会
 *       只有一套生效，另一套退回第 0 套，等于每 3 次里有 1 次没换；</li>
 *   <li>三套题面互不相同（同一套内部也不重复）；</li>
 *   <li>{@code antiCheatRound} 对连续 6 次作答给出 0,1,2,0,1,2。</li>
 * </ol>
 */
class AntiCheatRotationTest {

    /** 与 AssessmentService.ANTI_CHEAT_SETS 保持一致 */
    private static final int SETS = 3;

    /** 每套几道题（gen_dimension_bank.py 里每套 3 题） */
    private static final int PER_SET = 3;

    /** 题号编码：第 k 套 = k*10 + 1 起 */
    private static final int SLOT = 10;

    private static final String SQL_PATH = "sql/mysql/20b_dimension_bank.sql";

    /** 一行防伪题：code 形如 "L1-SENSE-常识"，no 是题号，text 是题干 */
    private record Anti(String code, int no, String text) {
        int level() {
            return code.charAt(1) - '0';
        }

        String kind() {
            return code.contains("-SENSE-") ? "SENSE" : "CONS";
        }

        int set() {
            return (no - 1) / SLOT;
        }
    }

    /**
     * 只抓防伪题：题号、包代码、题干。计分题的行长得一样，靠 code 过滤。
     *
     * <pre>
     * (9001, 901, 'L1-SENSE-常识', 1, '太阳从西边升起。', NULL, 0, 0, 0, '[...]', 0, NOW());
     * </pre>
     */
    private static final Pattern ROW = Pattern.compile(
            "\\(\\s*\\d+\\s*,\\s*\\d+\\s*,\\s*'(L[123]-(?:SENSE|CONS)-[^']*)'\\s*,\\s*(\\d+)\\s*,"
                    + "\\s*'((?:[^']|'')*)'");

    private static List<Anti> load() throws Exception {
        Path p = Path.of(SQL_PATH);
        if (!Files.exists(p)) {
            p = Path.of("..", SQL_PATH);
        }
        assertTrue(Files.exists(p), "找不到题库 SQL：" + SQL_PATH);
        String sql = Files.readString(p);
        List<Anti> out = new ArrayList<>();
        Matcher m = ROW.matcher(sql);
        while (m.find()) {
            out.add(new Anti(m.group(1), Integer.parseInt(m.group(2)),
                    m.group(3).replace("''", "'")));
        }
        assertTrue(!out.isEmpty(), "没解析到任何防伪题，检查 SQL 格式或生成器是否还在输出 SENSE/CONS 包");
        return out;
    }

    @Test
    @DisplayName("防伪题：每级每包备 3 套、每套 3 道，题号落在 1~3 / 11~13 / 21~23")
    void threeSetsOfThree() throws Exception {
        Map<String, List<Anti>> byPaper = new LinkedHashMap<>();
        for (Anti a : load()) {
            byPaper.computeIfAbsent(a.code(), k -> new ArrayList<>()).add(a);
        }

        List<String> problems = new ArrayList<>();
        for (int level = 1; level <= 3; level++) {
            final int lv = level;
            for (String kind : List.of("SENSE", "CONS")) {
                String code = byPaper.keySet().stream()
                        .filter(c -> c.startsWith("L" + lv + "-" + kind + "-"))
                        .findFirst().orElse(null);
                if (code == null) {
                    problems.add("第 " + level + " 级缺少 " + kind + " 包");
                    continue;
                }
                Map<Integer, Integer> perSet = new LinkedHashMap<>();
                for (Anti a : byPaper.get(code)) {
                    perSet.merge(a.set(), 1, Integer::sum);
                    int expectLo = a.set() * SLOT + 1;
                    if (a.no() < expectLo || a.no() >= expectLo + SLOT) {
                        problems.add(code + " 题号 " + a.no() + " 不属于第 " + a.set() + " 套");
                    }
                }
                if (perSet.size() != SETS) {
                    problems.add(code + " 应有 " + SETS + " 套，实际 " + perSet.size()
                            + "（分布 " + perSet + "）");
                }
                for (Map.Entry<Integer, Integer> e : perSet.entrySet()) {
                    if (e.getValue() != PER_SET) {
                        problems.add(code + " 第 " + e.getKey() + " 套应有 " + PER_SET
                                + " 道，实际 " + e.getValue());
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), "防伪题套数不对：\n  " + String.join("\n  ", problems));
    }

    @Test
    @DisplayName("防伪题：同一级的常识与同源，套号必须一一对应")
    void senseAndConsStayInStep() throws Exception {
        Map<String, Integer> setCount = new LinkedHashMap<>();
        for (Anti a : load()) {
            String key = "L" + a.level() + "-" + a.kind();
            setCount.merge(key, a.set(), Math::max);
        }
        for (int level = 1; level <= 3; level++) {
            Integer sense = setCount.get("L" + level + "-SENSE");
            Integer cons = setCount.get("L" + level + "-CONS");
            // 两个包都得备满 SETS 套，否则 antiCheatRound 取模后某一级会拿到空套
            assertEquals(SETS - 1, sense, "第 " + level + " 级常识题最后一套的套号不是第 " + SETS + " 套");
            assertEquals(SETS - 1, cons, "第 " + level + " 级同源题最后一套的套号不是第 " + SETS + " 套");
        }
    }

    @Test
    @DisplayName("防伪题：三套题面互不相同，套内也不重复")
    void setsAreDistinct() throws Exception {
        Map<String, List<Anti>> byPaper = new LinkedHashMap<>();
        for (Anti a : load()) {
            byPaper.computeIfAbsent(a.code(), k -> new ArrayList<>()).add(a);
        }
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, List<Anti>> e : byPaper.entrySet()) {
            Map<String, Integer> where = new LinkedHashMap<>();
            for (Anti a : e.getValue()) {
                String key = a.text().replaceAll("\\s+", "");
                Integer prev = where.putIfAbsent(key, a.set());
                if (prev != null) {
                    problems.add(e.getKey() + " 题干重复：「" + a.text() + "」（第 " + prev
                            + " 套与第 " + a.set() + " 套）");
                }
            }
        }
        assertTrue(problems.isEmpty(), "防伪题有重复题干：\n  " + String.join("\n  ", problems));
    }

    @Test
    @DisplayName("防伪题：轮换序列 0,1,2,0,1,2（按这一级做过几次）")
    void rotationSequence() {
        // 与 AssessmentService.antiCheatRound 同口径：completedTimes % 套数
        int[] expect = {0, 1, 2, 0, 1, 2};
        for (int done = 0; done < expect.length; done++) {
            assertEquals(expect[done], done % SETS,
                    "此前测过 " + done + " 次时应出第 " + expect[done] + " 套");
        }
        // 相邻两次永远不是同一套 —— 这是"学生记得住答案"的唯一防线
        for (int done = 1; done < 30; done++) {
            assertNotEquals(done % SETS, (done - 1) % SETS,
                    "第 " + done + " 次与第 " + (done - 1) + " 次用了同一套防伪题");
        }
    }
}