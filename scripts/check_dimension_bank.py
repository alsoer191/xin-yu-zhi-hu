# -*- coding: utf-8 -*-
"""校验题库：备用题与主卷维度比例一致、每包 10 题、题干不重复、危机不丢。"""
import sys
from collections import Counter

sys.dont_write_bytecode = True
sys.path.insert(0, r"D:\springBoot\xinyu-zhi-hu-backend\scripts")
import gen_dimension_bank as g  # noqa: E402

main = {}
for lv, letter, name, items in g.PAPERS:
    main[(lv, letter)] = Counter(d for d, _, _ in items)

problems = []
total = 0
texts = []

for lv, letter, name, items in g.PAPERS:
    if len(items) != 10:
        problems.append("PAPERS %d-%s 题数 %d" % (lv, letter, len(items)))
    for d, t, s in items:
        texts.append(t)
    total += len(items)

crisis_main = {}
for lv, letter, name, items in g.PAPERS:
    crisis_main[(lv, letter)] = sum(1 for d, _, s in items if s == "c")

for lv, letter, name, items in g.EXTRA:
    if len(items) != 10:
        problems.append("EXTRA %d-%s 题数 %d" % (lv, letter, len(items)))
    c = Counter(d for d, _, _ in items)
    if c != main[(lv, letter)]:
        problems.append("EXTRA %d-%s 维度比例 %s != 主卷 %s"
                        % (lv, letter, dict(c), dict(main[(lv, letter)])))
    if crisis_main[(lv, letter)] and not any(s == "c" for _, _, s in items):
        problems.append("EXTRA %d-%s 主卷有危机条目但备用池没有" % (lv, letter))
    for d, t, s in items:
        texts.append(t)
    total += len(items)

dup = [t for t, n in Counter(texts).items() if n > 1]
if dup:
    problems.append("题干重复 %d 条：%s" % (len(dup), dup[:5]))

print("主卷 %d 题 / 备用池 %d 题 / 合计 %d 题"
      % (sum(len(i) for _, _, _, i in g.PAPERS),
         sum(len(i) for _, _, _, i in g.EXTRA),
         total))
if problems:
    print("发现问题 %d 条：" % len(problems))
    for p in problems:
        print("  -", p)
    sys.exit(1)
print("校验通过")