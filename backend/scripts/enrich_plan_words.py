#!/usr/bin/env python3
"""把三年课表 xlsx 里的主题/今日词写进课表 JSON，供重新导入。

背景：
    后端播报要从「当天学习词 + 到期复习词」生成文案，但原课表 JSON 的
    day/task 里没有主题和单词。本脚本按**排程顺序**把 xlsx 明细表的
    D 列「主题周」、G 列「今日词（层级）」注入到现有课表 JSON。

复习词怎么来：
    xlsx 本身没有逐日复习行。本脚本把 G 列里带「·复现」标记的词放进
    day.review_words；真正的到期复习词由后端 `reviews` 表按 source_task_id
    回查任务 meta 得到（复习由学习记录派生，不写死在课表里）。

用法（本机运行，需先 pip install openpyxl）：
    python backend/scripts/enrich_plan_words.py \
        --plan 原课表.json \
        --xlsx "可可英语三年课表_2026-12-07_2029-12-31_v0.1.5.xlsx" \
        --out 课表_带词.json

导入：
    把输出的 JSON 在后台「课表管理」重新导入。脚本默认 plan_version +1，
    新版本会成为当前生效课表；旧版本数据不删除。
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

try:
    from openpyxl import load_workbook
except ImportError:
    sys.exit("缺少 openpyxl，请先运行：pip install openpyxl")

DATE_KEYS = ("日期",)
THEME_KEYS = ("主题周", "主题", "主题块")
WORD_KEYS = ("今日词（层级）", "今日词", "学习词", "单词")


def _header_map(ws) -> dict:
    """在第一/第二行里找表头，返回 {列名: 列号}。"""
    for row in ws.iter_rows(min_row=1, max_row=2):
        cells = {}
        for cell in row:
            if cell.value is None:
                continue
            cells[str(cell.value).strip()] = cell.column
        if any(k in cells for k in DATE_KEYS) and any(k in cells for k in WORD_KEYS):
            return cells
    raise ValueError(f"工作表 {ws.title!r} 没找到「日期 / 今日词」表头")


def _pick_col(header: dict, candidates) -> int:
    for key in candidates:
        if key in header:
            return header[key]
    return 0


def _parse_words(cell) -> tuple[list[str], list[str]]:
    """banana·T1 king·T1 bean·T1·复现 → 新词 [banana, king]，复现词 [bean]。"""
    new, review = [], []
    for token in str(cell or "").split():
        parts = [p.strip() for p in token.split("·") if p.strip()]
        if not parts:
            continue
        word = parts[0]
        if "复现" in parts[1:]:
            if word not in review:
                review.append(word)
        elif word not in new:
            new.append(word)
    return new, review


def _read_xlsx(path: Path) -> list[dict]:
    wb = load_workbook(path, read_only=True, data_only=True)
    try:
        ws, hdr = None, None
        for candidate in wb.worksheets:
            try:
                hdr = _header_map(candidate)
            except ValueError:
                continue
            ws = candidate
            break
        if ws is None:
            raise ValueError("工作簿里没找到含「日期 / 今日词」的明细表")

        date_col = _pick_col(hdr, DATE_KEYS)
        theme_col = _pick_col(hdr, THEME_KEYS)
        word_col = _pick_col(hdr, WORD_KEYS)
        # _header_map 只返回列号，行号重新确认一次
        header_row_no = 1
        for r in range(1, 3):
            vals = [str(c.value or "").strip() for c in ws[r]]
            if any(v in DATE_KEYS for v in vals) and any(v in WORD_KEYS for v in vals):
                header_row_no = r
                break

        rows = []
        for row in ws.iter_rows(min_row=header_row_no + 1, values_only=True):
            day = row[date_col - 1] if date_col else None
            if day is None or str(day).strip() == "":
                continue
            words, review = _parse_words(row[word_col - 1] if word_col else "")
            rows.append({
                "date": str(day).strip()[:10],
                "theme": str(row[theme_col - 1] or "").strip() if theme_col else "",
                "words": words,
                "review_words": review,
            })
        return rows
    finally:
        wb.close()


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--plan", required=True, help="原课表 JSON 路径")
    ap.add_argument("--xlsx", required=True, help="三年课表 xlsx 路径")
    ap.add_argument("--out", required=True, help="输出 JSON 路径")
    ap.add_argument("--version", type=int, default=None, help="新 plan_version，默认原版本 +1")
    args = ap.parse_args()

    plan_path = Path(args.plan).resolve()
    xlsx_path = Path(args.xlsx).resolve()
    out_path = Path(args.out).resolve()
    for p in (plan_path, xlsx_path):
        if not p.exists():
            sys.exit(f"文件不存在：{p}")

    plan = json.loads(plan_path.read_text(encoding="utf-8"))
    days = plan.get("days") or []
    rows = _read_xlsx(xlsx_path)
    if len(days) != len(rows):
        sys.exit(
            f"课表天数({len(days)}) 与 xlsx 明细行数({len(rows)}) 不一致。"
            "本脚本按排程顺序一一对应，请确认两份文件是同一版课表。"
        )

    for day, row in zip(days, rows):
        day["theme"] = row["theme"]
        day["words"] = row["words"]
        day["review_words"] = row["review_words"]
        # 后端导入时会把日级字段下放到 task.meta；这里也写一份，便于人工核对。
        for task in day.get("tasks") or []:
            meta = dict(task.get("meta") or {})
            meta["theme"] = row["theme"]
            meta["words"] = row["words"]
            meta["review_words"] = row["review_words"]
            task["meta"] = meta

    plan["plan_version"] = args.version if args.version is not None else int(plan.get("plan_version", 1)) + 1
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(
        json.dumps(plan, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(
        f"已写入 {out_path}：{len(days)} 天，plan_version={plan['plan_version']}，"
        f"示例 {rows[0]['date']} {rows[0]['theme']} / {rows[0]['words']}"
    )


if __name__ == "__main__":
    main()
