package com.psy.xinyuzhihu.scoring;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 题库不变量测试 —— 纯 JUnit，读的是生成器产出的 SQL 文件，不连数据库。
 *
 * <h2>为什么要有这个文件</h2>
 * <p>备选题库（{@code bank_round = 1}）是"复测换题"唯一的素材来源，它有三条
 * <b>坏了不会报错、但会让分数悄悄失准</b>的性质：
 *
 * <ol>
 *   <li><b>备用题必须和主卷按维度同比例</b>。{@code dimension_scores} 存的是
 *       "本包内该维度百分比"（分母 = 本包该维度题数 × 3）。主卷 8 题抑郁、
 *       备用卷 6 题抑郁时，同一个人同样的作答水平算出来的百分比会差 1/4，
 *       两次复测的分数就不可比 —— 而 UI 上一切正常，只是趋势图悄悄错了。</li>
 *   <li><b>题干不能重复</b>。复测时把主卷里刚答过的题再出一遍，
 *       学生会觉得"系统坏了"，而且这题他记得答案，测出来的东西没有意义。</li>
 *   <li><b>危机条目必须两轮都有</b>。某个包的备用池里漏掉危机题，
 *       恰好在这一轮被换出，这个学生本轮就没有危机评定分了 —— 这是安全项，
 *       宁可多问一道也不能没有。</li>
 * </ol>
 *
 * <p>这些检查原本靠 {@code scripts/check_dimension_bank.py} 跑，但它只在人记得去跑的时候才跑。
 * 挪一份到 {@code mvnw test} 里，是为了让"改了题库忘了校验"在打包前就暴露。
 *
 * <h2>为什么读 SQL 而不是读 Python 源</h2>
 * <p>Python 源是生成器，SQL 是<b>真正会被导入数据库的东西</b>。两者之间还有
 * {@code emit_question} 的拼装、`bank_round` 列的取舍 —— 曾经就因为 INSERT 少了这一列，
 * 89 道备用题被当成主卷插进去：源文件完全正确，线上全错。
 * 所以这里直接盯产物。
 */
class DimensionBankTest {

    /** 生成器产出的 SQL，相对仓库根目录 */
    private static final String SQL_PATH = "sql/mysql/20b_dimension_bank.sql";

    /** 一行题：解析自 INSERT 的一条元组 */
    private record Q(int id, int scaleId, String code, int no, String dim, String text,
                     boolean reverse, boolean crisis, int round) {
        int level() {
            return code.charAt(1) - '0';
        }
    }

    /**
     * INSERT 的每一行形如：
     * <pre>
     * (1001, 1, 'L1-A 抑郁与情绪', 1, '最近两周，我经常提不起劲…', '抑郁', 0, 0, 0, '[{...}]', 0, NOW());
     * </pre>
     * 选项 JSON 里的方括号/引号都在一层单引号字符串内，用
     * {@code '((?:[^']|'')*)'} 吃掉它，后面的两个数字就稳稳对得上。
     */
    private static final Pattern ROW = Pattern.compile(
            "\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*'((?:[^']|'')*)'\\s*,\\s*(\\d+)\\s*,"
                    + "\\s*'((?:[^']|'')*)'\\s*,\\s*'((?:[^']|'')*)'\\s*,"
                    + "\\s*([01])\\s*,\\s*([01])\\s*,\\s*(\\d+)\\s*,"
                    + "\\s*'(?:[^']|'')*'\\s*,\\s*(\\d+)\\s*,\\s*NOW\\(\\)\\s*\\)");

    private static List<Q> load() throws Exception {
        String sql = readSql();
        List<Q> out = new ArrayList<>();
        Matcher m = ROW.matcher(sql);
        while (m.find()) {
            out.add(new Q(
                    Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)),
                    unquote(m.group(3)),
                    Integer.parseInt(m.group(4)),
                    unquote(m.group(6)),
                    unquote(m.group(5)),
                    "1".equals(m.group(7)),
                    "1".equals(m.group(8)),
                    Integer.parseInt(m.group(10))));
        }
        assertFalse(out.isEmpty(), "没解析到任何题目行，检查 SQL 格式或文件是否存在：" + SQL_PATH);
        return out;
    }

    private static String unquote(String s) {
        return s.replace("''", "'");
    }

    @Test
    @DisplayName("题库：每包主卷 10 题、备用 10 题、同维度比例、无重复题干、危机两条轨都有")
    void bankInvariants() throws Exception {
        List<Q> all = load();
        List<String> problems = new ArrayList<>();

        // package = (scaleId) → round → 题列表
        Map<Integer, Map<Integer, List<Q>>> byPackage = new TreeMap<>();
        for (Q q : all) {
            byPackage.computeIfAbsent(q.scaleId(), k -> new TreeMap<>())
                    .computeIfAbsent(q.round(), k -> new ArrayList<>())
                    .add(q);
        }

        for (Map.Entry<Integer, Map<Integer, List<Q>>> e : byPackage.entrySet()) {
            List<Q> main = e.getValue().getOrDefault(0, List.of());
            List<Q> extra = e.getValue().getOrDefault(1, List.of());
            String name = main.isEmpty()
                    ? (extra.isEmpty() ? ("scaleId=" + e.getKey()) : extra.get(0).code())
                    : main.get(0).code();

            if (main.size() != 10) {
                problems.add(name + " 主卷应有 10 题，实际 " + main.size());
            }
            if (extra.size() != 10) {
                problems.add(name + " 备用池应有 10 题，实际 " + extra.size());
            }
            Map<String, Integer> mainDims = dimCount(main);
            Map<String, Integer> extraDims = dimCount(extra);
            if (!mainDims.equals(extraDims)) {
                problems.add(name + " 维度比例不一致：主卷 " + mainDims + " vs 备用 " + extraDims);
            }
            boolean mainCrisis = main.stream().anyMatch(Q::crisis);
            boolean extraCrisis = extra.stream().anyMatch(Q::crisis);
            if (mainCrisis != extraCrisis) {
                problems.add(name + " 危机条目两条轨不一致：主卷=" + mainCrisis + " 备用=" + extraCrisis);
            }
        }

        // 题干全局唯一：主卷之间、备用池之间、主备之间都不能重复
        Map<String, Q> seen = new LinkedHashMap<>();
        for (Q q : all) {
            String key = q.text().replaceAll("\\s+", "");
            Q prev = seen.putIfAbsent(key, q);
            if (prev != null) {
                problems.add("题干重复：「" + q.text() + "」出现在 " + prev.code()
                        + "(" + prev.scaleId() + ", round=" + prev.round() + ") 与 "
                        + q.code() + "(" + q.scaleId() + ", round=" + q.round() + ")");
            }
        }

        assertTrue(problems.isEmpty(), "题库不变量被破坏：\n  " + String.join("\n  ", problems));
    }

    @Test
    @DisplayName("题库：一级 60、二级 70、三级 80，主卷与备用池分别满足")
    void levelTotals() throws Exception {
        List<Q> all = load();
        Map<Integer, Integer> mainPerLevel = new TreeMap<>();
        Map<Integer, Integer> extraPerLevel = new TreeMap<>();
        for (Q q : all) {
            Map<Integer, Integer> target = q.round() == 0 ? mainPerLevel : extraPerLevel;
            target.merge(q.level(), 1, Integer::sum);
        }
        assertEquals(Map.of(1, 60, 2, 70, 3, 80), mainPerLevel, "主卷题数应为 60/70/80");
        assertEquals(Map.of(1, 60, 2, 70, 3, 80), extraPerLevel, "备用池题数应与主卷相同");
    }

    @Test
    @DisplayName("题库：正向维度题一律 is_reverse=1，危机题一律 is_reverse=0")
    void reverseFlags() throws Exception {
        Set<String> positive = Set.of("自我效能感", "正念/觉察", "乐观性", "适应");
        List<String> bad = new ArrayList<>();
        for (Q q : load()) {
            boolean crisisDim = isCrisis(q.dim());
            if (crisisDim && q.reverse()) {
                bad.add("危机题不该反向：" + q.text());
            } else if (!crisisDim && positive.contains(q.dim()) && !q.reverse()) {
                // 正向维度的题面是"我做得挺好"，分越高越好；题库统一按 is_reverse=1 存，
                // 让引擎 3-raw 后所有维度都变成"分越高越困扰"。漏了这一步的学生会被判成高危。
                bad.add("正向维度题必须 is_reverse=1：" + q.text() + "（维度 " + q.dim() + "）");
            }
        }
        assertTrue(bad.isEmpty(), String.join("\n", bad));
    }

    @Test
    @DisplayName("题库：题干不许带题型标记（反/同/常 等前缀）")
    void noTypeHints() throws Exception {
        // 优化 10 要求反向题/同源题/常识题都不显示提示词，题库里就不能再存标记。
        List<String> bad = new ArrayList<>();
        String[] banned = {"[反]", "（反）", "[同]", "（同）", "[常]", "（常）", "反 ", "反　"};
        for (Q q : load()) {
            for (String b : banned) {
                if (q.text().startsWith(b)) {
                    bad.add("题干带题型标记「" + b + "」：" + q.text());
                }
            }
        }
        assertTrue(bad.isEmpty(), String.join("\n", bad));
    }

    // ─────────────────────── 小工具 ───────────────────────

    private static Map<String, Integer> dimCount(List<Q> list) {
        Map<String, Integer> m = new TreeMap<>();
        for (Q q : list) {
            m.merge(q.dim(), 1, Integer::sum);
        }
        return m;
    }

    private static boolean isCrisis(String dim) {
        return "危机".equals(dim) || "危机评定".equals(dim);
    }

    private static String readSql() throws Exception {
        Path p = Path.of(SQL_PATH);
        if (!Files.exists(p)) {
            p = Path.of("..", SQL_PATH);
        }
        assertTrue(Files.exists(p), "找不到题库 SQL：" + SQL_PATH);
        return Files.readString(p);
    }
}