#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
测评链路端到端回归（真实 HTTP + 真实数据库）。

按前端 api/assessment.js 的路径与字段发请求，覆盖 decideLevel1/2/3 的**每一个分支**：

  A  一级最低分          → **仍然进入二级**（一级只做分流、不下结论）
  B  一级阳性 + 二级全阴  → 二级收口，NONE（验证"一级的 LOW 不会污染会话结论"）
  C  一级阳性 + 二级低危  → 二级收口，LOW（验证"低危不升级"这条下界），6 张量表
  D  一级阳性 + 二级中危  → 升级三级 → C-SSRS 全阴 → MEDIUM 收口，SCORE_THRESHOLD 工单
  E  二级危机条目阳性     → 升级三级 → C-SSRS 全阴 → 仍判 CRISIS，PHQ9_ITEM9 工单
  F  大四学生走一遍 D     → mainTag 应命中"就业"而不是"抑郁"

⚠️ 场景 A 的语义**已经反过来了**（原先是"一级阴性 → 一级收口，NONE，不建工单"）。
一级不再有阴性结论：decideLevel1 的两个分支都是 escalate，
所以升级分支的响应里**没有** paperResults / recordId / warningId —— 去读它们会 KeyError。

为什么用真实 HTTP 而不是 MockMvc：这条链路的正确性有一半在**落库**上
（assessment_answer 的 raw_score/final_score 双写、main_tag 回写、工单的
deadline/disclose_tier），MockMvc 不打数据库就测不到。而且这份脚本本身就是
"前后端契约确实对上了"的证据。

⚠️ 关于升级条件（初版脚本在这里踩过坑）：二级**中危及以上**就升级三级，
不是只有高危才升。所以"二级收口"只可能出现在 NONE/LOW，
所有 MEDIUM/HIGH/CRISIS 的会话都会经过三级。这不只是实现细节 ——
它决定了"什么时候建工单"：既然是三级收口才可能达到中危以上，
工单实际都在三级收口时生成。

A–F 之后是**辅导员端**四组接口（章节标题带"辅导员端"）：注册 / 班级总览 / 学生名单、
预警看板 / 分级披露 / 干预闭环 / 数据大屏。它们与上面的测评链路共用同一套范围规则，
所以断言的重心是"管辖范围只从凭证取、参数只能收窄"，以及分级披露在低层级时
高层字段**整个不存在**（不是置 null）。详见 alert_endpoints 的注释 ——
那里还写着为什么这一节**不推进任何工单状态**。

用法：python scripts/e2e_assessment.py [base_url] [--only-cooldown]

⚠️ 复测冷却与本次回归的关系（两条命令，缺一不可）：

  1) **全量**回归 —— 必须以 interval=0 起后端，否则第一个场景收口后
     第二个场景自己的 start(1) 就会被冷却拒掉：

        ./mvnw.cmd -o spring-boot:run -Dspring-boot.run.arguments="--server.port=8081 --app.assessment.retest-interval-days=0"
        python scripts/e2e_assessment.py http://localhost:8081

     这一轮里冷却场景会**打印一行跳过说明**（intervalDays=0 时它无从断言）。

  2) **冷却本身** —— 用默认间隔（14 天）起后端，只跑冷却场景：

        ./mvnw.cmd -o spring-boot:run -Dspring-boot.run.arguments=--server.port=8081
        python scripts/e2e_assessment.py http://localhost:8081 --only-cooldown

     冷却只有一次机会：一场会话收口后 14 天内都开不了新会话，
     所以它必须用一个**独立账号**，不能和全量回归共用 token（那会把整轮跑废）。
     见 cooldown_scenario 的注释。

⚠️ 端口归属（踩过一次坑）：8080 是**留给 IDE 运行**的（IntelliJ 里直接 Run 用的就是它）。
自动化脚本若要自己起后端来做回归，请另起一个端口，别占 8080 ——
否则再在 IDE 里点 Run 会报 "Port 8080 was already in use"，
而占用者是一个看不见的后台进程，排查起来很费时间。
（本脚本支持 base_url 参数正是为了这个：不必改 application.yml，也不用抢端口。）
"""

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone

BASE = "http://localhost:8080"
ONLY_COOLDOWN = "--only-cooldown" in sys.argv
for _arg in sys.argv[1:]:
    if not _arg.startswith("--"):
        BASE = _arg
        break

# ── 回归专用的写入账号 ──────────────────────────────────────────
#
# 身份模型改造后，**登录标识是手机号**（username 也落手机号），
# 而"注册"要填手机号 + 学院 + 年级 + 班级（班级必须能在学籍库里匹配到）。
# 三个账号的学院/年级/班级与 sys_student_info 逐字一致，否则注册会被拒。
#
# 刻意与演示账号分开，理由见 main()：场景 A–E 对年级无要求；
# 场景 F 必须是 2023 级（大四）才会命中"就业"标签。
E2E_STUDENT = {
    "phone": "13800000016", "studentNo": "20250301001", "realName": "吴俊杰",
    "college": "公共卫生学院", "grade": "2025", "className": "预防医学2501班",
}
E2E_SENIOR = {
    "phone": "13800000013", "studentNo": "20230101002", "realName": "刘子轩",
    "college": "临床医学院", "grade": "2023", "className": "临床医学2301班",
}
# 空状态账号：只读，脚本**绝不**向它写入测评 —— 写入后再断言空状态必然失败
FRESHMAN = {
    "phone": "13800000017", "studentNo": "20250401001", "realName": "郑欣怡",
    "college": "药学院", "grade": "2025", "className": "药学2501班",
}

# ── 辅导员（教师端）────────────────────────────────────────────
#
# 邀请码是**必填的固定口令**，全平台统一一个值（后端
# application.yml 的 app.counselor.register.invite-code；前端注册页也写着它）。
# 它不再是"范围锚"：管辖范围就是提交的学院/年级，只校验其在学籍库里真实存在。
#
# ⚠️ 甲的学院刻意选**公共卫生学院** —— 前面场景里吴俊杰（E2E_STUDENT）就属于这个学院，
#    于是"辅导员看到的学生"能和"学生自己看到的结论"对上账。
#    乙在护理学院，用来验证跨学院一律被拒。
#    手机号若与历史遗留账号重合，会走"已注册 → 登录"，范围就不是脚本写的这个了。
COUNSELOR_INVITE_CODE = "ADMIN"

COUNSELOR_A = {
    "phone": "13900000025", "realName": "回归辅导员甲",
    "college": "公共卫生学院", "grade": "2025",
    "inviteCode": COUNSELOR_INVITE_CODE,
}
COUNSELOR_B = {
    "phone": "13900000022", "realName": "回归辅导员乙",
    "college": "护理学院", "grade": "2025",
    "inviteCode": COUNSELOR_INVITE_CODE,
}
# 学籍库里不存在的学院 —— 用来断言"辅导员不能凭手填造出一个不存在的管辖范围"。
# ⚠️ 必须带上正确的邀请码，否则会被"邀请码错误"先拦下，这条断言就测不到范围校验了
#    （后端里邀请码校验在范围校验之前）。
COUNSELOR_BAD_SCOPE = {
    "phone": "13900000023", "realName": "回归辅导员丙",
    "college": "不存在的学院", "grade": "2025",
    "inviteCode": COUNSELOR_INVITE_CODE,
}
# 邀请码不对 / 干脆不填：两条都是**新增**的负路径
COUNSELOR_BAD_CODE = {
    "phone": "13900000026", "realName": "回归辅导员戊",
    "college": "护理学院", "grade": "2025", "inviteCode": "ADMIN-2026",
}
COUNSELOR_NO_CODE = {
    "phone": "13900000027", "realName": "回归辅导员己",
    "college": "护理学院", "grade": "2025",
}
# 一个不属于任何测试账号范围的"别的学院"，用于验证参数不能放宽范围
FOREIGN_COLLEGE = "药学院"

# 丙：**临床医学院 2023**。前两位辅导员的范围里一张危机单都没有，而分级披露的
# 层级 3（关键条目提示 / 转介建议 / 留痕提示）只有 CRISIS 与 HIGH 才看得到 ——
# 不注册丙的话，披露的"上半段"就完全没被测到。
COUNSELOR_C = {
    "phone": "13900000028", "realName": "回归辅导员丁",
    "college": "临床医学院", "grade": "2023",
    "inviteCode": COUNSELOR_INVITE_CODE,
}

# 冷却场景专用学生：**独立账号**，不参与上面的全量流程。
# 手机号按日期派生（139 + MMDD + 9001），这样每天最多新增一个账号，
# 而且同一天重复跑仍能验证"锁定后"的那一半断言（见 cooldown_scenario）。
# 班级刻意选护理学院 —— 不污染演示重点的临床医学院班级覆盖率。
COOLDOWN_PHONE = "139" + time.strftime("%m%d") + "9001"
COOLDOWN_STUDENT = {
    "phone": COOLDOWN_PHONE, "studentNo": None, "realName": "冷却回归学生",
    "college": "护理学院", "grade": "2023", "className": "护理学2301班",
}

PASSED = []
FAILED = []


# ─────────────────────────── HTTP ───────────────────────────

class BizError(AssertionError):
    """业务失败（信封 code != 200）。"""

    def __init__(self, path, code, msg):
        super().__init__(f"{path} → code={code} msg={msg}")
        self.path = path
        self.code = code
        self.msg = msg


def call(method, path, token=None, body=None):
    """
    发一次请求并拆信封。

    ⚠️ 三条与前端 request.js 完全一致的约定，缺一条结论就不成立：
      1. HTTP 状态必须恒为 200（含业务失败）—— 前端只在 onFulfilled 里处理信封，
         4xx/5xx 会落到"网络异常，请确认后端服务已启动"，真实 msg 永远看不到
      2. code !== 200 时 data 无意义，必须按失败处理
      3. progress 响应必须带 code 键，否则前端按裸响应透传
    """
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    payload = json.dumps(body).encode("utf-8") if body is not None else None

    try:
        with urllib.request.urlopen(req, payload) as resp:
            status, raw = resp.status, resp.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        raise AssertionError(
            f"{method} {path} 返回 HTTP {e.code}，前端会显示「网络异常」。"
            f"响应体：{e.read().decode('utf-8', 'replace')[:400]}") from None

    if status != 200:
        raise AssertionError(f"{method} {path} 返回 HTTP {status}，信封契约要求恒为 200")

    try:
        env = json.loads(raw)
    except json.JSONDecodeError:
        raise AssertionError(f"{method} {path} 响应不是 JSON：{raw[:200]}") from None

    if "code" not in env:
        raise AssertionError(f"{method} {path} 响应缺少 code 键，前端将按裸响应透传")
    if env["code"] != 200:
        raise BizError(path, env["code"], env["msg"])
    return env["data"]


def check(name, cond, detail=""):
    if cond:
        PASSED.append(name)
        print(f"  \033[32mPASS\033[0m  {name}")
    else:
        FAILED.append(f"{name}  {detail}")
        print(f"  \033[31mFAIL\033[0m  {name}  {detail}")


def eq(name, actual, expected):
    check(name, actual == expected, f"（期望 {expected!r}，实际 {actual!r}）")


# ─────────────────────────── 作答构造 ───────────────────────────

def _bounds(question):
    scores = [o["score"] for o in question["options"]]
    return min(scores), max(scores)


def build_answers(paper, raw_total, forced=None):
    """
    构造一份使该量表**粗分**恰好为 raw_total 的作答。

    粗分的定义：逐题经反向换算**之后**的分值之和，不是选项原始值之和。
    所以反向题的选项要反着填 —— 想在这一题拿 4 分，就要选 1 分那个选项。
    这正是 seed 里那批反向题的坑：挑"看起来最高分"的选项反而拿到最低分。

    forced: {题号: 换算后分值}，用于把 PHQ-9 第 9 题顶到危机阈值以上。
    """
    forced = forced or {}
    questions = paper["questions"]

    converted = []
    for q in questions:
        lo, hi = _bounds(q)
        value = forced.get(q["questionNo"], lo)
        if not (lo <= value <= hi):
            raise ValueError(f"{paper['scaleCode']} 第 {q['questionNo']} 题强制值 {value} 越界")
        converted.append(value)

    extra = raw_total - sum(converted)
    if extra < 0:
        raise ValueError(f"{paper['scaleCode']} 粗分目标 {raw_total} 低于强制题目的下界")
    for i, q in enumerate(questions):
        if extra == 0:
            break
        if q["questionNo"] in forced:
            continue
        lo, hi = _bounds(q)
        add = min(hi - converted[i], extra)
        converted[i] += add
        extra -= add
    if extra != 0:
        raise ValueError(f"{paper['scaleCode']} 粗分目标 {raw_total} 超出可构造上界")

    answers = []
    for i, q in enumerate(questions):
        lo, hi = _bounds(q)
        value = converted[i]
        # 反向题：换算后要得到 value，考生实际选的是 (lo + hi - value)
        selected = (lo + hi - value) if q["isReverse"] else value
        if not any(o["score"] == selected for o in q["options"]):
            raise ValueError(f"{paper['scaleCode']} 第 {q['questionNo']} 题无 {selected} 分选项")
        answers.append({"scaleId": paper["id"], "questionNo": q["questionNo"], "rawScore": selected})
    return answers


def compared(paper, raw_total):
    """粗分 → 用于与分界值比较的分：SDS/SAS 取 floor(粗分 × 1.25)，其余等于粗分"""
    if paper["scoringRule"] == "SUM_X125":
        return int(raw_total * 1.25)  # 截断而非四舍五入，与 ScoringEngine 一致
    return raw_total


# ─────────────────────────── 流程 ───────────────────────────

def login(account, password, role="student"):
    """
    登录并返回 token。

    ⚠️ `role` **必须**显式传：后端刻意要求这个字段，缺省时会把调用者当学生处理。
    这也正是学生与辅导员能共用一个 /auth/login 的原因（同一张 sys_user 表）。
    """
    data = call("POST", "/auth/login",
                body={"username": account, "password": password, "role": role})
    check(f"登录 {account}（{role}）", bool(data.get("token")))
    return data["token"]


def register_student(spec, password="123456"):
    """
    按**新契约**注册一名学生：手机号 + 学院 + 年级 + 班级（+ 自由填写的姓名）。

    与旧契约的区别：不再提交学号、不校验姓名，但班级必须在学籍库里存在。
    失败时抛出 BizError（调用方决定这是"已注册"还是真错误）。
    """
    return call("POST", "/auth/register", body={
        "phone": spec["phone"], "realName": spec["realName"], "password": password,
        "college": spec["college"], "grade": spec["grade"], "className": spec["className"],
        "agreePrivacy": True})


def ensure_student(spec, password="123456"):
    """
    取到某个学生的 token：未注册则注册，已注册则**按手机号**登录。

    这样脚本可以反复运行而不必手工准备账号 —— 首次跑会注册，
    之后每次都走"已注册 → 登录"这条路（那条 BizError 是**预期**的，不是失败）。
    """
    try:
        data = register_student(spec, password)
        check(f"首次运行：注册 {spec['realName']}({spec['phone']})", bool(data.get("token")))
    except BizError as e:
        check(f"{spec['realName']}({spec['phone']}) 已注册，改为登录", "已注册" in e.msg, e.msg)
        return login(spec["phone"], password)

    # 注册成功时把"新契约"的几条关键性质一并验掉：username 落手机号、
    # 自助注册没有学号、响应里不出现密码字段。
    user = data["userInfo"]
    eq("username 落手机号", user.get("username"), spec["phone"])
    check("注册响应不带密码字段", "password" not in user and "passwordHash" not in user, user)
    return data["token"]


def start(token, level=None):
    data = call("POST", "/assessment/start", token, {} if level is None else {"level": level})
    expected = level or 1
    eq(f"start(level={expected}) 的 level", data["level"], expected)
    check(f"start(level={expected}) 下发 {len(data['papers'])} 张量表", len(data["papers"]) > 0)
    return data


def by_code(papers):
    return {p["scaleCode"]: p for p in papers}


def submit(token, session_id, level, answers):
    return call("POST", "/assessment/submit", token,
                {"sessionId": session_id, "level": level, "answers": answers})


def open_level1(token, phq2, gad2):
    """发起一级并提交，返回 (sessionId, 一级响应)"""
    run = start(token)
    papers = by_code(run["papers"])
    eq("一级只下发 PHQ2 + GAD2", sorted(papers), ["GAD2", "PHQ2"])
    res = submit(token, run["sessionId"], 1,
                 build_answers(papers["PHQ2"], phq2) + build_answers(papers["GAD2"], gad2))
    return run["sessionId"], res


def escalate_to(token, sid, level, scores):
    """续接会话，提交指定级别，返回 (响应, 该级各量表字典)"""
    run = start(token, level)
    eq(f"升级到 {level} 级后仍是同一会话", run["sessionId"], sid)
    papers = by_code(run["papers"])
    answers = []
    for code, total in scores.items():
        answers += build_answers(papers[code], total)
    return submit(token, sid, level, answers), papers


# ─────────────────────────── 场景 ───────────────────────────

def scenario_a(token):
    """
    一级只做分流、不下结论：**最健康的一份一级作答也要继续做二级**。

    ⚠️ 这条场景的语义整体反转过（原先是"一级阴性 → 一级收口，NONE，不建工单"）。
    反转的代价必须写在这里，否则下次改这段的人会以为是脚本写错了：
    一级不再有"阴性"这个结论，所以升级分支的响应里**没有**结论字段
    （paperResults / recordId / warningId），旧断言读它们会直接 KeyError。
    """
    print("\n── A：一级最低分 → 仍然进入二级（一级不下结论）──")
    sid, res = open_level1(token, phq2=0, gad2=0)

    eq("finished（一级还没结束）", res["finished"], False)
    eq("escalate", res["escalate"], True)
    eq("nextLevel", res["nextLevel"], 2)
    eq("一级不给结论（riskLevel 为 null）", res.get("riskLevel"), None)
    check("升级分支不带结论字段",
          "paperResults" not in res and "recordId" not in res and "warningId" not in res,
          sorted(res))
    # matchRule 是"初筛阳性"与"初筛没信号但按流程继续"的唯一区分点。
    # 前端、结果页、答辩口径都靠它 —— 两者混成一个名字就再也分不出来了。
    eq("一级最低分命中的是 LEVEL1_CONTINUE（不是 PHQ2_GAD2_POSITIVE）",
       res["matchRule"], "LEVEL1_CONTINUE")
    check("提示语说的是继续而不是阳性", "继续" in res["reason"], res.get("reason"))
    # 升级分支直接下发下一级的题目，前端因此不必再发一次 /start
    eq("nextPapers 是二级那 4 张", sorted(by_code(res["nextPapers"])), ["GAD7", "PHQ9", "SAS", "SDS"])
    eq("interimScores 带出一级粗分（0 分也要给）", res["interimScores"].get("PHQ2"), 0)

    detail = call("GET", f"/assessment/result/{sid}", token)
    eq("回查 level", detail["level"], 1)
    eq("回查量表数（只提交过 2 张）", len(detail["paperResults"]), 2)


def scenario_b(token):
    """一级的 PHQ-2 那一行按阈值是 LOW，但会话结论必须是 NONE。"""
    print("\n── B：一级阳性 + 二级全阴 → NONE（一级的 LOW 不得污染会话结论）──")
    sid, res1 = open_level1(token, phq2=6, gad2=6)
    eq("一级阳性 escalate", res1["escalate"], True)
    eq("target level", res1["nextLevel"], 2)
    eq("一级不下发 riskLevel（还定不了级）", res1.get("riskLevel"), None)
    check("一级返回 matchRule", bool(res1.get("matchRule")), res1.get("matchRule"))
    eq("interimScores 含 PHQ2", res1["interimScores"].get("PHQ2"), 6)

    res, papers = escalate_to(token, sid, 2, {"PHQ9": 2, "GAD7": 2, "SDS": 25, "SAS": 25})
    eq("二级全阴 → 二级收口（不升级）", res["escalate"], False)
    eq("finished", res["finished"], True)
    eq("会话风险 NONE", res["riskLevel"], "NONE")

    rows = by_code(res["paperResults"])
    eq("一级的 PHQ2 行也在结果里", rows["PHQ2"]["rawScore"], 6)
    eq("PHQ2 那一行自己的等级是 LOW（行级 ≠ 会话级）", rows["PHQ2"]["level"], "LOW")
    eq("结果集含 6 张量表", len(res["paperResults"]), 6)

    detail = call("GET", f"/assessment/result/{sid}", token)
    eq("回查会话风险仍是 NONE（这正是 level≥2 过滤的意义）",
       detail["riskLevel"], "NONE")
    eq("回查仍能看到 PHQ2 行的 LOW", by_code(detail["paperResults"])["PHQ2"]["level"], "LOW")


def scenario_c(token):
    """LOW 是"二级收口"的上界：再多一分就该升级了。"""
    print("\n── C：一级阳性 + 二级低危 → LOW 收口（低危不升级的下界）──")
    sid, _ = open_level1(token, phq2=4, gad2=3)
    res, papers = escalate_to(token, sid, 2, {"PHQ9": 6, "GAD7": 6, "SDS": 40, "SAS": 38})

    eq("二级低危不升级", res["escalate"], False)
    eq("finished", res["finished"], True)
    eq("会话风险 LOW", res["riskLevel"], "LOW")
    eq("低危不建工单", res.get("warningId"), None)

    rows = by_code(res["paperResults"])
    eq("SDS 标准分 = floor(40 × 1.25)", rows["SDS"]["standardScore"], 50)
    eq("SDS 50 分 < 53 → NONE", rows["SDS"]["level"], "NONE")
    eq("GAD7 6 分 → LOW", rows["GAD7"]["level"], "LOW")
    eq("雷达轴数（4：未做的 C-SSRS 不出现在图上）", len(res["radar"]), 4)


def scenario_d(token):
    """二级中危即升级三级；C-SSRS 全阴时回落到二级结论。"""
    print("\n── D：二级中危 → 升级三级 → C-SSRS 全阴 → MEDIUM 收口 ──")
    sid, _ = open_level1(token, phq2=5, gad2=4)
    res2, papers = escalate_to(token, sid, 2, {"PHQ9": 12, "GAD7": 12, "SDS": 50, "SAS": 50})

    eq("二级中危 → 升级三级", res2["escalate"], True)
    eq("target level = 3", res2["nextLevel"], 3)
    eq("非危机（按分数升级）", res2["crisis"], False)

    res3, papers3 = escalate_to(token, sid, 3, {"CSSRS": 0})
    eq("下发 C-SSRS", sorted(papers3), ["CSSRS"])
    eq("C-SSRS 全阴 → 不判危机", res3["crisis"], False)
    eq("finished", res3["finished"], True)
    eq("回落到二级结论 MEDIUM", res3["riskLevel"], "MEDIUM")
    eq("结果集含全部 7 张量表", len(res3["paperResults"]), 7)
    check("中危建工单", res3.get("warningId") is not None, res3.get("warningId"))
    eq("雷达轴数", len(res3["radar"]), 5)

    rows = by_code(res3["paperResults"])
    eq("SDS 标准分 62", rows["SDS"]["standardScore"], 62)
    eq("SDS 62 ≤ 62 → LOW（不是 MEDIUM，分界归属无歧义）", rows["SDS"]["level"], "LOW")
    eq("SAS 标准分 62 → MEDIUM", rows["SAS"]["level"], "MEDIUM")
    eq("SDS 反向计分题数", rows["SDS"]["reverseCount"], 10)
    eq("SAS 反向计分题数", rows["SAS"]["reverseCount"], 5)
    eq("PHQ-9 无反向题", rows["PHQ9"]["reverseCount"], 0)
    eq("PHQ-9 用于比较的分等于粗分", rows["PHQ9"]["score"], 12)

    detail = call("GET", f"/assessment/result/{sid}", token)
    eq("回查 level", detail["level"], 3)
    eq("回查 riskLevel", detail["riskLevel"], "MEDIUM")
    eq("回查 crisis", detail["crisis"], False)
    eq("回查量表数", len(detail["paperResults"]), 7)
    eq("回查 mainTag 与提交一致", detail["mainTag"], res3["mainTag"])
    check("结果页带推荐方案（≤3 条）", 0 < len(detail["plans"]) <= 3, len(detail["plans"]))
    return sid


def scenario_e(token):
    """第 9 题阳性：分数不高但必须按危机处理。"""
    print("\n── E：二级危机条目阳性 → 三级 → C-SSRS 全阴仍判 CRISIS ──")
    sid, _ = open_level1(token, phq2=6, gad2=6)
    run = start(token, 2)
    papers = by_code(run["papers"])
    answers = (build_answers(papers["PHQ9"], 12, forced={9: 3})
               + build_answers(papers["GAD7"], 6)
               + build_answers(papers["SDS"], 44) + build_answers(papers["SAS"], 44))
    res2 = submit(token, sid, 2, answers)

    eq("危机条目阳性 → 升级", res2["escalate"], True)
    eq("target level = 3", res2["nextLevel"], 3)
    eq("crisis 标记", res2["crisis"], True)
    check("crisisReason 非空", bool(res2.get("crisisReason")), res2.get("crisisReason"))

    # C-SSRS 每题只有 {0,1} 两个选项，而 scale_paper 上声明的是 0~3。
    # 3 分必须被拒 —— 否则"是/否"题会被算成 3 分，结果页显示一个考生点不到的答案。
    # 被拒的提交不落库、不消耗会话，所以紧接着还能正常提交。
    run3 = start(token, 3)
    cssrs = by_code(run3["papers"])["CSSRS"]
    over = build_answers(cssrs, 0)
    over[0]["rawScore"] = 3
    expect_rejected("C-SSRS 分值 3 不在可选项内（声明区间是 0~3，选项只有 0/1）",
                    lambda: submit(token, sid, 3, over))

    res3 = submit(token, sid, 3, build_answers(cssrs, 0))
    eq("finished", res3["finished"], True)
    # crisis 是会话级粘性：二级报告过自伤意念，三级 C-SSRS 全阴**不抹掉**这个事实
    eq("crisis 粘性为真（危机不因三级阴性而消失）", res3["crisis"], True)
    check("crisisReason 指向最初触发的那一条",
          "PHQ-9" in (res3.get("crisisReason") or ""), res3.get("crisisReason"))
    # riskLevel 是另一回事：结构化风险评估排除了急性风险，结论回落到二级的分数档
    eq("风险等级回落到二级的 MEDIUM（不是 CRISIS）", res3["riskLevel"], "MEDIUM")
    eq("mainTag 仍是危机（标签看的是条目，不是分数档）", res3["mainTag"], "危机")
    eq("结果集含全部 7 张量表", len(res3["paperResults"]), 7)
    check("危机建工单", res3.get("warningId") is not None, res3.get("warningId"))

    # ⚠️ 这两个断言是**刻意的**：提交响应与回查必须一致。
    #    mock 在这里自相矛盾（见 AssessmentService 收口段的注释），后端不照抄那个矛盾。
    detail = call("GET", f"/assessment/result/{sid}", token)
    eq("回查 crisis 与提交响应一致", detail["crisis"], res3["crisis"])
    eq("回查 riskLevel 与提交响应一致", detail["riskLevel"], res3["riskLevel"])
    eq("回查 mainTag", detail["mainTag"], "危机")
    return sid


def scenario_f(token_senior):
    """大四（2023 级）抑郁倾向应推"就业"而非"抑郁"。"""
    print("\n── F：大四学生 → mainTag 命中「就业」──")
    sid, _ = open_level1(token_senior, phq2=6, gad2=2)
    res, papers = escalate_to(token_senior, sid, 2,
                              {"PHQ9": 16, "GAD7": 6, "SDS": 60, "SAS": 40})
    eq("二级高危 → 升级三级", res["escalate"], True)

    res3, _ = escalate_to(token_senior, sid, 3, {"CSSRS": 0})
    eq("finished", res3["finished"], True)
    eq("会话风险 HIGH（PHQ-9 16 ≥ 15）", res3["riskLevel"], "HIGH")
    eq("大四的抑郁倾向 → 就业标签", res3["mainTag"], "就业")

    detail = call("GET", f"/assessment/result/{sid}", token_senior)
    eq("回查 mainTag", detail["mainTag"], "就业")
    return sid


def expect_code(name, code, fn):
    """断言被拒，且信封里的 code 就是指定的那一个（用于"404 而不是 403"这类区分）。"""
    try:
        fn()
    except BizError as e:
        check(name, e.code == code, f"（期望 code={code}，实际 {e.code}：{e.msg}）")
    except AssertionError as e:
        check(name, False, str(e)[:200])
    else:
        check(name, False, "应当被拒绝，但成功了")


def expect_rejected(name, fn, msg_contains=None):
    """断言这次调用被业务拒绝，且拒绝方式是 code 400/403/404（不是 500「系统繁忙」）。

    传了 msg_contains 就顺带校验文案 —— 文案是直接给用户看的，
    "被拒了但说的话不对"和"没被拒"一样是缺陷（例如把"邀请码错误"写成"系统繁忙"）。
    """
    try:
        fn()
    except BizError as e:
        ok = e.code in (400, 403, 404) and (msg_contains is None or msg_contains in e.msg)
        check(name, ok, f"code={e.code} msg={e.msg}")
    except AssertionError as e:
        check(name, False, str(e)[:200])
    else:
        check(name, False, "应当被拒绝，但成功了")


def read_endpoints(token, senior_token):
    print("\n── 读接口：趋势 / 雷达 / 历史 ──")

    trend = call("GET", "/assessment/trend", token)
    check("趋势是非空数组", isinstance(trend, list) and len(trend) > 0, len(trend) if trend else trend)
    if trend:
        keys = set(trend[0])
        # ⚠️ 键名大小写是这组接口最容易静默错的地方：前端按下标取值 row['PHQ9']，
        #    键名若被序列化成 phq9，折线图会渲染成空线且不报任何错
        eq("点的键名是大写量表编码", keys, {"date", "PHQ9", "GAD7", "SDS", "SAS"})
        dates = [p["date"] for p in trend]
        eq("日期升序", dates, sorted(dates))
        check("日期格式 yyyy-MM-dd", all(len(d) == 10 and d[4] == "-" for d in dates), dates[:3])
        filled = [p for p in trend if any(p[k] is not None for k in ("PHQ9", "GAD7", "SDS", "SAS"))]
        check("至少有一个点带分值", len(filled) > 0, len(filled))
        # SDS/SAS 走标准分。历史上做过 SDS 的话，标准分应能被 1.25 整除或落在 25~100
        sds = [p["SDS"] for p in trend if p["SDS"] is not None]
        check("SDS 系列取的是标准分（≥25 且 ≤100）",
              all(25 <= v <= 100 for v in sds), sds[:5])

    radar = call("GET", "/assessment/radar", token)
    check("雷达图非空", isinstance(radar, list) and len(radar) > 0, len(radar) if radar else radar)
    if radar:
        # 字段名 dimension/raw/score/fullMark 是前端 RadarChart.vue 直接读的
        # （indicator 取 d.dimension + d.fullMark），改一个字母雷达图就空掉
        eq("雷达轴的字段名与 RadarChart.vue 一致",
           sorted(radar[0]), ["dimension", "fullMark", "raw", "score"])
        eq("轴顺序固定：PHQ-9 在第一位（未做的量表不出现）",
           radar[0]["dimension"], "抑郁(PHQ-9)")
        check("归一化分值不越界且满分为 100",
              all(0 <= a["score"] <= 100 and a["fullMark"] == 100 for a in radar), radar)

    page1 = call("GET", "/assessment/history?page=1&size=2", token)
    eq("分页字段齐备", sorted(page1), ["page", "records", "size", "total"])
    eq("回显请求的 page/size", (page1["page"], page1["size"]), (1, 2))
    check("total 等于该生的会话数（≥ 页内条数）",
          page1["total"] >= len(page1["records"]) > 0, page1["total"])
    check("单页不超过 size 条", len(page1["records"]) <= 2, len(page1["records"]))

    first = page1["records"][0]
    eq("历史条目的字段", sorted(first), ["createTime", "riskLevel", "scales", "sessionId"])
    check("scales 非空且无重复",
          len(first["scales"]) > 0 and len(set(first["scales"])) == len(first["scales"]),
          first["scales"])
    check("riskLevel 是已知等级",
          first["riskLevel"] in ("NONE", "LOW", "MEDIUM", "HIGH", "CRISIS"), first["riskLevel"])
    check("sessionId 以 XZ 开头（会话号而非自增 id）",
          str(first["sessionId"]).startswith("XZ"), first["sessionId"])

    # 第 1 页的条目必须能在结果页回查到 —— 列表点进去不能是空的
    detail = call("GET", f"/assessment/result/{first['sessionId']}", token)
    eq("列表里的会话能回查", detail["sessionId"], first["sessionId"])
    eq("回查的等级与列表一致（同一口径，不能列表说低危、详情说正常）",
       detail["riskLevel"], first["riskLevel"])
    eq("回查的量表集合与列表一致",
       sorted(p["scaleCode"] for p in detail["paperResults"]), sorted(first["scales"]))

    if page1["total"] > 2:
        page2 = call("GET", "/assessment/history?page=2&size=2", token)
        check("翻页不重复（第 2 页首条 ≠ 第 1 页首条）",
              page2["records"][0]["sessionId"] != first["sessionId"],
              page2["records"][0]["sessionId"])
        eq("第 2 页回显 page", page2["page"], 2)

    # 越界页返回空列表而不是报错：前端 el-pagination 在删除数据后会短暂请求到越界页
    over = call("GET", "/assessment/history?page=9999&size=10", token)
    eq("越界页返回空 records 而不是报错", over["records"], [])
    check("越界页仍回真实的 total", over["total"] == page1["total"], over["total"])

    # 另一个学生（大四）的趋势必须是**他自己**的，不能串到别人。
    # 只比日期是比不出来的 —— 两个学生都在今天做了测评，日期集合天然相同。
    # 要比分值：场景 F 给大四学生写的是 PHQ9=16 / GAD7=6 / SDS 60→75 / SAS 40→50，
    # 而大一学生的几次会话写的是完全不同的值。
    senior_trend = call("GET", "/assessment/trend", senior_token)
    senior_today = senior_trend[-1] if senior_trend else {}
    eq("大四学生今天的分值就是他自己的（PHQ9）", senior_today.get("PHQ9"), 16)
    eq("大四学生今天的分值就是他自己的（SDS 标准分 60 → 75）", senior_today.get("SDS"), 75)
    eq("大四学生今天的分值就是他自己的（GAD7）", senior_today.get("GAD7"), 6)

    mine_today = trend[-1]
    check("两个学生的同一日期分值不同（没有串号）",
          mine_today.get("PHQ9") != senior_today.get("PHQ9"),
          f"{mine_today.get('PHQ9')} vs {senior_today.get('PHQ9')}")

    senior_history = call("GET", "/assessment/history?page=1&size=10", senior_token)
    check("大四学生的历史同样可读", senior_history["total"] >= 1, senior_history["total"])
    check("两名学生的历史条数互不影响（各自的 total）",
          senior_history["total"] != page1["total"]
          or senior_history["records"][0]["sessionId"] != first["sessionId"],
          f"{senior_history['total']} vs {page1['total']}")


def student_endpoints(token):
    print("\n── 学生端聚合 /student/* ──")

    # 首页是"一次请求渲染整页"，所以它给出的每个数字都必须与 /assessment/* 系列
    # **逐字段一致**。两组接口一旦各算各的，症状是"首页折线"和"趋势页折线"
    # 在同一天显示不同分数 —— 这种不一致在演示时几乎必然被问到。
    dash = call("GET", "/student/dashboard", token)
    eq("dashboard 的字段", sorted(dash),
       ["hasAssessment", "latest", "plans", "radar", "trend", "userInfo"])
    eq("做过测评 → hasAssessment 为真", dash["hasAssessment"], True)

    eq("首页 trend 与 /assessment/trend 逐字段一致",
       dash["trend"], call("GET", "/assessment/trend", token))
    eq("首页 radar 与 /assessment/radar 逐字段一致",
       dash["radar"], call("GET", "/assessment/radar", token))

    latest = dash["latest"]
    eq("latest 的字段", sorted(latest),
       ["createTime", "crisis", "mainTag", "riskLevel", "sessionId"])

    hist = call("GET", "/assessment/history?page=1&size=1", token)
    first = hist["records"][0]
    eq("首页 latest 指向历史列表的第一条（都表示最近一次测评）",
       latest["sessionId"], first["sessionId"])
    eq("首页 latest 的等级与历史列表一致", latest["riskLevel"], first["riskLevel"])

    detail = call("GET", f"/assessment/result/{latest['sessionId']}", token)
    # 同一场测评在三个页面上必须是同一个结论，否则会出现
    # "首页写着高危、点进去说未见异常"这种前后矛盾的展示
    eq("首页 latest 的等级与结果页一致", latest["riskLevel"], detail["riskLevel"])
    eq("首页 latest 的问题标签与结果页一致", latest["mainTag"], detail["mainTag"])
    eq("首页 latest 的危机标志与结果页一致", latest["crisis"], detail["crisis"])
    eq("首页 latest 的时间与结果页一致", latest["createTime"], detail["createTime"])

    prof = call("GET", "/student/profile", token)
    eq("profile 的字段", sorted(prof),
       ["assessmentCount", "lastAssessmentTime", "userInfo"])
    # 一次二级筛查落 6 行，按行数返回会告诉学生"已测评 6 次"而他只做过一次
    eq("测评次数按会话去重（= 历史 total），不是 record 行数",
       prof["assessmentCount"], hist["total"])
    eq("profile.userInfo 的角色", prof["userInfo"]["role"], "student")
    check("profile 带出学院与年级（数据权限要靠它）",
          prof["userInfo"]["college"] and prof["userInfo"]["grade"], prof["userInfo"])

    # 首页方案的文案必须能按 planCode 回查到 —— 前端点"查看详情"不能是空页
    check("首页带出推荐方案", len(dash["plans"]) > 0, len(dash["plans"]))
    for plan in dash["plans"]:
        eq(f"方案 {plan['planCode']} 的字段", sorted(plan),
           ["content", "coverGradient", "coverImage", "planCode", "priority",
            "readMinutes", "summary", "targetCollege", "targetGrade",
            "targetProblem", "targetRisk", "title"])
        got = call("GET", f"/student/plans/{plan['planCode']}", token)
        eq(f"方案 {plan['planCode']} 可按 code 回查", got["title"], plan["title"])

    # 首页方案的标签必须与 latest.mainTag 自洽 —— 否则会出现"标签写着焦虑、
    # 推的全是就业方案"这种一眼可见的错位。
    # ⚠️ 反过来不能断言"首页方案 = 通用推荐的前 3 条"：match() 按 priority+学院年级
    #    加权排序，recommend() 按 id 排序，两者顺序本来就不同（是两件事，不是 bug）。
    if latest["mainTag"]:
        eq(f"首页方案全部属于 latest.mainTag（{latest['mainTag']}）",
           sorted({p["targetProblem"] for p in dash["plans"]}), [latest["mainTag"]])
    else:
        eq("无问题标签时不推方案", dash["plans"], [])

    # 不带 tag 的通用推荐（首页"换一批"走的路径）
    generic = call("GET", "/student/plans/recommend", token)
    check("通用推荐返回若干条", len(generic) > 0, len(generic))
    check("通用推荐的方案字段齐备", all(p.get("planCode") and p.get("title") for p in generic))

    tagged = call("GET", "/student/plans/recommend?tag=" + urllib.parse.quote("就业"), token)
    check("按标签推荐只返回该标签的方案",
          len(tagged) > 0 and all(p["targetProblem"] == "就业" for p in tagged),
          [(p["planCode"], p["targetProblem"]) for p in tagged])
    # 没有匹配方案的标签必须返回空，**不能**退化成"那就把全部方案都推给他" ——
    # 那种兜底会让一个标签错配的学生收到完全无关的内容，且前后端都看不出异常
    eq("无匹配方案的标签返回空表（不兜底成全量）",
       call("GET", "/student/plans/recommend?tag=" + urllib.parse.quote("不存在的标签"), token), [])

    # 不存在的方案必须走业务失败（信封 code=404）而**不是** HTTP 404 ——
    # 后者会被前端 axios 落到 onRejected，弹"网络异常"，用户看不到"方案不存在"
    expect_rejected("不存在的方案 code 是 404（不是 HTTP 404）",
                    lambda: call("GET", "/student/plans/PLAN_NOT_EXIST", token))


def freshman_endpoints():
    """
    未测评学生的空状态 —— 大一新生第一次登录走的就是这条分支。

    ⚠️ 本函数**只读**：FRESHMAN 这个账号如果有过任何一次测评，下面的断言必然失败。
    这是刻意的 —— 空状态一旦被写脏，这条回归用例会立刻红，而不是静默失去覆盖。
    """
    print("\n── 空状态：未测评学生首次登录 ──")

    token = ensure_student(FRESHMAN)

    dash = call("GET", "/student/dashboard", token)
    eq("空状态 hasAssessment 为假", dash["hasAssessment"], False)
    eq("空状态 latest 为 null", dash["latest"], None)
    # 空数组而不是报错：前端 v-else-if="!hasAssessment" 直接走 el-empty，
    # 这里若抛错，新生第一次登录看到的是一个红字报错页
    eq("空状态 trend 为空数组", dash["trend"], [])
    eq("空状态 radar 为空数组", dash["radar"], [])
    eq("空状态 plans 为空数组", dash["plans"], [])

    prof = call("GET", "/student/profile", token)
    eq("空状态测评次数为 0", prof["assessmentCount"], 0)
    eq("空状态最近测评时间为 null", prof["lastAssessmentTime"], None)
    eq("学籍信息取自名单（学院/班级不由前端传入）",
       (prof["userInfo"]["college"], prof["userInfo"]["className"]),
       ("药学院", "药学2501班"))

    eq("空状态历史 total 为 0",
       call("GET", "/assessment/history", token)["total"], 0)


def negative_paths(token):
    print("\n── 反向路径：非法请求必须被拒（且仍是 HTTP 200）──")

    run = start(token)
    sid = run["sessionId"]
    papers = by_code(run["papers"])

    expect_rejected("漏答应被拒（提示原文与 mock 一致：尚有题目未作答）",
                    lambda: submit(token, sid, 1, build_answers(papers["PHQ2"], 3)[:1]))

    bad = build_answers(papers["PHQ2"], 3)
    bad[0]["rawScore"] = 9
    expect_rejected("越界分值应被拒", lambda: submit(token, sid, 1, bad))

    dup = build_answers(papers["PHQ2"], 3)
    dup.append(dict(dup[0]))
    expect_rejected("重复题号应被拒", lambda: submit(token, sid, 1, dup))

    expect_rejected("跳级进二级应被拒（一级尚未提交）", lambda: start(token, 2))
    expect_rejected("不存在的会话应被拒",
                    lambda: call("GET", "/assessment/result/XZ-NOTEXIST", token))
    expect_rejected("非法级别 start(9) 应被拒（不能是 500）", lambda: start(token, 9))

    submit(token, sid, 1, build_answers(papers["PHQ2"], 0) + build_answers(papers["GAD2"], 0))
    expect_rejected("同一会话重复提交应被拒",
                    lambda: submit(token, sid, 1, build_answers(papers["PHQ2"], 0)))

    # ⚠️ 这一条原先断言的是"已收口的一级会话不得直接升二级"。
    #    一级改为**一律升级**之后，"一级刚提交完就能进二级"正是设计意图 ——
    #    也就是说这条旧断言现在断言的是一个 bug。改成正向断言。
    run2 = start(token, 2)
    eq("一级提交后可以直接续接二级（新规则下这是正常路径）", run2["sessionId"], sid)
    eq("续接到的还是同一场会话", run2["level"], 2)

    # ── 以下两条对应的都是回归脚本自己发现的问题：只校验"最高级别 == level-1"
    #    是不够的，一个**已收口**的会话同样满足它 ──
    sid_low, _ = open_level1(token, phq2=5, gad2=3)
    escalate_to(token, sid_low, 2, {"PHQ9": 6, "GAD7": 6, "SDS": 40, "SAS": 38})
    expect_rejected("二级低危收口后不得进三级", lambda: start(token, 3))

    # 绕开 /start，直接 POST /submit 三级 —— 另一个入口，必须同样被拒。
    # 题目从 /scale/paper/CSSRS/questions 取（该接口学生可访问，不消耗会话）
    cssrs = call("GET", "/scale/paper/CSSRS/questions", token)["questions"]
    payload = [{"scaleId": q["scaleId"], "questionNo": q["questionNo"], "rawScore": 0}
               for q in cssrs]
    expect_rejected("二级低危收口后直接提交三级应被拒",
                    lambda: submit(token, sid_low, 3, payload))


# ─────────────────────── 教师端：班级 / 学生 ───────────────────────

def register_counselor(spec, password="123456"):
    """
    注册辅导员（教师端）。

    契约是 `{phone, realName, password, college, grade, inviteCode}` ——
    邀请码**必填**，与后端配置里的固定口令比对，不符即被拒（文案只有"邀请码错误"四个字）。
    """
    body = {"phone": spec["phone"], "realName": spec["realName"], "password": password,
            "college": spec["college"], "grade": spec["grade"]}
    # 显式区分"没这个键"与"值是空串"：两者都该被拒，但只有前者能验证 @NotBlank 那一条
    if "inviteCode" in spec:
        body["inviteCode"] = spec["inviteCode"]
    return call("POST", "/auth/counselor/register", body=body)


def ensure_counselor(spec, password="123456"):
    """取到辅导员的 token：未注册则注册，已注册则登录（与 ensure_student 同构）。"""
    try:
        data = register_counselor(spec, password)
        check(f"注册辅导员 {spec['realName']}（{spec['college']} {spec['grade']}）",
              bool(data.get("token")))
        eq("角色是 counselor", data["userInfo"]["role"], "counselor")
        eq("username 落手机号", data["userInfo"]["username"], spec["phone"])
        return data["token"]
    except BizError as e:
        check(f"辅导员 {spec['phone']} 已注册，改为登录", "已注册" in e.msg, e.msg)
        return login(spec["phone"], password, role="counselor")


def counselor_endpoints(student_token):
    """
    教师端：注册 → 班级总览 → 学生名单 → 学生档案。

    这一节覆盖的能力**原需求文档里没有**（原文写的是"辅导员不开放公开注册"），
    所以断言要盯住开放注册之后最容易被 F12 绕开的东西：
    **管辖范围只从登录凭证取，请求参数只能收窄、永远不能放宽**。
    """
    print("\n── 教师端：注册 / 班级总览 / 学生名单 ──")

    # 邀请码必填，且值必须与配置里的固定口令一致
    expect_rejected("不填邀请码不能注册辅导员",
                    lambda: register_counselor(COUNSELOR_NO_CODE),
                    msg_contains="邀请码")
    expect_rejected("邀请码不对不能注册辅导员",
                    lambda: register_counselor(COUNSELOR_BAD_CODE),
                    msg_contains="邀请码错误")
    # 学院/年级必须真实存在于学籍库：否则会造出"不存在的学院"这种脏范围，
    # 后果是这个人登录后一个班都看不到，却不知道自己错在哪
    expect_rejected("填不存在的学院不能注册辅导员",
                    lambda: register_counselor(COUNSELOR_BAD_SCOPE),
                    msg_contains="学籍库")

    token_a = ensure_counselor(COUNSELOR_A)
    token_b = ensure_counselor(COUNSELOR_B)
    expect_rejected("同一手机号重复注册辅导员被拒",
                    lambda: register_counselor(COUNSELOR_A))

    # ── 班级总览 ──
    classes = call("GET", "/counselor/classes", token_a)
    check("班级总览非空", len(classes) > 0, len(classes))
    eq("只返回本院本年级的班级（公共卫生学院 2025）",
       sorted({(c["college"], c["grade"]) for c in classes}), [("公共卫生学院", "2025")])
    eq("班级与学籍库一致", [c["className"] for c in classes], ["预防医学2501班"])
    one = classes[0]
    check("卡片带覆盖率三件套（学籍 / 已注册 / 已测评）",
          all(k in one for k in ("rosterCount", "registeredCount", "assessedCount")), sorted(one))
    eq("学籍人数取自学籍库", one["rosterCount"], 1)
    # ⚠️ 这里原本断言 registeredCount ≤ rosterCount，理由是"自助注册的人没有学籍行"——
    #    那是个**假不变量**：注册只校验"班级在学籍库里存在"，不校验"这个班还有空位"，
    #    两个账号完全可以注册进同一个只有一行学籍记录的班（本机库上就有一个真人注册的
    #    账号与演示账号同班，于是这条断言长期飘红）。一条"大家都知道会红"的断言只会
    #    训练人忽略失败，所以改成两个接口的交叉核对：卡片上的"已注册"必须等于名单接口
    #    在该班筛出来的人数（两条不同的 SQL 路径，对不上就是真 bug）。
    cls_q = urllib.parse.quote(one["className"])
    in_class = call("GET", f"/counselor/students?page=1&size=100&className={cls_q}", token_a)
    eq("卡片上的已注册人数 = 名单接口在该班返回的人数",
       one["registeredCount"], in_class["total"])
    check("已测评人数 ≥ 1（前面的场景刚写过这个班的账号）",
          one["assessedCount"] >= 1, one)

    # ── 学生名单来自**账号**，不是学籍库 ──
    page = call("GET", "/counselor/students?page=1&size=50", token_a)
    check("名单非空", page["total"] > 0, page["total"])
    eq("只列本院本年级的账号",
       sorted({(r["college"], r["grade"]) for r in page["records"]}), [("公共卫生学院", "2025")])
    check("自助注册的学生带 null 学号（不是被漏掉）",
          all("studentNo" in r for r in page["records"]), page["records"][:1])
    check("手机号在服务端就掩码好了（列表不下发明文）",
          all(r["phone"] and "****" in r["phone"] for r in page["records"]),
          [r["phone"] for r in page["records"]])
    wu = [r for r in page["records"] if r["realName"] == "吴俊杰"]
    check("前面场景写过的学生出现在名单里", len(wu) == 1, [r["realName"] for r in page["records"]])
    eq("名单里标出他已测评", wu[0]["hasAssessment"], True)

    # ⭐ 这两条是本节的**答辩演示脚本**：在 F12 里把 URL 的学院改成别的学院，
    #    结果必须一字不变 —— 因为后端根本不读这个参数。
    # ⚠️ 中文查询参数必须 quote：http.client 只吃 ASCII 的 URL
    foreign = urllib.parse.quote(FOREIGN_COLLEGE)
    widened = call("GET", f"/counselor/students?page=1&size=50&college={foreign}", token_a)
    eq("显式传 college 参数不放宽范围", widened["total"], page["total"])
    eq("传别的学院也不会串数据",
       sorted({(r["college"], r["grade"]) for r in widened["records"]}),
       [("公共卫生学院", "2025")])

    # 辅导员看到的等级必须与学生自己看到的**同一次结论**一致 ——
    # 两边各算各的就会出现"名单说中危、点进学生首页说未见异常"
    hist = call("GET", "/assessment/history?page=1&size=1", student_token)
    eq("名单里的风险等级 = 学生自己最近一次的结论",
       wu[0]["latestRiskLevel"], hist["records"][0]["riskLevel"])

    # ── 另一个学院的辅导员：范围互不串（护理学院）──
    nurse_classes = call("GET", "/counselor/classes", token_b)
    eq("乙只看到护理学院的班级",
       sorted({c["college"] for c in nurse_classes}), ["护理学院"])
    nurse_page = call("GET", "/counselor/students?page=1&size=50", token_b)
    check("乙看得到本院学生",
          nurse_page["total"] > 0 and all(r["college"] == "护理学院" for r in nurse_page["records"]),
          nurse_page["total"])
    eq("护理学院本班无人测评（该班只有只读的空状态账号）",
       [c for c in nurse_classes if c["className"] == "护理学2501班"][0]["assessedCount"], 0)

    # ── 学生档案：范围外 404，不是 403 ──
    target = wu[0]["id"]
    # ⚠️ 404 而不是 403：403 等于承认"这个 id 存在，只是不归你管"，
    #    那本身就是一条可供枚举的信息
    expect_code("跨院看学生档案返回 404（不是 403）", 404,
                lambda: call("GET", f"/counselor/students/{target}/records", token_b))
    expect_code("不存在的学生 id 也是 404（与越权同一个答案）", 404,
                lambda: call("GET", "/counselor/students/99999999/records", token_a))

    profile = call("GET", f"/counselor/students/{target}/records", token_a)
    check("本院学生档案可读", profile["student"]["id"] == target, sorted(profile))
    check("档案里手机号是完整的（列表掩码、详情明文 —— 辅导员要能联系到人）",
          profile["student"]["phone"] == E2E_STUDENT["phone"], profile["student"]["phone"])
    check("档案带出他的测评明细", len(profile["records"]) > 0, len(profile["records"]))

    # 辅导员的**学生**名单里不能混进辅导员自己
    check("名单只有学生角色",
          all(r["realName"] not in ("回归辅导员甲", "回归辅导员乙") for r in page["records"]))

    return token_a, token_b


# ──────────── 辅导员端：预警看板 / 分级披露 / 干预闭环 / 数据大屏 ────────────
#
# 这一节的铁律：**不推进任何工单的状态**。
# 演示库里 32 张工单全是 pending，答辩要展示的正是这个状态；而回归每跑一次就消耗掉
# 几张（写记录 → following，填转介 → referred，结案 → closed），跑几轮之后看板上
# 就没有"待处理"可看了。所以这里只断言**服务端会拒绝什么**，写的正路径一概不碰。
#
# 代价是"写记录 → 流转 → 结案"这条正路径没有自动化覆盖，它由手工冒烟验证过
# （pending→following→referred→closed、结案必留一条回访记录、终态拒绝、跨院 404）。
# 若将来要自动化它，正确做法是让脚本自建一个专用学生与工单，而不是拿演示数据去消耗。
#
# ⚠️ 一个例外：层级 3 的详情接口**会真的写一行 audit_log** —— 那是它的契约，不是副作用。
#    所以每跑一次会多一行留痕，这是预期内的，不是脏数据。

RISK_RANK = {"NONE": 0, "LOW": 1, "MEDIUM": 2, "HIGH": 3, "CRISIS": 4}
# 只在层级 3 才出现的字段。断言它们是"键不存在"而不是"值为 null"——
# 低层级时如果只是置 null，抓包仍然拿得到字段名，"分级披露"就退化成了前端自觉。
TIER3_ONLY_FIELDS = ("keyItemHints", "referralSuggestion", "auditNotice")


def alert_endpoints(token_a, token_b, student_token):
    print("\n── 辅导员端：预警看板 / 分级披露 / 干预闭环 / 数据大屏 ──")

    token_c = ensure_counselor(COUNSELOR_C)

    # ── 看板：范围只从凭证来 ──
    board = call("GET", "/alert/page?page=1&size=100", token_a)
    rows = board["records"]
    eq("看板总数 = 返回条数", board["total"], len(rows))
    eq("甲只看得到公共卫生学院 2025 的工单",
       sorted({(r["college"], r["grade"]) for r in rows}), [("公共卫生学院", "2025")])
    eq("甲的范围里只有 MEDIUM（所以披露只到层级 2）",
       sorted({r["riskLevel"] for r in rows}), ["MEDIUM"])

    # 超时口径：pending 且已过 deadline（= 生成 + 24h）时，报"距生成已过去多少小时"；
    # 否则为 null。逐张按这条规则核对，而**不是**"全都在超时"——
    # 前面的场景今天刚建过工单，它们本来就还不该超时。
    now8 = datetime.now(timezone(timedelta(hours=8))).replace(tzinfo=None)
    wrong = []
    for r in rows:
        created = datetime.fromisoformat(r["createTime"].split(".")[0])
        should = (now8 - created).total_seconds() > 24 * 3600
        if (r["overdueHours"] is not None) != should:
            wrong.append((r["id"], r["createTime"], r["overdueHours"]))
    eq("超时小时数逐张符合「pending 且已过 24h 时限」", wrong, [])
    check("种子里那批（9-22 生成）确实已超时",
          any(r["overdueHours"] for r in rows), rows[-1]["overdueHours"])

    # ⭐ 答辩演示脚本：在 F12 里把参数改成别院/别的年级，结果必须一字不变
    foreign = urllib.parse.quote(FOREIGN_COLLEGE)
    eq("看板不读 college 参数，塞别院无效",
       call("GET", f"/alert/page?page=1&size=100&college={foreign}", token_a)["total"], board["total"])
    locked = call("GET", "/alert/page?page=1&size=100&grade=2023", token_a)
    eq("范围锁死年级时 grade 参数被忽略（既不报错，也不越权）", locked["total"], board["total"])
    eq("被忽略的 grade 参数没有把别年级的数据串进来",
       sorted({r["grade"] for r in locked["records"]}), ["2025"])
    eq("用别院的班级名筛选 → 空集",
       call("GET", "/alert/page?page=1&size=100&className="
            + urllib.parse.quote("临床医学2301班"), token_a)["total"], 0)

    # keyword 走的是真实姓名/学号，但它同样必须在范围之内
    some = rows[0]["realName"]
    by_name = call("GET", f"/alert/page?page=1&size=100&keyword={urllib.parse.quote(some)}", token_a)
    check(f"keyword 能按姓名搜出「{some}」的工单",
          by_name["total"] >= 1 and all(r["realName"] == some for r in by_name["records"]),
          by_name["total"])
    eq("搜别院学生的姓名 → 空集（keyword 也受范围约束）",
       call("GET", "/alert/page?page=1&size=100&keyword="
            + urllib.parse.quote(E2E_SENIOR["realName"]), token_a)["total"], 0)

    # ── 越权：404 而不是 403。403 等于承认"这个 id 存在，只是不归你管" ──
    wid = rows[0]["id"]
    expect_code("乙跨院看工单 → 404", 404, lambda: call("GET", f"/alert/{wid}", token_b))
    expect_code("乙跨院看披露详情 → 404", 404, lambda: call("GET", f"/alert/{wid}/detail", token_b))
    expect_code("乙跨院打开工作台 → 404", 404,
                lambda: call("GET", f"/intervention/workbench/{wid}", token_b))
    expect_code("不存在的工单号也是 404（与越权同一个答案）", 404,
                lambda: call("GET", "/alert/99999999", token_a))

    # ── 分级披露：低层级时高层字段**根本不存在** ──
    # 逐张检查，而不是挑一张"恰好能过"的 —— 挑着验等于没验
    bad = []
    for r in rows:
        d = call("GET", f"/alert/{r['id']}/detail", token_a)
        if d["discloseTier"] != 2 or any(k in d for k in TIER3_ONLY_FIELDS):
            bad.append((r["id"], d.get("discloseTier"), sorted(d)))
    eq(f"甲范围内 {len(rows)} 张 MEDIUM 全是层级 2，且响应里没有层级 3 的字段", bad, [])
    det2 = call("GET", f"/alert/{wid}/detail", token_a)
    check("层级 2 带出了维度得分", bool(det2.get("dimensionScores")), det2.get("dimensionScores"))
    check("层级 2 带出了披露层级的说明文案", bool(det2.get("tierDescription")),
          det2.get("tierDescription"))

    # ── 层级 3：危机/高危才看得到，且会真的留痕 ──
    cboard = call("GET", "/alert/page?page=1&size=100", token_c)
    crows = cboard["records"]
    eq("丙只看得到临床医学院 2023 的工单",
       sorted({(r["college"], r["grade"]) for r in crows}), [("临床医学院", "2023")])
    check("丙的范围里同时有 CRISIS 与 HIGH",
          {"CRISIS", "HIGH"} <= {r["riskLevel"] for r in crows},
          sorted({r["riskLevel"] for r in crows}))
    c_ranks = [RISK_RANK[r["riskLevel"]] for r in crows]
    check("危机置顶（风险不升序）", c_ranks == sorted(c_ranks, reverse=True), crows[0]["riskLevel"])

    crisis = next(r for r in crows if r["riskLevel"] == "CRISIS")
    det3 = call("GET", f"/alert/{crisis['id']}/detail", token_c)
    eq("CRISIS = 披露层级 3", det3["discloseTier"], 3)
    check("层级 3 带出了关键条目提示", det3.get("keyItemHints") is not None,
          det3.get("keyItemHints"))
    check("层级 3 带出了转介建议", bool(det3.get("referralSuggestion")),
          det3.get("referralSuggestion"))
    eq("层级 3 明确告知本次查看已留痕", det3.get("auditNotice"), "本次查看已记入审计日志")
    check("层级 3 仍带着层级 2 的字段（是叠加，不是替换）",
          bool(det3.get("dimensionScores")), det3.get("dimensionScores"))

    # ── 干预闭环：只断言服务端会拒绝什么，一张工单都不推进 ──
    wb = call("GET", f"/intervention/workbench/{crisis['id']}", token_c)
    eq("工作台三块齐（工单 / 时间轴 / 服务端给的合法下一步）",
       sorted(wb.keys()), ["logs", "nextStatuses", "warning"])
    eq("待处理的工单，下一步只有 following", wb["nextStatuses"], ["following"])
    eq("没人碰过的工单时间轴是空的", wb["logs"], [])

    # ⚠️ 下面每一条都必须"被拒且不留痕"。msg_contains 不是装饰：
    #    "被拒了但说的话不对"（例如变成"系统繁忙"）和"没被拒"一样是缺陷
    expect_rejected("高危工单不能从「待处理」直接结案（绕过前端也一样）",
                    lambda: call("POST", "/intervention/close", token_c,
                                 body={"warningId": crisis["id"]}),
                    msg_contains="干预记录")
    expect_rejected("未知的干预记录类型被拒（否则时间轴上会多一个没有标题的空节点）",
                    lambda: call("POST", "/intervention/log", token_c,
                                 body={"warningId": crisis["id"], "logType": "BOGUS",
                                       "content": "x"}),
                    msg_contains="未知")
    expect_rejected("空的干预记录内容被拒",
                    lambda: call("POST", "/intervention/log", token_c,
                                 body={"warningId": crisis["id"], "content": "   "}))
    expect_rejected("工单号缺失被拒",
                    lambda: call("POST", "/intervention/log", token_c,
                                 body={"logType": "TALK", "content": "x"}))

    expect_code("乙对甲范围内的工单写记录 → 404", 404,
                lambda: call("POST", "/intervention/log", token_b,
                             body={"warningId": wid, "logType": "TALK", "content": "越权写入"}))
    expect_code("乙对甲范围内的工单结案 → 404", 404,
                lambda: call("POST", "/intervention/close", token_b, body={"warningId": wid}))

    # 被拒之后必须**什么都没改** —— 这是上面那 6 条真正的价值所在
    untouched = call("GET", f"/intervention/workbench/{wid}", token_a)
    eq("越权写被拦后，甲的工单状态与时间轴原样未动",
       (untouched["warning"]["status"], untouched["logs"]), ("pending", []))

    # ── 计数口：同一个范围，两处口径必须一致 ──
    stat = call("GET", "/alert/statistics/overview", token_a)
    eq("甲的看板计数与分页接口自洽",
       (stat["total"], stat["pending"], stat["following"], stat["referred"], stat["closed"]),
       (board["total"], board["total"], 0, 0, 0))
    eq("甲的范围内没有危机与高危", (stat["crisis"], stat["high"]), (0, 0))
    eq("被拒的写请求没有把任何工单推出「待处理」",
       call("GET", "/alert/statistics/overview", token_a), stat)

    cstat = call("GET", "/alert/statistics/overview", token_c)
    eq("丙的计数与他的看板自洽",
       (cstat["total"], cstat["crisis"], cstat["high"]),
       (cboard["total"],
        sum(1 for r in crows if r["riskLevel"] == "CRISIS"),
        sum(1 for r in crows if r["riskLevel"] == "HIGH")))

    duty = call("GET", "/alert/crisis/pending", token_c)
    eq("值班通道给的张数 = 丙范围内的危机数", len(duty), cstat["crisis"])
    eq("值班通道只有危机单", sorted({r["riskLevel"] for r in duty}), ["CRISIS"])
    duty_times = [r["createTime"] for r in duty]
    check("值班通道按生成时间升序（等得最久的排最前）",
          duty_times == sorted(duty_times), duty_times)

    # ── 数据大屏：与看板同源，下钻参数只能收窄 ──
    ov = call("GET", "/stats/overview", token_a)
    eq("大屏工单总数 = 看板总数（同源，不是各算各的）", ov["warningTotal"], board["total"])
    eq("大屏的危机/高危/已结案与看板计数一致",
       (ov["crisisTotal"], ov["highTotal"], ov["closedTotal"]),
       (stat["crisis"], stat["high"], stat["closed"]))
    eq("大屏在册学生数 = 名单接口的总数（同一口径）",
       ov["studentTotal"], call("GET", "/counselor/students?page=1&size=1", token_a)["total"])

    eq("学院分布只有一个扇区（范围锁死）",
       [d["name"] for d in call("GET", "/stats/college-distribution", token_a)], ["公共卫生学院"])
    eq("下钻到别院 → 空集",
       call("GET", f"/stats/college-distribution?college={foreign}", token_a), [])

    trend = call("GET", "/stats/grade-trend", token_a)
    eq("趋势固定 12 个月", len(trend["months"]), 12)
    check("每条序列与月份等长（缺月填 0，不能错位）",
          all(len(s["data"]) == 12 for s in trend["series"]),
          [(s["grade"], len(s["data"])) for s in trend["series"]])
    eq("趋势只含范围锁定的年级", sorted({s["grade"] for s in trend["series"]}), ["2025"])

    eq("甲的风险饼只含 MEDIUM（0 值的等级不返回）",
       [p["name"] for p in call("GET", "/stats/risk-pie", token_a)], ["MEDIUM"])
    eq("风险饼按 CRISIS→HIGH 排列",
       [p["name"] for p in call("GET", "/stats/risk-pie", token_c)], ["CRISIS", "HIGH"])

    tags = call("GET", "/stats/tag-ranking", token_a)
    check("标签排行是真数据（≤10 项，值都为正）",
          isinstance(tags, list) and len(tags) <= 10
          and all(isinstance(t, dict) and t.get("value", 0) > 0 for t in tags), tags[:3])
    eq("范围内没有测评记录时标签排行为空（不编一个演示值出来）",
       call("GET", "/stats/tag-ranking", token_b), [])

    # ── 学生越界：这三组接口全是辅导员专属 ──
    expect_rejected("学生访问预警看板被拒", lambda: call("GET", "/alert/page", student_token))
    expect_rejected("学生访问干预工作台被拒",
                    lambda: call("GET", f"/intervention/workbench/{wid}", student_token))
    expect_rejected("学生访问数据大屏被拒", lambda: call("GET", "/stats/overview", student_token))


# ─────────────────────────── 复测冷却 ───────────────────────────

def cooldown_scenario(token=None):
    """
    复测冷却：完成一次测评后 14 天内不得开始新的一级筛查。

    ⚠️ 两件事必须一起说清楚，否则这条用例很容易被误读成"冷却坏了"：
      1. **未收口的会话既不上锁、也不被锁** —— 学生答完一级退出后还能重来，
         所以"一级刚提交完就能再开一场"是设计意图，不是漏洞。
      2. 一级现在**一律进入二级** ⇒ 一场会话只有在二级（56 题）做完、
         或走到三级收口后才算结束。所以真正会被拦到的只有完整做过二级的人。
         答辩若被问"这 14 天到底拦住了谁"，答案就是这句。

    冷却只有一次机会（锁上之后 14 天内开不了新会话），因此它必须用**独立账号**，
    不能和全量回归共用 token —— 那会把整轮跑废。见 COOLDOWN_STUDENT 的注释。

    @param token 已登录学生的 token；只用于 interval<=0 那支（验证"关掉就放行"）。
                 None 时会登录/注册冷却专用账号。
    """
    print("\n── 冷却：完成一次测评后 14 天内不得重测 ──")

    if token is None:
        token = ensure_student(COOLDOWN_STUDENT)
    info = call("GET", "/assessment/eligibility", token)

    if info["intervalDays"] <= 0:
        # 全量回归跑的就是这一支：它必须以 interval=0 起后端
        check("冷却关闭时 canRetest 恒为真（全量回归依赖这一点）", info["canRetest"] is True, info)
        eq("关闭时间隔天数为 0", info["intervalDays"], 0)
        print("   ⚠️ intervalDays=0（冷却已关闭）→ 本场景只验证「关掉后放行」这一半；"
              "冷却本身要用默认间隔再跑一次：python scripts/e2e_assessment.py "
              f"{BASE} --only-cooldown")
        return

    eq("默认间隔 14 天", info["intervalDays"], 14)

    def shape(where, i):
        check(f"{where}：剩余天数落在 1..14", 1 <= i["remainingDays"] <= 14, i["remainingDays"])
        check(f"{where}：给出 yyyy-MM-dd 的可复测日期",
              len(i.get("nextRetestDate") or "") == 10 and i["nextRetestDate"][4] == "-",
              i.get("nextRetestDate"))

    if not info["canRetest"]:
        # 同一天重复跑会落到这里：上一轮已经把它锁上了。
        # 锁定的形状与闸门本身仍然是可断言的，所以这一半不算白跑。
        print(f"   本账号已被上一轮锁住（{info['nextRetestDate']} 后可再测）"
              f"，改为校验锁定形状与闸门")
        shape("已锁定", info)
        expect_rejected("锁定期间 start(1) 被服务端拒绝", lambda: start(token))
        return

    # ── 未测过 / 已解锁：走完一次完整测评，再验证被锁 ──
    sid, res = open_level1(token, phq2=0, gad2=0)
    eq("一级仍然只是升级（未收口的会话不上锁）", res["escalate"], True)
    eq("此时仍可重测（上一场没收口）",
       call("GET", "/assessment/eligibility", token)["canRetest"], True)

    res2, _ = escalate_to(token, sid, 2, {"PHQ9": 2, "GAD7": 2, "SDS": 25, "SAS": 25})
    eq("二级收口", res2["finished"], True)

    locked = call("GET", "/assessment/eligibility", token)
    eq("收口后 canRetest 变假", locked["canRetest"], False)
    shape("刚收口", locked)

    expect_rejected("锁定期间 start(1) 被拒（闸门在服务端，不是 UI 上的禁用态）",
                    lambda: start(token))
    try:
        start(token)
    except BizError as e:
        check("拒绝文案里带了天数与日期（前端只负责转述）",
              "14" in e.msg and locked["nextRetestDate"] in e.msg, e.msg)

    # 冷却按用户隔离：别人不该被牵连
    other = ensure_student(FRESHMAN)
    eq("冷却按用户隔离（另一个学生不受影响）",
       call("GET", "/assessment/eligibility", other)["canRetest"], True)


# ─────────────────────────── main ───────────────────────────

def main():
    if hasattr(sys.stdout, "reconfigure"):
        # Windows 控制台默认 GBK，中文会变成乱码，看不出哪条断言失败
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    print(f"目标后端：{BASE}")

    if ONLY_COOLDOWN:
        print("模式：--only-cooldown（只跑冷却场景）")
        print("      ⚠️ 需要后端以**默认间隔**启动（不带 --app.assessment.retest-interval-days=0）")
        cooldown_scenario()
    else:
        print("模式：全量")
        print("      ⚠️ 需要后端以 --app.assessment.retest-interval-days=0 启动，"
              "否则第一个场景收口后，第二个场景自己的 start(1) 就会被冷却拒掉")
        # ⚠️ 刻意**不用**演示账号（张明 / 李婷）：
        #    张明的空状态与历史是答辩要展示的状态。回归脚本每跑一次就多写一次测评，
        #    反复跑会把"大一新生·空状态"这个演示剧本写脏（本脚本曾把张明写到 48 次）。
        #    这里改用专用测试账号，跑多少次都不影响演示账号，张明必须保持 0 会话。
        token = ensure_student(E2E_STUDENT)
        token_senior = ensure_student(E2E_SENIOR)

        scenario_a(token)
        scenario_b(token)
        scenario_c(token)
        sid_d = scenario_d(token)
        sid_e = scenario_e(token)
        scenario_f(token_senior)
        read_endpoints(token, token_senior)
        student_endpoints(token)
        token_ca, token_cb = counselor_endpoints(token)
        alert_endpoints(token_ca, token_cb, token)
        freshman_endpoints()
        negative_paths(token)
        # 全量模式下这一支只在 interval<=0 时打印跳过说明；
        # 顺带把它放进来，是为了让"用错了间隔启动后端"这件事有一句明确的话
        cooldown_scenario(token)

    print("\n" + "=" * 62)
    print(f"通过 {len(PASSED)} 项，失败 {len(FAILED)} 项")
    for f in FAILED:
        print(f"  ✗ {f}")
    if not ONLY_COOLDOWN and (sid_d or sid_e):
        print("\n回查用的会话号（粘进浏览器 /student/assessment/result/:sessionId）：")
        if sid_d:
            print(f"  D 中危：{sid_d}")
        if sid_e:
            print(f"  E 危机：{sid_e}")
    return 1 if FAILED else 0


if __name__ == "__main__":
    sys.exit(main())
