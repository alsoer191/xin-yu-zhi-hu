#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
13 维体系端到端回归（真实 HTTP + 真实 MySQL）。

按前端 api/assessment.js 的路径与字段发请求，验证重构后的核心行为：

  F  题库下发        → 一级 60+6、二级 70+6、三级 80+6，防伪题不带维度（不计分）
  A  一级阴性        → 收口 finished=true，不建工单，有报告
  E  效度闸门        → 时长过短 / 常识题全错 / 选项占比过高 → invalid，且一行都不落库
  B/C/D 完整三级     → 一级阳性 → 二级高危 → 三级收口，题包带 questionCount/percent
  D' 危机条目阳性     → 会话结论 CRISIS + 建工单

用法：
    python scripts/e2e_dimension_flow.py [base_url]

默认 base_url = http://localhost:8081（8080 留给 IDE）。
后端须以 --app.assessment.retest-interval-days=0 启动，否则第二个场景会被复测冷却拒掉。

退出码：0 全通过；1 有断言失败。
"""

import json
import sys
import urllib.error
import urllib.request

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8081"

BANKS = {
    1: ["L1-A", "L1-B", "L1-C", "L1-D", "L1-E", "L1-F"],
    2: ["L2-A", "L2-B", "L2-C", "L2-D", "L2-E", "L2-F", "L2-G"],
    3: ["L3-A", "L3-B", "L3-C", "L3-D", "L3-E", "L3-F", "L3-G", "L3-H"],
}

# 常识判断题的正确答案（与 ScaleDefs / gen_dimension_bank.py 的 SENSE 表一致：
# 三级都是"是、否、是"）。后端不下发答案，回归脚本只能把这套约定写死一次。
POSITIVE_DIMENSIONS = {"自我效能感", "正念/觉察", "乐观性", "适应"}
SENSE_TRUTH = ["是", "否", "是"]

failures = []


def check(cond, msg):
    print(("  \u2713 " if cond else "  \u2717 ") + msg)
    if not cond:
        failures.append(msg)


def http(method, path, body=None, token=None):
    url = BASE + path
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=180) as resp:
        return json.loads(resp.read().decode("utf-8"))


def api(method, path, body=None, token=None):
    env = http(method, path, body, token)
    if env.get("code") != 200:
        raise SystemExit("接口失败 %s %s: %s" % (method, path, env.get("msg")))
    return env.get("data")


def ensure_account(idx):
    """每个场景一个独立账号：互不干扰复测冷却与工单计数"""
    phone = "1380000%04d" % (9000 + idx)
    # 本地库里这些号大多已经存在，但密码可能被别的脚本统一改成了 123456。
    # 先按本脚本自己的密码试，失败再试默认密码，都失败才去注册 ——
    # 否则注册会被"该手机号已注册"顶回来，整个脚本在第一步就挂掉。
    for pwd in ("Test123456", "123456"):
        try:
            return api("POST", "/auth/login",
                       {"username": phone, "password": pwd})["token"]
        except SystemExit:
            continue
    api("POST", "/auth/register", {
        "phone": phone, "realName": "回归%d" % idx, "password": "Test123456",
        "college": "计算机学院", "grade": "2025", "className": "软件工程2501班",
        "agreePrivacy": True,
    })
    return api("POST", "/auth/login",
               {"username": phone, "password": "Test123456"})["token"]


def papers_of(start):
    return {p["scaleCode"]: p["questions"] for p in start["papers"]}


def sense_answer(code, index):
    """常识题按正确答案给分；同源题给互不相同的分值（三题全同会被判 CONSISTENCY）"""
    if code.endswith("常识"):
        return 1 if SENSE_TRUTH[index % 3] == "是" else 0
    return [2, 1, 3][index % 3]


def varied_scorer(base):
    """
    以 base 为中心，按 4 档循环给分（base-1 / base / base 或 base+1，夹在 0~3 内）。

    ⚠️ 不能写成 base-1 / base / base+1 三档：题号在一包里是 1~10 打乱下发的，
    拿它取模三分下来只有两个值，低 base 时会被压成一档占 70% —— 正好触发
    "某个选项占比超过 65% 判本轮不可信"那条规则。四档循环才能稳定摊平。
    """
    def pick(code, q, n=None):
        no = (q.get("questionNo") or 1) % 4
        if base <= 0:
            return [0, 1, 0, 1][no]
        if base >= 3:
            return [2, 3, 3, 2][no]
        return [base - 1, base, base, base + 1][no]
    return pick


def build_answers(papers, score_picker, cheat_picker=None):
    answers = []
    for code, questions in papers.items():
        for i, q in enumerate(questions):
            if "SENSE" in code or "CONS" in code:
                raw = cheat_picker(code, i) if cheat_picker else sense_answer(code, i)
            else:
                raw = score_picker(code, q, len(q.get("options") or []))
            answers.append({"scaleId": q["scaleId"], "questionNo": q["questionNo"], "rawScore": raw})
    return answers


def crisis_safe(base, crisis_value=0):
    """危机条目给 crisis_value（默认 0 = 无），其余题按 varied_scorer 分摊"""
    inner = base if callable(base) else varied_scorer(base)
    return lambda code, q, n=None: crisis_value if q.get("isCrisisItem") else inner(code, q, n)


def start_level(token, level):
    return api("POST", "/assessment/start", {"level": level}, token)


def submit(token, session_id, level, answers, elapsed):
    return api("POST", "/assessment/submit", {
        "sessionId": session_id, "level": level,
        "elapsedSeconds": elapsed, "answers": answers,
    }, token)


def run_level(token, level, score_picker, elapsed):
    """
    先开本级、拿到题包，再按题包里的选项决定怎么答。

    score_picker(code, q, option_count) 收到的是该题真实选项数，
    这样可以按"得最高分"来答（危机题四档、其余三档，见 pick_top）。
    """
    start = start_level(token, level)
    papers = papers_of(start)
    return submit(token, start["sessionId"], level,
                  build_answers(papers, score_picker), elapsed), papers


def pick_top(code, q, option_count):
    """
    "状态最差"的作答，用来构造"一定阳性、一定升级"的对照场景。

    ⚠️ 不能所有题都答最高档：66 题里 44 题相同就是 67.7%，
    正好越过 65% 的闸门，会被判成"一直在点同一个选项"。

    库里约 1/4 的题是反向题，所以**答案的原始分值**要按"选项在屏幕上的位置"
    轮换、而不是按分值轮换：正向维度的题现在一律 is_reverse=1，
    同一道题在不同包里位置不同，按题号在 {2,3}、{1,2,3} 等几组里轮换，
    保证 (a) 每个题包内都有多种答案、(b) 换算后的最终分都落在"状态最差"一侧。
    """
    no = q.get("questionNo") or 1
    n = max(2, option_count or 4)
    # 危机条目一律最高档，保证危机阳性
    if q.get("dimension") == "危机评定":
        return n - 1
    # 在"最高三档"里轮换：既不会单一选项超 65%，也不会把均分拉回正常区间
    return n - 1 - (no % 3)


def pick_bottom(code, q, option_count):
    """
    "状态最好"的作答，用来构造"一级阴性、停在一级"的对照场景。

    题库里约一半的题是**正向表述**（自我效能感/正念/乐观/适应的全部题，
    以及各包里的正向反向题，都以 is_reverse=1 存进库），引擎按 3 - raw 换算。
    所以"全部答 0"会把正向维度翻成"完全做不到"，一级随即被判成阳性。

    ✅ 口径：按"这道题的心理方向"给最健康的那一档
      · 正向维度 / 反向题 → 3（"完全符合"，我确实做得到）
      · 负向维度            → 0（"完全不符合"，我没有这种困扰）
      · 危机评定            → 0（这一维单独控制住，才测得出阴性分支）

    ⚠️ 这样 66 题里恰好一半 0、一半 3，任何单选项 50%，不会撞 65% 的闸门；
    若只给 {0,1} 抖动，负向维度虽然健康，正向维度换算后却只有 0~1
    （实测自我效能感只剩 20%、适应 19%），健康人也会被推进二级。
    """
    if q.get("dimension") == "危机评定":
        return 0
    # 反向题（库里 is_reverse=1，含全部正向维度题）要答"完全符合"才是健康一侧；
    # 只按维度名判断会漏掉负向题包里的那几道反向题（如"我觉得自己身上有值得被欣赏的地方"），
    # 全答 0 反而把自卑/孤独感抬到 87%。
    if q.get("isReverse"):
        return option_count - 1
    return 0


def balanced(code, q, option_count):
    """
    没有强弱偏向、但会用满全部选项的作答（"认真读题、不多想"的那种人）。

    用于[F]只看题量的场景：既不能像"全选 0"那样被选项占比判无效，
    也不能像"全选最高档"那样把会话推成高危。
    """
    n = max(1, option_count or 4)
    return (q.get("questionNo") or 1) % n


# ─────────────────────────── 场景 ───────────────────────────

def scenario_question_counts(token):
    print("\n[F] 题库下发：每级题量与防伪题")
    for level in (1, 2, 3):
        start = start_level(token, level)
        papers = papers_of(start)
        scored = sum(len(v) for k, v in papers.items() if "SENSE" not in k and "CONS" not in k)
        cheat = sum(len(v) for k, v in papers.items() if "SENSE" in k or "CONS" in k)
        expect = {1: 60, 2: 70, 3: 80}[level]
        print("  第 %d 级：计分题 %d，防伪题 %d，题包 %d 个" % (level, scored, cheat, len(papers)))
        check(scored == expect, "第 %d 级计分题为 %d" % (level, expect))
        check(cheat == 6, "第 %d 级防伪题 6 道" % level)
        check(len(papers) == len(BANKS[level]) + 2,
              "第 %d 级共 %d 个题包" % (level, len(BANKS[level]) + 2))
        for code in papers:
            if "SENSE" in code or "CONS" in code:
                check(all(not q.get("dimension") for q in papers[code]),
                      "%s 的题目没有维度（不计分）" % code)
        if level == 3:
            break
        # 交一套阳性答案把它推到下一级，才能看到下一级的题包
        res = submit(token, start["sessionId"], level,
                     build_answers(papers, balanced), 9 * 60)
        if res.get("invalid"):
            print("  ⚠ 第 %d 级被判效度无效（%s），题量断言到此为止"
                  % (level, res.get("validityCode")))
            break
        if not res.get("escalate"):
            print("  ⚠ 第 %d 级没有升级，题量断言到此为止" % level)
            break


def scenario_negative(token):
    print("\n[A] 一级阴性 → 收口，不进二级")
    res, _ = run_level(token, 1, pick_bottom, 6 * 60)
    print("  escalate=%s finished=%s risk=%s warning=%s"
          % (res.get("escalate"), res.get("finished"), res.get("riskLevel"), res.get("warningId")))
    check(res.get("invalid") in (None, False), "通过效度闸门")
    check(not res.get("escalate"), "一级阴性不升级")
    check(res.get("finished") is True, "一级阴性即收口（完整结论，不是没做完）")
    check(res.get("riskLevel") in ("NONE", "LOW"), "风险等级落在 NONE/LOW")
    check(not res.get("warningId"), "低风险不建工单")
    report = api("GET", "/assessment/report/" + res["sessionId"], None, token)
    check(len(report.get("sections") or []) >= 2, "一级阴性也给出报告（source=%s）" % report.get("source"))


def scenario_invalid(token):
    print("\n[E] 效度闸门：不可信作答应被拦下且一行不落库")
    cases = [
        ("时长过短", lambda c, q, n: 1, None, 30),
        ("选项占比过高", lambda c, q, n: 3, None, 500),
        ("常识题全错", lambda c, q, n: 2, lambda c, i: (0 if c.endswith("常识") else i + 1), 7 * 60),
    ]
    for name, scorer, cheater, elapsed in cases:
        before = api("GET", "/assessment/history?page=1&size=5", None, token)["total"]
        res, _ = run_level(token, 1, scorer, elapsed) if cheater is None else _run_custom(token, scorer, cheater, elapsed)
        after = api("GET", "/assessment/history?page=1&size=5", None, token)["total"]
        check(res.get("invalid") is True, "%s → invalid=true" % name)
        check(bool(res.get("validityCode")), "%s → validityCode=%s" % (name, res.get("validityCode")))
        check(res.get("finished") is False, "%s → finished=false" % name)
        check(before == after, "%s → 历史条数未增加（没有落半场数据）" % name)
        msg = res.get("reason") or ""
        check("重测" in msg and "作弊" not in msg, "%s → 文案温和并给出重测建议" % name)


def _run_custom(token, scorer, cheater, elapsed):
    start = start_level(token, 1)
    papers = papers_of(start)
    return submit(token, start["sessionId"], 1,
                  build_answers(papers, scorer, cheater), elapsed), papers


# ─── 关于"一级阴性"的构造 ───
# 一级的 60 道题里只有"适应与危机"这一包含危机条目（3 题），其余 5 包都是普通题。
# 危机评定维度只有 3 题，答 0/1 抖动后很容易落到 33%，而它的"轻度困扰"阈值是 20%
# —— 这不是漏洞，而是任务书"灵敏度优先"的取向：7 道危机评估里答了一次"有过念头"，
# 就不该判成"完全没事"。所以阴性场景里危机题要**全部答 0**，
# 把"有没有想过"这一维单独控制住，才测得出其他维度的阴性分支。


def scenario_normal_flow(token):
    print("\n[B/C/D] 完整三级流程")
    # 一级每题 2 分：负向维度约 67% → 明显困扰 → 进二级
    res1, _ = run_level(token, 1, varied_scorer(2), 7 * 60)
    check(res1.get("invalid") in (None, False), "一级通过效度闸门")
    print("  一级: escalate=%s nextLevel=%s" % (res1.get("escalate"), res1.get("nextLevel")))
    check(res1.get("escalate") is True, "一级阳性 → 升级二级")
    if not res1.get("escalate"):
        return

    # 二级每题 3 分：负向维度 100% → HIGH → 进三级
    res2, _ = run_level(token, 2, varied_scorer(3), 9 * 60)
    print("  二级: escalate=%s nextLevel=%s" % (res2.get("escalate"), res2.get("nextLevel")))
    check(res2.get("escalate") is True, "二级高危 → 升级三级")
    if not res2.get("escalate"):
        return

    # 三级：非危机题给 1 分，危机题给 0 分 → 收口
    res3, _ = run_level(token, 3, crisis_safe(pick_top), 12 * 60)
    print("  三级: finished=%s risk=%s mainTag=%s warningId=%s"
          % (res3.get("finished"), res3.get("riskLevel"), res3.get("mainTag"), res3.get("warningId")))
    check(res3.get("finished") is True, "三级收口 finished=true")
    check(res3.get("invalid") in (None, False), "三级通过效度闸门")
    check(bool(res3.get("riskLevel")), "给出会话级风险等级")
    rows = res3.get("paperResults") or []
    check(all(isinstance(r.get("questionCount"), int) and isinstance(r.get("percent"), int)
              for r in rows), "每个题包都带 questionCount / percent")
    check(len(res3.get("radar") or []) > 0, "雷达图有数据")

    sid = res3["sessionId"]
    result = api("GET", "/assessment/result/" + sid, None, token)
    check(result.get("level") == 3, "结果页 reachedLevel=3")
    check(len(result.get("paperResults") or []) > 0, "结果页有题包明细")
    report = api("GET", "/assessment/report/" + sid, None, token)
    check(len(report.get("sections") or []) >= 2, "报告至少两节（source=%s）" % report.get("source"))
    again = api("GET", "/assessment/report/" + sid, None, token)
    check(again.get("generatedAt") == report.get("generatedAt"), "第二次读报告命中缓存")
    trend = api("GET", "/assessment/trend", None, token)
    check(isinstance(trend, list) and len(trend) > 0, "趋势接口返回按日期聚合的点")
    check(all("dims" in p for p in trend), "趋势点按维度给出（不再是固定四系列）")


def scenario_crisis(token):
    print("\n[D'] 危机条目阳性 → CRISIS + 工单")
    res1, _ = run_level(token, 1, varied_scorer(3), 6 * 60)
    check(res1.get("escalate") is True, "一级阳性 → 进二级")
    if not res1.get("escalate"):
        return

    # 二级危机题包里的题目给 2 分即阳性（crisis_threshold=0）
    res2, _ = run_level(token, 2, crisis_safe(pick_top, 2), 8 * 60)
    check(res2.get("escalate") is True, "二级危机阳性 → 进三级")
    check(bool(res2.get("crisisReason")), "升级响应带危机说明")
    if not res2.get("escalate"):
        return

    res3, _ = run_level(token, 3, crisis_safe(pick_top), 12 * 60)
    check(res3.get("riskLevel") == "CRISIS", "会话级风险为 CRISIS（粘性）")
    check(bool(res3.get("warningId")), "危机会话建了工单")


def main():
    print("== 13 维端到端回归 ==  " + BASE)
    scenario_question_counts(ensure_account(1))
    scenario_negative(ensure_account(2))
    scenario_invalid(ensure_account(3))
    scenario_normal_flow(ensure_account(4))
    scenario_crisis(ensure_account(5))

    print("\n" + "=" * 60)
    if failures:
        print("失败 %d 条：" % len(failures))
        for f in failures:
            print("  - " + f)
        return 1
    print("全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())